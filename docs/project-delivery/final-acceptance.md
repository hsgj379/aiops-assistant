# 最终验收（Final Acceptance）

- 验收时间：**2026-12-24**（UTC+8）
- 仓库：`G:\projects\code\aiops-assistant`，分支 `feature/aiops-reliability-upgrade`，HEAD `cadc59045cc00dd4528872609bb866fd6d08b5f9`
- 仓库状态：**已本地提交、未 push**（父提交 `cadc590`，共 7 个语义化 commit），提交后工作区仅剩受保护文件的 1 行改动
- 备份：开工前 `G:\projects\code\aiops-assistant-backup\2026-12-22_1736`；上一轮暂停点 `...\2026-12-22_1804_stopped`（112 条目，含 `HANDOFF.md`）
- 受保护文件：`MarkdownChunkingServiceImpl.java`（用户本人未提交改动）SHA256 前 16 位 `3D8663BA4CB152A5`，**开工至今零改动**

## 一、验收结论

| 验收项 | 结论 | 证据 |
|---|---|---|
| 代码可编译、可打包 | ✅ 通过 | `mvn -B clean verify` BUILD SUCCESS，产出 `aiops-server/target/aiops-server.jar` |
| 后端测试 | ✅ 206/206（单元 179 + 集成 27） | `evidence/backend-mvn-verify-2026-12-24.log` |
| 覆盖率门禁 | ✅ 行 74.5% / 分支 62.6%（门禁 60/45） | `target/site/jacoco/index.html` |
| 前端测试 | ✅ 27/27 | `evidence/frontend-vitest-2026-12-24.log` |
| MCP 测试 | ✅ 32/32 | `evidence/mcp-pytest-2026-12-24.log` |
| 容器编排可启动 | ✅ 4 容器 healthy，`/api/health=UP`，web 200 | `docker ps` / 下方实测输出 |
| 业务闭环（真实链路） | ✅ 32 条断言 0 失败 | `docs/project-delivery/evidence/e2e-20261224-104658.log` |
| 演示留证 | ✅ 13 张真实页面截图 | `docs/project-delivery/screenshots/` |
| 交付文档 | ✅ 9 份（原 5 + 本轮 4） | `docs/project-delivery/` |
| GitHub Actions 远端执行 | ⚠️ 未执行（配置完成，只本地等价跑） | `known-limitations.md` §3 |

## 二、本轮（12-24）新增修复验收

上一轮的缺陷修复清单见 `docs/upgrade/change-log.md`（含 P0/P1 共 11 项）。本次接续验收过程中**新发现并修复 3 个真实缺陷**，全部通过真实链路复现 → 修复 → 复验：

| # | 原问题（如何被发现） | 改了什么 | 怎么验证 |
|---|---|---|---|
| A-1 | 在页面点「AI 问答 · 发送」**没有任何请求发出**，控制台报 `TypeError: (u ?? m.value).trim is not a function`。根因：模板 `@click="send"` 把 MouseEvent 当字符串参数传入，`send()` 直接 `.trim()` | `AiChatView.vue`：模板改为 `@click="send()"` / `@keydown.ctrl.enter="send()"`；`send()` 增加 `typeof preset === 'string'` 兜底，非字符串一律按"发送当前输入"处理 | ① `AiChatView.test.ts` 2 例（点击必须发起真实 chat；失败可重试且复用同一问题）；② 浏览器真实点击后返回 4363 字答案 + 5 条引用（截图 `07/08`） |
| A-2 | 带 RAG 上下文的问答返回 **502「AI 输出被截断」**，`finish_reason=length`。根因：默认模型 `qwen4-max` 的 reasoning_tokens（实测≈900）也计入 `max_tokens=4000`，且单次耗时 53s 逼近 readTimeout | `AiServiceImpl`：问答与诊断**统一关闭思考链**（`enable_thinking=false`），并在代码注释写明两条实测依据 | ① `AiServiceImplTest#chatAlsoDisablesThinkingChain` 断言请求体；② e2e 真实调用 20s 内完整返回 4363 字（不再截断），浏览器点击同样拿到完整答案 |
| A-3 | `/api/alerts/stats` 的 `severityCounts` 同时出现 `CRITICAL` 与 `critical` 两个键（历史数据大小写混用），下游按大小写不敏感解析会冲突 | `AlertServiceImpl#stats`：聚合前用 `normalizeSeverity` 归一化并**合并计数**；未知值（如 `P1`）保持原样不误并 | ① 新增单测 `stats_mergesLegacyLowerCaseSeverityIntoCanonicalKey`；② e2e `告警统计可查询（total=6 firing=5 resolved=1）` 通过 |

> 另修 1 处演示脚本缺陷（非产品代码）：e2e 固定用 `service=payment-service`，多次运行会让告警聚合进同一 Incident，使「最后一个活跃告警恢复 → Incident 自动关闭」断言被上一次运行的残留活跃告警破坏。改为每次运行使用 `service=payment-service-<runId>` / `fingerprint=demo-<runId>`，脚本内已注释原因。

## 三、业务闭环验收（12 步，全部真实）

证据：`docs/project-delivery/evidence/e2e-20261224-104658.log`（PASS 32 / FAIL 0）

| 步 | 环节 | 实测结果 |
|---|---|---|
| 1 | 健康检查 | `/api/health = UP` |
| 2 | 注册 / 登录 | 用户已存在时 409 自动转登录，拿到 JWT（userId=17） |
| 3 | 建知识库（公共） | id=18，`isPublic=1` |
| 4 | 上传 Markdown → 索引 | 3s 内 `INDEXED / SUCCESS / stage=COMPLETED / attempts=1`，`activeRevision=36` |
| 5 | 分块落库 | 4 个 chunk，向量状态 `INDEXED` |
| 6 | 向量检索 | 命中 4 条，top1 score=0.8265 |
| 7 | 私有库 + 越权 | 创建者命中 2 条；他人显式检索 → **404**；他人默认范围 → 5 条全为公共库 |
| 8 | RAG 问答 | 答案 4363 字，`ragUsed=true`、`sources=4`、`degraded=false` |
| 9 | 告警接入（Webhook） | 验签通过 `received=1 accepted=1 rejected=0`；重复投递 `accepted=1` 且不新增 |
| 10 | 聚合 Incident | alert#6 → incident#4（OPEN，alertCount=1） |
| 11 | 自动 AI 诊断 | 27s 内 `SUCCESS`，结论非空，`ragHit=true`（引用 chunk#0 score=0.7735） |
| 12 | ACK / Resolve / 自动关闭 / 自愈 | 告警 ACK→ACKED、Incident ACK→INVESTIGATING、告警 RESOLVED → **Incident 自动 RESOLVED**；人为制造不一致后 **5s 内被对账调度自愈** |

## 四、容器编排实测

`docker compose -f docker-compose.full.yml up -d --build` 后：

```
aiops-full-mysql    Up (healthy)   0.0.0.0:3307->3306/tcp
aiops-full-qdrant   Up (healthy)   6333-6334
aiops-full-backend  Up (healthy)   0.0.0.0:8080->8080/tcp
aiops-full-web      Up (healthy)   0.0.0.0:8081->80/tcp
```

- 后端镜像为多阶段构建（容器内 `mvn package`），前端为 `vite build` + nginx；本轮改动后**已用新镜像重新 up**，非旧镜像冒充。
- `.env` 中 `AI_API_KEY / DASHSCOPE_API_KEY / JWT_SECRET / WEBHOOK_SECRET / MYSQL_*` 均为真实值（长度 116/44/32/32），容器内生效。
- CI（`.github/workflows/ci.yml`）：三 job（backend 单测+集成、web build+vitest、mcp pytest）**配置完成但未在 GitHub 远端真跑**（无 self-hosted runner、仓库禁止 push）。本地用等价命令全绿，故只标注"配置完成"，不宣称 CI 通过。

## 五、本轮变更清单（文件级）

**产品代码（3 处 + 2 个测试类）**

- `aiops-server/.../service/impl/AiServiceImpl.java`（问答关思考链 + 注释依据）
- `aiops-server/.../service/impl/AlertServiceImpl.java`（统计 severity 归一合并）
- `aiops-web/src/views/ai/AiChatView.vue`（发送按钮事件参数 + 兜底）
- 测试：`AiServiceImplTest.java`（1 例改写）、`AlertServiceImplDiagnosisPersistenceTest.java`（新增 1 例）、`AiChatView.test.ts`（新增 2 例）

**脚本 / 文档（本轮产出）**

- `scripts/e2e-demo.ps1`（按 runId 隔离 service / fingerprint）
- `docs/project-delivery/screenshots/`（13 张）
- `docs/project-delivery/evidence/`（5 份 e2e 日志，最终采用 `e2e-20261224-104658.log`）
- `docs/project-delivery/testing.md`、`demo-script.md`、`known-limitations.md`、`final-acceptance.md`（本文件）

**未改**：`MarkdownChunkingServiceImpl.java`、`docs/project-delivery/` 原有 5 份文档的既有内容、任何既有用户数据。

## 六、未闭环项

按 `known-limitations.md` 执行：Redis/RabbitMQ 未接入、5 张模板表无业务、无 Prometheus 端点、诊断结果未落 severity/confidence、Webhook 无 nonce（有 HMAC + 幂等兜底）、CI 未真跑、旧库升级路径与多实例未验证。这些均**不影响本轮验收的功能闭环**，且每条都给了影响面与处置建议。

## 七、递交与回退

- 递交方式：验收通过后经用户授权完成本地提交，按「后端修复 / 后端测试 / 前端 / MCP / 部署与 CI / 演示脚本 / 文档」拆成 7 个 commit；**未 push、未 merge、未 rebase**。
- 回退方式：优先用反向补丁撤销本轮 3 处产品代码改动（`AiServiceImpl`、`AlertServiceImpl`、`AiChatView.vue`）+ 删除本轮新增的 4 个测试/文档文件；**禁止 `git checkout` 整片回滚**（会连带回滚上一轮已验收的修复与用户自己的 `MarkdownChunkingServiceImpl` 改动）。
- 需要从零恢复：用 `aiops-assistant-backup\2026-12-22_1804_stopped` 覆盖工作区（该备份包含上一轮全部成果与 `HANDOFF.md`）。