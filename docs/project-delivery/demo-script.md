# 演示脚本（Demo Script）

- 适用版本：2026-12-24 工作区（`feature/aiops-reliability-upgrade`，已本地提交、未 push）
- 目标读者：需要在本机把整条链路**亲手跑一遍**的人（评审 / 交接 / 面试演示）
- 原则：**全部真实链路**。没有静态假页面、没有预置好的假 JSON、没有 mock 的"AI 回答"；所有数据都来自本次演示真实写入 MySQL + Qdrant，AI 结论来自真实 `qwen4-max` 调用
- 截图：`docs/project-delivery/screenshots/`（13 张，均为 2026-12-24 真实录制，截图时把页面缩放到 55%~75% 以便单屏容纳完整表格，界面元素本身未做任何改动）

## 0. 环境与前置

| 项 | 值 | 说明 |
|---|---|---|
| Docker Desktop | 已启动 | 一键拉起 MySQL / Qdrant / 后端 / 前端 |
| 端口 | web `8081`、api `8080`、mysql `3307`（宿主）、qdrant `6333` | 3307 是为避免和本机已有 MySQL 3306 冲突 |
| 演示账号 | `demo_sre` / `Demo@2026` | e2e 脚本首次运行会自动注册，已存在则直接登录 |
| 大模型 | `DASHSCOPE_API_KEY` + `AI_CHAT_MODEL`（默认 `qwen4-max`） | `.env` 已配置真实 key；无 key 时 RAG 会降级并标记 `ragDegraded`，演示价值会打折，务必确认 key 有效 |
| 测试文档 | 脚本内置 MySQL / Redis 两份 Runbook Markdown | 直接写在 `scripts/e2e-demo.ps1` 里，无需额外素材 |

启动（约 1~2 分钟，首次含镜像构建）：

```powershell
cd G:\projects\code\aiops-assistant
docker compose -f docker-compose.full.yml up -d --build
docker ps --format '{{.Names}} | {{.Status}}'   # 期望 aiops-full-{mysql,qdrant,backend,web} 均 healthy
```

> 每次运行前若代码有改动，`up -d --build` 会自动重建对应镜像；只改前端可只 `build web`。

## 1. 一键跑通 API 级全链路（推荐先跑）

```powershell
cd G:\projects\code\aiops-assistant
pwsh -File scripts\e2e-demo.ps1
```

脚本会依次执行 32 条断言，覆盖：健康检查 → 注册/登录 → 建公共库 → 索引 Markdown → 分块落库 → 向量检索 → 建私有库并做**跨用户越权验证** → RAG 问答 → Webhook 验签 + 重复投递幂等 → 告警入库 → 聚合 Incident → 自动诊断（真实大模型）→ 告警 ACK/Resolve → Incident 自动关闭 → 诊断历史/告警统计 → **对账自愈**（人为制造"告警 FIRING 但事件 RESOLVED"的不一致，等调度自愈）。

本轮实测：`PASS 32 / INFO 13 / FAIL 0`，证据日志 `docs/project-delivery/evidence/e2e-20261224-104658.log`。脚本每次运行都会在 `docs/project-delivery/evidence/` 下生成一份带时间戳的新日志。

> 每次运行使用独立 `service=payment-service-<runId>` 与 `fingerprint=demo-<runId>`，避免多次运行的数据互相污染（Incident 按 service 聚合，沿用固定 service 会把上一次的活跃告警带进来）。

## 2. 页面演示路线（配截图）

| 步骤 | 操作 | 期望结果 | 截图 |
|---|---|---|---|
| 1 | 打开 `http://127.0.0.1:8081/login` | 登录页，品牌名 + 用户名/密码 | `01-login.png` |
| 2 | `demo_sre` / `Demo@2026` 登录 | 进入工作台，KPI（知识库数 / 已索引 / 索引失败）+ 索引状态分布 + 最近知识库 | `02-dashboard.png` |
| 3 | 左侧「知识库管理」 | 列表展示知识库、分类、索引状态（截图里 8 个库全部「已索引」） | `03-knowledge-list.png` |
| 4 | 点任意「MySQL 连接池耗尽排查手册」 | 详情页顶部：索引任务状态（SUCCESS / COMPLETED / 重试 1/3）+ Markdown 正文；**保存正文会自动创建索引任务**，不是假保存 | `04-knowledge-detail.png` |
| 5 | 详情页向下滚 | 「文档分块」表：4 个 chunk、向量状态 `INDEXED`、字符数、内容摘要 —— 数据来自 `GET /api/kb/{id}/chunks` | `05-knowledge-chunks.png` |
| 6 | 「RAG 知识检索」输入 "MySQL 连接池耗尽 HikariPool 怎么办" → 检索 | 命中 5 条，带 `chunk #n`、标题路径、相关度（0.80xx）—— 真实向量检索打分 | `06-rag-search.png` |
| 7 | 「AI 智能诊断」→ 开启 RAG → 提问 "线上 MySQL 连接池耗尽，HikariPool 报 Connection is not available，先查什么？" | 逐段给出排查路线、命令、根因 Top5、SOP；**引用来源区列出 5 条真实命中片段及 score** | `07-ai-chat-answer.png`、`08-ai-chat-citations.png` |
| 8 | 「故障告警」 | 6 条告警、级别/状态/服务/操作齐全；顶部统计卡与列表一致 | `09-alerts.png` |
| 9 | 点行首「详情」 | 弹窗含指纹、来源 `ALERTMANAGER`、生成器链接、关联事件、**最新 AI 诊断结论 + 引用依据（chunk / score）** | `10-alert-detail-ai-diagnosis.png` |
| 10 | 「事件中心」 | Incident 列表：告警数聚合、级别、状态 | `11-incidents.png` |
| 11 | 事件「详情」 | 弹窗含 ACK 时间 / Resolve 时间 / 关联告警明细 | `12-incident-detail.png` |
| 12 | 「诊断历史」→ 切到「AI 诊断历史」 | 9 条诊断记录：状态 SUCCESS、结论截断、RAG「命中」、耗时（15~27s）、创建时间 | `13-diagnosis-history.png` |

## 3. 手动造一条告警（不跑脚本时的最短路）

```powershell
$secret = (Get-Content .env | Where-Object { $_ -match '^WEBHOOK_SECRET=' }) -replace '^WEBHOOK_SECRET=',''
$ts = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
$body = @{
  version='4'; status='firing'
  alerts=@(@{
    status='firing'
    labels=@{ alertname='ManualDemoAlert'; severity='critical'; service='manual-demo'; instance='node-99'; namespace='prod' }
    annotations=@{ summary='手工演示告警' }
    startsAt=$ts
    fingerprint='manual-'+[guid]::NewGuid().ToString('N').Substring(0,8)
  })
} | ConvertTo-Json -Depth 8 -Compress
$sig = -join ([System.Security.Cryptography.HMACSHA256]::new([Text.Encoding]::UTF8.GetBytes($secret)).ComputeHash([Text.Encoding]::UTF8.GetBytes($body)) | ForEach-Object { $_.ToString('x2') })
Invoke-RestMethod -Method POST -Uri http://127.0.0.1:8080/api/webhooks/alertmanager -ContentType 'application/json' -Headers @{ 'X-Signature' = $sig } -Body $body
```

期望返回 `{received:1, accepted:1, rejected:0}`；随后「故障告警」出现该告警，约 2 秒内聚合成 Incident，后台自动触发一次 AI 诊断（可在「诊断历史」看到新记录）。

## 4. 数据与清理

- 演示数据落在 `aiops-full-mysql`（宿主 3307）与 Qdrant collection 中，**只增不删**；重复演示只会多出记录，不会破坏已有数据。
- 想从零开始：`docker compose -f docker-compose.full.yml down -v`（⚠️ 会删除演示库卷，只在本机演示环境使用）。
- 唯一会改既有数据状态的动作是「对账自愈」演示：把**本次运行生成的** Incident 强制改回 RESOLVED 再等调度自愈，脚本注释里已标注。

## 5. 常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 页面能开但接口 502 / 顶部红字 | 后端未起或重启中 | `docker ps` 看 `aiops-full-backend` 是否 healthy，`docker logs aiops-full-backend --tail 100` |
| AI 问答返回「输出被截断」502 | `AI_MAX_OUTPUT_TOKENS` 过小且模型带思考链 | 本项目已对问答与诊断统一 `enable_thinking=false`（见 `AiServiceImpl`），若换模型仍截断则调大 `.env` 的 `AI_MAX_OUTPUT_TOKENS` |
| 检索命中为空 | 文档还没索引完 | 详情页看索引任务状态是否为 COMPLETED；或 `GET /api/kb/{id}` 看 `activeRevision` |
| Webhook 401 | 签名不对 | 必须对**原始请求体字节**做 HMAC-SHA256，十六进制小写，放在 `X-Signature` |
| 前端提示 401 后跳登录 | token 过期 | 重新登录；token 有效期见 `JWT_EXPIRATION` |