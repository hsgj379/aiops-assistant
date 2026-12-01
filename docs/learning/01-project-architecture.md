# L01 · AIOps 项目整体架构与核心设计思想

> v2 第一课 ｜ 2026-12-01 ｜ 依据：对 `G:\projects\code\aiops-assistant` 的只读代码扫描
> 基线：`main` / `1a044ae`（Trae 新增 26 个主类未提交，已纳入分析）
> 教学契约：先代码后原理，必答 8 问，3 道分析型难题（答案不预先公布）

---

## 1. 本节学习目标

不背概念，能回答三件事：**为什么是这套架构**（而不是别的）、**各模块怎么协作**（谁写谁读、谁触发谁）、**系统里的核心数据流到底怎么走**（含 Trae 新增的告警自动链路）。

---

## 2. 先摆事实：代码里的架构骨架

| 层 | 真实代码 | 职责 |
|---|---|---|
| 入口 | 9 个 Controller（`Auth / KnowledgeBase / KnowledgeRag / Ai / Dashboard / Health` + `AlertmanagerWebhook / Alerts / Incidents`） | HTTP 边界；`currentUserId()` 一律从 `Authentication` 取，不接受客户端传参 |
| 编排 | `AiServiceImpl`、`KnowledgeIndexServiceImpl`、`DiagnosisServiceImpl` | 组装流程、决定何时查库/调 AI/发事件 |
| 领域 | `KnowledgeBaseServiceImpl`、`KnowledgeSearchServiceImpl`、`AlertServiceImpl`、`IncidentServiceImpl` | 业务规则、归属校验、状态机 |
| 基础设施适配 | `EmbeddingServiceImpl`、`QdrantServiceImpl`、`AiConfig`、`QdrantConfig` | 把外部 HTTP API 封成内部接口 |
| 异步 | `KnowledgeIndexWorker`、`KnowledgeIndexRecoveryScheduler`、`AsyncConfig`(2 个池)、`KnowledgeIndexAsyncConfig`(1 个池) | 把慢调用挪出事务/请求线程 |
| 存储 | MySQL(8 个 Entity) / Qdrant(`aiops_knowledge_v1`) / 百炼 Qwen + text-embedding-v4 | 事实 / 语义 / 推理 |

**它不是分层 Demo，是「一个进程 + 三类外部依赖 + 三条异步链」的模块化单体。**

---

## 3. 总体架构图（Mermaid）

```mermaid
flowchart TB
    subgraph Client["外部触发方"]
        FE["Vue3 前端<br/>aiops-web (30 文件)"]
        AM["Alertmanager<br/>POST /api/webhook/alertmanager"]
    end

    subgraph App["aiops-server · Spring Boot 2.7.18 / Java 8（模块化单体，单进程）"]
        SEC["SecurityConfig + JwtAuthFilter<br/>permitAll: register/login/health/webhook/**"]
        C1["Auth / KnowledgeBase / KnowledgeRag<br/>Ai / Dashboard / Health"]
        C2["AlertmanagerWebhook / Alerts / Incidents<br/>(Trae 新增)"]
        SVC["Service 编排层<br/>AiServiceImpl · KnowledgeIndexServiceImpl<br/>DiagnosisServiceImpl · AlertServiceImpl · IncidentServiceImpl"]
        EVT["Spring Event<br/>ApplicationEventPublisher<br/>AlertFiringEvent / AlertResolvedEvent"]
        ASYNC["3 个独立线程池<br/>knowledgeIndexExecutor(1/1)<br/>diagnosisExecutor(2/4)<br/>incidentExecutor(1/2)"]
        JPA["8 个 JPA Repository / Entity"]
    end

    subgraph Ext["外部依赖"]
        MY[("MySQL 8<br/>事实：用户/知识库/分块/任务<br/>告警/事件/诊断结果")]
        QD[("Qdrant 1.12.4<br/>语义：1024 维向量 + payload<br/>aiops_knowledge_v1 / Cosine")]
        BL["阿里云百炼<br/>text-embedding-v4 (Embedding)<br/>qwen-plus (推理)"]
    end

    subgraph Idle["已编排 / 未接入（虚线）"]
        RD["Redis 7.2"]
        MQ["RabbitMQ 3.13"]
        MCP["aiops-mcp/ 空目录"]
    end

    FE -->|"JWT Bearer"| SEC --> C1 --> SVC
    AM -->|"rawBody + X-Signature (HMAC)"| SEC --> C2 --> SVC
    SVC --> JPA --> MY
    SVC -->|"Embedding / Qwen HTTP"| BL
    SVC -->|"upsert / search REST"| QD
    SVC --> EVT -->|"AFTER_COMMIT + @Async"| ASYNC
    ASYNC -.->|"回写状态/向量"| JPA
    ASYNC -.->|"回写向量"| QD
    ASYNC -.->|"AI 推理"| BL
    SVC -.-> RD
    SVC -.-> MQ
    MCP -.->|"仅规划"| BL

    style Idle stroke-dasharray: 5 5
    style ASYNC fill:#fff4e6
    style EVT fill:#fff4e6
```

> 读图要点：**三个外部依赖不是平级替代关系**。MySQL 存「事实」（谁、哪块、做没做完），Qdrant 存「语义」（哪几块意思最接近），百炼负责「推理」（照着材料写结论）。`ASYNC` 是唯一会**同时**写 MySQL 和 Qdrant 的地方，也是全系统一致性风险最高处。

---

## 4. 三条核心数据流

### 4.1 知识库索引流（写路径，异步）

```mermaid
sequenceDiagram
    participant U as 用户/前端
    participant KB as KnowledgeBaseController
    participant KS as KnowledgeIndexServiceImpl
    participant TX as MySQL 事务
    participant W as KnowledgeIndexWorker<br/>@Async(knowledgeIndexExecutor)
    participant E as EmbeddingServiceImpl
    participant Q as QdrantServiceImpl
    participant R as RecoveryScheduler<br/>@Scheduled 5s

    U->>KB: PUT /api/kb/{id}/content (JSON content)
    KB->>KS: onDocumentSaved()
    KS->>TX: 写 knowledge_bases + 建 INDEX 任务(PENDING)
    Note over KS,TX: 注册 TransactionSynchronization.afterCommit()
    TX-->>KS: COMMIT
    KS->>W: processAsync(taskId)  ← 事务外
    W->>W: MarkdownChunkingServiceImpl 分块(800/1200/overlap100, ≤500)
    loop 每批 ≤10 条
        W->>E: 百炼 /embeddings (text-embedding-v4, 1024维)
        E-->>W: 按 index 重排 + 维度强校验
        W->>Q: upsertPoints(wait=true) 只存 ID+revision，不存正文
    end
    W->>TX: 全部分块置 INDEXED
    W->>TX: activate(): active_revision = taskId（原子切换）
    W->>Q: cleanup(): 删 revision < taskId 的旧点
    Note over R: 每 5s 扫到期 PENDING / 超时 RUNNING(300s) 补偿
```

**设计点**：外部慢调用（Embedding、Qdrant）全部在事务外；全量成功才切 `activeRevision`，索引期间旧版本仍可检索。

### 4.2 手动 RAG 诊断流（读路径，同步）

```mermaid
sequenceDiagram
    participant U as 前端 DiagnoseView
    participant AC as AiController
    participant AI as AiServiceImpl
    participant KS as KnowledgeSearchServiceImpl
    participant MY as MySQL
    participant BL as 百炼 Embedding / Qdrant / Qwen

    U->>AC: POST /api/ai/diagnose (useRag=true)
    AC->>AI: diagnose(request, userId←JWT上下文)
    AI->>KS: retrieve(query, knowledgeIds, topK, userId)
    KS->>MY: ① resolveAccessible() 归属校验 + 取 activeRevision
    KS->>BL: ② Embedding 问题 → 1024 维
    KS->>BL: ③ Qdrant search(should: knowledgeId+revision, Cosine)
    KS->>MY: ④ loadChunks() 核验 INDEXED + revision + 归属
    KS->>MY: ⑤ 二次 loadChunks() 取正文 → formatContext([S1][S2], ≤12000字符)
    AI->>AI: buildDiagnoseMessages() system + 「不可信参考资料」user
    AI->>BL: Qwen /chat/completions (qwen-plus, temp=0.3, 非流式)
    BL-->>AI: JSON
    AI->>AI: parseDiagnosis() + validateDiagnosis() 强校验
    AI-->>U: summary/severity/causes/evidence/steps/suggestions<br/>+ ragUsed / ragDegraded / sources
    Note over AI: AiException|RagException → ragDegraded=true 降级普通问答<br/>NotFoundException 不降级，仍 404
```

### 4.3 告警自动诊断流（Trae 新增，事件驱动）

```mermaid
sequenceDiagram
    participant AM as Alertmanager
    participant WC as AlertmanagerWebhookController
    participant AS as AlertServiceImpl
    participant TX as MySQL 事务
    participant EV as Spring Event (AFTER_COMMIT)
    participant D as DiagnosisServiceImpl<br/>@Async(diagnosisExecutor)
    participant I as IncidentServiceImpl<br/>@Async(incidentExecutor)
    participant BL as 百炼 Qwen

    AM->>WC: POST /api/webhook/alertmanager (rawBody, X-Signature)
    WC->>WC: HMAC-SHA256 + MessageDigest.isEqual 常量时间比较
    WC->>AS: ingestWebhook(payload, rawJson)
    loop 逐条 alert（单条失败跳过继续）
        AS->>TX: findByFingerprintForUpdate() @Lock(PESSIMISTIC_WRITE)
        AS->>TX: 新建/更新 Alert 状态机（severity 只升不降）
        AS->>EV: publishEvent(AlertFiringEvent / AlertResolvedEvent)
    end
    Note over TX,EV: 事务 COMMIT 后才触发监听
    par 两个监听器并发、彼此解耦
        EV->>D: onAlertFiring()
        D->>TX: countByAlertIdAndStatusIn(SUCCESS/RUNNING/PENDING) 去重
        D->>TX: DiagnosisResult PENDING → RUNNING (saveAndFlush)
        D->>BL: aiService.diagnose(request, null) ⚠️ userId=null
        D->>TX: fillSuccess / fillFailed 落库
    and
        EV->>I: onAlertFiringEvent()
        I->>TX: service + 5min 窗口找 OPEN/INVESTIGATING Incident
        I->>TX: 绑定 AlertIncident 或新建 Incident
    end
    AM->>WC: resolved 推送
    EV->>I: AlertResolvedEvent → 剩余活跃告警归零则 Incident 自动 RESOLVED
```

---

## 5. 八问逐条回答（本节核心）

### ① 这个技术（架构）解决什么问题？
把「私有运维文档 → 可检索知识 → 带引用的 AI 诊断」和「外部告警 → 自动诊断 → 结果可回看」两条链路，收敛进**一个可独立部署的进程**里，同时让三类外部依赖（MySQL/Qdrant/百炼）各司其职、互不越界。

### ② 为什么项目需要它？
项目里有两类天然冲突：**慢**（Embedding、Qwen 是外网 HTTP，秒级）与**快**（Webhook 接收、知识库保存必须毫秒返回）；**强一致**（谁拥有哪个知识库、哪块索引完成了）与**最终一致**（向量库写入）。单体 + 事务外异步 + 状态机，是在不引入分布式复杂度的前提下把这两对冲突分开的最小方案。

### ③ 项目里具体在哪里使用？
- 入口收敛：`SecurityConfig` 第 64~66 行（OPTIONS 全放行、register/login/health/webhook/** permitAll、其余 authenticated）。
- 事务外触发：索引侧 `KnowledgeIndexServiceImpl.dispatchAfterCommit()`；告警侧 `AlertServiceImpl.handleAlertItem()` 发事件 → `DiagnosisServiceImpl` / `IncidentServiceImpl` 的 `@TransactionalEventListener(phase = AFTER_COMMIT)`。
- 身份边界：`AiController.currentUserId(authentication)`、`AlertsController` / `IncidentsController` 同样从认证上下文取；webhook 用 `creator_id IS NULL` 表示系统告警。

### ④ 实际代码如何实现？

**关键片段 A —— 索引侧「事务内落任务、提交后派发」**（`KnowledgeIndexServiceImpl`）
```java
public void afterCommit() {
    worker.processAsync(taskId);   // 事务真正提交后才派发
}
```
注册成 `TransactionSynchronization` 回调。提前派发：异步线程读不到刚写的任务；事务回滚：Qdrant 里已写入的向量却留在那儿，两边对不上。

**关键片段 B —— 告警侧「事件解耦」**（`AlertServiceImpl.handleAlertItem()`）
```java
Alert alert = alertRepository.findByFingerprintForUpdate(fingerprint).orElse(null);
// ... 事务内只更新 Alert 本身
if (firingAfterUpdate) eventPublisher.publishEvent(new AlertFiringEvent(alert.getId()));
else                   eventPublisher.publishEvent(new AlertResolvedEvent(alert.getId()));
```
`publishEvent` 在事务内调用，但监听器标了 `AFTER_COMMIT`，所以诊断和聚合都等提交后才跑；两个监听器各标 `@Async` 且用**不同线程池**（`diagnosisExecutor` / `incidentExecutor`），AI 慢调用不会拖住 Incident 聚合。

**关键片段 C —— 身份只信上下文**（`AiController`）
```java
return Result.ok(aiService.diagnose(request, currentUserId(authentication)));
```
前端伪造 userId 无效，这是全系统归属隔离的根。

### ⑤ 有没有其他实现方案？（对比）

| 决策点 | 当前实现 | 替代方案 | 为什么当前更适合 |
|---|---|---|---|
| 服务形态 | 模块化单体 | 拆成 kb-service / rag-service / alert-service | 单团队、共享 MySQL 事务边界、无独立扩缩容需求；拆开后「知识库+分块+任务」要跨服务事务，收益为负 |
| 事务外触发 | 索引用 `TransactionSynchronization.afterCommit()`，告警用 `@TransactionalEventListener` | RabbitMQ / 事务消息 / 本地消息表 | 当前无跨进程消费者，引 MQ 只增加运维面；但**单实例重启后内存态任务会丢**（索引侧靠 5s 调度器补偿，诊断侧暂无 → ISSUE-07） |
| 向量存哪 | Qdrant 只存 ID + revision + payload，正文留 MySQL | 向量库存全文 | 正文回查能顺便核验 `INDEXED` + revision + 归属，避免引用半成品/旧版本；代价是检索多一次 MySQL（且 `retrieve()` 查了两次） |
| 版本切换 | `activeRevision = taskId` 原子切换 | 双 Collection 别名切换 / 蓝绿 | taskId 单调递增，删除条件 `revision < taskId` 简单可靠，无需额外协调 |
| 身份 | 无状态 JWT + `Authentication` | Session / OAuth2 | 后端不存 session，横向加机器不用共享状态 |
| 并发去重 | fingerprint + `@Lock(PESSIMISTIC_WRITE)` | 唯一索引 + `INSERT ... ON DUPLICATE KEY UPDATE` | 同一 fingerprint 会 FIRING→RESOLVED→FIRING 反复更新，不能加 UNIQUE；悲观锁串行化同一告警的并发推送 |

### ⑥ 当前实现有什么优缺点？
**优点**：慢调用全在事务外；外部依赖故障有降级（`ragDegraded`，不伪造引用）；版本切换原子、索引期间旧版可读；两个异步链用独立线程池隔离；webhook 幂等且有 HMAC。
**缺点**：① 单进程、单实例假设，索引线程池 core=max=1 全局串行；② 双存储一致性靠状态机 + 补偿调度，不是真正的分布式事务；③ 诊断侧缺超时/重试/恢复（ISSUE-07）；④ 自动诊断传 `null` userId，与私有知识库归属冲突（ISSUE-04）；⑤ 前端未跟上后端（ISSUE-08）。完整清单见路线第十节 ISSUE-01~08。

### ⑦ 业务量增长十倍会怎样？
| 维度 | 十倍后的第一个瓶颈 | 现有代码依据 | 演进方向 |
|---|---|---|---|
| 文档/分块量 | 索引线程池 **1/1** 串行，队列 100 打满后 `CallerRunsPolicy` 把 Embedding 压回请求线程 | `KnowledgeIndexAsyncConfig` | 分片线程池 + 批量 Embedding + 任务表做分布式抢占 |
| 告警推送 | 每条告警一个 `PESSIMISTIC_WRITE` 行锁 + 两个 `@Async` 任务，`diagnosisExecutor` 队列 100 + CallerRunsPolicy 会拖垮 webhook 响应 | `AlertServiceImpl` / `AsyncConfig` | webhook 先落队（MQ）再消费，诊断按 alertId 去重合并 |
| AI 成本 | 每次 firing 都可能触发一次 Qwen 调用；无 Token 统计、无限流 | `DiagnosisServiceImpl.onAlertFiring()` / ISSUE-05 | 结果缓存、去重窗口、Token 配额、按 severity 分级诊断 |
| Qdrant 检索 | 单 Collection、无分片，`filter` 走 payload；MySQL 两次查库放大 | `QdrantServiceImpl` / `KnowledgeSearchServiceImpl` | 一次查库存正文快照、加缓存、按 knowledgeId 分片 |
| 实例数 | 多实例时 `@Scheduled` 恢复调度器**每个实例都跑**，同一任务被重复补偿；内存 stripe 锁失效 | `KnowledgeIndexRecoveryScheduler`、`KnowledgeIndexWorker` 锁 | 数据库乐观锁抢占 / 分布式锁 / 调度中心 |

### ⑧ 面试官可能如何深入追问？
1. 「你说异步索引，事务回滚了怎么办？」→ 答 `afterCommit` + 补偿调度器，并主动说清「单实例重启内存态丢失」这个局限。
2. 「为什么有了向量库还要回查 MySQL？」→ 答归属校验 + `INDEXED` 状态 + revision 三重核验，且 Qdrant 不存正文。
3. 「`@TransactionalEventListener` 和 `TransactionSynchronization` 有什么区别？」→ 一个基于事件、天然支持多监听器解耦 + 可直接叠 `@Async`；一个是底层回调、更细粒度但要自己管注册时机（L03 展开）。
4. 「AFTER_COMMIT 里再写库，那次写入属于哪个事务？」→ 原事务已提交，监听器里的写是**新事务**，失败不会回滚原事务，因此必须自己做补偿。
5. 「为什么不用 RabbitMQ？」→ 当前无跨进程消费者、单实例部署，引 MQ 增加运维与一致性成本；十倍规模时才值得（对应⑥⑦）。
6. 「`creator_id IS NULL` 的系统告警对所有人可见，安全吗？」→ 这是显式设计取舍：webhook 无法携带用户身份，故归为系统级；私有告警仍按 creatorId 隔离，越权统一 404 防 ID 探测。
7. 「Redis/RabbitMQ 在你项目里用在哪？」→ **如实答：Compose 与 pom 已编排/引入，业务代码 0 处调用，属于预留**；追问「为什么还编排」→ 为后续缓存 Qdrant 检索结果 / 削峰 webhook 预留，不能说成已用。

---

## 6. 常见误区（进阶版）

1. 「AFTER_COMMIT 里的写还在原事务里」→ 错，是新事务，失败不回滚原事务，所以补偿必须自己做。
2. 「`@Async` 加了就异步」→ 错，同类内部自调用绕过代理；`DiagnosisServiceImpl.manualDiagnose()` 就是现成反例（ISSUE-02）。
3. 「`runDiagnosis` 有悲观锁所以不会重复跑」→ 错，注释这么写但代码没有 `@Lock`（ISSUE-03），别照注释讲。
4. 「Trae 新增了后端接口 = 功能完整」→ 错，前端 30 个文件零变化，`AlertsView.vue` 还是占位页（ISSUE-08）。
5. 「Redis/RabbitMQ/MCP 是项目能力」→ 错，分别是「已编排未接入」「已编排未接入」「空目录仅规划」。

---

## 7. 随堂测试（3 道分析型难题，答案不预先公布）

> 先自己作答，再逐题纠正，之后才进 L02。

**Q1（一致性 / 事务边界分析）**
`AlertServiceImpl.handleAlertItem()` 在事务内 `publishEvent(AlertFiringEvent)`，`DiagnosisServiceImpl.onAlertFiring()` 标了 `AFTER_COMMIT + @Async`，里面又 `saveAndFlush` 建 `DiagnosisResult(PENDING)` 再调 AI。假设 AI 调用成功、但 `fillSuccess()` 写库时 MySQL 连接闪断抛异常：请分析 ① 此时 `alerts` 表那条记录是什么状态、会不会回滚；② `diagnosis_results` 那条记录最终停留什么状态；③ 系统有没有任何机制把它捞回来；④ 如果让你改，最小改动方案是什么（只说方案，不改代码）。

**Q2（架构取舍 / 并发分析）**
同一个 `fingerprint` 的告警在 200ms 内被 Alertmanager 连推两次 firing。请结合 `findByFingerprintForUpdate()` 的 `@Lock(PESSIMISTIC_WRITE)`、`AFTER_COMMIT` 事件、以及 `DiagnosisServiceImpl.countByAlertIdAndStatusIn()` 的去重判断，推演：会不会发出两个 `AlertFiringEvent`？两个监听器会不会并发执行？去重检查是否存在竞态窗口导致**重复调用 Qwen**？如果会，窗口在哪一行代码之间？

**Q3（面试 / 十倍规模 + 诚实表述）**
面试官问：「你的系统用事件驱动 + 独立线程池做了解耦，看起来挺完整。那我问三个：① 服务重启后那些已经发出但还没跑完的诊断任务怎么办？② 为什么自动诊断走 RAG 却经常 `ragHit=false`？③ Redis 和 RabbitMQ 在你项目里承担什么职责？」
请结合真实代码逐条回答，并说明哪些是「已实现」、哪些是「预留」、哪些是「已知缺口」；最后给出十倍流量下你会优先改的三处。

---

## 8. 本节总结（必须记住的五句）

1. **状态与语义分离**：MySQL 管事实、Qdrant 管语义、百炼管推理；异步索引是唯一同时写两侧的地方，也是一致性焦点。
2. **所有慢调用推到事务外**：索引侧 `afterCommit`，告警侧 `AFTER_COMMIT` 事件 + 独立线程池；两种机制差别留到 L03。
3. **身份边界只信服务端**：`userId` 从 `Authentication` 取；webhook 无身份故用 `creator_id IS NULL` 归为系统级，越权统一 404。
4. **用 revision + 状态机换一致性**：全量 `INDEXED` 才切 `activeRevision`，索引期间旧版本可读；失败靠调度器补偿，不是分布式事务。
5. **讲项目必须带状态标签**：已实现（含 Trae 工作区未提交的 26 个类）/ 已编排未接入（Redis、RabbitMQ）/ 空目录仅规划（MCP）/ 前后端脱节（前端占位页）——含糊一处，面试官一追问就穿。

---

> 本节对应代码问题索引：ISSUE-01~08，详见 [00-learning-roadmap.md](00-learning-roadmap.md) 第十节。本导师只记录，不代改。
