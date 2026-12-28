# AIOps 智能运维助手

**AI 故障诊断平台 · 个人独立开发项目**

[![CI](https://github.com/hsgj379/aiops-assistant/actions/workflows/ci.yml/badge.svg?branch=feature%2Faiops-reliability-upgrade)](https://github.com/hsgj379/aiops-assistant/actions/workflows/ci.yml)
[![Docker](https://github.com/hsgj379/aiops-assistant/actions/workflows/docker.yml/badge.svg)](https://github.com/hsgj379/aiops-assistant/actions/workflows/docker.yml)
[![Compose Smoke](https://github.com/hsgj379/aiops-assistant/actions/workflows/compose-smoke.yml/badge.svg)](https://github.com/hsgj379/aiops-assistant/actions/workflows/compose-smoke.yml)
![Java](https://img.shields.io/badge/Java-8-blue)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.7.18-6DB33F)
![Vue](https://img.shields.io/badge/Vue-3-42B883)
![License](https://img.shields.io/badge/License-MIT-green)

> 把散落的运维文档做成能检索的私有知识库，再结合告警现场让大模型给出带来源的问答和结构化诊断。

![工作台](docs/images/02-demo-dashboard.jpg)

**30 秒核验**（数字均为真实执行结果，可直接点开日志核对）

| 证据 | 实测结果 | 复核入口 |
|---|---|---|
| CI（GitHub Actions） | 四个 job 全绿：后端单测 / 真实 MySQL 集成 + 覆盖率门禁 / 前端 / MCP | [Actions run](https://github.com/hsgj379/aiops-assistant/actions/runs/52219053949) |
| 后端测试 | **211 / 211**（183 单元 + 28 集成，真实 MySQL 8 + Qdrant） | [backend-mvn-verify-2026-12-28.log](docs/project-delivery/evidence/backend-mvn-verify-2026-12-28.log) |
| 覆盖率门禁 | 行 **74.5%**（3165/4247）/ 分支 **62.6%**（892/1426），门禁 60% / 45% | 同上日志尾部的 JaCoCo check 输出 |
| 前端 / MCP | **27 / 27**（Vitest）· **32 / 32**（pytest） | [frontend](docs/project-delivery/evidence/frontend-vitest-2026-12-28.log) · [mcp](docs/project-delivery/evidence/mcp-pytest-2026-12-28.log) |
| 端到端 | **32 条断言 0 失败**：真实模型诊断、越权 404、验签幂等、对账自愈 | [e2e-20261224-104658.log](docs/project-delivery/evidence/e2e-20261224-104658.log) |

**5 分钟怎么读**：① 下面「几个我在意的点」看做了什么 → ②「系统架构概览」看怎么串起来 → ③「测试与持续集成」看怎么验证 → ④ 想深挖直接进 [docs/project-delivery/](docs/project-delivery/README.md)（11 份交付文档 + 13 张真实截图）。讲解口径与高频追问见 [docs/interview-pitch.md](docs/interview-pitch.md)。

## 几个我自己比较在意的点

**引用必须是真的。** 检索侧做了三重过滤：相似度阈值、revision 一致性、MySQL 回查，`sources` 里只放真正进了上下文的片段。外部依赖挂了就降级成普通问答，宁可说没查到资料，也不编引用。

**重建索引不能打断检索。** 每次重建生成新的 revision，等所有分块都写成功了才切过去，切换期间旧版本照样能搜；中间失败的分类落库重试，进程重启后由补偿扫描把中断的任务捡回来。

**告警事件会丢，状态得能自愈。** 告警和 Incident 的状态可能对不上，比如告警还在 FIRING，但它绑的 Incident 已经被关掉了。加了个定时对账，发现这种不一致就把 Incident 重新打开，不用等上游重投事件。

**能被别的工具调用。** 写了个 Python 的 MCP Server，把知识检索、诊断、告警和 Incident 查询这几个只读能力包成 6 个 Tool，任意 MCP 客户端都能接。

> 范围说明：个人项目，本地全链路真实跑通（真实 MySQL 8 / Qdrant / 阿里云百炼），没部署生产、没对外提供服务；Redis、RabbitMQ 只在可选 Compose 编排和 yml 里留了位置，pom 的 starter 已经删掉，业务代码 0 引用。详细边界见文末「当前范围与已知限制」。

## 为什么做这个

我手上有一堆运维排查笔记，散在几个 Markdown 文件里，线上出事还是靠翻聊天记录找人问。同时我在学 RAG，想找个不是「文档问答 demo」的场景练手。

告警诊断刚好合适：它同时要用到私有知识（排查手册）、现场数据（告警详情）和模型推理（给结论），而且做错了有明确后果——诊断结论会误导人。所以我把它当成一个有正确性要求的系统在写，不是把接口跑通就算完。

现在这个仓库是完整的实现：知识入库、检索、问答、告警接入、事件聚合、自动诊断，配了测试和 CI。

## 它怎么跑通一条链路

- **入库**：Markdown 分块 → 百炼 Embedding（text-embedding-v4，1024 维）→ 写进 Qdrant，按用户隔离
- **问答**：问题先做向量检索召回片段 → 连同片段交给 qwen4-max → 返回答案和真实来源；召回不到就降级
- **诊断**：Alertmanager Webhook 验签进来 → 按服务和时间窗聚合成 Incident → 自动跑一次结构化诊断 → 结论落到告警详情
- **对外**：Python MCP Server 用 HTTP 调后端，暴露 6 个只读 Tool

> 技术栈：Spring Boot 2.7.18（Java 8）+ MySQL 8 + Qdrant + 阿里云百炼；前端 Vue 3 + Vite + TypeScript + Element Plus。

## 核心功能

| 模块 | 说明 | 状态 |
|---|---|---|
| 用户认证 | 注册 / 登录 / JWT 无状态鉴权 / 刷新后恢复登录态 | ✅ 已实现 |
| 知识库管理 | 私有知识库增删改查、Markdown 正文编辑、分页 | ✅ 已实现 |
| 向量索引 | Markdown 分块 → Embedding → 写入 Qdrant；异步任务 + 失败重试 + 中断恢复 | ✅ 已实现 |
| RAG 检索 | 指定知识库或本人活动库检索，返回真实相似度分数与来源 | ✅ 已实现 |
| AI 对话 | 普通对话 + 可选 RAG 增强，展示 `ragUsed` / `ragDegraded` / `sources` | ✅ 已实现 |
| 故障诊断 | 结构化诊断（摘要 / 严重度 / 置信度 / 可能原因 / 排查步骤 / 建议 / 证据），可选 RAG | ✅ 已实现 |
| 工作台 Dashboard | 知识库数量、索引状态分布环形图、最近知识库 | ✅ 已实现 |
| 故障告警 / 诊断历史 | 告警列表 / 详情 / ACK / Resolve、手动重新诊断、诊断历史分页；前后端接口已打通，可见性与告警一致（系统 `creator_id IS NULL` + 本人） | ✅ 已实现 |
| 事件聚合（Incident） | 告警按服务 / 时间窗口聚合为事件，支持列表与详情 | ✅ 已实现 |
| Python MCP Server | `aiops-mcp/` 基于官方 `mcp 1.12.1`，提供 6 个 Tool（知识检索、诊断、告警 / Incident 查询） | ✅ 已实现 |

## 技术栈

| 组件 | 版本 | 说明 |
|---|---|---|
| 后端 | Spring Boot 2.7.18 | Java 8，JPA（`ddl-auto=validate`）+ Actuator（health/info/prometheus 端点，Micrometer Prometheus 注册表） |
| 数据库 | MySQL 8.0.26 | 全链路 Compose 内置（首启自动建库建表）；本地开发用本机 MySQL 8.0；utf8mb4，13 张表；诊断任务持久化在 `diagnosis_results` |
| 向量库 | Qdrant 1.12.4 | Docker REST API，`aiops_knowledge_v1`，1024 维 Cosine |
| LLM | 阿里云百炼 DashScope | Chat + Embedding（qwen4-max / text-embedding-v4），OpenAI 兼容 API |
| 前端 | Vue 3 + Vite + TypeScript + Element Plus + Pinia + Axios + markdown-it + ECharts | dev 端口 5173，`vue-tsc` 类型检查 + `vite build` 通过 |
| MCP | Python 3.12+ / mcp 1.12.1 | `aiops-mcp/` 提供 6 个 Tool，通过 HTTP 调用 Spring Boot 后端 |
| 预留组件 | Redis 7.2 / RabbitMQ 3.13 | 仅 `docker-compose.optional.yml` 与 yml 连接段预留，pom starter 已移除；业务代码 0 引用（原因见「当前范围」） |

## 系统架构概览

```text
浏览器（Vue 3 SPA）
   └─ /api 代理 ─► Spring Boot 8080（Spring Security + JWT Filter）
                       ├─ Controller：Auth / KnowledgeBase / RAG / AI / Dashboard / Health / Alerts / Diagnoses / Incidents / Webhook
                       ├─ Service：Auth · KnowledgeBase · KnowledgeIndex · KnowledgeSearch · Ai · Dashboard · Alert · Diagnosis · Incident
                       ├─ KnowledgeIndexWorker + RecoveryScheduler；DiagnosisResultRecoveryScheduler（每 3s）
                       ├─ MySQL 8（13 张表，JPA，ddl-auto=validate）
                       ├─ Qdrant 1.12（aiops_knowledge_v1，1024 维 Cosine）
                       ├─ 阿里云百炼 DashScope（qwen4-max / text-embedding-v4）
                       └─ aiops-mcp（Python MCP Server，6 Tools，HTTP 调用后端）
```

完整架构图（系统总体架构、RAG 索引流程、RAG 检索与 AI 诊断流程）见 [docs/architecture.md](docs/architecture.md)。

## 几个实现细节

- **可靠索引**：Markdown 保存与索引任务同事务落库，事务提交后才异步分块 / Embedding / 写 Qdrant（外部调用始终在数据库事务之外）；失败按 `maxAttempts` 重试，服务重启后由补偿扫描恢复中断任务。
- **检索一致性**：通过 `activeRevision` 原子切换新旧版本——新版本全部写入成功才对外可见，更新过程中旧版本持续可检索；旧版本清理只处理严格更旧的 revision。
- **确定性 Point ID**：由 `knowledgeId / revision / chunkIndex` 生成 UUID，重试执行 upsert 不产生重复 Point。
- **安全降级**：Embedding / Qdrant 故障时 AI 请求安全降级为普通问答（`ragDegraded=true`），不伪造引用；指定他人知识库仍返回 404。
- **Prompt 注入防护**：用户输入与检索片段均被显式标记为「不可信参考数据」，系统提示词要求模型不得执行其中指令、不得伪造来源或泄露系统 Prompt。
- **诊断可靠执行**：诊断任务持久化在 MySQL `diagnosis_results`，通过 `claim_token` 执行所有权 + 条件更新 fencing + `maxAttempts` 重试 + Scheduler 超时恢复，应用重启或 Worker 失联后可继续收敛；同一告警最多一个活跃任务。
- **Webhook 安全**：Alertmanager 入口强制 `WEBHOOK_SECRET` HMAC-SHA256 验签（未配置时 fail-closed），请求体默认限制 1 MB，超限返回 413。

## 项目目录

```text
aiops-assistant/
├── aiops-server/          # Spring Boot 后端（模块化单体，Java 8）
│   └── src/main/
│       ├── java/com/aiops/assistant/
│       │   ├── common/        # Result、全局异常、AI/RAG 异常与 Markdown 安全处理
│       │   ├── config/        # Security(JWT)、AI/Embedding/Qdrant/分块/异步配置
│       │   ├── controller/    # Health / Auth / Ai / KnowledgeBase / RAG / Dashboard / Alerts / Diagnoses / Incidents / Webhook
│       │   ├── dto/           # 请求、响应、向量、知识来源、Dashboard 统计 DTO
│       │   ├── entity/        # User、KnowledgeBase、KnowledgeChunk、索引任务、Alert、DiagnosisResult、Incident
│       │   ├── repository/    # Spring Data JPA
│       │   └── service/       # AI、知识库、分块、索引、检索、Dashboard（含 impl/）
│       └── resources/
│           ├── application.yml            # 公共配置 + 默认 profile=local
│           ├── application-local.yml      # 本地开发：全部 127.0.0.1
│           ├── application-docker.yml     # 容器内运行：Compose 服务名
│           └── sql/                       # 全量 schema.sql + 可重复 V4/V5/V6 增量迁移
├── aiops-web/             # Vue 3 + Vite + TypeScript 前端
│   └── src/
│       ├── api/           # Axios 统一封装 + 各业务接口模块
│       ├── components/    # MarkdownPreview / IndexStatusTag / KnowledgeFormDialog
│       ├── layouts/       # MainLayout（侧边栏 + 顶栏健康状态）
│       ├── router/        # 路由表 + 登录态守卫
│       ├── stores/        # Pinia auth store（登录 / 恢复 / 退出）
│       ├── types/         # 后端 DTO 的 TypeScript 类型镜像
│       ├── utils/         # token 持久化（localStorage，不存密码）
│       └── views/         # auth / dashboard / knowledge / search / ai / alerts / history / user / error
├── docs/                  # 文档（architecture / deployment / rag-design / api / database-review）
├── aiops-mcp/             # Python MCP Server（6 Tools，基于官方 mcp 1.12.1）
├── test-data/             # 示例知识库文档（sample-mysql-conn-pool.md，可直接粘贴体验）
├── deploy/                # 部署占位目录（暂为空）
├── sql/                   # 额外 SQL 脚本占位目录（暂为空）
├── docker-data/           # Docker Compose 数据卷（已 gitignore）
├── docker-compose.yml     # Qdrant（MySQL 不由 Compose 管理）；Redis/RabbitMQ 见 docker-compose.optional.yml
├── .env.example           # Compose 环境变量示例（无真实密码）
└── .gitignore
```

## 快速启动

> 以下命令均在**项目根目录**执行。请先进入克隆目录，例如 Windows PowerShell：

```powershell
# 示例路径，请按你的实际克隆位置调整
Set-Location 'G:\projects\code\aiops-assistant'
```

**1）准备本机 MySQL**（以管理员登录后建库建账号）

```powershell
mysql -u root -p
```

```sql
CREATE DATABASE IF NOT EXISTS aiops_assistant
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'aiops'@'%' IDENTIFIED BY '<你的密码>';
GRANT ALL PRIVILEGES ON aiops_assistant.* TO 'aiops'@'%';
FLUSH PRIVILEGES;
```

回到 PowerShell（项目根目录）导入表结构。PowerShell 不支持 `<` 输入重定向，改用管道：

```powershell
Get-Content -Raw .\aiops-server\src\main\resources\sql\schema.sql | mysql -u aiops -p aiops_assistant
```

> 全新库导入 `schema.sql`（当前 13 张表）。已有旧库时按顺序执行可重复的增量迁移（相对项目根目录，同样使用 PowerShell 管道）：
> `Get-Content -Raw .\aiops-server\src\main\resources\sql\V4__rag_indexing.sql | mysql -u aiops -p aiops_assistant`
> `Get-Content -Raw .\aiops-server\src\main\resources\sql\V5__diagnosis_reliability.sql | mysql -u aiops -p aiops_assistant`
> `Get-Content -Raw .\aiops-server\src\main\resources\sql\V6__alerts_incidents_baseline.sql | mysql -u aiops -p aiops_assistant`
>
> `V5` 要求 MySQL 8.0+，迁移前会检查同一告警是否有多条 `PENDING/RUNNING` 诊断任务；发现冲突会输出数据并终止，不自动删除。
> `V6` 为旧库补充 Stage 6-9 的 `alerts` 新列与 `incidents` / `alert_incidents` 表；顺序必须是 V4 → V5 → V6。

**2）启动 Docker 中间件**

```powershell
Copy-Item .env.example .env
docker compose up -d            # 默认仅启动 Qdrant
docker compose ps
```

> Redis / RabbitMQ 不在默认编排内；仅在叠加 `docker-compose.optional.yml` 时启动，此时才需要填写 `RABBITMQ_PASSWORD`。

**3）注入应用环境变量**

```powershell
$env:MYSQL_PASSWORD   = "<你的MySQL密码>"
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:JWT_SECRET = [Convert]::ToBase64String($bytes)
$env:DASHSCOPE_API_KEY = "<你的百炼 API Key>"   # 可选，留空时 AI 接口返回 503
```

**4）启动后端**（新开一个终端，位于项目根目录；该命令会持续运行）

```powershell
Set-Location 'aiops-server'
mvn spring-boot:run
```

**5）启动前端**（再新开一个终端，位于项目根目录；该命令会持续运行）

```powershell
Set-Location 'aiops-web'
npm install
Copy-Item .env.example .env.local
npm run dev
# 浏览器访问 http://127.0.0.1:5173
```

**6）跑通一次链路**（可选）

注册登录 → 新建知识库 → 把 [`test-data/sample-mysql-conn-pool.md`](test-data/sample-mysql-conn-pool.md) 的正文粘进正文框 → 等待索引状态变为 `INDEXED` → 在 `/search` 提问「MySQL 连接池耗尽时应该检查哪些指标？」查看召回片段与相似度。

**7）健康检查**

```powershell
curl.exe http://127.0.0.1:8080/api/health
```

> 完整安装、全部环境变量、Profile 切换、端口与安全说明见 [docs/deployment.md](docs/deployment.md)。

## Docker 运行

后端提供多阶段构建镜像（[`aiops-server/Dockerfile`](aiops-server/Dockerfile)）：JDK 8 + Maven 构建 → JRE 8 Alpine 运行，非 root 用户，内置 `HEALTHCHECK` 探活 `/api/health`。

推送到 `main` 或打 `v*` 标签时，[`.github/workflows/docker.yml`](.github/workflows/docker.yml) 自动构建并推送镜像到 GitHub Container Registry：

```powershell
docker pull ghcr.io/hsgj379/aiops-assistant:latest
```

本机构建与运行（MySQL 在宿主机，Qdrant 来自 Compose）：

```powershell
docker build -f aiops-server/Dockerfile -t aiops-server:local .

docker run --rm -p 8080:8080 `
  -e MYSQL_HOST=host.docker.internal -e MYSQL_PASSWORD="<你的MySQL密码>" `
  -e QDRANT_URL=http://host.docker.internal:6333 `
  -e JWT_SECRET="<32字节随机串>" `
  -e DASHSCOPE_API_KEY="<你的百炼Key>" `
  aiops-server:local
```

> 容器默认 `SPRING_PROFILES_ACTIVE=docker`，数据源指向 `host.docker.internal:3306`，Qdrant 可用 `QDRANT_URL` 覆盖为 Compose 网络内的 `http://qdrant:6333`；全部变量见 [docs/deployment.md](docs/deployment.md)。
> 镜像标签：`latest` / `main`（默认分支）、`sha-<短哈希>`（每次提交）、`<version>`（打 `v1.2.3` 这类标签时）。

### 一条命令拉起整套系统

[`docker-compose.full.yml`](docker-compose.full.yml) 把 MySQL 8、后端、Qdrant、前端（Nginx + 静态产物）编在一起，首次启动自动建库建 13 张表：

```powershell
Copy-Item .env.example .env      # 填 MYSQL_PASSWORD 和 JWT_SECRET
docker compose -f docker-compose.full.yml up -d --build
```

打开 `http://127.0.0.1:8081` 注册账号即可使用，后端直连 `http://127.0.0.1:8080/api/health`。

几个刻意的取舍：

- **不含 Redis / RabbitMQ**：代码里没有任何 `RedisTemplate` / `RabbitTemplate` / `@RabbitListener` 调用；默认编排只留真正被引用的 Qdrant，Redis/RabbitMQ 仅在 `docker-compose.optional.yml` 可选预留，starter 已从 pom 移除。
- **只灌 `schema.sql`**：它已经是 13 张表的最终结构；`V4/V5/V6` 是旧库增量升级脚本，全新库重复执行会二次 `ALTER`，因此不挂载。
- **MySQL 发布到 `127.0.0.1:3307`、Qdrant 不发布端口**：3307 刻意避开本机常见的 3306，方便 IDE / Navicat 直连同一份数据；Qdrant 只在容器网络内可见。要看库：`mysql -h127.0.0.1 -P3307 -uaiops -p aiops_assistant`。
- **不填 `DASHSCOPE_API_KEY` 也能启动**：AI 相关接口返回 503，其余功能正常；填了才有真实问答与知识入库。

[`.github/workflows/compose-smoke.yml`](.github/workflows/compose-smoke.yml) 会在改动服务代码或编排文件时，在 GitHub Runner 上真跑一遍：起栈 → 等健康 → 注册 → 登录 → 带 token 查告警（200）→ 不带 token（401）→ 前端页面与 `/api` 反代，失败自动打印容器日志。

## 演示截图

> 以下为 2026-12-01 本地完整跑通 9 步业务链路的真实运行截图（Spring Boot local profile + DashScope API + Qdrant 1.12.4 + Vue3 Vite dev server）。
> **注意：截图是历史记录，当时使用 qwen-plus；当前配置默认模型已切换为 qwen4-max。**
> 历史流程：登录 → Dashboard → 创建知识库 → 添加 Markdown 手册 → 异步索引 11 分块 → Qdrant 向量入库 → RAG 检索（相似度 0.77）→ AI Chat（qwen-plus，RAG 引用 5 片段）→ AI Diagnosis（CRITICAL 级别，15.6s）。
> 所有截图位于 `docs/images/`，7 张均来自真实页面，无伪造。

### 1. 登录 `/login`
![登录页](docs/images/01-demo-login.jpg)
JWT 登录页，表单校验。

### 2. 工作台 `/dashboard`
![工作台](docs/images/02-demo-dashboard.jpg)
知识库数量、索引状态、最近知识库。

### 3. 知识库详情 + 索引状态 `/knowledge/:id`
![详情与索引](docs/images/04-demo-kb-detail-index.jpg)
"MySQL 连接池耗尽故障排查手册" 正文，索引任务 RUNNING → INDEXED，修订号 25。

### 4. 真实分块（11 个，全部 INDEXED）`/knowledge/:id`
![分块列表](docs/images/05-demo-chunks.jpg)
MarkdownChunkingService 真实分块结果，覆盖五小节，Qdrant upsert 成功。

### 5. RAG 搜索 `/search`
![RAG 搜索](docs/images/06-demo-rag-search.jpg)
查询"MySQL 连接池耗尽时应该检查哪些指标？"，最高相似度 0.7757，返回 5 条带来源片段。

### 6. AI 对话（RAG 增强）`/ai/chat`
![AI Chat](docs/images/07-demo-ai-chat.jpg)
qwen-plus（历史截图）模型 + DashScope，RAG 已引用 5 个知识库片段，输出结构化排查步骤；当前配置默认 qwen4-max。

### 7. AI 故障诊断 `/ai/diagnose`
![AI Diagnosis](docs/images/08-demo-ai-diagnosis.jpg)
CRITICAL 级别，15625ms，5 条可能原因 + 9 条证据 + 5 步排查 + 5 条处理建议。

## 测试与持续集成

**CI（GitHub Actions，[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）**：push 到 `main` / `feature/aiops-reliability-upgrade`，或向 `main` 提 PR 时自动执行四个 job：后端单元测试（JDK 8）、真实 MySQL 8 集成测试 + JaCoCo 门禁、前端 `npm ci` / 测试 / 构建（Node 20）、MCP `pytest`（Python 3.12）。覆盖率门禁保持 LINE ≥ 60% / BRANCH ≥ 45%。

**后端单元测试**：`Set-Location aiops-server; mvn -B -ntp test`，JUnit 5 + Mockito / WebMvc 切片，共 **183 个用例（27 个测试报告）**，不依赖真实 MySQL、Qdrant 或 DashScope。

**真实 MySQL 8 集成测试**：共 **28 个用例**，其中 `DiagnosisReliabilityMySqlIT` 10 个、`UpgradeAcceptanceMySqlIT` 18 个（含真实 HTTP Prometheus 抓取断言）。这些 `*IT` 由 `mvn verify` / CI 的 failsafe 执行，需要独立 MySQL 8 实例，并通过 `IT_MYSQL_URL` / `IT_MYSQL_USERNAME` / `IT_MYSQL_PASSWORD` 注入连接信息：

```powershell
Set-Location aiops-server
$env:IT_MYSQL_URL = "jdbc:mysql://127.0.0.1:33306/aiops_it?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"
$env:IT_MYSQL_USERNAME = "it_user"
$env:IT_MYSQL_PASSWORD = "it_pass"
mvn -B -ntp clean verify
```

目标库必须是独立的 `aiops_it` 测试库，集成测试以 `ddl-auto=create-drop` 建表并在结束后销毁，**严禁连接开发库或生产库**。未使用 Testcontainers 的原因（JDK 8 下 Testcontainers 1.19.8 与 Docker 29 API 不兼容）及完整说明见 [docs/deployment.md](docs/deployment.md#9-测试与集成测试)。

**2026-12-28 本地实测**：后端 **211/211**（183 单元 + 28 集成）通过；JaCoCo 行覆盖 **74.5%（3165/4247）**、分支覆盖 **62.6%（892/1426）**，门禁通过。前端 **27/27（8 个文件）**且类型检查 / Vite 构建通过；MCP **32/32** 通过。证据见 `docs/project-delivery/evidence/` 的 2026-12-28 日志。

**端到端验收**：`docs/project-delivery/testing.md` 留存 2026-12-24 的 **32 条断言**记录；本轮未重跑 E2E，不计入 2026-12-28 新实测结果。


## 文档索引

| 文档 | 内容 |
|---|---|
| [docs/architecture.md](docs/architecture.md) | 系统总体架构、RAG 索引流程、RAG 检索与 AI 诊断流程（Mermaid） |
| [docs/rag-design.md](docs/rag-design.md) | 索引机制、revision、重试、恢复、检索设计 |
| [docs/deployment.md](docs/deployment.md) | 完整安装、环境变量、Profile 切换、端口与安全说明 |
| [docs/api.md](docs/api.md) | 接口清单与请求 / 响应示例 |
| [docs/database-review.md](docs/database-review.md) | 数据库设计审查 |
| [docs/作品集-苏.md](docs/作品集-苏.md) | 开发踩坑记录：每个 bug 的现象、根因、改法和教训 |
| [docs/interview-pitch.md](docs/interview-pitch.md) | 项目讲解口径：1 / 3 / 5 分钟版本、高频追问应答、演示路线与禁忌 |

## 当前范围与已知限制

**未接入的能力**

- **Redis / RabbitMQ 未接入业务**：仅可选 Compose 编排与 yml 连接段预留，pom starter 已移除，当前业务逻辑未使用；RAG 索引与 Diagnosis 执行均采用 MySQL 持久化 + 应用内线程池 + 补偿扫描（Diagnosis 不经过 RabbitMQ）。后续接入点：多轮会话缓存、异步诊断队列。
- **指标采集仅到抓取端点**：Actuator 暴露匿名放行的 `/actuator/prometheus` 端点，但未部署 Prometheus 服务端，也未配置抓取规则与告警规则。
- **AI 对话为单轮**：`POST /api/ai/chat` 不保存会话历史、不做多轮上下文，每次请求独立。
- **索引为单实例异步**：`KnowledgeIndexWorker` 使用本地线程池，未做跨实例分布式调度；跨实例旧 revision 清理依赖单调 revision 边界设计。
- **未做多节点部署压测**；百炼真实 429 限流与上游超时未主动制造，仅由单元测试覆盖映射逻辑。
- **容器化已覆盖全链路**：`docker-compose.full.yml` 可一键拉起 MySQL 8 + 后端 + Qdrant + 前端（首次启动自动建库建 13 张表），CI 内真跑注册/登录/鉴权冒烟。**不包含自动部署**：发布方式是推送 GHCR 镜像 + 目标机器手工 `compose up`，无 K8s / Ansible，`deploy/` 目前仅为占位目录。

**已知缺陷**

- **`diagnose_alert` 为同步调用**：MCP 客户端需要即时拿到诊断结果，该 Tool 直接同步调用 AI 诊断，不经过 Diagnosis 的 `claim_token` / 重试 / 恢复链路，超时由客户端侧控制。属于明确取舍，不是遗漏。

**范围外（当前不计划实现）**

- **Markdown 仅支持文档级编辑**：无富文本编辑器、附件上传、版本对比 UI。本项目的目标是验证「知识入库 → 检索 → 诊断」链路，前端编辑体验不在范围内。

## Roadmap

- [x] 阶段 1 — 环境检查与骨架
- [x] 阶段 2 — 后端骨架 + 中间件编排 + 核心 DDL
- [x] 阶段 2.5 — 配置修复：Profile 拆分、Compose 精简、Actuator 收敛
- [x] 阶段 3 — 用户注册 / 登录 / JWT 身份认证（真实 MySQL 验证通过）
- [x] 阶段 4A — 阿里云百炼接入：AI 运维问答 + 结构化故障诊断（真实 qwen-plus 调用已验证）
- [x] 阶段 4B — 私有知识库 + Markdown 分块 + Embedding + Qdrant + RAG Chat/Diagnose（真实百炼、MySQL、Qdrant、故障恢复与双用户验收通过）
- [x] 阶段 5 — Vue 3 前端完整开发 + 后端业务集成（真实接口对接，无 Mock）
- [x] 阶段 6 — Python MCP Server（6 Tools，HTTP 调用后端）
- [x] 阶段 7（部分）— GitHub Actions CI：后端单测 + 前端类型检查与构建
- [x] 阶段 7（部分）— 后端 Docker 化与镜像自动发布（多阶段构建 + 非 root + HEALTHCHECK，推送 ghcr.io）
- [x] 阶段 7（部分）— 全链路 Compose：MySQL + 后端 + Qdrant + 前端一键拉起，CI 内真跑冒烟
- [ ] 阶段 8 — AI 对话多轮上下文与 Redis 会话缓存

## License

[MIT](LICENSE)
