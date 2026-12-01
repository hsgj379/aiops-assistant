# AIOps 智能故障诊断平台 — 学习路线 v2（面向初级全栈进阶）

> 建立：2026-12-01 ｜ **v2 重构：2026-12-01 15:46**（顺哥明确已掌握初级全栈基础，拔高到进阶/设计取舍/面试深挖）
> 依据：对仓库 `G:\projects\code\aiops-assistant` 的**只读代码扫描**，一切结论以真实代码为准。
> 原则：不改业务代码、不执行 Git 写操作、不覆盖已有资料、每次只讲一个小主题、每学完一个主题再更新对应文档。
> 配套进度：[learning-progress.md](learning-progress.md)

---

## 〇、v2 变更说明（与 v1 的差异）

| 项 | v1 | v2 |
|---|---|---|
| 学员基线 | 默认零基础，需讲 CRUD / 分层 / Vue / JWT 基础 | **默认已掌握** Java 基础、Spring Boot 流程、Controller/Service/Repository、RESTful、MySQL CRUD、Vue3、Axios/Router/Pinia、JWT 基础 |
| 教学重心 | 概念科普 + 逐层认代码 | **设计取舍 + 真实代码 + 故障/一致性 + 十倍规模 + 面试深挖** |
| 每课契约 | 9 段结构、3 题含基础理解题 | **8 个必答问题** + 3 道**分析型难题**（不出定义题） |
| 课表 | 六阶段（阶段二/四大量基础内容） | 七个模块 A~G，删除全部基础重复内容；第 1 课 = 架构与设计思想，第 2 课 = RAG 索引与检索工程实现 |
| 项目事实 | 告警/诊断历史 = 仅规划 | ⚠️ **已过时**：Trae 于 2026-12-01 落地告警接入 + 事件聚合 + 自动诊断 + 结果持久化（见第二节） |

**v1 已完成内容全部保留**在 `learning-progress.md`（只读扫描、差异核实、第一课讲授记录、协作规则），不因路线重构而作废。

---

## 一、扫描范围与仓库真实结构（2026-12-01 15:46 复核）

```text
aiops-assistant/
├── aiops-server/                 Spring Boot 2.7.18 / Java 8（模块化单体）
│   └── src/main/java/com/aiops/assistant/
│       ├── AiopsAssistantApplication.java
│       ├── common/     Result / 全局异常 / AiException / RagException / HashUtils / MarkdownSanitizer
│       ├── config/     SecurityConfig、JwtAuthFilter、JwtUtil、AiConfig、QdrantConfig、
│       │               RagProperties、AiProperties、EmbeddingProperties、WebhookProperties、
│       │               KnowledgeIndexAsyncConfig、AsyncConfig、WebMvcConfig
│       ├── controller/ 9 个：Auth / KnowledgeBase / KnowledgeRag / Ai / Dashboard / Health
│       │               + AlertmanagerWebhook / Alerts / Incidents（Trae 新增）
│       ├── dto/        35 个（新增 7 个告警/事件相关 DTO）
│       ├── entity/     8 个：User / KnowledgeBase / KnowledgeChunk / KnowledgeIndexTask
│       │               + Alert / Incident / DiagnosisResult / AlertIncident（Trae 新增）
│       ├── event/      AlertFiringEvent / AlertResolvedEvent（Trae 新增）
│       ├── repository/ 8 个 JPA Repository（新增 4 个）
│       └── service/    14 接口 + 13 impl（新增 Alert / Diagnosis / Incident 各一对）
│   └── src/main/resources/  application.yml / -local.yml / -docker.yml / sql/schema.sql / sql/V4__rag_indexing.sql
├── aiops-web/                   Vue 3 + Vite + TS（src 下 30 个文件，**本次未变化**）
├── docs/                       architecture / rag-design / api / deployment / database-review + images
├── docker-compose.yml          Redis 7.2 / RabbitMQ 3.13 / Qdrant 1.12.4（**无 MySQL 服务**）
├── aiops-mcp/  deploy/  sql/  test-data/   四个目录均为空（0 个文件）
└── .env / .env.example
```

后端 **108** 个 Java 主类（v1 时为 82，Trae 新增 26）、**11** 个测试类；前端 **30** 个源文件。
Trae 新增文件当前全部为 `??` 未跟踪、`docker-compose.yml` / `README.md` 为 `M`；**HEAD 仍为 `1a044ae`，尚未提交**。讲项目时必须说清「工作区已实现、未入库」。

---

## 二、功能落地核实（以代码为准，不按技术栈名称推断）

### 已实现 ✅（v1 部分，保留）

| 能力 | 真实代码依据 |
|---|---|
| 注册 / 登录 / JWT 无状态鉴权 | `AuthController`、`AuthService`、`JwtUtil`(JJWT 0.11.5 HS256)、`SecurityConfig`、`JwtAuthFilter` |
| 刷新后恢复登录态 | `router/index.ts` `beforeEach` → `stores/auth.ts` `restore()` → `GET /api/auth/me` |
| 知识库私有 CRUD + 分页 | `KnowledgeBaseController`；`checkOwner()` 越权与不存在统一 404 |
| Markdown 正文保存与清洗 | `PUT /api/kb/{id}/content` → `MarkdownSanitizer.sanitize()`；**不是文件上传** |
| 分块 / Embedding / Qdrant | `MarkdownChunkingServiceImpl`(800/1200/100，≤500 块) → `EmbeddingServiceImpl`(text-embedding-v4，1024 维，批≤10) → `QdrantServiceImpl`(REST，Cosine，`aiops_knowledge_v1`) |
| 异步索引 + 事务外触发 | `KnowledgeIndexServiceImpl.dispatchAfterCommit()` → `TransactionSynchronizationAdapter.afterCommit()` → `KnowledgeIndexWorker.processAsync()` |
| revision 原子切换 + 旧版清理 | `KnowledgeIndexWorker.activate()` / `cleanup()`；revision = 自增任务 ID |
| 失败重试 / 中断恢复 | `recordXxxFailure()` + `KnowledgeIndexRecoveryScheduler`（每 5s 扫到期 PENDING / 超时 RUNNING 300s） |
| RAG 检索 | `KnowledgeSearchServiceImpl.doSearch()`：归属校验 → Embedding → Qdrant → 阈值 0.35 → MySQL 核验 `INDEXED`+revision |
| AI 对话 / 结构化诊断 | `AiServiceImpl.chat()/diagnose()` → 百炼 `/chat/completions`；`parseDiagnosis()` 强校验 |
| 引用来源 / 安全降级 / 注入防护 | `RagResult.sources` 只含真正进 context 的片段；`prepareRag()` 捕获 `AiException\|RagException` → `ragDegraded=true`；`formatContext()` 标「不可信参考资料」 |
| Dashboard / 索引状态轮询 | `DashboardController`、`KnowledgeDetailView.vue` `setInterval`、`MainLayout.vue` 30s 健康检查 |

### 已实现 ✅（Trae 2026-12-01 新增，**v1 结论已作废**）

| 能力 | 真实代码依据 |
|---|---|
| Alertmanager Webhook 接入 | `AlertmanagerWebhookController.receive()` `POST /api/webhook/alertmanager`；`@RequestBody String rawBody` 拿原文做 HMAC；`SecurityConfig` 第 65 行 `permitAll` 放行 `/api/webhook/**` |
| 可选 HMAC-SHA256 签名校验 | `computeHmacSha256()` + `MessageDigest.isEqual()` 常量时间比较；`WebhookProperties.secret` 独立密钥（不复用 JWT_SECRET） |
| 告警幂等落库 | `AlertServiceImpl.handleAlertItem()`：`fingerprint` 为幂等键（缺失时 `HashUtils.sha256(labels+name)`）；`AlertRepository.findByFingerprintForUpdate()` **真实带 `@Lock(PESSIMISTIC_WRITE)`** |
| 告警状态机 | FIRING / ACKED / RESOLVED / CLOSED；`updateAlert()` 里 severity 只升不降（`SEVERITY_RANK`）、RESOLVED→FIRING 重新触发 |
| 事务提交后事件解耦 | `ApplicationEventPublisher.publishEvent(AlertFiringEvent/AlertResolvedEvent)` → `@TransactionalEventListener(phase = AFTER_COMMIT)` + `@Async`，由 `DiagnosisServiceImpl` 与 `IncidentServiceImpl` **各自独立监听** |
| 独立线程池隔离 | `AsyncConfig`：`diagnosisExecutor`(core2/max4/queue100/CallerRunsPolicy)、`incidentExecutor`(1/2/100)；另有 `KnowledgeIndexAsyncConfig.knowledgeIndexExecutor`(1/1/100) |
| AI 自动诊断 + 结果持久化 | `DiagnosisServiceImpl.onAlertFiring()` 跳过 SUCCESS/RUNNING/PENDING → 建 `DiagnosisResult`(PENDING) → `runDiagnosis()` 迁移 RUNNING → `aiService.diagnose()` → SUCCESS/FAILED；字段含 conclusion / possible_causes / evidence / steps / suggestions(JSON)、rag_hit、rag_refs、attempts、duration_ms、error_code |
| 手动重新诊断 | `POST /api/alerts/{id}/diagnose` → `manualDiagnose()`，source=MANUAL |
| Incident 事件聚合 | `IncidentServiceImpl.onAlertFiring()`：按 `service` + `WebhookProperties.correlationWindowMinutes`(默认 5 分钟) 找 OPEN/INVESTIGATING 事件；`alert_incidents.alert_id` 唯一约束防重复关联；severity 升级、alertCount / lastFiredAt 更新 |
| Incident 自动关闭 | `onAlertResolved()` 统计剩余 FIRING/ACKED 告警，归零则置 RESOLVED（`resolvedBy=1L` 系统） |
| 告警 / 事件查询与运维 | `AlertsController`(list/detail/ack/resolve/stats/diagnose)、`IncidentsController`(list/detail/ack/resolve)，`Pageable` size 钳制 ≤100 |
| 权限隔离新维度 | `creator_id IS NULL` = 系统 webhook 告警，对所有人可见；`creatorId != null` = 用户私有。`findVisibleByFilters` / `countVisibleByStatus` 用 `OR` 查询；`checkAccess()` 越权统一 404 |
| Qdrant 存储卷修正 | `docker-compose.yml`：bind mount `./docker-data/qdrant` → 命名卷 `qdrant-data`，注释说明「避免 Windows NTFS bind mount 导致 mmap 向量文件落盘失败」 |

### 部分实现 🚧

| 项 | 真实情况 |
|---|---|
| 前端告警 / 诊断历史页 | `aiops-web/src` 仍 30 个文件，**本次零变化**；`AlertsView.vue` / `HistoryView.vue` 仍是占位页，甚至写着「后端暂未提供接口」「诊断记录持久化：当前 /api/ai/diagnose 为无状态接口，响应不写库」→ **前端与新后端已脱节** |
| MCP / Agent | `aiops-mcp/` 空目录 0 文件；Java 侧无 Function/Tool Calling 代码 → **仅规划，先讲原理与适用场景** |
| Redis / RabbitMQ | pom 有 starter、yml 有连接池参数、Compose 已编排；**全仓 `RedisTemplate`/`RabbitTemplate`/`@RabbitListener`/`@Cacheable` 仍为 0 处** |
| 后端 Docker 化 / CI-CD | `deploy/` 空目录；Compose 只有 3 个中间件，无后端镜像 |
| 多轮会话 | `POST /api/ai/chat` 每次独立，无会话表 |

### 未实现 ❌

- 文件上传（`MultipartFile` / upload 接口全仓 0 处）
- 诊断超时控制、失败自动重试、诊断任务恢复调度器（对比索引侧有 `KnowledgeIndexRecoveryScheduler`）
- Token / 成本统计落库（字段已建、数据未写，见 ISSUE-05）
- 分布式调度、多节点部署、链路追踪、限流熔断组件

---

## 三、代码与文档不一致（持续标注，v2 已更新）

| # | 文档 / 旧结论 | 真实代码 | 处理 |
|---|---|---|---|
| 1 | 阶段二计划写「Markdown 文档上传与解析」 | **没有上传接口**，只有请求体 JSON `content` + `MarkdownSanitizer` | 按正文提交 + 清洗 + 分块讲，不虚构上传 |
| 2 | `schema.sql` 注释「Compose 会自动执行本脚本」 | Compose **没有 mysql 服务**、无 init 挂载 | 注释过时，以 Compose + README 为准 |
| 3 | v1「`alerts/metrics/logs/tickets/models/tasks` 6 张僵尸表」 | 现在 `alerts` **已被 `Alert` Entity 使用**，但 `metrics/logs/tickets/models/tasks` 仍无 Entity；同时新增 3 张 Entity 表**无 DDL**（ISSUE-01） | 表述改为「部分启用 + 三表缺 DDL」 |
| 4 | v1「故障告警 / 诊断历史仅规划」 | 后端接口、Entity、Service **已全部落地**，仅前端未跟 | **旧结论作废**，按第二节新表讲 |
| 5 | 前端 `HistoryView.vue` 文案「诊断不写库」 | `DiagnosisResult` 已持久化，且有 `/api/alerts/{id}/diagnose` | 前端文案过时，属待同步项 |
| 6 | `DiagnosisServiceImpl` 类注释「runDiagnosis 使用 PESSIMISTIC_WRITE 锁」 | 实际 `findById()` **无 `@Lock`** | 注释与实现不符（ISSUE-03），面试讲错致命 |
| 7 | 「诊断在事务提交后异步执行」 | `manualDiagnose()` 内部**自调用** `runDiagnosisAsync()`，`@Async` 绕过代理失效 | 注释与实现不符（ISSUE-02） |
| 8 | 技术栈列 Redis / RabbitMQ | 业务代码零调用 | 画虚线「已编排、未接入」 |

---

## 四、真实 RAG 链路（纠正后版本，v2 补充自动诊断分支）

```text
【手动入口】用户问题 / 故障现场
  → AiController.currentUserId()  从 JWT 认证上下文取 userId，不接受客户端传参
  → AiServiceImpl.prepareRag()
  → KnowledgeSearchService.retrieve()          ← 注意不是 search()
      → resolveAccessible()                   ① 先查 MySQL：校验知识库归属 + 取 activeRevision
      → EmbeddingService.embed()              ② 百炼 text-embedding-v4 → 1024 维
      → QdrantService.search()                ③ should 过滤 (knowledgeId + revision)，Cosine
      → 分数 ≥ 0.35 / revision 匹配 / topK
      → loadChunks() + MySQL 核验              ④ chunk 必须存在、INDEXED、revision 与 knowledgeId 均匹配
      → retrieve() 二次 loadChunks() 取正文 → formatContext() 组 [S1][S2]（≤12000 字符）
  → buildChatMessages() / buildDiagnoseMessages() 组 Prompt（system + 不可信 user）
  → 百炼 Qwen /chat/completions（qwen-plus，temperature 0.3，非流式）
  → chat 返回文本；diagnose 走 parseDiagnosis() + validateDiagnosis() 强校验 JSON
  → 响应：answer / 结构化诊断 + ragUsed + ragDegraded + ragMessage + sources
  → 前端 AiChatView / DiagnoseView

【自动入口｜Trae 新增】Alertmanager Webhook
  → AlertServiceImpl.handleAlertItem() 事务内幂等落库 → publishEvent(AlertFiringEvent)
  → AFTER_COMMIT + @Async("diagnosisExecutor")
  → DiagnosisServiceImpl.onAlertFiring() → DiagnosisResult(PENDING → RUNNING → SUCCESS/FAILED)
  → buildRequest(alert) 组 AiDiagnoseRequest（serviceName / alertTitle / alertLevel / description / environment，useRag=true）
  → aiService.diagnose(request, null)   ⚠️ userId 传 null（见 ISSUE-04）
  → fillSuccess() 把 summary / causes / evidence / steps / suggestions / ragRefs 落 diagnosis_results
```

**与用户给定链路的 3 处差异（v1 已纠正，仍成立）**：① Qdrant 检索**之前**有一次 MySQL 归属校验；② 「MySQL 核验 Chunk」在 `doSearch()` 内部，`retrieve()` 再查一次取正文，共两次；③ 有降级分支（`AiException|RagException` → `ragDegraded=true`，`NotFoundException` 不降级仍 404）。

---

## 五、v2 教学契约（每节课必须遵守）

1. **先结合项目代码分析，再解释原理**（顺序不可倒）。
2. **每个主题必须回答 8 个问题**：
   - ① 这个技术解决什么问题？ ② 为什么项目需要它？ ③ 项目里具体在哪里使用（文件/类/方法）？
   - ④ 实际代码如何实现？ ⑤ 有没有其他实现方案（并对比）？ ⑥ 当前实现有什么优缺点？
   - ⑦ 如果业务量增长十倍会有什么问题？ ⑧ 面试官可能如何深入追问？
3. 需要时使用 **Mermaid 架构图 / 时序图 / 调用链 / 真实数据流 / 关键代码片段 / 设计方案对比**。
4. 每课结束给 **3 道有难度的题**，重点考察理解与分析，**不出基础定义题**；先由学员作答再逐题纠正，不预先公布答案。
5. 每次只讲一个主题；**不为了赶进度降低教学质量**。
6. 已实现 / 部分实现 / 仅规划 / 未实现 四类严格区分；MCP 与 Agent **只讲原理和适用场景**。

### 学习优先级（v2 权重，决定课表顺序）

| 优先级 | 方向 | 对应模块 |
|---|---|---|
| 一 | Java 后端进阶：事务传播、事务提交后异步、线程池、幂等、重试补偿、并发控制、一致性、权限隔离 | C / D |
| 二 | RAG 与 AI 应用：分块、Embedding、向量空间、Qdrant、检索链路、Prompt、引用、幻觉、Token/上下文、超时限流成本 | B |
| 三 | AI Agent 与 MCP（当前未实现，原理为主） | E |
| 四 | 系统架构与稳定性：模块化单体、Redis/RabbitMQ 场景、限流熔断降级、日志追踪、监控、扩展性 | A / F |
| 五 | 数据库与一致性：索引与执行计划、隔离级别、双存储一致性、Revision、状态机、失败恢复、删除补偿 | F |
| 六 | 项目面试：架构讲解、复杂流程、技术选型、真实问题、优缺点、系统设计题 | G |

> 基础项（Java 语法/集合/异常、Spring Boot 流程、分层、RESTful、MySQL CRUD、Vue3/Axios/Router/Pinia/JWT 流程）**默认已掌握，不排课**；仅当项目代码出现特殊实现时以「补充点」形式带出，不单独成课。

---

## 六、v2 课表（线性序列，前两课已固定）

| 课次 | 主题 | 模块 | 沉淀文档 | 状态 |
|---|---|---|---|---|
| **L01** | **AIOps 项目整体架构与核心设计思想**（为什么当前架构、各模块协作、核心数据流） | A | `01-project-architecture.md` | 🔵 **本轮讲授** |
| **L02** | **RAG 索引与检索的完整工程实现**（索引链路 + 检索链路一起打通） | B | `03-rag-and-ai.md` | ⏭ 下一课 |
| L03 | 事务管理与传播机制：`AFTER_COMMIT` 的两种实现（TransactionSynchronization vs 事件监听） | C | `02-java-backend.md` | ⚪ |
| L04 | 线程池与异步任务：三个 Executor、CallerRunsPolicy、`@Async` 自调用陷阱 | C | `02-java-backend.md` | ⚪ |
| L05 | 幂等性与重复请求：fingerprint + 悲观锁 + 状态机 + 唯一约束 | C | `02-java-backend.md` | ⚪ |
| L06 | 并发控制与数据一致性：锁粒度、竞态窗口、双存储 | C / F | `02-java-backend.md` | ⚪ |
| L07 | 重试、补偿与故障恢复：索引恢复调度器 vs 诊断侧缺口 | C / D | `02-java-backend.md` | ⚪ |
| L08 | 权限隔离与安全边界：creatorId / NULL 系统告警 / HMAC / permitAll | C / D | `02-java-backend.md` | ⚪ |
| L09 | Webhook 接入与告警状态机（Trae 新增链路逐行） | D | `02-java-backend.md` | ⚪ |
| L10 | 事件驱动解耦与 Incident 聚合窗口、自动关闭 | D | `02-java-backend.md` | ⚪ |
| L11 | 自动诊断状态机、成本字段、失败处理 | D / B | `03-rag-and-ai.md` | ⚪ |
| L12 | 文档分块策略与 Embedding 原理（维度/批处理/重排/校验） | B | `03-rag-and-ai.md` | ⚪ |
| L13 | 向量空间、相似度计算与 Qdrant 数据结构（Collection/Point/Payload/filter） | B | `03-rag-and-ai.md` | ⚪ |
| L14 | RAG 检索链路：两次 MySQL、阈值、上下文组装、引用来源 | B | `03-rag-and-ai.md` | ⚪ |
| L15 | Prompt 设计、幻觉控制、Prompt Injection 防护 | B | `03-rag-and-ai.md` | ⚪ |
| L16 | 大模型 API：Token / 上下文长度 / 超时 / 限流 / 降级 / 成本控制 | B | `03-rag-and-ai.md` | ⚪ |
| L17 | Function Calling / Tool Calling 与 Agent 工作流 | E | `07-agent-and-mcp.md` | ⚪ 仅原理 |
| L18 | MCP 协议与 Server 结构、Agent vs RAG、AI 调真实业务接口的安全边界 | E | `07-agent-and-mcp.md` | ⚪ 仅原理 |
| L19 | 模块化单体边界、Redis / RabbitMQ 应该用在哪些环节（当前零调用） | A / F | `01-project-architecture.md` | ⚪ |
| L20 | 限流 / 熔断 / 降级 / 日志链路追踪 / 监控 / 扩展性 | F | `05-database-and-deployment.md` | ⚪ |
| L21 | MySQL 索引与执行计划、事务隔离级别 | F | `05-database-and-deployment.md` | ⚪ |
| L22 | MySQL↔Qdrant 双存储一致性、Revision、异步索引状态机、删除补偿、清理策略 | F | `05-database-and-deployment.md` | ⚪ |
| L23 | Docker Compose / 环境变量 / 日志 / 常见故障排查手册 | F | `05-database-and-deployment.md` | ⚪ |
| L24 | 前后端交互与数据流（Vue 基础已掌握，只讲接口契约与轮询/异常/Markdown 渲染） | — | `04-frontend.md` | ⚪ 精简 |
| L25~27 | 面试实战：架构与复杂流程 / 真实问题与选型 / Java 进阶 + RAG + 系统设计题 | G | `06-interview-preparation.md` | ⚪ |

> L01 讲完**停下来等 3 道题作答**，逐题纠正后才进 L02。

---

## 七、待创建文档（随进度逐个生成，不一次性铺开）

- [x] `00-learning-roadmap.md`（本文，v2）
- [x] `learning-progress.md`
- [x] `01-project-architecture.md`（L01 讲义）
- [ ] `02-java-backend.md` ｜ [ ] `03-rag-and-ai.md`（L02 起写） ｜ [ ] `04-frontend.md`
- [ ] `05-database-and-deployment.md` ｜ [ ] `06-interview-preparation.md` ｜ [ ] `07-agent-and-mcp.md`

---

## 八、真实业务案例（贯穿全部课程的锚点）

**锚点一（v1，手动链路）**：README 2026-12-01 演示 —— 创建知识库「MySQL 连接池耗尽故障排查手册」→ 11 个分块 → Qdrant → 问「连接池耗尽时应该检查哪些指标？」→ 最高相似度 0.7757、5 条来源 → AI Diagnosis（CRITICAL，15.6s，5 原因 + 9 证据 + 5 步 + 5 建议）。对应状态：`active_revision` 切新任务 ID、`vector_status=INDEXED`、`knowledge_index_tasks.status=SUCCESS`。

**锚点二（v2，自动链路，Trae 新增）**：Prometheus/Alertmanager 推送 `MySQLConnectionPoolExhausted` firing（fingerprint 固定）→ `POST /api/webhook/alertmanager` HMAC 校验 → `Alert` FIRING 落库 → AFTER_COMMIT 发 `AlertFiringEvent` → 两个监听器并发跑：`IncidentServiceImpl` 按 `service=mysql` + 5 分钟窗口聚合成 Incident；`DiagnosisServiceImpl` 建 `DiagnosisResult(PENDING→RUNNING)` → 调 Qwen（useRag=true）→ 结果落 `diagnosis_results`。告警恢复推 resolved → `AlertResolvedEvent` → 关联告警全部恢复则 Incident 自动 RESOLVED。

---

## 九、双 AI 协作规则（2026-12-01 顺哥确立，长期生效）

分工：**Trae** 负责开发 / 改代码 / 测试 / Git；**WorkBuddy（本导师）** 只负责分析、讲原理、教学、面试辅导。

1. 默认只读项目代码，不改 Java / Vue / SQL / 配置文件。
2. 不执行 `git add / commit / push / reset / checkout`（只读 `status / log / diff / rev-parse / branch` 可以）。
3. 不擅自启动可能影响 Trae 开发环境的服务。
4. 不删除、不修改任何业务数据。
5. 学习笔记**只允许**写入 `docs/learning/`。
6. **每次开始学习前，先确认当前 Git 分支和 HEAD**，判断代码是否有新变化；基线记录在 `learning-progress.md`。
7. 若 Trae 已新增功能，**优先分析新功能的真实实现**（2026-12-01 15:46 已触发一次）。
8. 不把计划中的功能说成已实现（四类严格区分）。
9. 发现代码问题只记录「问题 + 建议」，交给顺哥决定是否让 Trae 修改，**绝不代改**。
10. 每次只讲一个小主题；不为了赶进度降低教学质量。

### 每节课结束时必须记录（写入 `learning-progress.md`）

1. 本节学习内容 2. 涉及的真实代码文件 3. 已掌握的知识 4. 还不理解的知识 5. 需要复习的内容 6. 下一节课的学习目标

> 第 3、4 项必须依据随堂测试作答情况填写，**未作答前不得预填、不得编造**。

---

## 十、问题登记册（只读扫描发现，交给顺哥决定是否让 Trae 修改）

> 本导师**不修改任何业务代码**。以下均为 2026-12-01 15:46 对当前工作区真实代码的观察，供后续课程作为「真实问题 / 设计取舍」教学素材。

| 编号 | 级别 | 现象 | 代码依据 | 影响 | 建议方向 | 对应课程 |
|---|---|---|---|---|---|---|
| ISSUE-01 | 🔴 阻断 | `incidents` / `diagnosis_results` / `alert_incidents` **三张表全仓无 DDL**；且 `schema.sql` 的旧 `alerts` 表**缺** `fingerprint / service / creator_id / acknowledged_* / resolved_by / generator_url / annotations_json / raw_data_json` 等新 Entity 字段 | `schema.sql` 第 48~72 行；全仓 grep `CREATE TABLE.*(incidents\|diagnosis_results\|alert_incidents)` 无结果；`application.yml` `ddl-auto: validate` | Hibernate 启动校验大概率失败 | 补 V5 迁移：新建 3 表 + ALTER `alerts` 补齐列 | L22 / L23 |
| ISSUE-02 | 🟠 高 | `manualDiagnose()` 在**同类内部直接调用** `runDiagnosisAsync()`，`@Async` 绕过 Spring 代理失效，AI 慢调用在**原事务内同步执行** | `DiagnosisServiceImpl` 第 88~95 行、第 258 行 | 与注释「事务提交后异步、避免长事务阻塞」矛盾；持数据库连接等 15s+ | 拆到独立 Bean，或改 `@TransactionalEventListener` + 事件 | L03 / L04 |
| ISSUE-03 | 🟠 高 | 类注释称「runDiagnosis 取记录时使用 PESSIMISTIC_WRITE 锁」，实际 `findById()` **无 `@Lock`**；全仓仅 `AlertRepository.findByFingerprintForUpdate` 与 `KnowledgeBaseRepository` 有悲观锁 | `DiagnosisServiceImpl` 类注释、`DiagnosisResultRepository` | 并发防护实际靠 `countByAlertIdAndStatusIn`（非原子，存在竞态窗口）；面试按注释讲会翻车 | 补 `@Lock` 或用 `UPDATE ... WHERE status=PENDING` 乐观占位 | L05 / L06 |
| ISSUE-04 | 🟠 高 | 自动诊断 `aiService.diagnose(request, null)` **userId 传 null** | `DiagnosisServiceImpl.buildRequest()` 调用处；`KnowledgeSearchServiceImpl.resolveAccessible()` 第 177 行 `findTop20ByCreatorIdAndActiveRevisionGreaterThanOrderByUpdatedAtDesc(userId, 0L)` | 全部知识库按 `creatorId` 私有隔离、创建时 `is_public=0` → 自动诊断的 RAG 基本命中不到知识库，`ragHit=false` | 明确「系统级公共知识库」或为 webhook 配服务账号归属 | L08 / L14 |
| ISSUE-05 | 🟡 中 | `DiagnosisResult` 建了 `prompt_tokens / completion_tokens`，但 `AiDiagnoseResponse` **无 token 字段**，`fillSuccess()` 也未赋值 | `DiagnosisResult` Entity、`AiDiagnoseResponse` 字段清单、`fillSuccess()` | 成本统计字段恒为 NULL，无法做 Token/成本控制 | 从百炼 `usage` 取值透传 | L16 |
| ISSUE-06 | 🟡 中 | `WebhookProperties` 的 `aiops.webhook.*` 在 `application*.yml` **无任何配置** | `WebhookProperties`、`grep webhook application*.yml` 无结果 | `secret=""` → 签名校验默认关闭；聚合窗口固定 5 分钟不可调 | 在配置文件的环境 profile 中显式配置并加启动校验 | L08 / L23 |
| ISSUE-07 | 🟡 中 | 诊断状态枚举有 `TIMEOUT`、`attempts` 字段，但 `fillFailed()` 只置 FAILED，**无超时控制、无重试、无恢复调度器** | `DiagnosisServiceImpl.fillFailed()`；对比 `KnowledgeIndexRecoveryScheduler` 有 5s 补偿 | 自动诊断失败后永久停滞，实例重启后 PENDING/RUNNING 无人接管 | 复用索引侧恢复思路加调度器 + 最大尝试次数 | L07 |
| ISSUE-08 | 🟡 中 | 前端 `AlertsView.vue` / `HistoryView.vue` 仍是占位页，文案还写着「后端暂未提供接口」「诊断不写库」 | `aiops-web/src` 仍 30 文件、本次零变化 | 后端新接口无可视化入口，演示与面试时前后端对不上 | Trae 补前端页面与 API 模块 | L24 |

> 另记一条**正面实践**（非问题）：`docker-compose.yml` 把 Qdrant 从 Windows NTFS bind mount 改为 Docker 命名卷，注释明确说明规避 mmap 向量文件落盘失败 —— 这是「项目中真实遇到的问题 + 解决过程」的优质面试素材（L25~27 用）。
