# 系统架构（与当前代码一致）

> 本文件描述的是**当前仓库真实实现的架构**，不是规划。每条结论都能在对应源文件里找到实现；未实现的部分统一放在 `known-limitations.md`。

## 1. 总体拓扑（模块化单体 + 外部模型/向量库）

```text
                         ┌──────────────────────────────────────────┐
  浏览器 (Vue 3 SPA)  ──►│ Nginx（容器 web，:8081）/ Vite dev（:5173）│
                         └───────────────────┬──────────────────────┘
                                             │ /api 反向代理
                         ┌───────────────────▼──────────────────────┐
                         │ Spring Boot 2.7.18（Java 8，:8080）      │
                         │  ├ SecurityFilterChain + JwtAuthFilter    │
                         │  ├ Controller 层（10 个）                 │
                         │  ├ Service 层（业务/事务边界）            │
                         │  ├ Repository 层（Spring Data JPA）       │
                         │  ├ 异步执行器：knowledgeIndexExecutor     │
                         │  │             diagnosisExecutor          │
                         │  └ 定时任务：3 个 Scheduler               │
                         └───┬───────────┬───────────────┬──────────┘
                             │           │               │
                    ┌────────▼──┐  ┌─────▼──────┐  ┌────▼─────────────┐
                    │ MySQL 8   │  │ Qdrant     │  │ 阿里云百炼        │
                    │ 13 张表    │  │ aiops_     │  │ Chat + Embedding  │
                    │           │  │ knowledge_ │  │ (OpenAI 兼容)     │
                    │           │  │ v1（1024d）│  │                  │
                    └───────────┘  └────────────┘  └──────────────────┘
                             ▲
                    ┌────────┴─────────┐
                    │ aiops-mcp (Python)│  6 个只读 Tool，HTTP 调后端 REST
                    └──────────────────┘
```

**没有接入的组件**：Redis、RabbitMQ。`aiops-server/src` 内 `RedisTemplate / RabbitTemplate / @RabbitListener` 实测 0 引用；pom starter 已移除，`application*.yml` 连接段与 `docker-compose.optional.yml` 仅作可选预留，业务与测试均不依赖（原因见 `deployment.md`）。

## 2. 分层职责与文件映射

| 层 | 包 | 关键类 | 职责 |
|---|---|---|---|
| 入口/鉴权 | `config` | `SecurityConfig`、`JwtAuthFilter`、`JwtUtil`、`WebhookBodySizeLimitFilter` | CORS 白名单（启动期校验禁止通配）、无状态 JWT、Webhook 体积上限 |
| 接口 | `controller` | `AuthController`、`KnowledgeBaseController`、`KnowledgeRagController`、`AiController`、`AlertsController`、`DiagnosesController`、`IncidentsController`、`DashboardController`、`HealthController`、`AlertmanagerWebhookController` | 参数绑定、权限入口（归属校验在 Service 层）、统一 `Result<T>` 包装 |
| 业务 | `service`/`service.impl` | `AuthService`、`KnowledgeBaseService`、`KnowledgeIndexService`、`KnowledgeSearchService`、`AiService`、`DiagnosisService`、`AlertService`、`IncidentService`、`DashboardService` | 事务边界、状态机、幂等、降级 |
| 异步/调度 | `service.impl` | `KnowledgeIndexWorker`、`KnowledgeIndexRecoveryScheduler`、`DiagnosisResultRecoveryScheduler`、`IncidentReconciliationScheduler` | 长耗时外部调用在事务外；失败/超时/事件丢失的补偿收敛 |
| 持久化 | `repository`/`entity` | 8 个实体 + 8 个 Repository | JPA；`ddl-auto=validate`，DDL 只由 `sql/` 管理 |
| 事件 | `event` | `AlertFiringEvent`、`AlertResolvedEvent`、`IncidentEventListener` | 事务提交后唤醒（AFTER_COMMIT），事件只做"通知"，不是事实来源 |

## 3. 关键请求链路

### 3.1 认证

```text
POST /api/auth/login → AuthController → AuthService(BCrypt 校验) → JwtUtil 签发
GET  /api/*          → JwtAuthFilter 解析 Bearer → SecurityContext(principal=userId)
```

### 3.2 知识库写入与索引（异步、可恢复）

```text
POST /api/kb (或 PUT /api/kb/{id})
  → KnowledgeBaseServiceImpl（同一 MySQL 事务）
      ├ content 清洗(MarkdownSanitizer) → 计算 content_hash
      ├ is_public 按请求（私有默认；owner 可发布为公共）
      └ KnowledgeIndexServiceImpl.onDocumentSaved
            ├ 复用/取消同 hash 的活跃任务（幂等）
            └ 新建 INDEX 任务(status=PENDING, stage=CHUNKING) → 事务提交后 dispatch
  → KnowledgeIndexWorker.processAsync(taskId)
       ├ claimAndSnapshot：行锁 knowledge_bases + 校验 content_hash → status=RUNNING, attempts+1
       ├ CHUNKING：MarkdownChunkingService 分块 → knowledge_chunks(revision=taskId)
       ├ EMBEDDING：分批调 EmbeddingService → Qdrant upsert（确定性 UUID）
       ├ 全部 chunk=INDEXED → activate：原子切换 active_revision，旧 revision 置 DELETING
       └ CLEANUP：删除更旧 revision 的向量与分块 → SUCCESS
  失败：recordIndexFailure（错误码+文案落库，attempts<maxAttempts 则 PENDING+nextRetryAt）
  超时：KnowledgeIndexRecoveryScheduler 用条件 UPDATE 把"超时 RUNNING"退回 PENDING
```

**一致性手段**：`active_revision` 原子切换（更新期间旧版本仍可检索）、`revision` + `attempts` 双重过滤（检索时校验 revision，执行时校验 attempts fencing）、确定性 point id（重试 upsert 不重复）。

### 3.3 RAG 检索与问答

```text
POST /api/ai/chat {question, useRag, knowledgeIds}
  → AiServiceImpl.chat
      ├ ensureConfigured（无 Key → 503 AI_NOT_CONFIGURED）
      ├ prepareRag → KnowledgeSearchService.retrieve(query, ids, topK, userId)
      │     ├ resolveAccessible：显式 ids 只允许 owner/public；默认 = 公共库 + 本人私有库
      │     ├ EmbeddingService.embed(query)
      │     ├ QdrantService.search（按 activeRevision 过滤）
      │     ├ 阈值 + revision 一致性 + MySQL 回查(vector_status=INDEXED)
      │     └ 组装上下文（[S1]… 标记为"不可信参考数据"，有字符预算）
      └ callModel（超时/429/5xx → AiException 分类错误码）→ 解析 usage → 回填 ragUsed/ragDegraded/sources
```

### 3.4 告警 → Incident → 诊断

```text
POST /api/webhook/alertmanager（HMAC-SHA256 验签 + 1MB 上限 + fingerprint 幂等）
  → AlertServiceImpl.ingestWebhook（逐条独立事务，单条坏数据不影响其他条）
      ├ FIRING：upsert 告警（FIRING）→ 发布 AlertFiringEvent（AFTER_COMMIT）
      └ RESOLVED：更新告警（RESOLVED）→ 发布 AlertResolvedEvent
  → IncidentEventListener（AFTER_COMMIT，异步）
      ├ onAlertFiring：已绑定活动 Incident → 跳过；已绑定 RESOLVED → 重新打开；CLOSED → 新建
      │                未绑定 → 同 service + 时间窗聚合，否则新建
      └ onAlertResolved：Incident 下无 FIRING/ACKED 时自动 RESOLVED（不覆写人工 resolvedBy）
  → DiagnosisServiceImpl：告警事务内落 PENDING 任务 → 唤醒 executeDiagnosis
      ├ claimPending（条件 UPDATE：PENDING→RUNNING，attempts+1，claim_token）
      ├ AiService.diagnose（事务外真实模型调用；RAG 主体=触发用户/告警归属/可配置默认主体）
      └ completeSuccess/completeFailure*（全部带 claim_token 条件，fencing）
  补偿：IncidentReconciliationScheduler（默认 60s）
      ├ 活跃但未绑定 Incident 的告警 → onAlertFiring
      ├ 活跃却绑定在 RESOLVED/CLOSED Incident 上的告警 → onAlertFiring（重新打开）
      └ 活动 Incident 下已无活跃告警 → closeIfNoActiveAlerts
  DiagnosisResultRecoveryScheduler（默认 3s）：超时 RUNNING → 重置可重试 / 超次数 → FAILED
```

## 4. 数据模型关系

```text
users ──< knowledge_bases ──< knowledge_chunks（revision = index_task.id）
              └──< knowledge_index_tasks（status/stage/attempts/next_retry_at）
users ──< alerts ──< alert_incidents >── incidents
              └──< diagnosis_results（claim_token/rag_hit/rag_refs/attempts/active_flag）
```

- `alert_incidents.alert_id` 唯一约束：一个告警同一时刻最多绑定一个 Incident。
- `diagnosis_results.active_flag` 生成列 + 唯一约束：同一告警最多一个 PENDING/RUNNING 活跃任务。
- `metrics / logs / tickets / models / tasks` 为早期模板表，当前无业务读写（已在 `known-limitations.md` 标注）。

## 5. 部署拓扑

```text
docker-compose.full.yml（一条命令拉起）
  mysql:8.0.26（首启执行 schema.sql，13 表；宿主 3307）
  qdrant:v1.12.4（命名卷持久化）
  backend（aiops-server/Dockerfile，profile=docker，依赖 mysql/qdrant healthy）
  web（aiops-web/Dockerfile，Vite build + Nginx，依赖 backend healthy，宿主 8081）
docker-compose.yml（仅中间件 Qdrant）；Redis/RabbitMQ 见 docker-compose.optional.yml（可选预留，默认不加载）
```
