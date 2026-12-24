# 测试说明与实测结果（Testing）

- 结论时间：**2026-12-24 10:31（UTC+8）**
- 一句话结论：后端 **206** 个测试（单元 179 + 集成 27）全绿、前端 **27** 个 Vitest 全绿、MCP **32** 个 pytest 全绿、API 级端到端脚本 **32 条断言 0 失败**；后端行覆盖 **74.5%**、分支覆盖 **62.6%**（门禁 60% / 45%）
- 全部结果来自本机真实执行，日志落在 `docs/project-delivery/evidence/`，可逐条复核；**GitHub Actions 未在远端真实跑过**（无 runner、仓库禁止 push），详见 `known-limitations.md` 第 3 节

## 1. 结果总表

| 层 | 工具 / 命令 | 结果 | 耗时 | 证据 |
|---|---|---|---|---|
| 后端单元 + 集成 | `mvn -B clean verify`（连接信息走 `IT_MYSQL_*` 环境变量） | **206 通过 / 0 失败 / 0 跳过**（单元 179 + 集成 27） | 37s | `evidence/backend-mvn-verify-2026-12-24.log` |
| 后端覆盖率 | JaCoCo `check`（LINE ≥60% / BRANCH ≥45%） | 行 **74.5%**（3165/4247）、分支 **62.6%**（892/1426），门禁通过 | 同上 | `aiops-server/target/site/jacoco/index.html` |
| 前端 | `npm test -- --run`（Vitest + jsdom） | **27 通过 / 0 失败**（8 个测试文件） | 6.0s | `evidence/frontend-vitest-2026-12-24.log` |
| MCP | `.venv\Scripts\python.exe -m pytest -q` | **32 通过 / 0 失败** | 1.8s | `evidence/mcp-pytest-2026-12-24.log` |
| 端到端（API 级） | `pwsh -File scripts\e2e-demo.ps1` | **PASS 32 / INFO 13 / FAIL 0** | ~60s | `docs/project-delivery/evidence/e2e-20261224-104658.log` |
| 容器编排 | `docker compose -f docker-compose.full.yml up -d --build` | 4 容器全部 healthy，`/api/health=UP`，`8081` 入口 200 | ~2min | `docker ps` 输出见 `final-acceptance.md` |

## 2. 分层策略（为什么这样测）

| 层 | 覆盖什么 | 不覆盖什么 | 数量 |
|---|---|---|---|
| 单元测试（Mockito + MockMvc standalone） | 业务规则、状态机、边界与异常分支、序列化契约、安全过滤链 | 真实 SQL、真实向量库、真实大模型 | 179（25 个测试类） |
| 集成测试（`*IT` + 真实 MySQL 8 / Qdrant 容器 / 打桩的模型 HTTP） | SQL 与索引约束、事务与并发、Webhook → 告警 → Incident → 诊断 的真实落库链路、对账自愈、多实例 fencing | 浏览器 UI、真实外部大模型网络 | 27（2 个测试类） |
| 前端测试（Vitest + jsdom + @vue/test-utils） | 页面渲染、请求参数、错误态与重试、回归死按钮 | 真机浏览器样式/布局 | 27（8 个文件） |
| MCP 测试（pytest + httpx 打桩） | 6 个 Tool 的入参校验、鉴权头透传、HTTP 错误映射、超时 | 真实 MCP Client 协议握手（已用 CLI 手工验证） | 32 |
| 端到端脚本（PowerShell + 真服务 + 真模型） | 12 步业务闭环 + 越权 + 幂等 + 自愈 | 页面点击（页面用浏览器人工录制截图留证） | 32 条断言 |

设计取舍：**能用真容器的就不 mock**（MySQL / Qdrant），**无法在 CI 里稳定复现的才打桩**（大模型 HTTP 用 MockRestServiceServer 校验请求体，另由 e2e 脚本打真实模型）。

## 3. 如何在本机复现

```powershell
# ① 修 PATH（本机 shell 不继承系统 PATH，否则 git/mvn/node 全部找不到）
$env:JAVA_HOME='G:\JAVA\JDK\jdk-8\jdk1.8.0_481'
$env:PATH='G:\git\Git\cmd;G:\JAVA\JDK\jdk-8\jdk1.8.0_481\bin;G:\apache-maven-3.9.0\bin;G:\node\nodejs;'+$env:PATH

# ② 后端：单元 + 集成（集成测试需要 33306 上的空库，见 ③）
#    集成测试的连接信息用环境变量传最稳（IT 类同时支持 -Dit.mysql.* 与 IT_MYSQL_*）：
#    PowerShell 调 mvn.cmd 时，未加引号的 -Dit.foo=bar 会被拆成两段（-Dit 与 .foo=bar），
#    URL 里的 & 也会被 cmd 当命令分隔符 —— 两者都会让 mvn 直接报错，环境变量没有这些坑。
$env:IT_MYSQL_URL='jdbc:mysql://127.0.0.1:33306/aiops_it?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai'
$env:IT_MYSQL_USERNAME='it_user'; $env:IT_MYSQL_PASSWORD='it_pass'
cd G:\projects\code\aiops-assistant\aiops-server
mvn -B clean verify

# ③ 集成测试专用库（隔离，不碰演示库）。本机已存在同名容器时直接复用：
#    docker start aiops-it-mysql
docker run -d --name aiops-it-mysql -e MYSQL_ROOT_PASSWORD=it_root -e MYSQL_DATABASE=aiops_it `
  -e MYSQL_USER=it_user -e MYSQL_PASSWORD=it_pass -p 33306:3306 mysql:8.0.26

# ④ 前端
cd ..\aiops-web ; npm test -- --run

# ⑤ MCP
cd ..\aiops-mcp ; .\.venv\Scripts\python.exe -m pytest -q

# ⑥ 端到端（需全栈已启动）
cd .. ; pwsh -File scripts\e2e-demo.ps1
```

## 4. 本轮新增 / 修正的测试（缺陷 → 用例映射）

| 缺陷 | 用例 | 验证方式 |
|---|---|---|
| RAG 问答用默认模型 `qwen4-max` 时思考链吃掉 `max_tokens=4000`，`finish_reason=length` 导致 502「输出被截断」 | `AiServiceImplTest#chatAlsoDisablesThinkingChain` | 断言请求体 `enable_thinking=false`；线上由 e2e 真实调用验证（答案 4363 字、sources=4） |
| 告警统计 `severityCounts` 出现 `CRITICAL` 与 `critical` 两个键（历史数据大小写混用） | `AlertServiceImplDiagnosisPersistenceTest#stats_mergesLegacyLowerCaseSeverityIntoCanonicalKey` | 断言合并后只剩规范键且计数相加 |
| AI 问答页「发送」是死按钮：`@click="send"` 把 MouseEvent 当字符串 `.trim()` → TypeError，无任何请求 | `AiChatView.test.ts`（2 例：点击发送必须发起真实请求；失败后可重试且复用同一问题） | jsdom 点击断言 `chat()` 被调用 |
| 索引任务被重复触发 / 状态回退 | `KnowledgeIndexWorkerTest`、`KnowledgeIndexRecoverySchedulerTest`、`KnowledgeIndexServiceImplTest` | 条件 UPDATE + `active_flag` 语义 |
| 告警恢复后 Incident 不关闭 / 丢了事件后不自愈 | `IncidentReconciliationSchedulerTest`、`IncidentReliabilityTest`、`IncidentServiceImplTest` | 单测 + `UpgradeAcceptanceMySqlIT` + e2e「对账自愈」步骤 |
| 诊断卡在 RUNNING 不重试 | `DiagnosisResultRecoverySchedulerTest`、`DiagnosisBackoffTest` | 退避 + 抖动的边界值 |
| MCP Tool 吞异常返回空结果 | `aiops-mcp/tests/test_tools.py` | 错误码与提示语断言 |

## 5. 集成测试覆盖的业务事实（`*IT`，真实 MySQL + Qdrant）

`DiagnosisReliabilityMySqlIT`（10 例）：诊断成功/失败落库、`attempts` 递增与上限、卡死任务被恢复调度接管、并发抢占只有一个赢家。

`UpgradeAcceptanceMySqlIT`（17 例）：Webhook 验签与超大请求体、`fingerprint` 幂等、超长指纹拒绝（`rejected` 而非截断）、告警 → Incident 聚合、最后一个告警恢复自动关闭 Incident、诊断历史多用户可见性、告警统计口径、条件更新防回退。

> 日志里出现的 `ERROR ... fingerprint 超长: length=200, max=64` 是**故意触发的负向用例**，属于预期输出，不是失败。

## 6. 已知测试盲区

1. **GitHub Actions 未真跑**：只保证"配置文件写法与本地命令一致"，不宣称 CI 绿。
2. **旧库增量升级路径** 无法复现（仓库无旧基线 DDL）。
3. **多实例并发** 只有单测/集成层面的约束验证，无多副本压测。
4. **长时间稳定性**（>1 天）、**浏览器兼容性**（仅 Chromium）未验证。
5. 前端没有 E2E 自动化（Playwright 未引入），页面路径靠人工录制 + 截图留证。

以上盲区的处置与影响都在 `known-limitations.md` 中列出，不以"后续优化"敷衍。

## 7. 回归守则（踩过的坑）

- **统计测试结果前必须 `mvn clean`**：`target/` 里残留已删除测试类的旧 XML 会让聚合出现假失败（历史现象：170 通过 / 1 失败，实际全绿）。
- 集成测试不设默认数据库，必须显式给连接信息（推荐 `IT_MYSQL_URL/USERNAME/PASSWORD` 环境变量）；不给时 `*IT` 会被跳过（`mvn test` 只跑单元测试）。
- **PowerShell 里别用裸 `-Dit.foo=bar`**：会被拆成 `-Dit` + `.foo=bar`（mvn 报 `Unknown lifecycle phase`）；URL 里的 `&` 也会被 cmd 当命令分隔符（构建成功后追加 `'xxx' is not recognized`，退出码变 1）。用环境变量或给每个 `-D` 单独加引号。
- 前端 `npm test` 必须带 `-- --run`，否则 watch 模式不会退出。
- e2e 脚本每次运行都会新建知识库与告警（`service=payment-service-<runId>`），重复跑是安全的，但会让库里记录越来越多。