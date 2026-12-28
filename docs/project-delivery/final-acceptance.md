# 最终验收（Final Acceptance）

- 验收时间：**2026-12-28**（UTC+8）
- 仓库：`G:\projects\code\aiops-assistant`，分支 `feature/aiops-reliability-upgrade`，代码验收 HEAD `a67e92a26e67e17cb8804b469ff735d92ef46bcc`
- 仓库状态：CI 触发修复与后端代码已提交并 push 到功能分支；最终文档提交也只进入该分支，**未 merge / rebase / 强推 main**
- 历史备份：开工前 `G:\projects\code\aiops-assistant-backup\2026-12-22_1736`；上一轮暂停点 `...\2026-12-22_1804_stopped`（含 `HANDOFF.md`）
- 受保护文件：`MarkdownChunkingServiceImpl.java`，**本轮零改动**

## 一、验收结论

| 验收项 | 结论 | 证据 |
|---|---|---|
| 代码可编译、可打包 | ✅ 通过 | `mvn -B -ntp clean verify` BUILD SUCCESS，产出 `aiops-server/target/aiops-server.jar` |
| 后端测试 | ✅ 211/211（单元 183 + 集成 28） | `evidence/backend-mvn-verify-2026-12-28.log` |
| 覆盖率门禁 | ✅ 行 74.5%（3165/4247）/ 分支 62.6%（892/1426），门禁 60/45 | `target/site/jacoco/index.html`；`All coverage checks have been met` |
| 前端测试与构建 | ✅ 27/27（8 文件），类型检查与 Vite build 通过 | `evidence/frontend-vitest-2026-12-28.log`、`frontend-build-2026-12-28.log` |
| MCP 测试 | ✅ 32/32 | `evidence/mcp-pytest-2026-12-28.log` |
| 容器编排可启动 | ✅ 2026-12-24 历史证据：4 容器 healthy，`/api/health=UP`，web 200；本轮未重跑 | `docker ps` / 下方历史实测输出 |
| 业务闭环（真实链路） | ✅ 2026-12-24 历史证据：32 条断言 0 失败；本轮未重跑 | `docs/project-delivery/evidence/e2e-20261224-104658.log` |
| 演示留证 | ✅ 13 张真实页面截图（2026-12-24） | `docs/project-delivery/screenshots/` |
| 交付文档 | ✅ 10 份当前文档，数字与限制口径已同步 | `docs/project-delivery/` |
| GitHub Actions 远端执行 | ✅ 代码 HEAD 四 job 全部 success（unit / integration+coverage / frontend / MCP） | `a67e92a`：https://github.com/hsgj379/aiops-assistant/actions/runs/52218089714 |

### 2026-12-28 增量验收

- 从 `pom.xml` 删除业务零引用的 Redis / AMQP starter；`application*.yml` 连接段与 `docker-compose.optional.yml` 继续作为可选预留。
- 引入 Boot BOM 管理的 `micrometer-registry-prometheus`，仅暴露 `health,info,prometheus`；`/actuator/prometheus` 沿用 health/info 的匿名放行，其余业务接口鉴权不变。
- 新增安全切片与真实注册表单测，并在 `UpgradeAcceptanceMySqlIT` 补真实 HTTP 抓取断言。首轮集成测试暴露出“只配置 exposure 仍返回 404”的问题；定位为 Spring Boot 测试上下文默认关闭指标导出后，显式设置 `management.metrics.export.prometheus.enabled=true`，最终 clean 全量复验通过。
- CI push 触发范围补入功能分支；首轮远端四 job 真实通过，不再沿用“CI 未真跑”的旧限制。

## 二、2026-12-24 历史修复验收（本轮未重跑）

上一轮的缺陷修复清单见 `docs/upgrade/change-log.md`（含 P0/P1 共 11 项）。本次接续验收过程中**新发现并修复 3 个真实缺陷**，全部通过真实链路复现 → 修复 → 复验：

| # | 原问题（如何被发现） | 改了什么 | 怎么验证 |
|---|---|---|---|
| A-1 | 在页面点「AI 问答 · 发送」**没有任何请求发出**，控制台报 `TypeError: (u ?? m.value).trim is not a function`。根因：模板 `@click="send"` 把 MouseEvent 当字符串参数传入，`send()` 直接 `.trim()` | `AiChatView.vue`：模板改为 `@click="send()"` / `@keydown.ctrl.enter="send()"`；`send()` 增加 `typeof preset === 'string'` 兜底，非字符串一律按"发送当前输入"处理 | ① `AiChatView.test.ts` 2 例（点击必须发起真实 chat；失败可重试且复用同一问题）；② 浏览器真实点击后返回 4363 字答案 + 5 条引用（截图 `07/08`） |
| A-2 | 带 RAG 上下文的问答返回 **502「AI 输出被截断」**，`finish_reason=length`。根因：默认模型 `qwen4-max` 的 reasoning_tokens（实测≈900）也计入 `max_tokens=4000`，且单次耗时 53s 逼近 readTimeout | `AiServiceImpl`：问答与诊断**统一关闭思考链**（`enable_thinking=false`），并在代码注释写明两条实测依据 | ① `AiServiceImplTest#chatAlsoDisablesThinkingChain` 断言请求体；② e2e 真实调用 20s 内完整返回 4363 字（不再截断），浏览器点击同样拿到完整答案 |
| A-3 | `/api/alerts/stats` 的 `severityCounts` 同时出现 `CRITICAL` 与 `critical` 两个键（历史数据大小写混用），下游按大小写不敏感解析会冲突 | `AlertServiceImpl#stats`：聚合前用 `normalizeSeverity` 归一化并**合并计数**；未知值（如 `P1`）保持原样不误并 | ① 新增单测 `stats_mergesLegacyLowerCaseSeverityIntoCanonicalKey`；② e2e `告警统计可查询（total=6 firing=5 resolved=1）` 通过 |

> 另修 1 处演示脚本缺陷（非产品代码）：e2e 固定用 `service=payment-service`，多次运行会让告警聚合进同一 Incident，使「最后一个活跃告警恢复 → Incident 自动关闭」断言被上一次运行的残留活跃告警破坏。改为每次运行使用 `service=payment-service-<runId>` / `fingerprint=demo-<runId>`，脚本内已注释原因。

## 三、业务闭环历史验收（2026-12-24，本轮未重跑）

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

## 四、容器编排历史实测（2026-12-24，本轮未重跑）

`docker compose -f docker-compose.full.yml up -d --build` 后：

```
aiops-full-mysql    Up (healthy)   0.0.0.0:3307->3306/tcp
aiops-full-qdrant   Up (healthy)   6333-6334
aiops-full-backend  Up (healthy)   0.0.0.0:8080->8080/tcp
aiops-full-web      Up (healthy)   0.0.0.0:8081->80/tcp
```

- 后端镜像为多阶段构建（容器内 `mvn package`），前端为 `vite build` + nginx；本轮改动后**已用新镜像重新 up**，非旧镜像冒充。
- `.env` 中 `AI_API_KEY / DASHSCOPE_API_KEY / JWT_SECRET / WEBHOOK_SECRET / MYSQL_*` 均为真实值（长度 116/44/32/32），容器内生效。
- CI（`.github/workflows/ci.yml`）：2026-12-28 已补功能分支 push 触发，并在 GitHub 远端真实执行四个 job。代码 HEAD `a67e92a` 的 Backend unit、Backend integration + coverage、Frontend、MCP 全部 success：https://github.com/hsgj379/aiops-assistant/actions/runs/52218089714 。

## 五、2026-12-24 变更清单（历史记录）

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

按 `known-limitations.md` 执行：Redis/RabbitMQ 未接入、5 张模板表无业务、Prometheus 服务端抓取目标与告警规则未配置、诊断结果未落 severity/confidence、Webhook 无 nonce（有 HMAC + 幂等兜底）、旧库升级路径与多实例未验证。2026-12-28 未重跑全容器与 E2E，相关结论只引用 2026-12-24 历史证据。以上不再包含“无 Prometheus 端点”与“CI 未真跑”。

## 七、递交与回退

- 递交方式：按语义拆分为 CI 触发修复 `040c598`、后端依赖与 Prometheus `a67e92a`、交付文档与真实证据的后续 docs commit；只 push `feature/aiops-reliability-upgrade`，**未 push main、未 merge、未 rebase、未强推**。
- 回退方式：仅针对本轮对应 commit 生成反向补丁，精确撤销 CI、后端或文档改动；**禁止 `git checkout` 整片回滚**，不得覆盖 `MarkdownChunkingServiceImpl.java`、`docs/upgrade/`、`docs/workbuddy-upgrade/`、`.env` 或用户既有数据。