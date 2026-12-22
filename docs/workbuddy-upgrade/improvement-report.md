# 升级改动报告（Improvement Report）

- 分支：`feature/engineering-upgrade`
- 基线：`05390b6`
- 原则：只做真实缺陷与工程一致性修复，不制造功能；不改数据库数据、不改生产密钥。

改动总览：4 个 P1 + 5 个 P2 + 4 个 P3 文档/注释类修正；新增 20 个自动测试用例（后端 +17：118→135；MCP +3：8→11），其中新增 4 个后端测试类、1 个生产类（拆分出 `IncidentEventListener`）。

---

## P1-1 告警详情“最新诊断”越权可见

- **位置**：`aiops-server/src/main/java/com/aiops/assistant/controller/AlertsController.java`、`repository/DiagnosisResultRepository.java`
- **原实现**：`diagnosisResultRepository.findFirstByAlertIdOrderByCreatedAtDesc(id)` 只按 `alertId` 取最新一条，不区分 `creatorId`。
- **新实现**：新增可见性查询
  ```java
  @Query("SELECT d FROM DiagnosisResult d WHERE d.alertId = :alertId " +
         "AND (d.creatorId IS NULL OR d.creatorId = :creatorId) " +
         "ORDER BY d.createdAt DESC")
  List<DiagnosisResult> findVisibleByAlertIdOrderByCreatedAtDesc(Long alertId, Long creatorId, Pageable pageable);
  ```
  Controller 取可见结果第一条放入 `latestDiagnosis`；没有可见记录时不返回该字段。
- **为什么**：同一告警下存在系统自动诊断（`creatorId=null`）和其他用户手动触发的诊断。告警本身对系统告警所有人可见，但他人手动诊断内容属于私有数据，不能因为告警可见就顺带暴露。
- **验证**：新增 `AlertsControllerDetailTest`（2 用例）：验证调用可见性查询并传当前用户 id；无可见诊断时不返回 `latestDiagnosis`。
- **风险**：只影响详情接口展示逻辑，不改变诊断数据本身。

## P1-2 Incident 事件监听器自调用导致 `@Transactional` 失效

- **位置**：`service/impl/IncidentServiceImpl.java` → 新增 `event/IncidentEventListener.java`
- **原实现**：`@TransactionalEventListener(AFTER_COMMIT)` + `@Async` 的 `onAlertFiringEvent` / `onAlertResolvedEvent` 和 `onAlertFiring` / `onAlertResolved` 写在同一个 `IncidentServiceImpl` 中，监听方法内部通过 `this.onAlertFiring(...)` 调用。
- **新实现**：监听逻辑抽到独立 `@Component` `IncidentEventListener`，构造注入 `IncidentService`（经 Spring 代理调用）；`IncidentServiceImpl` 删除监听方法与相关 import，保留注释说明拆分原因。
- **为什么**：Spring AOP 代理只拦截外部调用；`this.method()` 自调用不会进入事务拦截器，`@Transactional` 静默失效。原监听线程里 `onAlertFiring` 内的“创建 Incident + 绑定 AlertIncident + 更新 Incident”多次写库不在同一事务，中途失败可能留下半成品数据。拆成独立 Bean 后调用经过代理，事务边界真正生效，且线程池 `incidentExecutor` 与诊断线程池隔离。
- **验证**：新增 `IncidentEventListenerTest`（3 用例）：验证监听器转发事件到 `IncidentService`、监听内部异常被捕获不外抛。
- **风险**：监听器顺序/线程池不变；确认 `IncidentServiceImpl` 的 public 方法签名未变，其他调用方不受影响。

## P1-3 MCP HTTP 客户端默认超时短于后端 AI 超时

- **位置**：`aiops-mcp/src/aiops_mcp/http_client.py`、`.env.example`、`aiops-mcp/README.md`、`tests/test_http_client.py`
- **原实现**：`timeout` 默认 30 秒（硬编码），且无环境变量覆盖。
- **新实现**：`DEFAULT_TIMEOUT_SECONDS = 70`；`_default_timeout()` 读取 `AIOPS_API_TIMEOUT`，非法/非正数回退 70；`__init__` 显式传入优先；`.env.example` 增加 `AIOPS_API_TIMEOUT=70` 及注释；README 同步说明；pytest 新增 3 个用例（默认 70、环境变量 90、非法值回退 70）。
- **为什么**：后端 `aiops.ai.read-timeout` 默认 60000ms，且诊断还会叠加 RAG 检索与模型生成耗时；客户端 30s 会先主动断开，表现为 MCP 工具超时而后端仍在正常处理，用户误以为后端故障。
- **验证**：`aiops-mcp/.venv/Scripts/python.exe -m pytest -q` → 11 passed。
- **风险**：长耗时请求最多等待 70s；需要更短/更长时通过 `AIOPS_API_TIMEOUT` 调整。

## P1-4 CORS 允许任意来源且携带凭证

- **位置**：`config/SecurityConfig.java`、`application.yml`、`docs/deployment.md`
- **原实现**：`cfg.addAllowedOriginPattern("*")` 且 `cfg.setAllowCredentials(true)`。
- **新实现**：
  - 构造注入 `@Value("${aiops.cors.allowed-origin-patterns:http://localhost:*,http://127.0.0.1:*}")`；
  - `application.yml` 增加 `aiops.cors.allowed-origin-patterns: "${CORS_ALLOWED_ORIGIN_PATTERNS:http://localhost:*,http://127.0.0.1:*}"`；
  - `parseOriginPatterns` 逗号拆分、去空白、空列表回退默认；
  - `deployment.md` 补充环境变量说明。
- **为什么**：`allowedOriginPattern("*")` 与 `allowCredentials(true)` 组合等价于允许任意网页携带用户凭证访问 API，是典型高危配置。开发环境前端通过 Vite Proxy 同源访问、生产通过 Nginx 同源代理，均不需要任意跨域；仅在本机直连调试时放行 localhost/127.0.0.1。
- **验证**：新增 `SecurityConfigCorsTest`（3 用例）：默认仅放行本机来源、拒绝 `https://evil.example.com`；自定义多来源去空白生效；空白配置回退默认。
- **风险**：若有人用非 localhost 域名跨域直连后端，需要显式配置 `CORS_ALLOWED_ORIGIN_PATTERNS`。

## P2-1 告警 severity 大小写不一致（前后端联动）

- **位置**：
  - 后端：`service/impl/AlertServiceImpl.java`
  - 前端：`src/types/api.ts`、`views/alerts/AlertsView.vue`、`views/history/HistoryView.vue`、`views/incidents/IncidentsView.vue`
- **原实现**：
  - 后端新建告警 `a.setSeverity(firstNonBlank(labels.get("severity"), SEV_WARN))`，直接保存 Alertmanager 原始 label（通常为小写 `critical`），而 schema 注释、统计、`SEVERITY_RANK`、前后端筛选下拉均为大写；升级比较用 `toUpperCase` 能算但存储是混合大小写；列表过滤 `a.severity = :severity` 精确匹配。
  - 前端筛选 option 值为小写、`severityTagType` / `sevTag` 用小写 `case`，类型 `AlertSeverity` 也是小写联合类型。
- **新实现**：
  - 后端新增 `normalizeSeverity`：`trim().toUpperCase(Locale.ROOT)`，空白→`WARN`，`WARNING`→`WARN`；写入（create/update）与 `list` 过滤参数统一走规范化；严重度升级比较自然对齐全大写。
  - 前端 `AlertSeverity` 改为大写联合类型；筛选 option 值改大写；三个页面的标签配色函数改为 `(s || '').trim().toUpperCase()` 后匹配，并兼容 `WARNING`；告警详情 AI 诊断警示条颜色判断同步大写。
- **为什么**：统一规范值属于边界数据清洗，放在后端入库和查询参数处一次性收口，前端只负责展示容错。`warning`→`WARN` 是因为 Alertmanager 默认常用 `warning`，而系统枚举与 schema 只有 `WARN`。
- **验证**：`AlertServiceImplDiagnosisPersistenceTest` 新增 2 用例（小写 `critical` 入库为 `CRITICAL`、`warning` 归并为 `WARN`；过滤参数 `critical` 归一为 `CRITICAL`）；前端 `npm run build`（含 `vue-tsc --noEmit`）通过。
- **风险/注意**：历史库中若已有小写记录不会自动更新，部署时需执行一次性 SQL（见 `project-audit.md` §4，已提供语句，本次未自动执行）。

## P2-2 ACK 冲突返回码从 500 改为 409

- **位置**：`service/impl/AlertServiceImpl.java`、`service/impl/IncidentServiceImpl.java`
- **原实现**：已恢复告警 ACK、已关闭事件 ACK 抛 `IllegalArgumentException`；`GlobalExceptionHandler` 未处理该异常，落到兜底 `Exception` → 500「服务器内部错误」。
- **新实现**：改抛项目已有 `ConflictException`，由 `GlobalExceptionHandler.handleConflict` 映射为 409 并返回业务提示。
- **为什么**：状态冲突属于客户端可理解、可处理的业务冲突，不是服务端故障；统一使用 `ConflictException` 也避免把 `IllegalArgumentException` 全局映射 409 从而误伤编程错误。
- **验证**：`AlertServiceImplDiagnosisPersistenceTest.acknowledge_resolvedAlertThrowsConflictNotIllegalArgument`、`IncidentServiceImplTest.acknowledgeResolvedIncidentThrowsConflict`。
- **风险**：前端若对 ACK 失败有特定判断，可按 HTTP 409 处理；提示信息保持中文原文。

## P2-3 事件自动关闭不再硬编码 `resolvedBy = 1L`

- **位置**：`service/impl/IncidentServiceImpl.java` 的 `onAlertResolved`
- **原实现**：`incident.setResolvedBy(1L); // 系统自动关闭`
- **新实现**：`incident.setResolvedBy(null);` 并注释说明 `resolved_by` 只记录人工操作人，`NULL` 表示系统自动关闭。
- **为什么**：硬编码 1 会把他人的自动恢复行为错误归属到 ID=1 的真实用户，污染审计信息；数据库列允许 NULL。
- **验证**：新增 `IncidentServiceImplTest.autoCloseLeavesResolvedByNullForSystemResolution`。
- **风险**：若前端用 `resolvedBy != null` 判断是否人工处理，自动关闭现在会显示未人工处理，语义正确。

## P2-4 诊断 token 用量解析与落库

- **位置**：`dto/AiDiagnoseResponse.java`、`service/impl/AiServiceImpl.java`、`service/impl/DiagnosisServiceImpl.java`
- **原实现**：`AiServiceImpl.extractContent` 只返回 `message.content` 字符串；`DiagnosisServiceImpl.finishWithSuccess` 向 `completeSuccess` 固定传 `null, null` 作为 prompt/completion tokens。
- **新实现**：
  - `AiDiagnoseResponse` 增加 `Integer promptTokens` / `completionTokens`；
  - `callModel` 返回内部 `ModelCallResult(content, promptTokens, completionTokens)`；
  - 解析响应根节点 `usage.prompt_tokens` / `usage.completion_tokens`，用 `isNumber() && canConvertToInt()` 校验，缺失或类型异常返回 `null`，不因 usage 异常影响正常诊断；
  - `diagnose` 将用量写入响应，日志补充 token 输出；
  - `finishWithSuccess` 将 `response.getPromptTokens()` / `getCompletionTokens()` 写入 `completeSuccess`。
- **为什么**：`diagnosis_results` 表已有 token 字段、响应 DTO 已暴露，但一直为 null，无法统计 AI 成本与优化 Prompt；`usage` 是 OpenAI 兼容接口的标准字段。
- **验证**：`AiServiceImplTest` 新增 2 用例（解析 321/87；缺失或非法 usage 返回 null）；`DiagnosisServiceImplTest` 新增 1 用例（传 520/180 到仓储写回）。
- **风险**：上游不返回 usage 时仍为 null，不影响其他字段；`chat` 接口 DTO 未加 token 字段（保持范围最小）。

## P2-5 KnowledgeIndexWorker 不再修改共享 `TransactionTemplate`

- **位置**：`service/impl/KnowledgeIndexWorker.java`
- **原实现**：构造函数 `this.transactionTemplate.setPropagationBehavior(PROPAGATION_REQUIRES_NEW)` 直接改注入对象。
- **新实现**：
  ```java
  TransactionTemplate workerTxTemplate = new TransactionTemplate(transactionTemplate.getTransactionManager());
  workerTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  this.transactionTemplate = workerTxTemplate;
  ```
- **为什么**：Spring Boot 自动配置的 `TransactionTemplate` 默认是单例 Bean，`DiagnosisServiceImpl`、`DiagnosisResultRecoveryScheduler`、`KnowledgeIndexRecoveryScheduler` 注入的是同一实例；Worker 构造时改传播行为会全局生效，属于隐蔽的共享可变状态污染。复制独立实例可保留 Worker 所需 `REQUIRES_NEW`，又不影响他人。
- **验证**：`KnowledgeIndexWorkerTest.constructingWorkerDoesNotMutateSharedTransactionTemplate` 断言外部模板传播行为不变；原有索引测试全部通过。
- **风险**：无行为回归（Worker 自身仍为 REQUIRES_NEW）。

## P3 层修正

| 项 | 文件 | 修改 |
|---|---|---|
| P3-1 | `aiops-mcp/src/aiops_mcp/tools.py` | docstring 中 `ACKNOWLEDGED` 改为真实状态 `ACKED`；Incident 状态示例改为 `OPEN / INVESTIGATING / RESOLVED / CLOSED` |
| P3-2 | `docs/deployment.md` | `AI_MAX_OUTPUT_TOKENS` 默认值 1500 → 4000（与 `application.yml` 一致）；新增 `CORS_ALLOWED_ORIGIN_PATTERNS` 说明 |
| P3-3 | `README.md` | 单测计数 118 → 135，MCP 用例 8 → 11 |
| P3-4 | `entity/DiagnosisResult.java`、`service/impl/AlertServiceImpl.java` | 修正状态注释（TIMEOUT 是 errorCode 不是状态）；修正类注释（事务内同时落库 AUTO 诊断 PENDING 记录） |

## 明确未做的事

- 未删除或修改任何数据库数据；仅文档中给出历史 severity 数据修复建议 SQL。
- 未修改生产环境配置、密钥、Docker Compose 生产参数。
- 未新增业务功能（无新接口/新页面），未改动 `MarkdownChunkingServiceImpl.java` 的既有空行改动。
- 未运行真实 MySQL 集成测试、Docker Compose 冒烟、GitHub Actions 远端流水线。
