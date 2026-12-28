# 部署与运维说明（Delivery）

> 适用范围：AIOps Assistant 仓库的 Docker 编排、配置项、健康检查、备份恢复与 CI 说明。
> 口径：本文区分本机实测、GitHub Actions 远端记录与历史快照；新代码镜像构建等未验证事项在第 9 节明确标注，不写成「已实现」。
> 详细数据库初始化与迁移脚本说明见根目录 `docs/deployment.md`，本文不重复。

## 1. 编排文件分工

| 文件 | 用途 | 默认启动的服务 |
|---|---|---|
| `docker-compose.full.yml` | **全链路一键启动**：MySQL 8 + 后端 + Qdrant + 前端，容器化运行整套系统 | `mysql` / `qdrant` / `backend` / `web` |
| `docker-compose.yml` | 本机 IDE 跑后端时使用的中间件编排，只编排被后端真实引用的组件 | `qdrant` |
| `docker-compose.optional.yml` | Redis / RabbitMQ 可选预留编排，**默认不加载**，需与基础文件叠加启动 | 不单独启动 |

### 1.1 Redis / RabbitMQ：当前未接入（重要）

2026-12 对 `aiops-server/src` 全量 grep 核实：`RedisTemplate` / `StringRedisTemplate` / `RabbitTemplate` / `@RabbitListener` / `AmqpTemplate` **0 命中**。

结论：**暂不接入，原因：当前代码没有真实业务价值**。这两个组件仅作为后续接入缓存 / 消息队列时的预留，拆到独立可选编排文件 `docker-compose.optional.yml`，默认启动路径不读取、不创建、不依赖它们；pom 中的 `spring-boot-starter-data-redis` / `spring-boot-starter-amqp` 已移除，`application*.yml` 的连接段仅作占位保留；任何对外材料不得描述为「已投入使用」。

手动拉起（仅在确有需要时，需显式叠加可选文件）：

```powershell
docker compose -f docker-compose.yml -f docker-compose.optional.yml up -d redis rabbitmq
```

## 2. 服务清单、端口与启动顺序

### 2.1 全链路（docker-compose.full.yml）

| 服务 | 容器名 | 镜像 | 宿主机端口 | 依赖条件 |
|---|---|---|---|---|
| MySQL 8 | `aiops-full-mysql` | `mysql:8.0.26` | `127.0.0.1:${MYSQL_PUBLISH_PORT:-3307}` | —（首个启动） |
| Qdrant | `aiops-full-qdrant` | `qdrant/qdrant:v1.12.4` | 不发布到宿主机 | — |
| 后端 | `aiops-full-backend` | 本地构建 `aiops-assistant-server:local` | `127.0.0.1:${API_PORT:-8080}` | MySQL **healthy**、Qdrant **healthy** |
| 前端 | `aiops-full-web` | 本地构建 `aiops-assistant-web:local` | `127.0.0.1:${WEB_PORT:-8081}` | 后端 **healthy** |

启动顺序由 Compose `depends_on` + `condition: service_healthy` 保证：

```
mysql (healthy) ─┐
                 ├─→ backend (healthy) ─→ web (healthy)
qdrant (healthy) ─┘
```

### 2.2 一键启动（项目根目录）

```powershell
# 1) 准备环境变量（.env 已被 .gitignore 忽略，禁止提交真实密码）
Copy-Item .env.example .env
#    至少填写 MYSQL_PASSWORD、JWT_SECRET；JWT_SECRET 生成方式见 .env.example

# 2) 构建并启动
docker compose -f docker-compose.full.yml up -d --build

# 3) 打开前端
#    http://127.0.0.1:8081 → 注册账号 → 登录
```

## 3. 环境变量表

> 变量与 `application.yml` / `application-local.yml` / `application-docker.yml` 一一对应；`.env.example` 中的示例行由后端 Agent 维护，本工程化任务不抢写。除特别标注外，未设置时使用代码内默认值，应用可启动；AI 相关 Key 未配置时，AI 接口返回 503，其余功能正常。

### 3.1 必填（缺失时 Compose 直接报错或应用启动失败）

| 变量 | 说明 |
|---|---|
| `MYSQL_PASSWORD` | 应用数据库密码；full compose 用 `:?` 守卫，未设置即报错 |
| `JWT_SECRET` | JWT HS256 签名密钥，Base64 编码且解码后 ≥32 字节；未设置即启动失败 |
| `RABBITMQ_PASSWORD` | 仅在叠加加载 `docker-compose.optional.yml` 时必填；默认路径不读取 |

### 3.2 后端业务配置（可选，留空走默认值）

| 变量 | 默认值 | 说明 |
|---|---|---|
| `AI_BASE_URL` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | Chat / Embedding 的 OpenAI 兼容 Base URL |
| `DASHSCOPE_API_KEY` / `AI_API_KEY` | 空 | 百炼 API Key；`AI_API_KEY` 为兼容回退变量 |
| `CHAT_MODEL` / `AI_MODEL` | `qwen4-max` | Chat 模型；`AI_MODEL` 为兼容回退变量 |
| `AI_CONNECT_TIMEOUT` | `5000` | 连接超时（毫秒） |
| `AI_TIMEOUT` / `AI_READ_TIMEOUT` | `60000` | 读取超时；`AI_READ_TIMEOUT` 为兼容回退变量 |
| `AI_MAX_OUTPUT_TOKENS` | `4000` | 单次诊断最大输出 Token；带 RAG 上下文时过小会被截断 |
| `EMBEDDING_MODEL` | `text-embedding-v4` | Embedding 模型 |
| `EMBEDDING_DIMENSION` | `1024` | 同时约束 Embedding 与 Qdrant 向量维度 |
| `EMBEDDING_BATCH_SIZE` | `10` | Embedding 单批条数上限 |
| `EMBEDDING_MAX_INPUT_CHARS` | `6000` | 单条输入字符上限 |
| `QDRANT_URL` | 本机 `http://127.0.0.1:6333`；docker profile `http://qdrant:6333` | Qdrant REST 地址 |
| `QDRANT_COLLECTION` | `aiops_knowledge_v1` | Collection 名 |
| `QDRANT_VECTOR_SIZE` | 跟随 `EMBEDDING_DIMENSION` | 向量维度（冗余兜底） |
| `QDRANT_DISTANCE` | `Cosine` | 距离度量，当前仅支持 Cosine |
| `QDRANT_API_KEY` | 空 | 本机未启用鉴权时留空 |
| `WEBHOOK_SECRET` | 空 | Alertmanager HMAC-SHA256 密钥；为空时 Webhook 端点拒绝所有请求 |
| `WEBHOOK_MAX_BODY_BYTES` | `1048576` | Webhook 请求体上限（字节），超限返回 413 |
| `WEBHOOK_CORRELATION_MINUTES` | `5` | 告警关联事件时间窗口（分钟） |
| `CORS_ALLOWED_ORIGIN_PATTERNS` | `http://localhost:*,http://127.0.0.1:*` | 允许携带凭证跨域的来源，逗号分隔；部署自定义域名时显式配置，禁止 `*` |
| `SPRING_PROFILES_ACTIVE` | `local` | 激活 profile；容器内由 Dockerfile 置为 `docker` |
| `AI_DIAGNOSIS_MAX_ATTEMPTS` | `3` | 单个诊断任务最大执行次数 |
| `AI_DIAGNOSIS_RECOVERY_MS` | `3000` | 诊断恢复调度器扫描间隔（毫秒） |
| `AI_DIAGNOSIS_RUN_TIMEOUT_MS` | `300000` | RUNNING 任务判定超时时长（毫秒） |
| `AI_DIAGNOSIS_BACKOFF_MS` | `30000` | 诊断重试指数退避基础间隔（毫秒） |
| `AI_DIAGNOSIS_KNOWLEDGE_SUBJECT_ID` | **空** | 自动诊断检索主体（用户 ID）。**默认空 = 只检索公共知识库**；填入用户 ID 后，归属该用户的告警自动诊断在其私有知识库范围内检索；`.env.example` 已含对应示例行 |
| `CHUNK_TARGET_SIZE` / `CHUNK_MAX_SIZE` / `CHUNK_OVERLAP` | `800 / 1200 / 100` | Markdown 分块参数 |
| `RAG_TOP_K` / `RAG_MAX_TOP_K` | `5 / 10` | 检索默认数量与上限 |
| `RAG_SCORE_THRESHOLD` | `0.35` | Cosine 相似度阈值 |
| `RAG_MAX_KNOWLEDGE_BASES` | `5` | 单次检索知识库上限 |
| `RAG_MAX_CONTEXT_CHARS` | `12000` | 进入 Prompt 的上下文字符上限 |
| `RAG_MAX_CHUNKS_PER_DOCUMENT` | `500` | 单文档分块上限 |
| `RAG_INDEX_MAX_ATTEMPTS` | `3` | 索引写入阶段最大尝试次数 |
| `RAG_INDEX_RETRY_DELAY_MS` | `15000` | 补偿扫描与重试间隔（毫秒） |
| `RAG_RECOVERY_STALE_MS` | `300000` | RUNNING 任务判定中断时长（毫秒） |

### 3.3 预留组件变量（未接入，仅供后续使用）

| 变量 | 默认值 | 说明 |
|---|---|---|
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` / `REDIS_DB` | `127.0.0.1:6379` / 空 / `0` | Redis 连接；可选预留变量，starter 已移除、无业务代码引用 |
| `RABBITMQ_HOST` / `RABBITMQ_PORT` / `RABBITMQ_USER` / `RABBITMQ_VHOST` | `127.0.0.1:5672` / `aiops` / `/` | RabbitMQ 连接；可选预留变量，同上 |

### 3.4 Compose 调优变量（full compose）

| 变量 | 默认值 | 说明 |
|---|---|---|
| `MYSQL_ROOT_PASSWORD` | `aiops-local-root` | 仅容器内初始化使用，MySQL 不对外发布端口 |
| `MYSQL_DB` | `aiops_assistant` | 应用库名 |
| `MYSQL_USER` | `aiops` | 应用账户 |
| `MYSQL_PUBLISH_PORT` | `3307` | 避开本机已装 MySQL `3306` |
| `API_PORT` | `8080` | 后端宿主机映射端口 |
| `WEB_PORT` | `8081` | 前端宿主机映射端口 |

### 3.5 配置对齐备注（供后端 Agent 跟进，本任务未改动）

- `.env.example` 中 `AI_MAX_OUTPUT_TOKENS=1500`，而 `application.yml` 与 full compose 默认 `4000`，存在口径不一致，以后端 Agent 修正为准。
- 上表部分变量（`SPRING_PROFILES_ACTIVE`、`CORS_ALLOWED_ORIGIN_PATTERNS`、`RABBITMQ_HOST/PORT/VHOST`、`AI_DIAGNOSIS_*` 除主体 ID 外、`WEBHOOK_MAX_BODY_BYTES/CORRELATION_MINUTES`）在 `.env.example` 示例行尚缺，当前走代码内默认值；示例文件补齐由后端 Agent 负责。

## 4. 健康检查

### 4.1 探活端点（无需认证）

| 端点 | 方式 | 预期 |
|---|---|---|
| `GET http://127.0.0.1:8080/api/health` | 后端自定义探活 | HTTP 200，`data.status = UP` |
| `GET http://127.0.0.1:8080/actuator/prometheus` | Micrometer Prometheus 指标抓取端点（匿名放行） | HTTP 200，Prometheus 文本格式；Actuator 仅暴露 health/info/prometheus |
| `GET http://127.0.0.1:8081/` | 前端 Nginx | HTTP 200，页面含 `#app` |
| `GET http://127.0.0.1:8081/api/health` | 经 Nginx 反代到后端 | HTTP 200，同后端响应 |

后端健康响应示例（本机实测，2026-12-22）：

```json
{"code":200,"message":"OK","data":{"status":"UP","service":"aiops-server","time":"2026-12-22 17:51:13"},"timestamp":1797933073066}
```

> `/api/health` 只反映 Java 应用自身存活，不混入 MySQL / Redis / RabbitMQ 连通性；中间件健康不通过该端点暴露。

### 4.2 容器 HEALTHCHECK

| 服务 | 探测命令 | 周期 / 超时 / 重试 | 启动宽限 |
|---|---|---|---|
| MySQL | `mysqladmin ping -h 127.0.0.1 -uroot -p…` | 10s / 5s / 20 | 30s |
| Qdrant | bash `/dev/tcp 127.0.0.1:6333` | 10s / 5s / 10 | 10s |
| 后端 | `wget -q -O- http://127.0.0.1:8080/api/health` | 15s / 5s / 10 | 90s（等 Hibernate 校验表结构 + 线程池就绪） |
| 前端 | `wget -q -O- http://127.0.0.1/` | 15s / 5s / 5 | 10s |

查看容器健康状态：

```powershell
docker ps --format '{{.Names}}\t{{.Status}}\t{{.Ports}}'
docker inspect --format '{{.State.Health.Status}}' aiops-full-backend
```

## 5. 日志

```powershell
# 跟踪后端实时日志
docker compose -f docker-compose.full.yml logs -f backend

# 查看最近 200 行（后端 + MySQL）
docker compose -f docker-compose.full.yml logs --tail=200 backend mysql

# 指定时间窗口
docker compose -f docker-compose.full.yml logs --since 30m backend
```

- 后端应用日志同时写容器内 `logs/aiops-server.log`（相对工作目录 `/app`）；未挂日志卷，容器重建后历史日志不保留。
- 后端镜像以非 root 用户 `app` 运行；前端镜像为 Nginx Alpine。
- 本地直接 `mvn spring-boot:run` 时，日志写到仓库根目录 `logs/`（已被 `.gitignore` 忽略）。

## 6. 备份与恢复

### 6.1 MySQL 逻辑备份（full compose 内 MySQL）

备份（在项目根目录执行；PowerShell 不支持 `<` 重定向，用管道，`-T` 关闭伪终端）：

```powershell
# 导出整库到带时间戳的 SQL 文件
$dump = "backup_aiops_$(Get-Date -Format 'yyyyMMdd_HHmmss').sql"
docker compose -f docker-compose.full.yml exec -T mysql `
  mysqldump -u aiops -p"$env:MYSQL_PASSWORD" --single-transaction --routines --triggers aiops_assistant `
  | Out-File -Encoding utf8 $dump
```

> 等价的 bash 写法：
> `docker compose -f docker-compose.full.yml exec mysql mysqldump -u aiops -p"$MYSQL_PASSWORD" --single-transaction --routines --triggers aiops_assistant > backup.sql`

恢复：

```powershell
# 先确认目标库存在（首次部署见 docs/deployment.md 初始化步骤）
Get-Content backup.sql -Raw | docker compose -f docker-compose.full.yml exec -T mysql mysql -u aiops -p"$env:MYSQL_PASSWORD" aiops_assistant
```

### 6.2 Qdrant 备份

**方式 A：快照 API（推荐，在线）**

```powershell
# 1) 为集合创建快照
Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:6333/collections/aiops_knowledge_v1/snapshots'

# 2) 从返回结果取快照文件名（result.name），下载到本地（快照为 tar 归档，扩展名 .snapshot）
Invoke-WebRequest -Uri 'http://127.0.0.1:6333/collections/aiops_knowledge_v1/snapshots/<快照文件名>' -OutFile 'qdrant-snapshot.snapshot'

# 3) 恢复：multipart 上传快照到 upload 端点（字段名 snapshot）
#    POST /collections/aiops_knowledge_v1/snapshots/upload
#    参考：curl -F 'snapshot=@qdrant-snapshot.snapshot'
#    http://127.0.0.1:6333/collections/aiops_knowledge_v1/snapshots/upload
```

> 全链路 compose 中的 Qdrant 不发布宿主机端口，可进入容器后用 `127.0.0.1:6333` 调用，或临时通过 `docker exec` 执行。

**方式 B：卷冷备（停容器后操作）**

```powershell
# 1) 停止 Qdrant 容器，保证文件一致
docker compose -f docker-compose.full.yml stop qdrant

# 2) 打包命名卷（卷名 aiops-full-qdrant-data）
docker run --rm -v aiops-full-qdrant-data:/data -v "${PWD}:/backup" alpine `
  tar czf /backup/qdrant-data.tgz -C /data .

# 3) 恢复（反向解包到卷）
docker run --rm -v aiops-full-qdrant-data:/data -v "${PWD}:/backup" alpine `
  tar xzf /backup/qdrant-data.tgz -C /data

# 4) 重新启动
docker compose -f docker-compose.full.yml start qdrant
```

### 6.3 备份清单建议

| 数据 | 备份方式 | 频率建议 | 恢复要点 |
|---|---|---|---|
| MySQL 业务库 | `mysqldump` 逻辑导出 | 每日 / 发版前 | 先建库与账户，再导 SQL；`ddl-auto=validate` 不自动改表 |
| Qdrant 向量集合 | 快照 API 或卷冷备 | 每日 / 重建知识库前 | 集合名、向量维度、距离度量需与配置一致 |
| 环境变量 | `.env` 本地加密保存，**不入库** | 变更时 | 泄密扫描口径见第 9.1 节 |

## 7. 停止 / 重启 / 清理

```powershell
# 停止（保留数据卷与容器）
docker compose -f docker-compose.full.yml stop

# 启动
docker compose -f docker-compose.full.yml start

# 重启单个服务（例：后端）
docker compose -f docker-compose.full.yml restart backend

# 停止并删除容器 / 网络（保留命名卷，数据不丢）
docker compose -f docker-compose.full.yml down

# 停止并删除命名卷（清空 MySQL / Qdrant 数据，谨慎！）
docker compose -f docker-compose.full.yml down -v
```

数据卷清单（`docker volume ls` 实测）：

| 卷名 | 内容 |
|---|---|
| `aiops-full-mysql-data` | full compose MySQL 数据 |
| `aiops-full-qdrant-data` | full compose Qdrant 向量数据 |
| `aiops-qdrant-data` | 中间件 compose 的 Qdrant 数据 |

> 中间件 compose 中 Redis / RabbitMQ 使用 `./docker-data` 绑定挂载（已被 `.gitignore` 忽略）；Qdrant 一律使用命名卷，避免把 mmap 向量文件写到 Windows NTFS 绑定挂载导致落盘失败。

## 8. 常见故障排查

| 现象 | 定位命令 | 常见原因与处理 |
|---|---|---|
| 后端一直 `unhealthy` / 重启循环 | `docker compose -f docker-compose.full.yml logs --tail=200 backend` | ① `MYSQL_PASSWORD` 错误或 MySQL 未就绪；② `JWT_SECRET` 缺失；③ 库表结构不匹配（`ddl-auto=validate` 报错），先按 `docs/deployment.md` 导入 `schema.sql`；④ AI Key 未配只影响 AI 接口（503），不应导致启动失败 |
| 前端打开后接口 502 / 504 | `docker compose ... logs backend web`；`curl http://127.0.0.1:8081/api/health` | 后端未 healthy；检查 Nginx `proxy_pass http://backend:8080` 与 Compose 服务名是否一致；AI 长请求受 Nginx `proxy_read_timeout 310s` 约束 |
| 端口被占用 | `netstat -ano | findstr :8080` | 用 `API_PORT` / `WEB_PORT` / `MYSQL_PUBLISH_PORT` 覆盖映射端口 |
| Qdrant 写入 / 落盘异常 | `docker compose ... logs qdrant` | 确认使用命名卷，未改回 Windows 绑定挂载；集合维度与 `EMBEDDING_DIMENSION` 一致 |
| Redis / RabbitMQ 容器不存在 | `docker compose -f docker-compose.yml config --services` | 属预期：二者为可选预留，默认不加载；需要时叠加 `-f docker-compose.optional.yml` 启动 |
| 集成测试连不上库 | 看 CI 日志 / 本地 `mvn verify` 输出 | IT 拒绝使用开发库，必须通过 `-Dit.mysql.url` 指向独立 MySQL；CI 用 MySQL service（`aiops_it` 库、`it_user/it_pass`） |

## 9. 验证边界（已验证 / 未验证）

### 9.1 2026-12-28 本机实测（当前态）

| 检查项 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 后端单元 + 集成 | `mvn -B clean verify`（`aiops-server`，连接信息走 `IT_MYSQL_*` 环境变量） | **211 通过 / 0 失败 / 0 错误 / 0 跳过**（单元 183 + 集成 28：`DiagnosisReliabilityMySqlIT` 10 + `UpgradeAcceptanceMySqlIT` 18），BUILD SUCCESS | `evidence/backend-mvn-verify-2026-12-28.log` |
| 后端覆盖率 | JaCoCo `check`（LINE ≥60% / BRANCH ≥45%） | 行 **74.5%**（3165/4247）、分支 **62.6%**（892/1426），门禁通过 | `aiops-server/target/site/jacoco/index.html` |
| 前端测试 | `npm run test:run`（Vitest + jsdom） | **27 通过 / 0 失败**（8 个测试文件） | `evidence/frontend-vitest-2026-12-28.log` |
| 前端类型检查 + 构建 | `vue-tsc --noEmit && vite build` | 类型检查通过，Vite 构建成功 | `evidence/frontend-build-2026-12-28.log` |
| MCP 契约测试 | `pytest -q`（`aiops-mcp`） | **32 passed**，纯 mock，不调用后端与百炼 | `evidence/mcp-pytest-2026-12-28.log` |
| full compose 配置语法 | `docker compose -f docker-compose.full.yml config --quiet` | 退出码 0 | 2026-12-22 快照（见 9.2） |
| 中间件 compose 配置语法 | `docker compose -f docker-compose.yml config --quiet` | 退出码 0 | 2026-12-22 快照（见 9.2） |
| 默认激活服务 | `docker compose -f docker-compose.yml config --services` | 仅 `qdrant` | 2026-12-22 快照（见 9.2） |
| 可选编排服务 | `docker compose -f docker-compose.yml -f docker-compose.optional.yml config --services`（`.env` 已提供凭据） | `qdrant` / `rabbitmq` / `redis`；未加载可选文件时不出现 | 2026-12-22 快照（见 9.2） |
| 泄密扫描 | `git grep -E 'sk-[A-Za-z0-9_-]{10,}'`（已跟踪文件） | 0 命中；真实 `.env` 未被 Git 跟踪 | 2026-12-22 快照（见 9.2） |

### 9.2 历史快照（2026-12-22 开工基线，仅留档，不代表当前态）

| 检查项 | 命令 | 结果（旧基线，已被 9.1 覆盖） |
|---|---|---|
| 后端单元测试（旧） | `mvn -B -ntp test`（`aiops-server`） | Tests run: 178，0 失败 / 0 错误；旧基线数字，当前态以 9.1 的 211 为准 |
| 运行中容器 | `docker ps` | 7 个容器 healthy（含当时可选编排拉起的 redis / rabbitmq）；本轮未重跑 |
| 后端探活 / 前端入口 | `GET http://127.0.0.1:8080/api/health`、`GET http://127.0.0.1:8081/` | HTTP 200，`status=UP`；2026-12-24 历史记录，本轮未重跑 |

### 9.3 远端验证与未验证边界

| 事项 | 状态 | 原因 / 责任方 |
|---|---|---|
| 远端 GitHub Actions CI | **已验证**：代码 HEAD `a67e92a` 四 job 全部 success | https://github.com/hsgj379/aiops-assistant/actions/runs/52218089714 ；Compose Smoke / Docker GHCR 未在功能分支触发，不纳入本次 green 结论 |
| 新代码镜像 rebuild + up | **未验证** | 镜像构建与容器拉起由总调度统一执行；本任务只做静态 `compose config` 校验，未 `up` / `down` |
| 真实大模型链路 | **本轮未复测** | 真实 Key 仅存于本地 `.env`，不入仓库；AI 接口 503 属未配置时的预期行为 |
| 端到端脚本 / 容器编排 | **沿用 2026-12-24 记录** | 32 条断言 0 失败、4 容器 healthy 为 2026-12-24 历史证据；本轮未重跑，详见 `testing.md` |

## 10. 变更记录（原问题 → 改动 → 验证命令与结果）

> 下表为 2026-12-22 时点的变更记录，其中测试数字为当时命令的结果；当前态测试数字以 9.1（2026-12-28）为准。

| # | 原问题 | 改动 | 验证命令与结果 |
|---|---|---|---|
| 1 | Redis / RabbitMQ 被默认编排拉起，但源码无任何引用，存在「起来了但没人用」的噪音 | 将 `redis` / `rabbitmq` 从 `docker-compose.yml` 拆出到独立可选文件 `docker-compose.optional.yml`（默认不加载）；主文件头部与可选文件注释写明「未接入、无真实业务价值、不得宣称已投入使用」；默认仅 `qdrant` 激活 | `docker compose -f docker-compose.yml config --services`（空 env）→ `qdrant`，退出码 0；叠加可选文件（`.env` 提供凭据）→ `qdrant, rabbitmq, redis`；可选文件缺 `RABBITMQ_PASSWORD` 时显式报错退出码 1 |
| 2 | 容器化部署无法通过 `.env` 注入「自动诊断检索主体」 | `docker-compose.full.yml` 后端 environment 新增 `AI_DIAGNOSIS_KNOWLEDGE_SUBJECT_ID: ${AI_DIAGNOSIS_KNOWLEDGE_SUBJECT_ID:-}`（默认空 = 只检索公共知识库） | `docker compose -f docker-compose.full.yml config` 渲染出 `AI_DIAGNOSIS_KNOWLEDGE_SUBJECT_ID: ""`；`config --quiet` 退出码 0 |
| 3 | CI 缺少手动触发入口；前端缺少测试步骤；外部凭据约定未写明 | `.github/workflows/ci.yml`：新增 `workflow_dispatch`；前端在 `npm ci` 后增加条件步骤 `npm run test --if-present`（脚本未定义时自动跳过，定义后自动执行）；文件头写明外部凭据走 GitHub Secrets、不得跳过测试、JaCoCo 门禁由 `pom.xml` check 强制 | YAML 解析通过：`jobs = [backend-unit, backend-integration, frontend, mcp]`；触发器 `[push, pull_request, workflow_dispatch]`；后端 `mvn test` 本机 162 用例全绿 |
| 4 | 需确认忽略规则与泄密情况 | 核对 `.gitignore`：`.env` / `.env.local` / `.env.*.local` / `docker-data/` / `target/` / `dist/` / `node_modules/` / `logs/` / `.venv/` 均被忽略；未新增入库文件 | `git check-ignore` 逐路径确认；`git grep 'sk-…'` 已跟踪文件 0 命中；真实 `.env` 未跟踪（`git ls-files` 仅见 `.env.example`） |
| 5 | 交付缺少面向部署 / 运维的集中说明 | 新增本文档：启动顺序、服务与端口、变量表、健康检查、日志、备份恢复、停止重启清理、故障排查、验证边界、变更记录 | 本文第 9 节列明本机已验证项与未验证项及原因 |

---

*整理：苏*
