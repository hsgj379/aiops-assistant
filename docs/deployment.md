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
- **MySQL 8.0+（推荐 8.0.26）**：应用库不由 Docker Compose 管理
- Docker Desktop（默认仅运行 Qdrant；Redis / RabbitMQ 为可选叠加，需 WSL2）

> 为什么要求 MySQL 8.0+：`diagnosis_results.active_flag` 使用 `STORED` 生成列，
> 并以其建立唯一索引 `uk_diagnosis_alert_active(alert_id, active_flag)`。
> 该唯一约束依赖 MySQL 8 对生成列与 `NULL` 唯一性的处理方式，低版本不保证相同语义。

## 1. 准备本地 MySQL

MySQL 使用本机已安装的实例（`127.0.0.1:3306`），Compose 不接管。

### 1.1 全新环境初始化

首次部署需要建库、建应用账户、导入完整表结构：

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

导入完整表结构（当前为 **13 张表**），回到 PowerShell（项目根目录）执行。PowerShell 不支持 `<` 输入重定向，改用管道：

```powershell
Get-Content -Raw .\aiops-server\src\main\resources\sql\schema.sql | mysql -u aiops -p aiops_assistant

# 校验：应看到 13 张表，且包含 diagnosis_results / incidents / alert_incidents
mysql -u aiops -p -e "USE aiops_assistant; SHOW TABLES;"
mysql -u aiops -p -e "USE aiops_assistant; SHOW CREATE TABLE diagnosis_results\G"
```

> `schema.sql` 使用 `CREATE TABLE IF NOT EXISTS`，面向**全新数据库初始化**，包含当前全部字段、索引与约束。
> 应用启动时 `spring.jpa.hibernate.ddl-auto=validate` 只校验结构，不会自动改表或删表；
> 全新库导入 `schema.sql` 后即可通过校验。

### 1.2 已有环境升级（增量迁移）

`schema.sql` 与迁移脚本的区别：

| 脚本 | 适用场景 | 行为 |
|---|---|---|
| `sql/schema.sql` | **全新**数据库初始化 | 建库 + 建全部 13 张表 |
| `sql/V4__rag_indexing.sql` | 已有库升级到第四阶段 RAG 结构 | 幂等补充 RAG 列 / 索引 / 任务表 |
| `sql/V5__diagnosis_reliability.sql` | 已有库升级到本轮 Diagnosis 可靠性结构 | 幂等补充诊断可靠性列 / 生成列 / 索引 |
| `sql/V6__alerts_incidents_baseline.sql` | 已有库补齐 Stage 6-9 的告警 / 事件基线 | 幂等补充 `alerts` 新列 / 索引，创建 `incidents` / `alert_incidents` |

> 已有旧库**不要**重新导入 `schema.sql` 的旧版本定义，应按版本顺序执行迁移脚本：

```powershell
# 顺序不可颠倒：V4 → V5 → V6
Get-Content -Raw .\aiops-server\src\main\resources\sql\V4__rag_indexing.sql | mysql -u aiops -p aiops_assistant
Get-Content -Raw .\aiops-server\src\main\resources\sql\V5__diagnosis_reliability.sql | mysql -u aiops -p aiops_assistant
Get-Content -Raw .\aiops-server\src\main\resources\sql\V6__alerts_incidents_baseline.sql | mysql -u aiops -p aiops_assistant
```

`V5__diagnosis_reliability.sql` 的特性：

- 要求 **MySQL 8.0+**，脚本开头会校验版本，不满足直接报错退出；
- **可重复执行**：所有列 / 索引都先查 `information_schema`，已存在则跳过；
- **不 DROP 表、不删除历史记录**，仅做增量变更；
- 不假设第一轮 `ALTER` 已执行：缺失的 `claim_token`、`attempts`、`max_attempts`、
  `next_retry_at`、`started_at`、`ended_at`、`error_code` 会自动补齐；
- **迁移前检查重复活跃任务**：若同一 `alert_id` 存在多条 `PENDING/RUNNING` 记录，
  脚本会先输出冲突的 `alert_id / active_count / diagnosis_ids`，然后
  `SIGNAL SQLSTATE '45000'` 终止迁移，不会自动删除或修改任何记录；
- 项目当前**未启用 Flyway / Liquibase**，迁移脚本需按上表顺序**手动执行**。

`V6__alerts_incidents_baseline.sql` 的特性：

- 补齐 `alerts` 的 `fingerprint`、`service`、`creator_id`、`acknowledged_by/at`、
  `resolved_by`、`annotations_json`、`raw_data_json`、`generator_url` 及
  `idx_fingerprint` / `idx_creator_status`；
- 创建 `incidents`、`alert_incidents`（`CREATE TABLE IF NOT EXISTS`）；
- 可重复执行、不 DROP 表、不删除历史记录；
- 历史 `alerts` 行的 `fingerprint` 取默认空串，脚本不修改历史业务数据；
  正常 Alertmanager fingerprint 为非空哈希，不会与历史空值冲突。

> **迁移前请先确认基线**：V5 只负责 `diagnosis_results`，V6 负责 `alerts` / `incidents`。
> 若旧库非常早期（仅 10 张表），必须完整执行 V4 → V5 → V6 后再启动应用，
> 否则 `ddl-auto=validate` 会因缺列 / 缺表失败。
> 建议迁移期间停止应用、先备份数据库，并在副本上演练后再操作生产库。

若迁移失败，按以下顺序排查：

```powershell
# 1) 查看冲突的活跃任务（迁移中止时脚本也会打印）
mysql -u aiops -p -e "USE aiops_assistant;
  SELECT alert_id, COUNT(*) AS active_count, GROUP_CONCAT(id ORDER BY id) AS diagnosis_ids
  FROM diagnosis_results
  WHERE status IN ('PENDING','RUNNING')
  GROUP BY alert_id HAVING COUNT(*) > 1;"

# 2) 确认列是否已补齐
mysql -u aiops -p -e "USE aiops_assistant;
  SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT, EXTRA, GENERATION_EXPRESSION
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='aiops_assistant' AND TABLE_NAME='diagnosis_results'
  ORDER BY ORDINAL_POSITION;"

# 3) 确认索引
mysql -u aiops -p -e "USE aiops_assistant;
  SHOW INDEX FROM diagnosis_results;"

# 4) 确认生成列表达式（应为 PENDING/RUNNING → 1，其余 NULL，STORED）
mysql -u aiops -p -e "USE aiops_assistant;
  SELECT GENERATION_EXPRESSION, EXTRA FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='aiops_assistant' AND TABLE_NAME='diagnosis_results'
    AND COLUMN_NAME='active_flag';"

# 5) 确认 V6 的告警列与事件表
mysql -u aiops -p -e "USE aiops_assistant;
  SHOW COLUMNS FROM alerts LIKE 'fingerprint';
  SHOW COLUMNS FROM alerts LIKE 'creator_id';
  SHOW TABLES LIKE 'incidents';
  SHOW TABLES LIKE 'alert_incidents';"
```

#### Diagnosis 新增字段与索引说明

| 对象 | 说明 |
|---|---|
| `claim_token` | 执行所有权令牌（fencing）；只有持有当前令牌的 Worker 能写回结果 |
| `attempts` / `max_attempts` | 已执行次数 / 最大执行次数（达到后转 `FAILED`） |
| `next_retry_at` | 指数退避后的最早重试时间 |
| `started_at` / `ended_at` | 本次执行开始 / 结束时间 |
| `error_code` | 最近一次失败的错误分类（如 `TIMEOUT`、`MAX_ATTEMPTS`） |
| `active_flag` | `GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING','RUNNING') THEN 1 ELSE NULL END) STORED` |
| `uk_diagnosis_alert_active(alert_id, active_flag)` | 同一 `alert_id` 最多一条 `PENDING/RUNNING`；`SUCCESS/FAILED` 的 `active_flag` 为 `NULL`，可保留多条历史 |
| `idx_status_next_retry(status, next_retry_at)` | 调度器扫描待执行 / 到期重试任务的索引 |
| `idx_alert_status` / `idx_creator` / `idx_created` | 按告警、用户、时间查询历史诊断 |

> `ddl-auto=validate` 只校验结构，不会自动改表或删表。

## 2. 启动 Docker 中间件（Qdrant；Redis / RabbitMQ 可选）

要求：Docker Desktop 已运行、WSL2 已启用。默认编排只启动 Qdrant；Redis / RabbitMQ 为可选预留，需叠加 `docker-compose.optional.yml` 并提供 `RABBITMQ_PASSWORD`。

```powershell
# 默认：仅启动 Qdrant
docker compose up -d
docker compose ps

# 可选：叠加预留编排启动 Redis / RabbitMQ（需先在 .env 填写 RABBITMQ_PASSWORD）
docker compose -f docker-compose.yml -f docker-compose.optional.yml up -d redis rabbitmq
```

- Qdrant：`127.0.0.1:6333`（REST，不开放 gRPC），数据在 `./docker-data/qdrant`
- Redis（可选）：`127.0.0.1:6379`，无密码，数据在 `./docker-data/redis`
- RabbitMQ（可选）：`127.0.0.1:5672`（AMQP）、`127.0.0.1:15672`（管理台），用户 `aiops`，数据在 `./docker-data/rabbitmq`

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
$env:CHAT_MODEL = "qwen4-max"
$env:EMBEDDING_MODEL = "text-embedding-v4"
$env:EMBEDDING_DIMENSION = "1024"
$env:AI_CONNECT_TIMEOUT = "5000"      # 连接超时（毫秒）
$env:AI_TIMEOUT = "60000"             # 读取超时（毫秒）
$env:AI_MAX_OUTPUT_TOKENS = "4000"    # 单次最大输出 Token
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

curl.exe http://127.0.0.1:8080/actuator/prometheus
# Prometheus 文本格式指标端点（Micrometer 注册表，匿名放行）；仅暴露 health/info/prometheus，未配置服务端抓取规则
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

## 7. Webhook 接入安全配置

Alertmanager 告警入口：`POST /api/webhook/alertmanager`。

### 7.1 签名密钥

| 配置项 | 环境变量 | 默认值 | 说明 |
|---|---|---|---|
| `aiops.webhook.secret` | `WEBHOOK_SECRET` | 空 | HMAC-SHA256 签名密钥；为空或空白时端点**拒绝所有请求**（fail-closed） |

```powershell
# 生成随机密钥（PowerShell）
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:WEBHOOK_SECRET = [Convert]::ToBase64String($bytes)
```

### 7.2 签名格式

- 请求头：`X-Signature`
- 算法：`HMAC-SHA256(rawRequestBody, WEBHOOK_SECRET)`
- 格式：`sha256=<64 位小写十六进制>`，例如
  `X-Signature: sha256=9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08`
- 服务端对原始请求字节验签，并使用常量时间比较（`MessageDigest.isEqual`）；
- 大小写兼容：签名前缀与十六进制部分会归一化为小写；格式不合法直接拒绝。

### 7.3 请求体大小限制

| 配置项 | 环境变量 | 默认值 | 说明 |
|---|---|---|---|
| `aiops.webhook.max-body-bytes` | `WEBHOOK_MAX_BODY_BYTES` | `1048576`（1 MB） | 单个 Webhook 请求体上限 |

- 超过上限返回 **HTTP 413**，不进入业务处理；
- 优先检查 `Content-Length`，超限时**不读取请求体**；
- 对缺失 / 伪造 `Content-Length` 的请求，使用受限输入流兜底，读取超限同样返回 413；
- 仅作用于 `/api/webhook/` 路径，不影响其他接口。

反向代理（Nginx / API 网关 / 云负载均衡）建议同步配置请求体上限，避免大请求先到达应用层：

```nginx
# Nginx 示例：与 aiops.webhook.max-body-bytes 保持一致
client_max_body_size 1m;
```

## 8. Diagnosis 任务恢复机制

诊断任务**持久化在 MySQL 的 `diagnosis_results` 表中**，不依赖内存队列；应用重启后仍可恢复。

### 8.1 任务状态

| 状态 | 含义 |
|---|---|
| `PENDING` | 已创建，等待调度 / 重试 |
| `RUNNING` | 已被某个 Worker 领取并正在执行 |
| `SUCCESS` | 诊断成功，结果已持久化 |
| `FAILED` | 达到最大次数或不可重试错误，终态失败 |

> 同一 `alert_id` 最多存在一条 `PENDING/RUNNING`（由 `uk_diagnosis_alert_active` 保证）；
> `SUCCESS/FAILED` 为历史记录，可保留多条。

### 8.2 执行所有权（claim_token）

- 执行前通过条件 `UPDATE ... WHERE status='PENDING' AND attempts < max_attempts AND (next_retry_at IS NULL OR next_retry_at <= NOW())`
  原子领取，状态转 `RUNNING`、`attempts+1`，并写入新的 `claim_token`；
- 所有结果写回（成功 / 可重试失败 / 终态失败）都带
  `WHERE status='RUNNING' AND claim_token=:token` 条件；
- 令牌失效（任务被超时重置或被其他 Worker 重新领取）时，旧 Worker 的写回影响 0 行，结果被丢弃，不会覆盖新状态。

### 8.3 最大重试次数与退避

| 配置项 | 环境变量 | 默认值 |
|---|---|---|
| `aiops.diagnosis.max-attempts` | `AI_DIAGNOSIS_MAX_ATTEMPTS` | `3` |
| `aiops.diagnosis.retry-backoff-base-ms` | `AI_DIAGNOSIS_BACKOFF_MS` | `30000` |
| `aiops.diagnosis.run-timeout-ms` | `AI_DIAGNOSIS_RUN_TIMEOUT_MS` | `300000` |
| `aiops.diagnosis.recovery-scan-ms` | `AI_DIAGNOSIS_RECOVERY_MS` | `3000` |

- 可重试错误（超时、连接失败、429、5xx 等）按指数退避回到 `PENDING`，并写入 `next_retry_at`；
- `attempts >= max_attempts` 后不再领取，收敛为 `FAILED`（`error_code=MAX_ATTEMPTS`）。

### 8.4 Scheduler 超时恢复

`DiagnosisResultRecoveryScheduler` 每 3 秒（可通过 `AI_DIAGNOSIS_RECOVERY_MS` 调整）执行：

1. 扫描到达重试时间的 `PENDING` 任务，提交统一执行入口；
2. 扫描 `updated_at` 超过 `run-timeout-ms` 的 `RUNNING` 任务：
   - `attempts < max_attempts` → 重置为 `PENDING`，旧 `claim_token` 失效，设置退避时间；
   - `attempts >= max_attempts` → 直接置为 `FAILED`（`error_code=MAX_ATTEMPTS`）。

### 8.5 RabbitMQ 当前是否参与 Diagnosis

**当前代码事实：Diagnosis 执行不经过 RabbitMQ。**

- `spring-boot-starter-amqp` 依赖已从 pom 移除，RabbitMQ 仅在 `docker-compose.optional.yml` 可选预留，业务代码**未使用**；
- 诊断任务通过 MySQL 持久化 + 应用内异步线程池（`diagnosisExecutor`）+ Scheduler 补偿扫描执行；
- 事件 `AlertFiringEvent` 仅用于**事务提交后唤醒**，即使事件丢失，DB 中的 `PENDING` 任务也会被 Scheduler 兜底恢复；
- 因此 RabbitMQ 的可用性**不影响**诊断任务的创建与恢复。

> 未来若引入 RabbitMQ 异步调度，应以届时实际代码为准再更新本文，不要提前把规划写成已实现。

## 9. 测试与集成测试

### 9.1 默认单元测试

```powershell
Set-Location aiops-server
mvn -B -ntp test
```

- 默认 `mvn test` 执行 **183 个单元测试**（27 个测试报告，JUnit 5 + Mockito / WebMvc 切片，不连接真实 MySQL / 不调用 DashScope）；
- 集成测试类命名为 `*IT`，**不在** Surefire 默认包含规则内，因此不会随 `mvn test` 执行。

### 9.2 真实 MySQL 集成测试

当前共 **28 个集成用例**：

- `DiagnosisReliabilityMySqlIT` **10 个**：并发领取、并发创建、事务一致性、fencing、`maxAttempts` 闭环；
- `UpgradeAcceptanceMySqlIT` **18 个**：CORS、越权防护、Webhook、Incident 幂等与重开，以及匿名 `/actuator/prometheus` 的真实 HTTP 200 / 文本指标抓取。

运行要求：

1. **独立的 MySQL 8 实例**（推荐一次性 Docker 容器 + 独立库，如 `aiops_it`）；
2. **禁止**连接开发库或生产库：测试会重建、清空并销毁测试表；
3. 测试使用 `ddl-auto=create-drop` 自建表结构，并自行补齐生产库的 `active_flag` 生成列与唯一索引。

```powershell
Set-Location aiops-server

$env:IT_MYSQL_URL      = "jdbc:mysql://127.0.0.1:33306/aiops_it?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
$env:IT_MYSQL_USERNAME = "it_user"
$env:IT_MYSQL_PASSWORD = "it_pass"

# failsafe 执行两个 *IT，并同时运行全部单元测试与 JaCoCo 门禁
mvn -B -ntp clean verify
```

也可使用系统属性代替环境变量：

```powershell
mvn -B -ntp clean verify `
    "-Dit.mysql.url=jdbc:mysql://127.0.0.1:33306/aiops_it?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai" `
    "-Dit.mysql.username=it_user" "-Dit.mysql.password=it_pass"
```

> 缺少 `it.mysql.url` / `IT_MYSQL_URL` 时，测试会主动抛出
> `IllegalStateException` 并拒绝运行，避免误连开发数据库。

**为什么没有使用 Testcontainers**：项目为 JDK 8，可用的最后一个 Testcontainers 版本是 `1.19.8`，
其内置 docker-java 协商的 Docker API 版本（v1.32）与当前本机 Docker（29.x，要求 API v1.44+）不兼容，
`_ping` 返回 400。升级 Testcontainers 需要 JDK 11+，与当前技术栈冲突。
因此集成测试改为**外部一次性 MySQL 8 容器 + 显式注入连接参数**，同样保证隔离与可重复。

## Profile 切换说明

| Profile | 适用场景 | MySQL | Redis / RabbitMQ（可选预留，业务 0 引用） |
|---|---|---|---|
| `local`（默认） | Windows 本机 `mvn spring-boot:run` | `127.0.0.1:3306` | `127.0.0.1:6379` / `127.0.0.1:5672`（yml 占位，未启用） |
| `docker` | 后端自身也运行在容器内 | `host.docker.internal:3306`（访问宿主机 MySQL） | `redis:6379` / `rabbitmq:5672`（可选 Compose 服务名） |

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
| Redis | 6379 | 127.0.0.1 | 可选 Compose（`docker-compose.optional.yml`），业务未接入 |
| RabbitMQ AMQP | 5672 | 127.0.0.1 | 可选 Compose（同上），业务未接入 |
| RabbitMQ 管理台 | 15672 | 127.0.0.1 | 可选 Compose（同上），业务未接入 |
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
| `REDIS_HOST` | 127.0.0.1 | redis | Redis 主机；可选预留变量，无业务代码引用 |
| `REDIS_PORT` | 6379 | 6379 | Redis 端口；可选预留 |
| `REDIS_PASSWORD` | （空） | （空） | Redis 密码；可选预留，未启用认证时留空 |
| `RABBITMQ_HOST` | 127.0.0.1 | rabbitmq | RabbitMQ 主机；可选预留变量，无业务代码引用 |
| `RABBITMQ_PORT` | 5672 | 5672 | AMQP 端口；可选预留 |
| `RABBITMQ_USER` | aiops | aiops | RabbitMQ 用户；可选预留 |
| `RABBITMQ_PASSWORD` | （空） | （空） | RabbitMQ 密码；仅叠加 `docker-compose.optional.yml` 时必填 |
| `JWT_SECRET` | （空，必填） | （空，必填） | JWT HS256 签名密钥，Base64 编码且解码后 ≥32 字节；缺失时启动失败 |
| `JWT_EXPIRE_HOURS` | 24 | 24 | Token 有效期（小时） |
| `AI_BASE_URL` | DashScope 兼容端点 | 同左 | Chat 与 Embedding 的 OpenAI 兼容 Base URL |
| `DASHSCOPE_API_KEY` | （空） | （空） | 百炼 API Key；`AI_API_KEY` 为兼容回退变量 |
| `CHAT_MODEL` | qwen4-max | qwen4-max | Chat 模型；`AI_MODEL` 为兼容回退变量 |
| `EMBEDDING_MODEL` | text-embedding-v4 | 同左 | Embedding 模型，不能与 Chat 模型混用 |
| `EMBEDDING_DIMENSION` | 1024 | 1024 | 同时约束 Embedding 与 Qdrant 维度 |
| `EMBEDDING_BATCH_SIZE` | 10 | 10 | v4 单批最多 10 条 |
| `AI_CONNECT_TIMEOUT` | 5000 | 5000 | 连接超时（毫秒） |
| `AI_TIMEOUT` | 60000 | 60000 | 读取超时；`AI_READ_TIMEOUT` 为兼容回退变量 |
| `AI_MAX_OUTPUT_TOKENS` | 4000 | 4000 | 单次请求最大输出 Token |
| `WEBHOOK_SECRET` | （空，必填） | （空，必填） | Alertmanager Webhook HMAC-SHA256 密钥；为空时端点拒绝所有请求 |
| `WEBHOOK_MAX_BODY_BYTES` | 1048576 | 1048576 | Webhook 请求体上限（1 MB），超限返回 413 |
| `WEBHOOK_CORRELATION_MINUTES` | 5 | 5 | 告警关联事件的时间窗口（分钟） |
| `CORS_ALLOWED_ORIGIN_PATTERNS` | `http://localhost:*,http://127.0.0.1:*` | 同左 | 允许携带凭证跨域的来源（逗号分隔，支持通配）；部署自定义域名时显式配置，禁止 `*` |
| `AI_DIAGNOSIS_MAX_ATTEMPTS` | 3 | 3 | 单个诊断任务最大执行次数 |
| `AI_DIAGNOSIS_RECOVERY_MS` | 3000 | 3000 | 诊断恢复调度器扫描间隔（毫秒） |
| `AI_DIAGNOSIS_RUN_TIMEOUT_MS` | 300000 | 300000 | RUNNING 任务判定超时的时长（毫秒） |
| `AI_DIAGNOSIS_BACKOFF_MS` | 30000 | 30000 | 诊断重试指数退避基础间隔（毫秒） |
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
| `RABBITMQ_USER` | RabbitMQ 用户，默认 aiops；仅可选预留编排使用 |
| `RABBITMQ_PASSWORD` | **仅叠加 `docker-compose.optional.yml` 时必填**，缺失时该可选编排报错；默认路径不读取 |

> 禁止使用 `docker compose down -v` 清理数据；MySQL 数据在本机实例中，与 Compose 无关。
