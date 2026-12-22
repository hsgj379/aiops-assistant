# 架构分析（Architecture Analysis）

本文基于真实代码梳理 AIOps 智能运维助手的运行时架构、关键链路与设计取舍，并标注本次升级带来的变化。

---

## 1. 总体分层

```
┌───────────────────────────────────────────────────────────────┐
│  前端 aiops-web（Vue3 + Vite + TS + Element Plus + Pinia）     │
│  登录/告警/事件/历史/知识库/AI 问答/AI 诊断/个人中心              │
└──────────────────────────┬────────────────────────────────────┘
                           │ HTTP JSON（JWT Bearer）
┌──────────────────────────▼────────────────────────────────────┐
│  接入层 Controller + Filter                                     │
│  JwtAuthFilter → SecurityFilterChain(CORS) → Webhook 大小/验签  │
│  Auth / Alerts / Incidents / Diagnoses / Knowledge / AI / ...   │
├───────────────────────────────────────────────────────────────┤
│  应用服务层 Service                                              │
│  AlertService   → 告警幂等入库 + AUTO 诊断落库 + 发领域事件        │
│  DiagnosisService → 状态机执行、fencing 写回、失败分类重试         │
│  IncidentService → 时间窗聚合、自动关闭                           │
│  Knowledge*Service → 知识库 CRUD、分块/索引任务、检索              │
│  AiService → DashScope Chat / 结构化诊断 / RAG 降级               │
├───────────────────────────────────────────────────────────────┤
│  领域事件 + 异步执行                                             │
│  @TransactionalEventListener(AFTER_COMMIT) + @Async             │
│  IncidentEventListener（独立 Bean） / Diagnosis 事件唤醒 / Index Worker│
│  恢复调度器：DiagnosisResultRecoveryScheduler、IndexRecovery...    │
├───────────────────────────────────────────────────────────────┤
│  持久层 Repository（Spring Data JPA + 少量 native SQL）           │
│  MySQL 8：13 张表；Qdrant：向量索引（payload 仅存 ID/revision）    │
└──────────────────────────┬────────────────────────────────────┘
                           │
         ┌─────────────────┴──────────────────┐
         │ 外部依赖                            │
         │ DashScope（OpenAI 兼容 Chat/Embedding）│
         │ Qdrant 向量库                        │
         │ Agent Mail? 无；MCP Server（Python）通过 HTTP 调后端 │
         └────────────────────────────────────┘
```

---

## 2. 核心链路

### 2.1 告警接入 → 聚合 → 自动诊断

1. Alertmanager POST `/api/webhook/alertmanager`，`WebhookBodySizeFilter` 限流 1MB，Controller 校验 `X-Signature` HMAC-SHA256（未配置密钥 fail-closed）。
2. `AlertServiceImpl.ingestWebhook`（`@Transactional`）遍历 alerts：
   - `findByFingerprintForUpdate` 行锁 + 幂等 upsert；
   - severity 经 `normalizeSeverity` 规范化（本次新增）；
   - 同一事务 `insertPendingIfAbsent` 写入 AUTO 诊断 PENDING 记录（唯一约束 `(alert_id, active_flag)` 防重）；
   - 发布 `AlertFiringEvent` / `AlertResolvedEvent`。
3. 事务提交后：
   - `DiagnosisServiceImpl.onAlertFiring`（`@TransactionalEventListener(AFTER_COMMIT)` + `@Async("diagnosisExecutor")`）唤醒 `executeDiagnosisAsync`；事件仅做唤醒，PENDING 任务已在告警事务内落库；
   - `IncidentEventListener`（本次拆出的独立 Bean）异步调用 `IncidentService.onAlertFiring/onAlertResolved`，现在 `@Transactional` 真正经过代理生效。
4. `DiagnosisServiceImpl`：
   - 条件 UPDATE `claimPending` 原子领取（`WHERE status='PENDING' AND attempts < maxAttempts AND nextRetryAt...`），生成随机 `claim_token`；
   - 调用 `AiService.diagnose`，成功用 `WHERE id=? AND status='RUNNING' AND claim_token=?` 写回（fencing），并同时写入 `prompt_tokens/completion_tokens`（本次新增）；
   - 失败按异常类型判定是否可重试：`AiException` 按 code/status（429、5xx、网络可重试；鉴权/格式/未配置不可重试），指数退避回 PENDING 或终态 FAILED；
   - `DiagnosisResultRecoveryScheduler` 每 3 秒扫描：RUNNING 超过 `run-timeout-ms` 重置或终止，PENDING 到期重新派发，形成崩溃恢复闭环。

### 2.2 知识库索引（RAG 写入侧）

1. 知识库保存/重建触发 `KnowledgeIndexService`：事务内创建 `knowledge_index_tasks`，通过 `TransactionSynchronization.afterCommit` 派发。
2. `KnowledgeIndexWorker.processAsync`（`@Async("knowledgeIndexExecutor")`，单线程池）：
   - 按 knowledgeId 做 64 段 stripe 锁，保证同文档串行；
   - `claimAndSnapshot` 校验 contentHash、状态置 INDEXING、attempts+1；
   - 分块 → 分批 Embedding → Qdrant upsert（payload 只有 knowledgeId/revision/chunkId），每批标记 `vector_status=INDEXED`；
   - 全部分块成功后才 `activate` 新 revision，旧 chunk 标记删除并清理 Qdrant 旧 revision 点；
   - 失败记录错误并退避，达到上限标记失败；取消/新版本提交时通过 `discardCancelled` 清理自身已写数据。
3. 本次修复了 Worker 修改共享 `TransactionTemplate` 的问题：Worker 现在持有独立的 `new TransactionTemplate(txManager)` 并设置 `REQUIRES_NEW`，不会污染其他服务的事务传播行为。

### 2.3 检索（RAG 读取侧）

`KnowledgeSearchService.retrieve`：校验知识库归属（他人知识库 404）→ 读取 activeRevision → Embedding 查询文本 → Qdrant top-k（score 阈值）→ **回查 MySQL** 核对分块仍为 `INDEXED` 且 revision 匹配 → 拼装上下文与来源（`[S1]` 等）。

设计要点：向量库不存正文与权限，只作为召回索引；最终可信数据来自 MySQL，避免向量库脏数据越权或旧版本泄漏。

### 2.4 AI 调用与降级

`AiServiceImpl` 使用 `RestTemplate` 调用百炼 OpenAI 兼容 `/chat/completions`：
- 普通问答不关思考链；诊断固定 `enable_thinking=false`，防止思考内容吃光 `max_tokens`；
- 捕获 `finish_reason=length` 并给出明确“输出被截断”错误（code=`INVALID_RESPONSE`，不重试）；
- 服务端强校验模型输出 JSON：summary 非空、severity 白名单、confidence∈[0,1]，数组字段归一化；
- RAG 检索失败（`AiException`/`RagException`）时安全降级为普通问答；指定他人知识库的 `NotFoundException` 不降级，继续返回 404；
- 本次新增解析响应 `usage.prompt_tokens/completion_tokens`，字段缺失或非数字时保持 `null`，不影响主流程。

### 2.5 访问控制与安全边界

- 认证：无状态 JWT（HS256），密钥不足 256-bit 启动失败；`userId` 仅来自 `Authentication`。
- 授权：资源归属校验不通过统一 404（避免资源枚举）；本次修复告警详情“最新诊断”按可见性过滤。
- CORS：本次由 `allowedOriginPattern("*") + credentials` 改为默认仅本机来源、可配置白名单。
- 注入防护：Prompt 明确标注输入与检索片段为不可信数据；前端 Markdown 输出经 sanitize。
- 业务冲突：已恢复告警/已关闭事件 ACK 统一抛 `ConflictException` → 409。

---

## 3. 数据模型要点（13 张表）

- 账号/模型/任务等基础表：`users`、`models`、`tasks`、`metrics`、`logs`、`tickets`。
- 告警域：`alerts`（fingerprint、creator_id、severity/status 组合索引）、`incidents`、`alert_incidents`（`uk_alert(alert_id)` 保证一个告警同时只在一个事件下）。
- 诊断域：`diagnosis_results`，`uk_diagnosis_alert_active(alert_id, active_flag)` 保证同一告警仅一个活跃诊断任务；`idx_status_next_retry` 支撑调度扫描。
- 知识域：`knowledge_bases`、`knowledge_chunks`（`uk_knowledge_revision_chunk`、`uk_vector_id` 防重复向量）、`knowledge_index_tasks`（状态+重试时间索引）。

---

## 4. 架构优点与风险

### 优点
1. **可靠性设计成熟**：诊断/索引两条异步链路均具备原子领取、token fencing、超时恢复、退避重试和幂等约束，考虑到了进程崩溃与重复投递。
2. **RAG 权限与版本控制严谨**：Qdrant 只做召回，MySQL 二次核验权限与版本。
3. **安全意识到位**：Webhook 验签 fail-closed、Prompt 注入防护、越权统一 404、JWT 无状态。
4. **测试与部署基础完整**：单测不依赖外部服务，CI 三模块并行，Compose 全链路冒烟。

### 风险 / 改进建议（未在本次全部实施）
1. **告警 ingestion 循环内异常吞吐**：`ingestWebhook` 外层一个事务，内部逐条 try/catch；若单条 DB 异常导致会话异常，整批提交行为需实际验证。可考虑逐条 `REQUIRES_NEW` 或拆分边界（P3-5）。
2. **重复 firing webhook 的语义**：处于 ACKED 的告警再次收到 firing 时仍会发布 `AlertFiringEvent`（数据库幂等使其通常无副作用，但语义上可优化）。
3. **集成测试覆盖**：`*IT` 依赖外部 MySQL，本地/CI 默认不跑；关键的条件 UPDATE 并发正确性只有单测模拟，建议在 CI 增加 MySQL service 容器跑 IT。
4. **可观测性**：当前只有日志与 health/info，可增加 Micrometer 指标（诊断成功率、重试次数、token 成本、索引耗时）。
5. **告警 severity 历史数据**：本次只统一了新写入与过滤逻辑，旧数据需一次性 SQL 修复（见 `project-audit.md` §4）。
