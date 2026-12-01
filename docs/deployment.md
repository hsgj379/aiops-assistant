# 部署与启动

本文档包含完整安装、环境变量、Profile 切换与启动说明。快速上手请先看根目录 [README.md](../README.md)。

> 约定：下文所有命令均在**项目根目录**执行。请先进入你的克隆目录，例如 Windows PowerShell：

```powershell
# 示例路径，请按你的实际克隆位置调整
Set-Location 'G:\projects\code\aiops-assistant'
```

## 前置要求

- JDK 8、Maven 3.6+
- Node.js 22（前端已验证）
- 本机已安装 MySQL 8（应用库不由 Docker Compose 管理）
- Docker Desktop（运行 Redis / RabbitMQ / Qdrant，需 WSL2）

## 1. 准备本地 MySQL

MySQL 使用本机已安装的实例（`127.0.0.1:3306`），Compose 不接管。首次需要建库、建应用账户、导入表结构：

```powershell
# 以本机 MySQL 管理员账号登录（进入 mysql 交互终端）
mysql -u root -p
```

在 `mysql>` 提示符下执行：

```sql
CREATE DATABASE IF NOT EXISTS aiops_assistant
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'aiops'@'%' IDENTIFIED BY '<你的密码>';
GRANT ALL PRIVILEGES ON aiops_assistant.* TO 'aiops'@'%';
FLUSH PRIVILEGES;
```

导入完整表结构（当前为 10 张表），回到 PowerShell（项目根目录）执行。PowerShell 不支持 `<` 输入重定向，改用管道：

```powershell
Get-Content -Raw .\aiops-server\src\main\resources\sql\schema.sql | mysql -u aiops -p aiops_assistant

# 校验
mysql -u aiops -p -e "USE aiops_assistant; SHOW TABLES;"
```

> 全量脚本使用 `CREATE TABLE IF NOT EXISTS`。若已有旧版数据库，不要重导入旧定义，应执行可重复的增量迁移（相对项目根目录）：

```powershell
Get-Content -Raw .\aiops-server\src\main\resources\sql\V4__rag_indexing.sql | mysql -u aiops -p aiops_assistant
```

> `ddl-auto=validate` 只校验结构，不会自动改表或删表。

## 2. 启动 Docker 中间件（Redis / RabbitMQ / Qdrant）

要求：Docker Desktop 已运行、WSL2 已启用。密码必须通过环境变量提供，仓库内没有默认弱口令。

```powershell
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

## 3. 配置应用环境变量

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

## 4. 启动后端（默认 local Profile）

```powershell
Set-Location 'aiops-server'
mvn spring-boot:run
# 该命令会持续运行；后续步骤请另开一个终端在项目根目录执行
```

打包运行：

```powershell
mvn clean package -DskipTests
java -jar target\aiops-server.jar
```

## 5. 健康检查

```powershell
curl.exe http://127.0.0.1:8080/api/health
# {"code":200,"message":"OK","data":{"status":"UP","service":"aiops-server","time":"..."}}

curl.exe http://127.0.0.1:8080/actuator/health
# 仅返回 {"status":"UP"}，不包含详情与环境信息
```

## 6. 启动前端

前端与后端分离启动，开发环境通过 Vite Proxy 把 `/api` 转发到后端 `8080`，无需处理 CORS。

```powershell
Set-Location 'aiops-web'

# 首次安装依赖（Node 22 已验证）
npm install

# 复制环境变量模板并按需修改（模板无任何密钥）
Copy-Item .env.example .env.local

# 开发模式（默认访问 http://127.0.0.1:5173）
npm run dev

# 生产构建（先跑 vue-tsc --noEmit 类型检查，再 vite build）
npm run build
```

> 前端不保存任何密码；JWT 仅存于浏览器 `localStorage`（键 `aiops_token`），请求头走 `Authorization: Bearer <token>`。百炼 API Key、Qdrant 地址等服务端秘密只存在于后端，前端不可见。

### 前端环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `VITE_BACKEND_URL` | `http://127.0.0.1:8080` | Vite dev 代理目标；生产部署时改为后端实际地址 |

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

| 服务 | 端口 | 监听 | 管理方式 |
|---|---|---|---|
| aiops-server | 8080 | 所有网卡（未设置 `server.address`，Spring Boot 默认绑定 `0.0.0.0`） | 本机进程 |
| MySQL | 3306 | 取决于本机安装配置（通常默认 `0.0.0.0`） | **本机安装，非 Compose** |
| Redis | 6379 | 127.0.0.1 | Compose |
| RabbitMQ AMQP | 5672 | 127.0.0.1 | Compose |
| RabbitMQ 管理台 | 15672 | 127.0.0.1 | Compose |
| Qdrant REST | 6333 | 127.0.0.1 | Compose |

> **本机开发安全说明**：后端 `8080` 与 MySQL `3306` 默认监听所有网卡。若开发机处于公司内网 / 公共网络，建议仅本机访问或通过系统防火墙限制来源 IP；对外演示或部署时应置于反向代理 / 防火墙之后，并避免把数据库端口暴露到公网。Redis / RabbitMQ / Qdrant 已显式绑定 `127.0.0.1`，默认不可从外部访问。

## 完整环境变量表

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

> 禁止使用 `docker compose down -v` 清理数据；MySQL 数据在本机实例中，与 Compose 无关。
