# 架构说明

本文档依据仓库实际代码绘制，描述 AIOps 智能运维助手的系统总体架构、RAG 知识库索引流程、RAG 检索与 AI 诊断流程。

> 说明：Redis / RabbitMQ 的 starter 已从 `pom.xml` 移除，`application*.yml` 连接段与 `docker-compose.optional.yml` 仅作可选预留；**当前业务代码 0 引用**（无 `RedisTemplate` / `RabbitTemplate` / `@RabbitListener`），图中以虚线「可选预留、未接入」标注，不代表已落地的调用关系。

---

## 1. 系统总体架构

```mermaid
flowchart LR
    U["浏览器 / 运维用户"] --> FE["Vue 3 前端<br/>Vite + TypeScript + Element Plus + Pinia"]
    FE -->|"/api 代理 (Vite dev proxy)"| GW["Spring Boot 8080<br/>Spring Security + JwtAuthFilter"]

    GW --> C["Controller 层<br/>Auth / KnowledgeBase / RAG / AI / Dashboard / Health<br/>Alerts / Diagnoses / Incidents / Webhook"]
    C --> S["Service 层<br/>Auth · KnowledgeBase · KnowledgeIndex<br/>KnowledgeSearch · Ai · Dashboard<br/>Alert · Diagnosis · Incident"]

    S --> DB[("MySQL 8<br/>users / knowledge_bases / knowledge_chunks<br/>alerts / diagnosis_results / incidents<br/>alert_incidents / knowledge_index_tasks")]
    S --> VEC[("Qdrant 1.12<br/>aiops_knowledge_v1 · 1024 维 Cosine")]
    S --> LLM["阿里云百炼 DashScope<br/>qwen4-max · text-embedding-v4"]

    S --> W["KnowledgeIndexWorker<br/>应用内异步线程池"]
    R["KnowledgeIndexRecoveryScheduler<br/>每 5s 扫描 PENDING / 中断 RUNNING"] --> W
    W --> DB
    W --> VEC
    W --> LLM

    S -.可选预留、业务未接入.-> RDS[("Redis 7")]
    S -.可选预留、业务未接入.-> MQ[("RabbitMQ 3.13")]
```

**职责划分（依据实际代码）**

- **前端**：`aiops-web`，Vue 3 + Vite + TypeScript + Element Plus + Pinia + Axios；开发环境通过 Vite Proxy 把 `/api` 转发到后端 `8080`，JWT 存于浏览器 `localStorage`，请求头 `Authorization: Bearer <token>`。
- **网关 / 安全**：`SecurityConfig` + `JwtAuthFilter`，无状态（STATELESS）；`/api/auth/register`、`/api/auth/login`、`/api/health`、`/actuator/health`、`/actuator/info`、`/actuator/prometheus` 与 `OPTIONS` 放行，其余需认证。
- **Controller**：`AuthController`、`KnowledgeBaseController`、`KnowledgeRagController`、`AiController`、`DashboardController`、`HealthController`、`AlertsController`、`DiagnosesController`、`IncidentsController`、`AlertmanagerWebhookController`。
- **Service**：`AuthService`、`KnowledgeBaseService`、`KnowledgeIndexService`、`KnowledgeSearchService`、`AiService`、`DashboardService`、`AlertService`、`DiagnosisService`、`IncidentService` 及其实现。
- **MySQL**：JPA（`ddl-auto=validate`），当前 13 张表；除用户 / 知识库 / 分块 / 索引任务外，还持久化告警、诊断任务与事件聚合数据。
- **Qdrant**：向量检索；Payload 仅存 `knowledgeId / chunkId / revision / chunkIndex / heading`，正文由 MySQL 维护。
- **DashScope**：OpenAI 兼容接口，Chat 用 `qwen4-max`，Embedding 用 `text-embedding-v4`（1024 维，单批 ≤10 条）。
- **异步索引**：`KnowledgeIndexWorker` 使用应用内线程池 + 知识库行级锁串行处理；`KnowledgeIndexRecoveryScheduler` 定时扫描到期 PENDING 与超时 RUNNING 任务进行恢复。
- **告警 / 诊断**：Alertmanager Webhook 验签接入 → Alert 持久化 → `diagnosis_results` 可靠任务（`claim_token` fencing、`maxAttempts`、Scheduler 超时恢复）；Alert 与诊断任务在同一事务内写入。
- **MCP**：`aiops-mcp` 是独立 Python 进程，通过 HTTP 调用后端提供的 6 个 Tool；**不参与** Diagnosis 可靠任务执行。
- **Redis / RabbitMQ**：starter 已从 pom 移除，仅可选 Compose 编排与 yml 连接段预留，**业务代码尚未接入**（Diagnosis 也不经过 RabbitMQ）。

---

## 2. RAG 知识库索引流程

Markdown 保存后并非同步建索引，而是「同事务落库任务 → 事务提交后异步执行 → 分阶段推进 + 失败重试 + 最终原子切换」。

```mermaid
flowchart TD
    A["PUT /api/kb/{id}/content<br/>保存 Markdown 正文"] --> B["MySQL 事务<br/>更新 content + contentHash<br/>创建 / 复用 INDEX 任务 (PENDING)<br/>knowledge.indexStatus = PENDING"]
    B --> C["事务提交后 afterCommit<br/>worker.processAsync(taskId)"]
    C --> D["claimAndSnapshot<br/>知识库行锁 + 校验 contentHash<br/>task.status = RUNNING, attempts + 1<br/>knowledge.indexStatus = INDEXING"]
    D --> E["qdrantService.ensureCollection()"]
    E --> F["stageChunks<br/>MarkdownChunkingService.chunk()<br/>保存 KnowledgeChunk(revision = taskId)<br/>task.stage = EMBEDDING"]
    F --> G{"还有未 INDEXED 的分块？"}
    G -->|是| H["nextBatch 取 ≤ batchSize(10) 条<br/>EmbeddingService.embedBatch()"]
    H --> I["task.stage = UPSERTING<br/>Qdrant.upsertPoints(wait=true)"]
    I --> J["markBatchIndexed<br/>chunk.vectorStatus = INDEXED"]
    J --> G
    G -->|否| K["activate<br/>全部 INDEXED 才切换<br/>knowledge.activeRevision = taskId<br/>indexStatus = INDEXED, stage = CLEANUP"]
    K --> L["cleanup<br/>Qdrant 删除更旧 revision 的 Point<br/>MySQL 删除更旧 revision 的块<br/>task → SUCCESS / COMPLETED"]

    H -.Embedding 失败.-> X["recordIndexFailure<br/>未 INDEXED 分块标记 FAILED<br/>attempts < maxAttempts ? PENDING+nextRetryAt : FAILED"]
    I -.Qdrant upsert 失败.-> X
    X -.未达上限，RecoveryScheduler 到点重试.-> D
    L -.cleanup 失败.-> CL["recordCleanupFailure<br/>PENDING + stage=CLEANUP + nextRetryAt<br/>若仍为 active 则保持 INDEXED"]
    CL -.到点重试.-> L
    F -.文档已变更 / 任务取消.-> Y["DISCARDING<br/>仅清理本任务自身的 revision"]
```

**关键约束（依据 `KnowledgeIndexWorker` / `KnowledgeIndexServiceImpl`）**

- **事务边界**：数据库事务内只写 MySQL；Embedding、Qdrant 调用始终位于事务之外，通过 `afterCommit` 触发异步 Worker。
- **确定性 Point ID**：由 `knowledgeId/revision/chunkIndex` 生成 UUID，重试执行 `upsert` 不产生重复 Point。
- **分块上限**：超过 `RAG_MAX_CHUNKS_PER_DOCUMENT`（默认 500）直接失败，防止异常文档导致无界模型调用。
- **版本切换**：`activeRevision` 仅在新版本全部 `INDEXED` 后原子切换；清理只处理严格小于当前任务 ID 的旧 revision，避免旧 CLEANUP 误删较新的 active / staged 数据。
- **失败与恢复**：
  - **Embedding 失败 / Qdrant upsert 失败** → `recordIndexFailure`：未 `INDEXED` 的分块标记 `FAILED`；`attempts < maxAttempts`（默认 3）回到 `PENDING` + `nextRetryAt`，达上限置 `FAILED`。重试对同一确定性 Point ID 重新 upsert，不产生重复。
  - **cleanup 失败** → `recordCleanupFailure`：置 `PENDING` + `CLEANUP` + `nextRetryAt` 持续补偿；若该 revision 仍为 active，则保持知识库 `INDEXED`。
  - **DELETE / DISCARD 清理失败** → `recordDeleteFailure` / `recordDiscardFailure`：置 `PENDING` 并按对应阶段（`DELETING` / `DISCARDING` / `CLEANUP`）补偿，不消耗模型额度。
  - **补偿扫描**：`KnowledgeIndexRecoveryScheduler` 每 5s 扫描到期 `PENDING` 重新派发；`RUNNING` 超过 `RAG_RECOVERY_STALE_MS`（默认 300s）视为中断，重置为 `PENDING` 再处理。
  - **并发写冲突**：文档在索引期间被再次修改时，`requireRunning` 的 `contentHash` 校验失败，旧任务抛出 `TaskStoppedException` 被取消，由新任务索引最新内容。
- **任务阶段**：`CHUNKING / EMBEDDING / UPSERTING / CLEANUP / DELETING / DISCARDING / COMPLETED`。
- **删除知识库**：同事务提交 MySQL 删除 + DELETE 任务，事务外异步清理全部相关 Point；Qdrant 故障时持续补偿，不消耗模型额度。

---

## 3. RAG 检索与 AI 诊断流程

```mermaid
sequenceDiagram
    participant FE as 前端
    participant C as AiController
    participant AI as AiServiceImpl
    participant KS as KnowledgeSearchServiceImpl
    participant EMB as EmbeddingService
    participant Q as Qdrant
    participant DB as MySQL
    participant M as DashScope

    FE->>C: POST /api/ai/diagnose (useRag, knowledgeIds)
    C->>C: authService.currentUser(name) 取 userId
    C->>AI: diagnose(request, userId)
    AI->>AI: ensureConfigured() 校验 DASHSCOPE_API_KEY
    alt useRag = true
        AI->>KS: retrieve(query, knowledgeIds, userId)
        KS->>DB: resolveAccessible 校验知识库归属<br/>（未指定则取本人最近活动库，≤ 5 个）
        KS->>EMB: embed(query)
        EMB->>M: text-embedding-v4
        M-->>EMB: 1024 维向量
        KS->>Q: search(vector, activeRevisions, candidateLimit)
        Q-->>KS: 候选点（score + payload）
        KS->>KS: 过滤 revision / 阈值（≥0.35）+ 排序取 topK
        KS->>DB: 批量核对 chunk（须 INDEXED 且 revision 匹配）
        DB-->>KS: 分块正文
        KS-->>AI: RagResult(context, sources)
    else useRag = false
        AI->>AI: 跳过检索
    end
    AI->>M: POST /chat/completions<br/>(system prompt + 标记为不可信数据的 user prompt)
    M-->>AI: 模型输出
    alt diagnose
        AI->>AI: extractJsonObject + validateDiagnosis<br/>(summary / severity 白名单 / confidence 0~1)
    end
    AI-->>C: 响应 + ragUsed / ragDegraded / ragMessage / sources
    C-->>FE: Result<...>
    Note over AI,KS: Embedding / Qdrant 故障 → ragDegraded=true 安全降级为普通 AI；<br/>指定他人知识库 → NotFoundException 继续返回 404
```

**关键约束（依据 `KnowledgeSearchServiceImpl` / `AiServiceImpl`）**

- **归属隔离**：用户身份只来自 JWT；指定 `knowledgeIds` 时逐个 `findByIdAndCreatorId` 校验，越权 / 不存在统一 `NotFoundException`（404）。未指定时只检索本人最近更新的活动知识库，绝不默认跨用户。
- **参数上限**：`knowledgeIds` 去重后不超过 `RAG_MAX_KNOWLEDGE_BASES`（5）；`topK` 必须在 `1..RAG_MAX_TOP_K`（10）；`candidateLimit = min(max(topK, topK*4), 100)`。
- **结果过滤**：仅保留 `chunkId` 非空、`revision == activeRevision`、分数有限且 `≥ RAG_SCORE_THRESHOLD`（0.35）的点；再按分数降序取 `topK`，并回查 MySQL 确认分块为 `INDEXED`。
- **上下文截断**：进入 Prompt 的知识片段受 `RAG_MAX_CONTEXT_CHARS`（默认 12000）限制，超出即停止追加。
- **安全降级**：检索阶段 `AiException / RagException` 时置 `ragDegraded=true`、以普通 AI 继续；`NotFoundException` 不在此捕获，保持 404。
- **输出强校验**：诊断结果必须解析出 JSON 对象，且 `summary` 非空、`severity ∈ {CRITICAL,HIGH,MEDIUM,LOW,UNKNOWN}`、`confidence ∈ [0,1]`，数组字段缺失时初始化为空数组；任一不合法按 502 格式异常处理，不回传原始响应。
- **响应语义**：`ragUsed` 表示确有知识块进入本次上下文；`ragDegraded` 表示检索故障已降级；`sources` 只包含实际进入上下文的知识来源，空结果 / 降级时不伪造引用。

---

## 4. 技术栈与端口速查

| 组件 | 版本 | 端口 | 说明 |
|---|---|---|---|
| 前端 dev server | Vite 5 / Vue 3.4 | 5173 | `/api` 代理到后端 8080 |
| 后端 | Spring Boot 2.7.18 / Java 8 | 8080 | 模块化单体；Actuator 暴露 `/actuator/health`、`/actuator/info`、`/actuator/prometheus`（匿名放行） |
| MySQL | 8.0.26 | 3306 | 本机安装，非 Compose |
| Redis | 7.2 | 6379 | 可选 Compose（`docker-compose.optional.yml`），仅 127.0.0.1，业务未接入 |
| RabbitMQ | 3.13 | 5672 / 15672 | 可选 Compose（同上），仅 127.0.0.1，业务未接入 |
| Qdrant | 1.12.4 | 6333 | Compose，仅 127.0.0.1 |
| 百炼 DashScope | — | 443 | OpenAI 兼容 API |

> 环境变量、启动步骤与安全配置详见根目录 [README.md](../README.md)。
