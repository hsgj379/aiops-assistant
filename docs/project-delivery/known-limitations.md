# 已知限制与未闭环项（Known Limitations）

- 核查时间：2026-12-28（UTC+8），当前结论来自本机真实代码、clean 全量测试与 GitHub Actions 运行记录；历史证据均标注日期
- 分支：`feature/aiops-reliability-upgrade`（代码与文档按语义化 commit 推送；详见 `final-acceptance.md`）
- 阅读方式：**每条限制都给出「证据位置 + 影响 + 当前处置」**，不写「后续会优化」这类空话

## 1. 功能边界（有意不做，不是缺陷）

| 项 | 现状 | 证据 | 影响 |
|---|---|---|---|
| Redis / RabbitMQ | 未接入，`src` 内 `RedisTemplate / RabbitTemplate / @RabbitListener` 0 引用 | `aiops-server/src` 全文检索；pom starter 已移除，`application*.yml` 连接段与 `docker-compose.optional.yml` 仅作可选预留 | 无缓存/无消息队列，异步靠 Spring 线程池 + 定时任务补偿；单机规模足够，多实例横向扩展时不适用 |
| 5 张模板表 | `metrics / logs / tickets / models / tasks` 建表但无业务读写 | `sql/schema.sql`，对应 `entity`/`repository` 无引用 | 不在功能范围内，不宣称已实现 |
| MCP Tool | 6 个只读 Tool（检索/诊断/告警/事件查询），无写操作 | `aiops-mcp/README.md`、`tools.py#register_tools` | Agent 侧只能读，不能改告警状态；避免 Agent 误操作 |
| 指标采集 | Actuator 暴露 `/actuator/health`、`/actuator/info`、`/actuator/prometheus`（Micrometer 注册表，匿名放行）；未部署 Prometheus 服务端 | `application.yml` `management.endpoints.web.exposure.include: health,info,prometheus`；`SecurityConfig` 放行列表 | 仅有抓取端点，未配置服务端抓取目标与告警规则；外部告警入口仍为 Alertmanager Webhook |
| 多租户 / SSO | 单库多用户，归属靠 `creator_id`；鉴权只支持账号密码 + JWT | `SecurityConfig`、`AuthController` | 无组织/租户隔离，无 LDAP/OIDC |

## 2. 已修缺陷的残余风险

| 编号 | 残余风险 | 证据 | 影响与处置 |
|---|---|---|---|
| L-1 | Webhook **无时间戳/nonce**，理论上可重放 | `AlertmanagerWebhookController` 仅校验 `X-Signature`（HMAC-SHA256） | 因 `fingerprint` 幂等，重放不产生重复告警或重复 AI 花费（e2e 已实测重复投递 accepted=1 且不新增），故定为 P2 保留 |
| L-2 | 诊断结果缺 `severity` / `confidence` 落库 | `sql/schema.sql` 的 `diagnosis_results` 无这两列；`GET /api/diagnoses` 历史列表无级别筛选 | 结论里的级别只在 `conclusion`/`possible_causes` 文本中，历史页不能按级别过滤。加列需停机 DDL，本轮不动 |
| L-3 | `MarkdownChunkingServiceImpl` 纯字符切分可能截断代码围栏 | 该文件为用户本人未提交改动（SHA256 前 16 位 `3D8663BA4CB152A5`，开工至今未变） | **按约定不改、不纳入递交**；影响是「含大段代码块的文档分块边界不美观」，检索仍可用 |
| L-4 | 历史告警 `severity` 存在混合大小写（`critical` / `CRITICAL` 并存） | 库内既有种子数据早于规范化；`AlertServiceImpl#stats` 已在统计层按规范值合并 | 新告警入库即大写（`normalizeSeverity`），历史行未回填；如需彻底统一需一次性 `UPDATE`，属数据治理动作，未擅自执行 |
| L-5 | 前端用 `v-html` 渲染 AI/Markdown 内容，token 存 `localStorage` | `MarkdownPreview.vue:2`、`stores/auth.ts`（token 持久化） | 已做 Markdown 清洗（`MarkdownSanitizer`，后端）；前端 XSS 面仍依赖清洗质量。token 存 localStorage 意味着 XSS 可直接窃取，属已知取舍（未改 Cookie 方案，避免引入 CSRF 复杂度） |
| L-6 | `aiops-server` 未引入 `spring-security-test` / H2 | `pom.xml` | 安全相关测试只能走真实 JWT 与真实 MySQL（集成测试），单测覆盖依赖手工构造 Authentication |
| L-7 | 告警指纹超长时**直接拒绝**而非截断 | `AlertServiceImpl`（`fingerprint` 超长抛 `IllegalArgumentException`，webhook 返回 rejected） | 截断会让同一告警换幂等键导致重复插入，故选择拒绝；表现为该条告警不入库并在响应 `failures[]` 中给出 index |

## 3. 验证边界（证据风险，不是代码风险）

| 项 | 状态 | 原因 |
|---|---|---|
| GitHub Actions 远端真实执行 | **已验证**：代码 HEAD `a67e92a` 四 job 全绿；最终文档提交仍会继续触发同一流水线 | https://github.com/hsgj379/aiops-assistant/actions/runs/52218089714 ；本地与远端均执行真实单测、MySQL 集成测试、覆盖率门禁、前端测试/构建与 MCP pytest |
| Compose Smoke / Docker GHCR 功能分支验证 | **未执行** | 两条 workflow 仍只监听 main/tag；本轮 green 结论仅针对 CI 四 job，不延伸到镜像发布与全栈 Compose 冒烟 |
| 旧库增量升级（V4/V5/V6） | **不可复现** | 仓库内无旧基线 DDL，无法构造「旧库 → 新库」路径；新库由 `schema.sql` 一次建成（e2e 已实测 13 表） |
| 多实例并发（多副本） | **未验证** | 单机单实例；`active_flag` 唯一约束、`claim_token` fencing、条件 UPDATE 是按多实例安全设计，但无实测环境 |
| 长时间稳定性（>1 天） | **未验证** | 本轮观测窗口为数小时；内存/连接泄漏类问题无法在本轮结论中给出 |
| 浏览器兼容性 | **仅 Chromium 内核实测** | 截图与交互验证基于内置浏览器（Chromium）；未测 Safari / Firefox |

## 4. 演示与文档口径说明

- 截图与演示步骤见 `demo-script.md`，截图文件在 `docs/project-delivery/screenshots/`，全部取自本轮真实链路（未使用静态假数据）。
- 演示数据写入演示库（`aiops-full-mysql`，宿主 3307），**不是生产库**；`scripts/e2e-demo.ps1` 只追加数据，不删除既有数据（唯一例外：为验证对账自愈，会对「本次演示产生的」Incident 做一次状态回改，已在脚本注释中标注）。
- 本文所有「已修」项都能在 `final-acceptance.md` 的验收矩阵里找到对应的复现命令与实测输出。