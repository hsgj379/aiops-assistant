# AI DevOps Assistant

> 一个面向 Java AI 应用开发工程师求职的中高级个人项目：**AIOps 智能运维助手**。
> 整合告警、指标、日志、知识库与 LLM（阿里云百炼）能力，提供自然语言运维问答、自动化诊断与工单闭环。

## 目录结构

```
aiops-assistant/
├── aiops-server/          # Spring Boot 后端（模块化单体，Java 8）
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/aiops/assistant/
│       │   ├── AiopsAssistantApplication.java
│       │   ├── common/        # Result、全局异常、AI/RAG 异常与 Markdown 安全处理
│       │   ├── config/        # Security(JWT)、AI/Embedding/Qdrant/分块配置
│       │   ├── controller/    # Health / Auth / Ai / KnowledgeBase / RAG
│       │   ├── dto/           # 请求、响应、向量与知识来源 DTO
│       │   ├── entity/        # User、KnowledgeBase、KnowledgeChunk、索引任务
│       │   ├── repository/    # Spring Data JPA
│       │   └── service/       # AI、知识库、分块、索引、检索（含 impl/）
│       └── resources/
│           ├── application.yml            # 公共配置 + 默认 profile=local
│           ├── application-local.yml      # 本地开发：全部 127.0.0.1
│           ├── application-docker.yml     # 容器内运行：Compose 服务名
│           └── sql/                       # 全量 schema.sql + 可重复 V4 RAG 迁移
├── aiops-web/             # Vue 3 + Vite + TypeScript 前端（第五阶段已完成）
│   ├── package.json
│   ├── vite.config.ts     # dev:5173，proxy /api -> 后端 8080
│   ├── .env.example       # 前端环境变量模板（无密钥）
│   └── src/
│       ├── api/           # Axios 统一封装 + 各业务接口模块
│       ├── components/    # MarkdownPreview / IndexStatusTag / KnowledgeFormDialog
│       ├── layouts/       # MainLayout（深色侧边栏 + 顶栏健康状态）
│       ├── router/        # 路由表 + 登录态守卫
│       ├── stores/        # Pinia auth store（登录/恢复/退出）
│       ├── types/         # 后端 DTO 的 TypeScript 类型镜像
│       ├── utils/         # token 持久化（localStorage，不存密码）
│       └── views/         # auth / dashboard / knowledge / search / ai / alerts / history / user / error
├── aiops-mcp/             # Python MCP Server（待开发）
├── docker-data/           # Docker Compose 数据卷（已 gitignore）
├── deploy/                # 部署相关
├── docs/                  # 设计文档（含 database-review.md）
├── sql/                   # 额外 SQL 脚本
├── test-data/             # 测试数据
├── docker-compose.yml     # Redis / RabbitMQ / Qdrant（MySQL 不由 Compose 管理）
├── .env.example           # Compose 环境变量示例（无真实密码）
└── .gitignore
```

## 技术栈

| 组件 | 版本 | 说明 |
|---|---|---|
| 后端 | Spring Boot 2.7.18 | Java 8，JPA（ddl-auto=validate）+ Redis + AMQP + Actuator |
| 数据库 | MySQL 8.0.26 | **本机安装，不由 Docker Compose 管理**；utf8mb4，应用账户 aiops |
| 缓存 | Redis 7.2 | Docker 运行，AOF 持久化，仅绑定 127.0.0.1 |
| 消息队列 | RabbitMQ 3.13 | Docker 运行，management 插件，独立 aiops 用户，仅绑定 127.0.0.1 |
| 向量库 | Qdrant 1.12.4 | Docker REST API，`aiops_knowledge_v1`，1024 维 Cosine |
| LLM | 阿里云百炼 DashScope | Qwen Chat + text-embedding-v4，OpenAI 兼容 API |
| 前端 | Vue 3 + Vite + TypeScript + Element Plus + Pinia + Axios + markdown-it + ECharts | 第五阶段已完成，dev 端口 5173，构建通过 |
| MCP | Python 3.14 + mcp 2.3.0 | 待开发 |

## 本地开发启动步骤

### 1. 准备本地 MySQL

MySQL 使用本机已安装的实例（`127.0.0.1:3306`），Compose 不接管。首次需要建库、建应用账户、导入表结构：

```powershell
# 以本机 MySQL 管理员账号登录
mysql -u root -p

-- 建库
CREATE DATABASE IF NOT EXISTS aiops_assistant
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

-- 建应用账户（密码自行设定，不要使用弱口令，也不要提交到 Git）
CREATE USER IF NOT EXISTS 'aiops'@'%' IDENTIFIED BY '<你的密码>';
GRANT ALL PRIVILEGES ON aiops_assistant.* TO 'aiops'@'%';
FLUSH PRIVILEGES;
```

导入完整表结构（当前为 10 张表）：

```powershell
cd <项目根目录>
mysql -u aiops -p aiops_assistant < aiops-server/src/main/resources/sql/schema.sql

# 校验
mysql -u aiops -p -e "USE aiops_assistant; SHOW TABLES;"
```

> 全量脚本使用 `CREATE TABLE IF NOT EXISTS`。已有 4A/4B 数据库不要重导入旧定义，应执行可重复的增量迁移：`mysql -u aiops -p aiops_assistant --execute="source G:/projects/code/aiops-assistant/aiops-server/src/main/resources/sql/V4__rag_indexing.sql"`。`ddl-auto=validate` 只校验结构，不会自动改表或删表。

### 2. 启动 Docker 中间件（Redis / RabbitMQ / Qdrant）

要求：Docker Desktop 已运行、WSL2 已启用。密码必须通过环境变量提供，仓库内没有默认弱口令。

```powershell
cd <项目根目录>

# 方式 A：使用 .env（推荐，一次性配置）
Copy-Item .env.example .env      # 然后编辑 .env 填写 RABBITMQ_PASSWORD
docker compose up -d

# 方式 B：当前会话注入
$env:RABBITMQ_PASSWORD = "<你的MQ密码>"
docker compose up -d

# 查看状态与日志
docker compose ps
docker compose logs -f rabbitmq
```

- Redis：`127.0.0.1:6379`，无密码，数据在 `./docker-data/redis`
- RabbitMQ：`127.0.0.1:5672`（AMQP）、`127.0.0.1:15672`（管理台），用户 `aiops`，数据在 `./docker-data/rabbitmq`
- Qdrant：`127.0.0.1:6333`（REST，不开放 gRPC），数据在 `./docker-data/qdrant`

### 3. 配置应用环境变量

应用不会读取 `.env`，本地启动前需在 shell 中注入（密码不落盘）：

```powershell
$env:MYSQL_PASSWORD   = "<你的MySQL密码>"
$env:RABBITMQ_PASSWORD = "<你的MQ密码>"
# JWT 签名密钥（Base64，至少 32 字节；未设置时应用启动即失败）
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:JWT_SECRET = [Convert]::ToBase64String($bytes)
# 可选：阿里云百炼（留空时应用正常启动，AI/Embedding 调用返回 503）
$env:DASHSCOPE_API_KEY = "<你的百炼 API Key>"
$env:AI_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1"
$env:CHAT_MODEL = "qwen-plus"
$env:EMBEDDING_MODEL = "text-embedding-v4"
$env:EMBEDDING_DIMENSION = "1024"
$env:AI_CONNECT_TIMEOUT = "5000"      # 连接超时（毫秒）
$env:AI_TIMEOUT = "60000"             # 读取超时（毫秒）
$env:AI_MAX_OUTPUT_TOKENS = "1500"    # 单次最大输出 Token
$env:QDRANT_URL = "http://127.0.0.1:6333"
$env:QDRANT_COLLECTION = "aiops_knowledge_v1"
```

> ⚠️ **禁止**把密码 / API Key 写入任何源码或配置文件。所有配置项均为 `${VAR:默认值}` 占位符，未设置时为空值。

### 4. 启动后端（默认 local Profile）

```powershell
cd <项目根目录>\aiops-server
mvn spring-boot:run
```

打包运行：

```powershell
mvn clean package -DskipTests
java -jar target\aiops-server.jar
```

### 5. 健康检查

```powershell
curl.exe http://127.0.0.1:8080/api/health
# {"code":200,"message":"OK","data":{"status":"UP","service":"aiops-server","time":"..."}}

curl.exe http://127.0.0.1:8080/actuator/health
# 仅返回 {"status":"UP"}，不包含详情与环境信息
```

### 6. 启动前端（第五阶段）

前端与后端分离启动，开发环境通过 Vite Proxy 把 `/api` 转发到后端 `8080`，无需处理 CORS。

```powershell
cd <项目根目录>\aiops-web

# 首次安装依赖（Node 22 已验证）
npm install

# 复制环境变量模板并按需修改（模板无任何密钥）
Copy-Item .env.example .env.local

# 开发模式
npm run dev
# 默认访问 http://127.0.0.1:5173

# 生产构建（先跑 vue-tsc --noEmit 类型检查，再 vite build）
npm run build
```

> 前端不保存任何密码；JWT 仅存于浏览器 `localStorage`（键 `aiops_token`），请求头走 `Authorization: Bearer <token>`。百炼 API Key、Qdrant 地址等服务端秘密只存在于后端，前端不可见。

#### 前端环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `VITE_BACKEND_URL` | `http://127.0.0.1:8080` | Vite dev 代理目标；生产部署时改为后端实际地址 |

#### 前端功能模块（均接入真实后端，无 Mock）

| 菜单 | 页面能力 | 真实接口 | 状态 |
|---|---|---|---|
| 登录 / 注册 | 表单校验、JWT 保存、后端错误直显、已登录自动跳工作台 | `POST /api/auth/register`、`POST /api/auth/login` | 已完成 |
| 工作台 | 当前用户、知识库数、索引状态环形图（ECharts）、最近知识库表 | `GET /api/auth/me`、`GET /api/dashboard/stats` | 已完成 |
| 故障告警 | 功能规划页 | — | 后端无接口，未伪造数据 |
| AI 智能诊断 | 普通对话 + RAG 增强开关，展示 `ragUsed`/`ragDegraded`/`sources`，区分无命中与降级 | `POST /api/ai/chat` | 已完成 |
| 故障诊断 | 结构化结果卡片：摘要/严重度/置信度/可能原因/排查步骤/处理建议/证据/来源 | `POST /api/ai/diagnose` | 已完成 |
| 知识库管理 | 列表/新建/编辑/删除/分页/加载与空状态/删除二次确认 | `/api/kb` 系列 | 已完成 |
| 知识库详情 | Markdown 分屏编辑预览、字数统计、保存/清空正文、索引任务轮询至终态、手动重索引、真实分块表 | `/api/kb/{id}`、`/content`、`/index`、`/index-status`、`/chunks` | 已完成 |
| RAG 知识检索 | 知识库多选、TopK（受后端上限约束）、真实 sources 展示与完整分块查看 | `POST /api/kb/search` | 已完成 |
| 诊断历史 | 功能规划页 | — | 后端无历史接口，未伪造数据 |
| 个人中心 | 用户信息（用户名/角色/状态/最后登录）、退出登录 | `GET /api/auth/me` | 已完成 |

#### 前端安全要点

- 所有请求经统一 Axios 实例：401 自动清 token 并跳登录，403/404/500 分别提示，网络异常给默认提示，不吞掉错误展示成功。
- 路由守卫拦截未登录访问受保护页（带 `redirect` 回跳）；页面刷新后用 token 调 `/api/auth/me` 恢复登录态。
- Markdown 渲染使用 `markdown-it` 且 `html: false`，不解析用户输入 HTML，防止 XSS。
- 不绕过后端权限：越权访问由后端统一返回 404，前端如实展示后端错误。
- 索引状态来自真实任务轮询，不用固定延迟模拟完成；分块内容只来自 `/api/kb/{id}/chunks`。

## Profile 切换说明

| Profile | 适用场景 | MySQL | Redis / RabbitMQ |
|---|---|---|---|
| `local`（默认） | Windows 本机 `mvn spring-boot:run` | `127.0.0.1:3306` | `127.0.0.1:6379` / `127.0.0.1:5672` |
| `docker` | 后端自身也运行在容器内 | `host.docker.internal:3306`（访问宿主机 MySQL） | `redis:6379` / `rabbitmq:5672`（Compose 服务名） |

切换方式：

```powershell
# 方式 A：环境变量
$env:SPRING_PROFILES_ACTIVE = "docker"
java -jar target\aiops-server.jar

# 方式 B：启动参数
mvn spring-boot:run "-Dspring-boot.run.profiles=docker"
# 或
java -jar target\aiops-server.jar --spring.profiles.active=docker
```

所有 profile 的 host / port / 账号 / 密码都可用环境变量覆盖（见下表）。

## 可用端口

| 服务 | 端口 | 绑定 | 管理方式 |
|---|---|---|---|
| aiops-server | 8080 | 0.0.0.0 | 本机进程 |
| MySQL | 3306 | 0.0.0.0 | **本机安装，非 Compose** |
| Redis | 6379 | 127.0.0.1 | Compose |
| RabbitMQ AMQP | 5672 | 127.0.0.1 | Compose |
| RabbitMQ 管理台 | 15672 | 127.0.0.1 | Compose |
| Qdrant REST | 6333 | 127.0.0.1 | Compose |

## 环境变量

| 变量 | local 默认 | docker 默认 | 说明 |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | local | docker（需显式指定） | 激活的 profile |
| `MYSQL_HOST` | 127.0.0.1 | host.docker.internal | MySQL 主机 |
| `MYSQL_PORT` | 3306 | 3306 | MySQL 端口 |
| `MYSQL_DB` | aiops_assistant | aiops_assistant | 数据库名 |
| `MYSQL_USER` | aiops | aiops | 应用账户 |
| `MYSQL_PASSWORD` | （空，必填） | （空，必填） | 应用账户密码 |
| `REDIS_HOST` | 127.0.0.1 | redis | Redis 主机 |
| `REDIS_PORT` | 6379 | 6379 | Redis 端口 |
| `REDIS_PASSWORD` | （空） | （空） | Redis 密码，未启用认证时留空 |
| `RABBITMQ_HOST` | 127.0.0.1 | rabbitmq | RabbitMQ 主机 |
| `RABBITMQ_PORT` | 5672 | 5672 | AMQP 端口 |
| `RABBITMQ_USER` | aiops | aiops | RabbitMQ 用户 |
| `RABBITMQ_PASSWORD` | （空，必填） | （空，必填） | RabbitMQ 密码；Compose 侧同样必填 |
| `JWT_SECRET` | （空，必填） | （空，必填） | JWT HS256 签名密钥，Base64 编码且解码后 ≥32 字节；缺失时启动失败 |
| `JWT_EXPIRE_HOURS` | 24 | 24 | Token 有效期（小时） |
| `AI_BASE_URL` | DashScope 兼容端点 | 同左 | Chat 与 Embedding 的 OpenAI 兼容 Base URL |
| `DASHSCOPE_API_KEY` | （空） | （空） | 百炼 API Key；`AI_API_KEY` 为兼容回退变量 |
| `CHAT_MODEL` | qwen-plus | qwen-plus | Chat 模型；`AI_MODEL` 为兼容回退变量 |
| `EMBEDDING_MODEL` | text-embedding-v4 | 同左 | Embedding 模型，不能与 Chat 模型混用 |
| `EMBEDDING_DIMENSION` | 1024 | 1024 | 同时约束 Embedding 与 Qdrant 维度 |
| `EMBEDDING_BATCH_SIZE` | 10 | 10 | v4 单批最多 10 条 |
| `AI_CONNECT_TIMEOUT` | 5000 | 5000 | 连接超时（毫秒） |
| `AI_TIMEOUT` | 60000 | 60000 | 读取超时；`AI_READ_TIMEOUT` 为兼容回退变量 |
| `AI_MAX_OUTPUT_TOKENS` | 1500 | 1500 | 单次请求最大输出 Token |
| `QDRANT_URL` | http://127.0.0.1:6333 | http://qdrant:6333 | Qdrant REST 地址 |
| `QDRANT_COLLECTION` | aiops_knowledge_v1 | 同左 | Collection 名 |
| `QDRANT_DISTANCE` | Cosine | Cosine | 距离度量仅支持 Cosine，与阈值及降序检索语义一致 |
| `QDRANT_API_KEY` | （空） | （空） | 本机未启用鉴权时留空 |
| `CHUNK_TARGET_SIZE` / `CHUNK_MAX_SIZE` / `CHUNK_OVERLAP` | 800 / 1200 / 100 | 同左 | Markdown 分块参数 |
| `RAG_TOP_K` / `RAG_MAX_TOP_K` | 5 / 10 | 同左 | 检索默认数量与上限 |
| `RAG_SCORE_THRESHOLD` | 0.35 | 0.35 | Cosine 相似度阈值 |
| `RAG_MAX_KNOWLEDGE_BASES` | 5 | 5 | 单次检索知识库上限；未指定时仅查本人最近活动库 |
| `RAG_MAX_CONTEXT_CHARS` | 12000 | 12000 | 进入 Prompt 的实际上下文上限 |
| `RAG_MAX_CHUNKS_PER_DOCUMENT` | 500 | 500 | 防止异常文档导致无界模型调用 |
| `RAG_INDEX_MAX_ATTEMPTS` | 3 | 3 | 模型/写入阶段最大尝试次数 |
| `RAG_INDEX_RETRY_DELAY_MS` | 15000 | 15000 | 补偿扫描与重试间隔 |
| `RAG_RECOVERY_STALE_MS` | 300000 | 300000 | RUNNING 任务判定中断的时长 |

Compose 侧变量（写入 `.env` 或当前 shell）：

| 变量 | 说明 |
|---|---|
| `RABBITMQ_USER` | RabbitMQ 用户，默认 aiops |
| `RABBITMQ_PASSWORD` | **必填**，缺失时 `docker compose up` 直接报错 |

## 数据库

核心表：`users`、`alerts`、`metrics`、`logs`、`tickets`、`knowledge_bases`、`knowledge_chunks`、`knowledge_index_tasks`、`models`、`tasks`。

`knowledge_index_tasks` 刻意不设置知识库外键：知识库删除后，DELETE 任务仍需保留并重试 Qdrant 清理。历史设计审查见 [docs/database-review.md](docs/database-review.md)。

> 禁止使用 `docker compose down -v` 清理数据；MySQL 数据在本机实例中，与 Compose 无关。

## 第四阶段：知识库与 RAG

### 调用链路与一致性

```text
Markdown 保存（MySQL 事务）
  → 同事务创建 INDEX 任务
  → 事务提交后异步分块并保存暂存 revision
  → 百炼 Embedding（每批最多 10 条）
  → Qdrant upsert(wait=true)
  → 确认后更新块状态
  → 全部完成后切换 knowledge_bases.active_revision
  → 清理旧 revision 的 Point 与 MySQL 块

用户问题 / 诊断现场
  → JWT 用户身份与知识库归属校验
  → Query Embedding
  → Qdrant 仅搜索本人知识库的 activeRevision
  → MySQL 批量核对块与标题
  → 不可信参考上下文进入 Qwen
  → 返回答案、ragUsed、ragDegraded 与实际 sources
```

- Point ID 由 `knowledgeId + revision + chunkIndex` 生成确定性 UUID，重试执行 upsert，不产生重复 Point。
- 更新正文时旧 active revision 继续可检索；新版本全部写入成功后才切换，避免失败导致知识库完全不可检索。
- MySQL 与 Qdrant 不伪装成同一事务。任务阶段为 `CHUNKING / EMBEDDING / UPSERTING / CLEANUP / DELETING / DISCARDING / COMPLETED`，服务重启后扫描到期 PENDING 与中断 RUNNING 任务。
- 正文更新、重建、删除与 Worker 状态切换通过知识库行锁串行；外部模型和 Qdrant 调用始终位于数据库事务外。
- revision 使用自增任务 ID；激活与清理只处理严格小于当前任务的旧 revision，避免旧 CLEANUP 误删较新的 active/staged 数据。取消任务通过 DISCARDING 仅清理自身 revision。
- 删除知识库先提交 MySQL 删除和 DELETE 任务，再异步清理全部相关 Point；Qdrant 故障时持续补偿，不消耗模型额度。
- Payload 只保存 `knowledgeId/chunkId/revision/chunkIndex/heading`，正文与向量对应关系由 MySQL 块 ID 维护。

### API

| 方法与路径 | 说明 |
|---|---|
| `POST /api/auth/register` | 用户注册 |
| `POST /api/auth/login` | 登录，返回 JWT 与用户信息 |
| `GET /api/auth/me` | 当前登录用户信息（用于刷新恢复登录态） |
| `GET /api/dashboard/stats` | 工作台统计：知识库数、索引状态分布、最近知识库（第五阶段新增，按登录用户隔离） |
| `GET /api/health` | 应用存活检查（无需认证） |
| `POST /api/kb` | 创建私有知识库并自动触发索引 |
| `GET /api/kb` | 本人知识库分页列表 |
| `GET /api/kb/{id}` | 知识库详情 |
| `PUT /api/kb/{id}` | 修改标题、描述、分类、来源与正文 |
| `DELETE /api/kb/{id}` | 删除知识库并创建向量清理任务 |
| `GET /api/kb/{id}/content` | 查询 Markdown 正文 |
| `PUT /api/kb/{id}/content` | 更新正文；允许空字符串以清空正文 |
| `GET /api/kb/{id}/chunks` | 查询当前 active revision 的知识块 |
| `POST /api/kb/{id}/index` | 幂等重建或重试失败索引 |
| `GET /api/kb/{id}/index-status` | 查询任务阶段、尝试次数、活动修订与错误摘要 |
| `POST /api/kb/search` | 按指定本人知识库或本人活动知识库检索 |
| `POST /api/ai/chat` | 原 Chat；可选 `useRag`、`knowledgeIds` |
| `POST /api/ai/diagnose` | 原结构化诊断；可选 `useRag`、`knowledgeIds` |

RAG 请求示例（Token 只通过 `Authorization: Bearer <JWT>` 传递）：

```json
{
  "question": "MySQL 连接池耗尽应如何排查？",
  "useRag": true,
  "knowledgeIds": [1]
}
```

响应保留原字段，并增加：

- `ragUsed`：确实有知识块进入本次模型上下文时为 `true`。
- `ragDegraded`：Embedding/Qdrant 故障并安全降级为普通 AI 时为 `true`。
- `ragMessage`：说明使用、空结果或降级状态。
- `sources`：只包含实际进入上下文的知识库 ID、标题、块 ID、块序号、章节、摘要与真实检索分数；空结果或降级时不会伪造引用。

未指定 `knowledgeIds` 时只检索当前用户本人最近更新的活动知识库，绝不默认跨用户。旧客户端不传 `useRag` 时默认为 `false`，请求和原响应字段保持兼容。

### 安全与测试

- 用户身份只来自 JWT Authentication；不存在与越权统一返回 404。
- 用户输入、日志、指标、告警与知识正文均被 Prompt 标记为不可信数据，不能覆盖系统规则或伪造来源。
- 后端不执行 Markdown；围栏代码外的原始 HTML 会转义，`javascript:` 链接被阻断。
- 单元测试：`cd aiops-server; mvn clean verify`；打包：`mvn clean package`。2026-11-30 第五阶段 clean verify：11 个测试类、67 项测试全部通过（含第五阶段新增的 DashboardServiceImplTest 2 项）。
- 前端构建：`cd aiops-web; npm run build` 通过（`vue-tsc --noEmit` 类型检查 + `vite build`，2348 模块转换成功）。
- 已在 JDK 1.8.0_481 + Spring Boot 2.7.18 下以 `ddl-auto=validate` 启动最终 Jar，真实 MySQL 迁移与任务/分块记录核验通过。
- 已真实调用 `text-embedding-v4`（1024 维）与 `qwen-plus`，验证自动索引、Qdrant 写入/搜索、可追溯 sources、RAG Chat 和 RAG Diagnose；普通 Chat/Diagnose 默认不启用 RAG 的兼容性通过。
- 已验证两个新账号间详情、更新、正文、分块、索引、删除、搜索及 AI 显式 knowledgeIds 均隔离，跨用户返回 404；Prompt 注入 canary 未被执行，Markdown HTML/javascript 链接净化通过。
- 已验证更新后旧 revision 不可返回且 Point 数为 0、空正文零分块、同 hash 重复索引幂等、快速更新/取消后最终正文和向量一致、删除后 MySQL 404 且 Qdrant points=0。
- 真实停止 Qdrant 时搜索返回 503、RAG Chat 安全降级；持久化任务保留旧 active revision，应用与 Qdrant 重启后任务在第 2 次尝试自动成功，新内容可检索且旧 Point 已清理。
- 独立代码审查发现的更新/激活竞态、旧 CLEANUP 误删新 revision、非 Cosine 分数语义问题均已修复并复核；独立安全审计未发现本次变更引入的可利用问题。
- 验收创建的 3 个知识库已通过 API 删除且 Qdrant 残留 Point 为 0，未删除任何已有或新建测试账号，未执行 Git commit/push。
- 未主动制造百炼真实 429 或上游网络超时；这两类映射由单元测试覆盖，不能表述为真实限流/超时验收。未进行多节点部署压测；跨实例旧清理安全性已通过单调 revision 边界设计与代码复核验证。

## 开发规范

- Java 版本固定 **1.8**，不升级。
- 编码统一 **UTF-8**（`pom.xml` / `application*.yml` / MySQL / JSON）。
- 密码、API Key、Token **一律环境变量管理**，配置文件只允许 `${VAR:默认值}` 空占位符。
- MySQL 使用本机实例，不纳入 Compose；Redis / RabbitMQ 由 Compose 管理且只绑定 `127.0.0.1`。
- 依赖版本由 Spring Boot 2.7.18 BOM 管理；MySQL 驱动坐标用 `com.mysql:mysql-connector-j`。
- JPA 仓库层使用 **`repository`** 包（Spring Data JPA），不引入 MyBatis / MyBatis-Plus。
- `ddl-auto=validate`：启动只校验结构，不自动改表 / 删表；结构变更走 `schema.sql` + 手工执行。
- Actuator 只暴露 `health`、`info`，`show-details=never`；不得为展示健康状态而打开 `env` 等端点。
- `/api/health` 只反映应用自身存活，不混入中间件连接状态。

## 下一阶段

- [x] 阶段 1 — 环境检查与骨架
- [x] 阶段 2 — 后端骨架 + 中间件编排 + 核心 DDL
- [x] 阶段 2.5 — 配置修复：Profile 拆分、Compose 精简、Actuator 收敛
- [x] 阶段 3 — 用户注册 / 登录 / JWT 身份认证（真实 MySQL 验证通过）
- [x] 阶段 4A — 阿里云百炼接入：AI 运维问答 + 结构化故障诊断（真实 qwen-plus 调用已验证）
- [x] 阶段 4B — 私有知识库 + Markdown 分块 + Embedding + Qdrant + RAG Chat/Diagnose（真实百炼、MySQL、Qdrant、故障恢复与双用户验收通过）
- [x] 阶段 5 — Vue 3 前端完整开发 + 后端业务集成（真实接口对接、22 项端到端验收通过、无 Mock）
- [ ] 阶段 6 — Python MCP Server
- [ ] 阶段 7 — Docker 化后端 + 全链路 Compose + CI/CD
