# AIOps 智能运维助手 —— 本轮真实基线（Baseline）

- 仓库：`G:\projects\code\aiops-assistant`
- 核查时间：2026-12-22 17:36 ~ 17:50（UTC+8）
- 核查方式：全部结论来自本机真实命令与真实运行中的服务，不沿用 `docs/upgrade/` 里上一轮报告的口径（上一轮结论逐条回到代码复核后才引用）

## 一、Git 基线（未提交成果受保护）

| 项 | 实测值 | 证据 |
|---|---|---|
| 当前分支 | `feature/aiops-reliability-upgrade` | `git rev-parse --abbrev-ref HEAD` |
| 当前 HEAD | `cadc59045cc00dd4528872609bb866fd6d08b5f9` | `git rev-parse HEAD` |
| HEAD 提交说明 | `fix: 工程升级，修复鉴权/CORS/事务/超时等缺陷并补测试与文档` | `git log --oneline -5` |
| 暂存区 | 空 | `git status --porcelain` |
| 工作区改动 | 21 个已跟踪文件被修改 / 1 个被删除（`config/WebMvcConfig.java`）/ 28 个未跟踪文件 | `git status --porcelain`、`git ls-files --others --exclude-standard` |
| 开工前备份 | `G:\projects\code\aiops-assistant-backup\2026-12-22_1736`（`files/` 49 条目全量副本、`deleted-in-head/`、`manifest-sha256.txt`、`RESTORE.md`）；另有 `git stash create` 对象 `8671b85109a9c4e91b6149e310a418a10f5c4783`（仅含已跟踪改动） | 备份目录 + `RESTORE.md` |

约束遵守情况：本轮全过程未执行 `git commit / merge / push / rebase / reset / clean`，未删除分支，未合并 `main`。上一轮成果先以「未提交工作区」形式保留，本轮在其上继续，可追溯到逐文件 diff。**2026-12-24 验收通过后经用户授权另行提交为 7 个语义化 commit（仍未 push / 未 merge）**。

### 用户原始修改的保护

| 文件 | 保护方式 |
|---|---|
| `aiops-server/src/main/java/com/aiops/assistant/service/impl/MarkdownChunkingServiceImpl.java` | 用户本人未提交改动（与 HEAD 的 diff 仅删 1 个空行，SHA256 前 16 位 `3D8663BA4CB152A5`）。本轮**不修改、不覆盖、不纳入任何递交**；该文件的分块缺陷列为已知限制而非本轮必修项。 |
| `docs/workbuddy-upgrade/*.md`（5 个未跟踪文件） | 上一轮用户侧审计产物，原样保留，本轮新交付统一放 `docs/project-delivery/`。 |

## 二、技术栈（实测）

| 层 | 实测 | 证据 |
|---|---|---|
| 运行时 | JDK `1.8.0_481`、Maven `3.9.0`（本地库 `G:\repos\maven-repo`） | `java -version`、`mvn -v` |
| 后端 | Spring Boot `2.7.18` + Spring Security + Spring Data JPA（`ddl-auto=validate`）+ Actuator；JWT 用 `jjwt 0.11.5` | `aiops-server/pom.xml` |
| 数据库 | MySQL 8（容器 `mysql:8.0.26`，宿主机 `127.0.0.1:3307`；本机另有一套 3306 开发库） | `docker ps`、`schema.sql` |
| 向量库 | Qdrant `v1.12.4`，集合 `aiops_knowledge_v1`，1024 维 Cosine | `application.yml`、`docker ps` |
| 大模型 | 阿里云百炼 DashScope OpenAI 兼容接口，`qwen4-max` / `text-embedding-v4`；根目录 `.env` 中存在真实 Key（本轮用于真实链路验证，Key 不入 Git） | `application.yml`、`.env`（值不落盘） |
| 前端 | Vue 3 + Vite 5 + TypeScript + Element Plus + Pinia + Axios + markdown-it + ECharts；`npm run build` = `vue-tsc --noEmit && vite build` | `aiops-web/package.json` |
| MCP | Python `mcp 1.12.1`，`aiops-mcp/`，6 个只读 Tool，通过 HTTP 调后端 REST | `aiops-mcp/` |
| 编排 | Docker Desktop 29.4.1（Linux 引擎）+ `docker compose v5.1.3` | `docker info` |
| CI | `.github/workflows/ci.yml` + `compose-smoke.yml` + `docker.yml` | 目录实测 |

**Redis / RabbitMQ 结论**：`aiops-server/src` 中 `RedisTemplate / StringRedisTemplate / RabbitTemplate / @RabbitListener / AmqpTemplate` 全部 0 命中（`Grep` 实测），`pom.xml` 的 `spring-boot-starter-data-redis`、`spring-boot-starter-amqp` 与 `application.yml` 的 `spring.redis` / `spring.rabbitmq` 段落**没有任何业务代码引用**。因此本轮结论是「暂不接入」：不为其编写伪业务、不宣称投入使用，仅保留可选编排并文档化原因。

## 三、当前可编译、可运行状态（真实执行）

| 检查 | 命令 | 真实结果 |
|---|---|---|
| 后端编译 | `mvn -B -ntp clean test-compile`（`aiops-server`） | **BUILD SUCCESS**，116 个主源码 / 26 个测试源码，5.029 s |
| 全栈容器 | `docker ps` | `aiops-full-mysql` / `aiops-full-qdrant` / `aiops-full-backend` / `aiops-full-web` 均 `healthy`；另有 `aiops-qdrant`、`aiops-redis`、`aiops-rabbitmq` healthy |
| 后端健康检查 | `GET http://127.0.0.1:8080/api/health` | `{"code":200,"message":"OK","data":{"status":"UP","service":"aiops-server",...}}` |
| 前端入口 | `GET http://127.0.0.1:8081/` | `200` |
| 库内数据 | 容器 MySQL 查询 | users 15 / knowledge_bases 1 / knowledge_chunks 11 / index_tasks 29 / alerts 3 / incidents 2 / diagnosis_results 3 |

> 说明：上一轮报告把「Docker Compose 未实际启动」列为 E 级验证盲区，**该结论在本轮已被推翻**——Docker Desktop 启动后，`docker-compose.full.yml` 的四个服务自动恢复并全部 healthy，且后端健康检查与前端入口均可访问。本轮仍需在代码改动后重新 `build` + `up` 做一次「新代码镜像」的启动验证。

## 四、接口清单（按 Controller 源码统计，共 10 个 Controller）

| 模块 | 接口 |
|---|---|
| 健康 | `GET /api/health` |
| 认证 | `POST /api/auth/register`、`POST /api/auth/login`、`GET /api/auth/me` |
| 知识库 | `POST /api/kb`、`GET /api/kb`、`GET /api/kb/{id}`、`PUT /api/kb/{id}`、`GET|PUT /api/kb/{id}/content`、`DELETE /api/kb/{id}` |
| 索引 / 检索 | `GET /api/kb/{id}/chunks`、`POST /api/kb/{id}/index`、`GET /api/kb/{id}/index-status`、`POST /api/kb/search` |
| AI | `POST /api/ai/chat`、`POST /api/ai/diagnose` |
| 告警 | `GET /api/alerts`、`GET /api/alerts/{id}`、`POST /api/alerts/{id}/ack`、`POST /api/alerts/{id}/resolve`、`GET /api/alerts/stats`、`POST /api/alerts/{id}/diagnose` |
| 诊断 | `GET /api/diagnoses`、`POST /api/diagnoses/alert/{alertId}/retry` |
| 事件 | `GET /api/incidents`、`GET /api/incidents/{id}`、`POST /api/incidents/{id}/ack`、`POST /api/incidents/{id}/resolve` |
| 仪表盘 | `GET /api/dashboard/stats` |
| Webhook | `POST /api/webhook/alertmanager`（HMAC-SHA256 验签，未配置密钥时 fail-closed） |

## 五、数据库与向量库结构

- MySQL 13 张表（`sql/schema.sql`）：`users`、`alerts`、`metrics`、`logs`、`tickets`、`knowledge_bases`、`models`、`tasks`、`knowledge_chunks`、`knowledge_index_tasks`、`diagnosis_results`、`incidents`、`alert_incidents`。
- 其中被业务真实读写的表：`users / alerts / knowledge_bases / knowledge_chunks / knowledge_index_tasks / diagnosis_results / incidents / alert_incidents`；`metrics / logs / tickets / models / tasks` 是早期模板表，当前无业务读写（文档中必须如实标注，不能算作已实现功能）。
- `knowledge_bases` 关键列：`creator_id`（归属）、`is_public`（TINYINT，1=公开/0=私有）、`content_hash` / `indexed_hash` / `active_revision` / `index_status`（版本切换与状态机）。
- `diagnosis_results`：`rag_hit`、`rag_refs`、`claim_token`、`attempts / max_attempts`、`next_retry_at`、`active_flag`（生成列，保证同一告警只有一个活跃任务）。**没有** `severity` / `confidence` 列 —— 与 DTO/前端字段存在缺口（见技术债 D-4）。
- Qdrant：单集合 `aiops_knowledge_v1`，向量由 `knowledgeId / revision(taskId) / chunkIndex` 生成确定性 UUID，payload 携带 `knowledge_id`、`chunk_id`、`revision` 等，用于与 MySQL 回查做 revision 一致性过滤。

## 六、前端页面与路由（实测 `src/router/index.ts`）

`/login`、`/register`、`/`→`dashboard`、`alerts`、`incidents`、`ai/chat`、`ai/diagnose`、`knowledge`、`knowledge/:id`、`search`、`history`、`profile`、404 兜底。共 13 个视图，`MainLayout` 侧边栏导航 + 顶栏健康状态；token 存 localStorage（已知风险，本轮只文档化，不擅自改方案）。

## 七、功能实现状态（代码 + 运行证据）

| 功能 | 状态 | 依据 |
|---|---|---|
| 注册 / 登录 / JWT 鉴权 / 401 处理 | 已实现 | `AuthController`、`JwtAuthFilter`、`SecurityConfig`、前端 `stores/auth.ts` |
| 知识库 CRUD + 正文编辑 | 已实现 | `KnowledgeBaseController` + `KnowledgeBaseServiceImpl` |
| Markdown 分块 → Embedding → Qdrant 索引（异步任务 + 重试 + 恢复） | 已实现 | `KnowledgeIndexWorker`、`KnowledgeIndexRecoveryScheduler`；库内 29 条任务、11 个分块、`INDEXED` 状态 |
| 向量检索（阈值 + revision 一致性 + MySQL 回查） | 已实现 | `KnowledgeSearchServiceImpl.doSearch` |
| RAG 问答 / 结构化诊断（含 sources） | 已实现 | `AiServiceImpl.chat/diagnose`；库内 3 条 `SUCCESS` 诊断、`rag_hit=1` |
| 告警 Webhook（HMAC 验签 + 体积限制 + 指纹幂等） | 已实现 | `AlertmanagerWebhookController`、`WebhookBodySizeLimitFilter` |
| 告警 → Incident 聚合 / ACK / Resolve | 已实现 | `IncidentServiceImpl` + `IncidentEventListener` + `IncidentReconciliationScheduler` |
| 诊断任务持久化（claim_token fencing + 重试 + Scheduler 恢复） | 已实现 | `DiagnosisServiceImpl` + `DiagnosisResultRecoveryScheduler` |
| Dashboard 统计 | 已实现 | `DashboardController` |
| Python MCP 6 Tools | 已实现（联调待本轮验证） | `aiops-mcp/src/aiops_mcp/tools.py` |
| 前端自动化测试 | **未实现** | `aiops-web/package.json` 无 test 脚本、无 vitest 依赖 |
| Redis / RabbitMQ 业务接入 | **未接入（有意不接）** | 源码 0 引用 |

## 八、技术债与上一轮问题复核（逐条回代码）

| 编号 | 问题 | 复核结论 | 证据（当前代码） |
|---|---|---|---|
| R-1 | 自动诊断恒不命中：`userId=null` 只查 `is_public=1`，而创建恒写 `is_public=0` | **✅ 仍存在（P1）** | `AlertServiceImpl:241`（webhook 告警 `creatorId=null`）→ `DiagnosisServiceImpl:233`（`diagnose(request, null)`）→ `KnowledgeSearchServiceImpl:177-184`（`userId==null` 只查 public）→ `KnowledgeBaseServiceImpl:41,66`（`PRIVATE=0`）。库内现有唯一知识库 `is_public=1` 是人工改库造成的，正是被禁止的"置 public 凑命中"做法 |
| R-2 | 索引恢复用非条件 `save` 重置 RUNNING，可复活终态 | **✅ 仍存在（P1）→ 本轮已修（见 change-log）** | 原 `KnowledgeIndexRecoveryScheduler:57-62`；现改为 `requeueStaleRunning` 条件 UPDATE + `attempts` fencing |
| R-3 | 429 被包装成 `AiException(503)`，`status==429` 分支永不命中；无 jitter | **✅ 仍存在（P1）** | `AiServiceImpl:311-314` 抛 503 且不带错误码；`DiagnosisBackoff.compute` 无抖动 |
| R-4 | 诊断缺 `severity`/`confidence` 落库 | **✅ 仍存在（P2）** | `DESCRIBE diagnosis_results` 无这两列 |
| R-5 | `MarkdownChunkingServiceImpl` 纯 substring 分块会破坏代码围栏 | **⚠ 用户保护文件，本轮不改** | 列入 known-limitations |
| R-6 | MCP `isError` / 截断 / Session 未关闭 | **✅ 仍存在（P2，本轮修）** | `aiops-mcp/src/aiops_mcp/`（由 MCP Agent 复核并修复） |
| R-7 | 前端 0 测试 | **✅ 仍存在（P2，本轮修）** | `package.json` 无 test |
| R-8 | Webhook 无时间戳/nonce（可重放） | **✅ 仍存在（P2）** | 因有 fingerprint 幂等，重放不产生重复数据，列已知限制 |
| R-9 | 文档 13 表 vs 8 实体漂移 | **✅ 仍存在（P2，本轮统一文档）** | `schema.sql` 13 表，实体 8 个 |
| R-10 | 无 Prometheus 指标 | **✅ 仍存在（P2，不引入新组件）** | Actuator 只暴露 health/info |
| R-11 | 测试依赖真实 JWT，无 spring-security-test | **✅ 仍存在（P2，可接受）** | `pom.xml` 未引入 `spring-security-test` |

另外，本轮复核确认上一轮已闭环但仍需回归验证的项：CORS 白名单（`WebMvcConfig` 已删除，`SecurityConfig` 统一管理）、Webhook 单事务/自调用/截断、Incident `resolved→firing` 重开、`manualDiagnose` 归属校验、ACK/Resolve 条件更新。

## 九、本轮要解决的问题（优先级，不许倒置）

1. **先修已确认缺陷**：R-1 RAG 权限口径、Incident 补偿盲区（"活跃告警绑定非活动 Incident"）、R-2 索引条件更新、R-3 429/Retry-After/jitter、R-6 MCP、Webhook 复核。
2. **再补业务闭环**：前端主要页面可操作、无死按钮、真实接口。
3. **再补测试**：后端单测/集成、前端 Vitest、MCP pytest、端到端真实链路。
4. **再做 Docker / CI**：新代码镜像实际启动 + 本地等价 CI 验证（远端未验证需如实标注）。
5. **最后文档与演示**：`docs/project-delivery/*`、README、截图与 `final-acceptance.md`。

## 十、当前验证边界（开工前已知）

| 项 | 状态 |
|---|---|
| 真实模型调用（Chat + Embedding） | **可用**（`.env` 内真实 Key）；本轮将真实调用并留证 |
| Docker 全栈启动 | **可用且已在运行**（旧镜像）；新代码镜像需本轮重建后复验 |
| GitHub Actions 远端执行 | **不可验证**（本轮禁止 push，本地无 runner）；只做工作流静态审查 + 本地等价命令验证 |
| 旧库增量迁移 V4/V5/V6 | 仓库内无旧基线 DDL，无法复现旧库升级路径 |
