# 测试与验证报告（Test Report）

- 环境：Windows 11 / JDK 1.8.0_481 / Maven 3.9.0 / Node v22.23.4 / Python 3.13.14
- 验证时间：2026-12-22
- 说明：以下结果全部来自本机实际执行，未伪造或推断任何未运行的结果。

---

## 1. 基线（升级前，`main` @ `05390b6`）

| 检查项 | 命令 | 结果 |
|---|---|---|
| 后端单测 | `cd aiops-server && mvn -B -ntp test` | **Tests run: 118, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS** |
| 前端构建 | `cd aiops-web && npm run build` | 通过（`vue-tsc --noEmit && vite build`） |
| MCP 测试 | `cd aiops-mcp && ./.venv/Scripts/python.exe -m pytest -q` | 8 passed |

---

## 2. 升级过程验证（按修改批次）

| 批次 | 内容 | 执行 | 结果 |
|---|---|---|---|
| P1-1 | 告警详情最新诊断可见性 + 仓储查询 | `mvn -Dtest=AlertsControllerDetailTest test` | Tests run: 2, Failures: 0, Errors: 0 |
| P1-2 | 拆 `IncidentEventListener` | `mvn -Dtest=IncidentEventListenerTest,... test` | Tests run: 3, Failures: 0, Errors: 0 |
| P1-3 | MCP 超时 70s + 环境变量 | `pytest -q` | 11 passed |
| P1-4 | CORS 白名单 | `mvn test-compile` → 新增 `SecurityConfigCorsTest` | 首次全量运行 1 个用例失败（测试自身对已配置的 localhost 通配断言写错）；修正测试后 3 用例通过 |
| P2 批次 | severity 规范化、ConflictException、resolvedBy、token 用量、TransactionTemplate 复制 | 先跑定向测试：`AiServiceImplTest,DiagnosisServiceImplTest,KnowledgeIndexWorkerTest,AlertServiceImplDiagnosisPersistenceTest,...` | 首次运行 `KnowledgeIndexWorkerTest.constructingWorkerDoesNotMutateSharedTransactionTemplate` 因 `@BeforeEach` 严格桩报 `UnnecessaryStubbingException`；将该公共桩改为 `lenient()` 后 45 个定向用例全部通过 |
| 补充测试 | `IncidentServiceImplTest`、Alert ACK 冲突 | `mvn -Dtest=IncidentServiceImplTest,AlertServiceImplDiagnosisPersistenceTest test` | IncidentServiceImplTest: 2 passed；AlertServiceImplDiagnosisPersistenceTest: 6 passed |

> 记录这些中间失败是为了说明验证是真实执行的，问题均已定位并修复，不是“一开始就全绿”。

---

## 3. 最终验证结果

### 3.1 后端完整单测（最终代码状态）

```bash
cd G:/projects/code/aiops-assistant/aiops-server
mvn -B -ntp test
```

```
Tests run: 135, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

- 基线 118 → 最终 135，净增 17 个用例。
- 测试类：22 个 `*Test`（新增 4 个：`AlertsControllerDetailTest`、`IncidentEventListenerTest`、`SecurityConfigCorsTest`、`IncidentServiceImplTest`），另有 1 个 `DiagnosisReliabilityMySqlIT` 不在默认执行范围。
- 所有测试均为纯单测：不启动 Spring 容器、不连 MySQL、不调用真实 DashScope/Qdrant。

### 3.2 后端打包

```bash
cd G:/projects/code/aiops-assistant/aiops-server
mvn -B -ntp -DskipTests package
```

```
BUILD SUCCESS (Total time: 2.420 s)
```

产物：`target/aiops-server.jar`（约 54 MB，Spring Boot repackaged jar；本次验证期间生产代码未再变更）。

### 3.3 前端构建（含 TypeScript 类型检查）

```bash
cd G:/projects/code/aiops-assistant/aiops-web
npm run build
```

```
✓ built in 17.47s
```

- 命令实际为 `vue-tsc --noEmit && vite build`，类型检查 0 错误；severity 类型改为大写联合类型后所有引用点通过检查。
- 产物写入 `aiops-web/dist`（构建产物，未纳入提交）。

### 3.4 MCP 测试

```bash
cd G:/projects/code/aiops-assistant/aiops-mcp
./.venv/Scripts/python.exe -m pytest -q
```

```
...........                                                              [100%]
11 passed in 1.87s
```

新增 3 个超时相关用例：默认 70s、`AIOPS_API_TIMEOUT=90` 生效、非法值回退 70s。

---

## 4. 新增/扩展测试清单

| 测试类 | 用例数 | 覆盖点 |
|---|---|---|
| `AlertsControllerDetailTest`（新） | 2 | 告警详情使用可见性查询、无可见诊断时不返回 latestDiagnosis |
| `IncidentEventListenerTest`（新） | 3 | 监听事件转发到 IncidentService、监听内部异常被吞掉不破坏线程池 |
| `SecurityConfigCorsTest`（新） | 3 | 默认仅 localhost/127.0.0.1；自定义白名单去空白；空白配置回退默认 |
| `IncidentServiceImplTest`（新） | 2 | 自动关闭 `resolvedBy=null`；已关闭事件 ACK 抛 `ConflictException` |
| `AlertServiceImplDiagnosisPersistenceTest`（扩展） | 3→6 | 小写 severity 规范化为大写、warning→WARN、过滤参数规范化、已恢复告警 ACK 抛冲突异常 |
| `AiServiceImplTest`（扩展） | 9→11 | 解析 usage 的 prompt/completion tokens；usage 缺失/非法保持 null |
| `DiagnosisServiceImplTest`（扩展） | 15→16 | 成功写回时将 tokens 传入 `completeSuccess` |
| `KnowledgeIndexWorkerTest`（扩展） | 7→8 | 构造 Worker 不修改外部共享 `TransactionTemplate` 的传播行为 |
| `test_http_client.py`（MCP 扩展） | 8→11 | 默认超时 70、环境变量覆盖、非法值回退 |

---

## 5. 未执行的验证与原因

| 项目 | 原因 | 建议后续 |
|---|---|---|
| `DiagnosisReliabilityMySqlIT`（真实 MySQL 8 并发/事务/fencing 集成测试） | 需要独立空库 MySQL 8 实例与环境变量 `IT_MYSQL_*`，本机未准备 | 在 CI 增加 MySQL service 容器运行 |
| `docker compose -f docker-compose.full.yml` 冒烟（`compose-smoke.yml`） | 需要构建镜像与拉起多容器，耗时且依赖外部网络拉镜像 | push 分支后由 GitHub Actions 执行 |
| GitHub Actions 流水线 | 改动尚未推送到远端 | 推送 `feature/engineering-upgrade` 后观察三个 job |
| 前端无自动化单测 | 项目前端未配置 Vitest 等测试框架，仅 `vue-tsc` + 构建 | 后续可补充 Vitest + Vue Test Utils 覆盖关键组件 |

---

## 6. Git 变更检查

- 当前分支：`feature/engineering-upgrade`（基于 `main` `05390b6`）。
- 变更文件数：26 个已跟踪文件修改 + 11 个新文件（1 个生产类、4 个测试类、`docs/workbuddy-upgrade/` 6 份文档）。
- 未包含：`MarkdownChunkingServiceImpl.java` 中原有的空行改动保留在工作区、未纳入本次提交；未触碰密钥、数据库数据与生产配置。
- 详细差异可通过 `git diff main...feature/engineering-upgrade` 审阅。
