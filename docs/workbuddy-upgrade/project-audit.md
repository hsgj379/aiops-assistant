# AIOps 智能运维助手 —— 工程全面检查报告（Project Audit）

- 检查日期：2026-12-22
- 项目路径：`G:/projects/code/aiops-assistant`
- 检查基线：`main` 分支 `05390b6`（`docs: 作品集重写为项目踩坑记录，补代码归属说明`）
- 升级分支：`feature/engineering-upgrade`（基于上述基线创建）
- 检查方式：逐一阅读真实源码、配置、SQL、CI/Compose、测试代码，并实际执行构建与测试；不依赖 README 描述下结论。

---

## 1. 基线状态总览

| 维度 | 实际情况 |
|---|---|
| Git | `main` 与 `origin/main` 同步，HEAD `05390b6`；工作区仅有 `MarkdownChunkingServiceImpl.java` 一处空行删除（无逻辑变化，属于检查前已有改动，未纳入本次升级） |
| 后端 | Spring Boot 2.7 + Spring Security 5.7 风格 + JPA + MySQL 8；JDK 8；`mvn test` 基线 118 个单测全部通过 |
| 前端 | Vue 3 + Vite + TypeScript + Element Plus + Pinia；33 个源文件；`vue-tsc --noEmit && vite build` 通过 |
| MCP | Python + FastMCP，6 个 Tool；HTTP 客户端仅对幂等 GET 重试；基线 pytest 8 个通过 |
| 数据库 | `schema.sql` 13 张表（业务表 + 兼容保留表），核心唯一约束/索引较完整（`diagnosis_results` 的 `(alert_id, active_flag)` 唯一、`alert_incidents.alert_id` 唯一、任务表状态索引等） |
| 中间件 | Qdrant v1.12.4（向量检索）；Redis / RabbitMQ 仅在 `docker-compose.yml` 中提供，业务代码未使用（README 已如实说明） |
| AI / RAG | DashScope（百炼 OpenAI 兼容 Chat Completions）+ text-embedding-v4；Markdown 分块 → Embedding → Qdrant → 回查 MySQL 校验 `INDEXED` 与 revision |
| 部署 / CI | `docker-compose.full.yml` 覆盖 MySQL + Qdrant + 后端 + 前端 Nginx；GitHub Actions 三个 job（后端测试、前端构建、MCP pytest）+ Compose 冒烟 + GHCR 镜像 |
| 异步任务 | 诊断任务：条件 UPDATE 领取 + `claim_token` fencing + 超时恢复调度器；索引任务：单线程池 Worker + 64 stripe 锁 + revision 原子切换 + 失败退避 |
| 单元测试 | 22 个 `*Test` 类 + 1 个 `*IT`（真实 MySQL，需显式触发），基线 118 用例 |

---

## 2. 分模块检查记录

### 2.1 认证与安全
- `SecurityConfig`：无状态 JWT，`/api/auth/**`、`/api/webhook/**`、健康检查放行，其余需认证；统一 401/403 JSON 响应。
- `JwtAuthFilter`：解析失败仅清理上下文并继续过滤链，不抛出堆栈。
- 越权处理：告警、事件、诊断历史、知识库查询均带归属校验；`userId` 从 `Authentication` 获取而非请求体。
- Webhook 安全：`AlertmanagerWebhookController` HMAC-SHA256 验签 fail-closed、常量时间比较；`WebhookBodySizeFilter` 限制 1MB。
- **发现**：CORS 配置 `allowedOriginPattern("*")` + `allowCredentials(true)`，任意站点可携带凭证跨域；见问题 P1-4。

### 2.2 告警 / 事件 / 诊断
- 告警入库：`AlertServiceImpl.handleAlertItem` 按 fingerprint `PESSIMISTIC_WRITE` 查询 + 幂等 upsert，同一事务插入 AUTO 诊断 PENDING 记录，提交后发 `AlertFiringEvent` / `AlertResolvedEvent`。
- 诊断执行：`DiagnosisServiceImpl` 条件 UPDATE 原子领取、心跳/超时由 `DiagnosisResultRecoveryScheduler` 收敛、`claim_token` fencing 防止旧 Worker 覆盖结果、失败按异常类型与 HTTP 状态分流重试。
- 事件聚合：`IncidentServiceImpl` 按 service + 时间窗聚合 Incident，自动关闭条件为关联告警全部 RESOLVED。
- **发现**：
  - `AlertsController.detail` 查询最新诊断时只按 `alertId` 取第一条，未过滤 `creatorId`，同告警下他人手动诊断会泄露（P1-1）。
  - `IncidentServiceImpl` 中 `@TransactionalEventListener` + `@Async` 监听方法通过 `this.` 自调用 `onAlertFiring/onAlertResolved`，Spring 代理不生效，`@Transactional` 被绕过（P1-2）。
  - `AlertServiceImpl` 入库时 severity 直接取 Alertmanager 原始 label（通常小写），而 schema 注释、升级比较表、前端筛选均按大写集合，导致大小写混存和筛选失效（P2-1）。
  - ACK 已恢复告警 / 已关闭事件抛 `IllegalArgumentException`，全局异常处理器未映射，返回 500 而非 409（P2-2）。
  - 事件自动关闭时 `resolvedBy` 硬编码为 `1L`，会把系统行为归属到某个真实用户 ID（P2-3）。
  - 诊断结果 `prompt_tokens` / `completion_tokens` 始终写 `null`，上游 `usage` 未被解析（P2-4）。

### 2.3 知识库 / RAG / 索引
- 分块、Embedding 分批、Qdrant payload 只存 ID/revision、检索后回查 MySQL 校验 `INDEXED` 与 activeRevision，链路设计正确。
- `KnowledgeIndexWorker` 使用 revision 隔离新旧版本，`activate` 时才切换 activeRevision；取消任务会清理自己已写入的向量与分块。
- **发现**：`KnowledgeIndexWorker` 构造函数对注入的 `TransactionTemplate` 直接调用 `setPropagationBehavior(REQUIRES_NEW)`。Spring Boot 默认将 `TransactionTemplate` 注册为单例 Bean，`DiagnosisServiceImpl`、`DiagnosisResultRecoveryScheduler` 注入的是同一个实例，Worker 启动时会无意修改全局事务传播行为（P2-5）。

### 2.4 前端
- 页面覆盖登录/注册、Dashboard、告警、事件、历史、知识库、AI 问答与诊断、个人中心。
- **发现**：
  - `AlertsView.vue` 严重度筛选值为小写（`critical` 等），后端过滤为精确匹配，配合后端存入的原始 label 大小写不一致，筛选不可靠（P2-1）。
  - 多个页面 `severityTagType` / `sevTag` 以小写 `case` 匹配后端展示的大写值，标签颜色始终落到默认样式；`types/api.ts` 中 `AlertSeverity` 也定义为小写（P2-1）。

### 2.5 MCP 服务
- 6 个 Tool 注册、参数 Schema、错误映射完整；重试策略仅覆盖幂等 GET。
- **发现**：HTTP 客户端默认超时 30s，短于后端 AI 读取超时 60s，`diagnose_alert` 等长耗时调用会先在客户端超时（P1-3）。
- **发现**：`tools.py` docstring 写了 `ACKNOWLEDGED`，实际后端告警状态为 `ACKED`（P3-1）。

### 2.6 配置 / 部署 / 文档 / 测试
- `application.yml` 环境变量占位符完整，JWT / Webhook 密钥缺失即失败；`ddl-auto=validate`。
- **发现**：`docs/deployment.md` 中 `AI_MAX_OUTPUT_TOKENS` 默认值仍写 1500，与 `application.yml` 的 4000 不一致（P3-2）。
- **发现**：README 测试计数为 118 / 8，本次新增测试后需要同步（P3-3）。
- **发现**：`AlertServiceImpl` 类注释、`DiagnosisResult` 状态注释与实现不一致（P3-4，注释类问题）。
- 未执行项：真实 MySQL 的 `DiagnosisReliabilityMySqlIT`（需要独立 MySQL 8 实例）、Docker Compose 冒烟（需要 Docker 环境与镜像构建时间），不在本次本地验证范围内，保持原状。

---

## 3. 问题清单（P0–P3）

> 分级：P0 阻断/数据损坏/严重安全；P1 核心链路或明显安全缺陷；P2 局部功能缺陷/可维护性；P3 文档、注释、轻微一致性问题。

| 编号 | 级别 | 位置 | 问题与原因 | 可能故障 | 修复方案 | 验证方式 | 状态 |
|---|---|---|---|---|---|---|---|
| P1-1 | P1 | `AlertsController.detail`、`DiagnosisResultRepository` | 最新诊断只按 `alertId` 查询，不校验诊断创建者 | 用户 A 可在告警详情看到用户 B 的手动诊断内容 | 新增可见性查询：`creatorId IS NULL OR creatorId = :creatorId`，取最新 1 条 | `AlertsControllerDetailTest` 2 用例 | 已修复 |
| P1-2 | P1 | `IncidentServiceImpl` | 同类内自调用 `onAlertFiring/onAlertResolved`，绕过 Spring 代理，`@Transactional` 失效 | 事件监听线程中无事务，异常后数据半写入、锁失效 | 抽出独立 Bean `IncidentEventListener`，注入 `IncidentService` 调用 | `IncidentEventListenerTest` 3 用例 | 已修复 |
| P1-3 | P1 | `aiops-mcp/src/aiops_mcp/http_client.py` | 默认超时 30s < 后端 AI 读取超时 60s | 诊断/长问答在 MCP 侧先超时失败 | 默认超时改为 70s，支持 `AIOPS_API_TIMEOUT` 覆盖，非法值回退 70s | pytest 新增 3 用例，MCP 共 11 passed | 已修复 |
| P1-4 | P1 | `SecurityConfig.corsConfigurationSource` | `allowedOriginPattern("*")` + `allowCredentials(true)` | 任意恶意站点可携带用户凭证发起跨域请求 | 默认仅允许 `http://localhost:*`、`http://127.0.0.1:*`，支持 `aiops.cors.allowed-origin-patterns` / `CORS_ALLOWED_ORIGIN_PATTERNS` 配置，空白回退默认 | `SecurityConfigCorsTest` 3 用例 | 已修复 |
| P2-1 | P2 | `AlertServiceImpl`、`AlertsView.vue`、`HistoryView.vue`、`IncidentsView.vue`、`types/api.ts` | 告警 severity 入库未规范化，前后端大小写约定不一致 | 按严重度筛选无效、标签颜色不生效、严重度升级比较失效 | 后端入库/过滤/升级统一走 `normalizeSeverity`（大写、`warning`→`WARN`、空值→`WARN`）；前端类型、筛选值、标签匹配统一大写容错 | `AlertServiceImplDiagnosisPersistenceTest` 新增 2 用例；`npm run build` 通过 | 已修复（历史小写数据见 §4） |
| P2-2 | P2 | `AlertServiceImpl.acknowledge`、`IncidentServiceImpl.acknowledge` | 业务冲突抛 `IllegalArgumentException`，未映射到 409 | 已恢复告警/已关闭事件 ACK 返回 500，语义错误 | 改抛 `ConflictException`（全局处理器映射 409） | `AlertServiceImplDiagnosisPersistenceTest`、`IncidentServiceImplTest` 各 1 用例 | 已修复 |
| P2-3 | P2 | `IncidentServiceImpl.onAlertResolved` | 自动关闭硬编码 `resolvedBy = 1L` | 审计上误归属为 ID=1 的用户 | 改为 `null`（`resolved_by` 仅记录人工操作人） | `IncidentServiceImplTest` 断言 `null` | 已修复 |
| P2-4 | P2 | `AiServiceImpl`、`AiDiagnoseResponse`、`DiagnosisServiceImpl` | 未解析模型响应 `usage`，token 字段永远为 null | 无法统计诊断成本/用量 | `callModel` 返回内容 + token 用量；缺失/非法保持 null；成功写回 `prompt_tokens/completion_tokens` | `AiServiceImplTest` 2 用例 + `DiagnosisServiceImplTest` 1 用例 | 已修复 |
| P2-5 | P2 | `KnowledgeIndexWorker` 构造函数 | 直接修改注入的单例 `TransactionTemplate` 传播行为 | 全局事务传播被改成 `REQUIRES_NEW`，影响其他服务事务语义 | 基于 `getTransactionManager()` 复制 Worker 专属 `TransactionTemplate`，不改共享 Bean | `KnowledgeIndexWorkerTest` 新增 1 用例（断言外部 Bean 传播行为不变） | 已修复 |
| P3-1 | P3 | `aiops-mcp/src/aiops_mcp/tools.py` | docstring 写 `ACKNOWLEDGED` | 误导 Agent/使用者传错状态 | 改为真实状态 `ACKED` / Incident `OPEN/INVESTIGATING/RESOLVED/CLOSED` | 代码审阅 + pytest 通过 | 已修复 |
| P3-2 | P3 | `docs/deployment.md` | `AI_MAX_OUTPUT_TOKENS` 默认值写 1500，实际 4000 | 部署文档误导 | 示例与表格改为 4000，并补充 CORS 环境变量说明 | 代码审阅 | 已修复 |
| P3-3 | P3 | `README.md` | 测试计数过期（后端 118、MCP 8） | 文档与真实测试不一致 | 更新为后端 135、MCP 11 | 实际执行结果 | 已修复 |
| P3-4 | P3 | `DiagnosisResult`、`AlertServiceImpl` 注释 | 状态注释含不存在的 `TIMEOUT`；类注释说“只做 Alert” | 误导维护者 | 按真实实现修正注释 | 代码审阅 | 已修复 |
| P3-5 | P3 | `AlertServiceImpl.handleAlertItem` 循环 | 单条告警异常被 catch 后继续，但外层是一个事务 | 极端情况下同一批部分写入或会话不可用 | 暂未改：涉及“单条隔离 vs 整批原子”的产品取舍，需结合 Alertmanager 重试语义评估，列入建议 | 仅记录 | 未修复（建议项） |
| P3-6 | P3 | `docs/作品集-苏.md` | 个人作品集文档中的单测类/用例数仍为旧值 | 个人材料数字过期 | 属于个人陈述文档，本次未擅自改写，建议自行同步为“22 个单测类 + 1 个 IT，135 个单测用例” | 人工确认 | 未修复（建议项） |

---

## 4. 遗留风险与说明

1. **历史数据大小写**：P2-1 修复后新入库告警统一大写，但已有数据库中若存在小写 `severity`（旧版本写入），按新筛选值查询仍可能漏掉旧记录。建议在部署时执行一次性数据修复（先备份）：
   ```sql
   UPDATE alerts SET severity = UPPER(TRIM(severity)) WHERE severity <> BINARY UPPER(TRIM(severity));
   UPDATE alerts SET severity = 'WARN' WHERE severity = 'WARNING';
   UPDATE incidents SET severity = UPPER(TRIM(severity)) WHERE severity IS NOT NULL AND severity <> BINARY UPPER(TRIM(severity));
   ```
   本次未自动执行任何数据变更脚本。
2. **CORS 默认收紧**：若前端不是通过 Vite Proxy 或同源 Nginx 访问，而是跨域直连后端，需要显式设置 `CORS_ALLOWED_ORIGIN_PATTERNS`（例如 `https://your-domain`），否则浏览器会拦截。
3. **未运行的验证**：`DiagnosisReliabilityMySqlIT`（需要独立 MySQL 8）、Docker Compose 冒烟、GitHub Actions 远端执行均未在本机运行，结论仅基于本地单测、前端构建、MCP pytest 与后端 JAR 打包。
4. **未改动范围**：未删除任何数据、未修改生产密钥/生产配置、未改动 `application-local.yml` 等本地配置；`MarkdownChunkingServiceImpl.java` 的既有空行改动保持原样未纳入本次工程提交。
