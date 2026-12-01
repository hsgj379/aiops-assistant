# AIOps 智能运维助手

> 一个基于 Spring Boot + Vue 3 的运维知识库与 AI 故障诊断平台：把 Markdown 运维文档索引为可检索的向量知识，结合现场告警 / 日志 / 指标，提供带来源引用的自然语言问答与结构化故障诊断。

## 项目简介

运维排障高度依赖个人经验，团队文档散落、难以复用，而通用大模型缺少私有上下文与可追溯证据。本项目把「私有知识」与「大模型推理」串成一条可追溯的链路：

- 将 Markdown 运维文档**分块 → Embedding → 写入向量库（Qdrant）**，沉淀为**按用户隔离的私有知识库**；
- 用户提问或提交故障现场时，先用问题做**向量检索**召回相关片段，再连同现场数据一起交给大模型，返回**带来源引用**的回答或**结构化诊断**；
- 全链路 JWT 认证、知识库归属隔离、Prompt 注入防护，在多用户场景下限制数据越权访问。

> 技术栈：Spring Boot 2.7.18（Java 8）+ MySQL 8 + Qdrant + 阿里云百炼（qwen-plus / text-embedding-v4）；前端 Vue 3 + Vite + TypeScript + Element Plus。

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
| 故障告警 / 诊断历史 | 前端已保留页面入口 | 🚧 规划中（后端无对应接口，未伪造数据） |
| Python MCP Server | `aiops-mcp/` 目录暂为占位，尚未实现 | 🚧 规划中 |

## 技术栈

| 组件 | 版本 | 说明 |
|---|---|---|
| 后端 | Spring Boot 2.7.18 | Java 8，JPA（`ddl-auto=validate`）+ Actuator |
| 数据库 | MySQL 8.0.26 | **本机安装，不由 Docker Compose 管理**；utf8mb4，应用账户 aiops |
| 缓存 | Redis 7.2 | Docker 运行，仅绑定 127.0.0.1；**已编排、依赖已引入，当前业务代码尚未使用**（为后续会话 / 缓存预留） |
| 消息队列 | RabbitMQ 3.13 | Docker 运行，仅绑定 127.0.0.1；**已编排、依赖已引入，当前业务代码尚未使用**（为后续异步任务预留） |
| 向量库 | Qdrant 1.12.4 | Docker REST API，`aiops_knowledge_v1`，1024 维 Cosine |
| LLM | 阿里云百炼 DashScope | Chat + Embedding（qwen-plus / text-embedding-v4），OpenAI 兼容 API |
| 前端 | Vue 3 + Vite + TypeScript + Element Plus + Pinia + Axios + markdown-it + ECharts | dev 端口 5173，`vue-tsc` 类型检查 + `vite build` 通过 |
| MCP | — | 规划中，尚未实现，仓库内 `aiops-mcp/` 为空目录 |

## 系统架构概览

```text
浏览器（Vue 3 SPA）
   └─ /api 代理 ─► Spring Boot 8080（Spring Security + JWT Filter）
                       ├─ Controller：Auth / KnowledgeBase / RAG / AI / Dashboard / Health
                       ├─ Service：Auth · KnowledgeBase · KnowledgeIndex · KnowledgeSearch · Ai · Dashboard
                       ├─ KnowledgeIndexWorker（异步）+ KnowledgeIndexRecoveryScheduler（每 5s 扫描恢复）
                       ├─ MySQL 8（JPA，ddl-auto=validate）
                       ├─ Qdrant 1.12（aiops_knowledge_v1，1024 维 Cosine）
                       └─ 阿里云百炼 DashScope（qwen-plus / text-embedding-v4）
```

完整架构图（系统总体架构、RAG 索引流程、RAG 检索与 AI 诊断流程）见 [docs/architecture.md](docs/architecture.md)。

## 核心技术亮点

- **可靠索引**：Markdown 保存与索引任务同事务落库，事务提交后才异步分块 / Embedding / 写 Qdrant（外部调用始终在数据库事务之外）；失败按 `maxAttempts` 重试，服务重启后由补偿扫描恢复中断任务。
- **检索一致性**：通过 `activeRevision` 原子切换新旧版本——新版本全部写入成功才对外可见，更新过程中旧版本持续可检索；旧版本清理只处理严格更旧的 revision。
- **安全降级**：Embedding / Qdrant 故障时 AI 请求安全降级为普通问答（`ragDegraded=true`），不伪造引用；指定他人知识库仍返回 404。
- **Prompt 注入防护**：用户输入与检索片段均被显式标记为「不可信参考数据」，系统提示词要求模型不得执行其中指令、不得伪造来源或泄露系统 Prompt。

## 项目目录

```text
aiops-assistant/
├── aiops-server/          # Spring Boot 后端（模块化单体，Java 8）
│   └── src/main/
│       ├── java/com/aiops/assistant/
│       │   ├── common/        # Result、全局异常、AI/RAG 异常与 Markdown 安全处理
│       │   ├── config/        # Security(JWT)、AI/Embedding/Qdrant/分块/异步配置
│       │   ├── controller/    # Health / Auth / Ai / KnowledgeBase / RAG / Dashboard
│       │   ├── dto/           # 请求、响应、向量、知识来源、Dashboard 统计 DTO
│       │   ├── entity/        # User、KnowledgeBase、KnowledgeChunk、索引任务
│       │   ├── repository/    # Spring Data JPA
│       │   └── service/       # AI、知识库、分块、索引、检索、Dashboard（含 impl/）
│       └── resources/
│           ├── application.yml            # 公共配置 + 默认 profile=local
│           ├── application-local.yml      # 本地开发：全部 127.0.0.1
│           ├── application-docker.yml     # 容器内运行：Compose 服务名
│           └── sql/                       # 全量 schema.sql + 可重复 V4 RAG 迁移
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
├── aiops-mcp/             # Python MCP Server 占位目录（规划中，暂为空）
├── deploy/                # 部署占位目录（暂为空）
├── sql/                   # 额外 SQL 脚本占位目录（暂为空）
├── test-data/             # 测试数据占位目录（暂为空）
├── docker-data/           # Docker Compose 数据卷（已 gitignore）
├── docker-compose.yml     # Redis / RabbitMQ / Qdrant（MySQL 不由 Compose 管理）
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

> 已有旧库时执行可重复的增量迁移（相对项目根目录，同样使用 PowerShell 管道）：
> `Get-Content -Raw .\aiops-server\src\main\resources\sql\V4__rag_indexing.sql | mysql -u aiops -p aiops_assistant`

**2）启动 Docker 中间件**

```powershell
Copy-Item .env.example .env      # 编辑 .env 填写 RABBITMQ_PASSWORD
docker compose up -d
docker compose ps
```

**3）注入应用环境变量**

```powershell
$env:MYSQL_PASSWORD   = "<你的MySQL密码>"
$env:RABBITMQ_PASSWORD = "<你的MQ密码>"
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

**6）健康检查**

```powershell
curl.exe http://127.0.0.1:8080/api/health
```

> 完整安装、全部环境变量、Profile 切换、端口与安全说明见 [docs/deployment.md](docs/deployment.md)。

## 演示截图

> 以下为 2026-12-01 本地完整跑通 9 步业务链路的真实运行截图（Spring Boot local profile + DashScope API + Qdrant 1.12.4 + Vue3 Vite dev server）。
> 真实流程：登录 → Dashboard → 创建知识库 → 添加 Markdown 手册 → 异步索引 11 分块 → Qdrant 向量入库 → RAG 检索（相似度 0.77）→ AI Chat（qwen-plus，RAG 引用 5 片段）→ AI Diagnosis（CRITICAL 级别，15.6s）。
> 所有截图位于 `docs/images/`，文件名 `01` ~ `08` 与标题一一对应。

### 1. 登录 `/login`
![登录页](docs/images/01-demo-login.jpg)
JWT 登录页，表单校验。

### 2. 工作台 `/dashboard`
![工作台](docs/images/02-demo-dashboard.jpg)
知识库数量、索引状态、最近知识库。

### 3. 知识库列表 `/knowledge`
![知识库列表](docs/images/03-demo-knowledge-list.jpg)
分页、增删改查，已创建"MySQL 故障排查知识库"和 Test KB。

### 4. 知识库详情 + 索引状态 `/knowledge/:id`
![详情与索引](docs/images/04-demo-kb-detail-index.jpg)
"MySQL 连接池耗尽故障排查手册" 正文，索引任务 RUNNING → INDEXED，修订号 25。

### 5. 真实分块（11 个，全部 INDEXED）`/knowledge/:id`
![分块列表](docs/images/05-demo-chunks.jpg)
MarkdownChunkingService 真实分块结果，覆盖五小节，Qdrant upsert 成功。

### 6. RAG 搜索 `/search`
![RAG 搜索](docs/images/06-demo-rag-search.jpg)
查询"MySQL 连接池耗尽时应该检查哪些指标？"，最高相似度 0.7757，返回 5 条带来源片段。

### 7. AI 对话（RAG 增强）`/ai/chat`
![AI Chat](docs/images/07-demo-ai-chat.jpg)
qwen-plus 模型 + DashScope，RAG 已引用 5 个知识库片段，输出结构化排查步骤。

### 8. AI 故障诊断 `/ai/diagnose`
![AI Diagnosis](docs/images/08-demo-ai-diagnosis.jpg)
CRITICAL 级别，15625ms，5 条可能原因 + 9 条证据 + 5 步排查 + 5 条处理建议。

## 测试与验证

- **单元测试**：`Set-Location aiops-server; mvn test`（或 `mvn clean verify`）。依据 `target/surefire-reports` 实际报告：**11 个测试类、67 项测试全部通过**（含 `DashboardServiceImplTest` 2 项），覆盖分块、Embedding、Qdrant、索引任务、恢复调度、检索、AI 输出校验、Markdown 安全等。
- **前端构建**：`Set-Location aiops-web; npm run build`（`vue-tsc --noEmit` 类型检查 + `vite build`）通过。
- **端到端验收**：开发阶段进行过接口层与浏览器 UI 层的手工验收；**仓库内未留存正式验收记录文件**，具体用例数量与结果以实际运行 / 本地记录为准，本文不给出未经留存的精确数字。

## 文档索引

| 文档 | 内容 |
|---|---|
| [docs/architecture.md](docs/architecture.md) | 系统总体架构、RAG 索引流程、RAG 检索与 AI 诊断流程（Mermaid） |
| [docs/deployment.md](docs/deployment.md) | 完整安装、环境变量、Profile 切换、端口与安全说明 |
| [docs/rag-design.md](docs/rag-design.md) | 索引机制、revision、重试、恢复、检索设计 |
| [docs/api.md](docs/api.md) | 接口清单与请求 / 响应示例 |
| [docs/database-review.md](docs/database-review.md) | 数据库设计审查 |

## 已知限制

- **故障告警、诊断历史**：仅前端规划页，后端暂无告警 / 历史接口，未用 Mock 数据冒充。
- **Python MCP Server 未实现**：`aiops-mcp/` 为空的占位目录，无可用代码，也未验证任何 Python / MCP 版本。
- **AI 对话为单轮**：`POST /api/ai/chat` 当前不保存会话历史、不做多轮上下文，每次请求独立。
- **Redis / RabbitMQ 未接入业务**：Compose 已编排、依赖已引入，但当前业务逻辑未使用，异步索引采用应用内线程池 + 补偿扫描。
- **索引为单实例异步**：`KnowledgeIndexWorker` 使用本地线程池，未做跨实例分布式调度；跨实例旧 revision 清理依赖单调 revision 边界设计。
- **未做多节点部署压测**；百炼真实 429 限流与上游超时未主动制造，仅由单元测试覆盖映射逻辑。
- **Markdown 仅支持文档级编辑**：无富文本 / 附件上传 / 版本对比 UI。

## 下一阶段

- [x] 阶段 1 — 环境检查与骨架
- [x] 阶段 2 — 后端骨架 + 中间件编排 + 核心 DDL
- [x] 阶段 2.5 — 配置修复：Profile 拆分、Compose 精简、Actuator 收敛
- [x] 阶段 3 — 用户注册 / 登录 / JWT 身份认证（真实 MySQL 验证通过）
- [x] 阶段 4A — 阿里云百炼接入：AI 运维问答 + 结构化故障诊断（真实 qwen-plus 调用已验证）
- [x] 阶段 4B — 私有知识库 + Markdown 分块 + Embedding + Qdrant + RAG Chat/Diagnose（真实百炼、MySQL、Qdrant、故障恢复与双用户验收通过）
- [x] 阶段 5 — Vue 3 前端完整开发 + 后端业务集成（真实接口对接，无 Mock）
- [ ] 阶段 6 — Python MCP Server（规划中）
- [ ] 阶段 7 — Docker 化后端 + 全链路 Compose + CI/CD
