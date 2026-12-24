# aiops-mcp 可靠性修复变更记录

- 分支：`feature/aiops-reliability-upgrade`，基线 HEAD `cadc59045cc00dd4528872609bb866fd6d08b5f9`
- 范围：仅 `aiops-mcp/` 下文件；未改 Java 后端、未改前端、未新增中间件或更换 SDK
- 验证环境：Python 3.13.13（venv 内），pytest 9.2.0，requests 2.34.2，mcp 1.12.1

## 一、改动文件清单

| 文件 | 说明 |
|---|---|
| `src/aiops_mcp/http_client.py` | 超时拆分、错误截断/脱敏、Session 生命周期、错误分类、内部 `login()` |
| `src/aiops_mcp/tools.py` | 错误语义改为 `ToolError`（框架序列化为 `isError=True`）、入参前置校验、每调用独立 Client |
| `tests/test_http_client.py` | 新增超时/截断/脱敏/Session 释放/超时隔离等契约测试 |
| `tests/test_tools.py` | 新增 isError 协议断言、截断脱敏、入参拒绝、并发隔离测试 |
| `README.md` | 环境变量、错误处理语义、并发与 Session 生命周期、登录边界说明更新 |
| `.env.example` | 新增 `AIOPS_API_CONNECT_TIMEOUT` / `AIOPS_API_READ_TIMEOUT`，保留旧版 `AIOPS_API_TIMEOUT` |

## 二、逐条变更（原问题 → 改动 → 验证）

### 1. 错误结果未设置 `isError`（原 AI-09）

- **原问题**：`tools.py:35-36`（改前）`_err` 返回普通 `[TextContent(...)]`；FastMCP 对普通内容构造 `CallToolResult` 时 `isError` 默认为 `false`，客户端只能解析文本前缀，协议层不可识别失败。
- **改动**：
  - `tools.py:70-90` `_err(ex)` 改为构造 `FastMCP ToolError`，携带结构化 payload：`{"category": ..., "status_code": ..., "message": ...}`，文本前缀 `[AIOps Error]`。
  - `tools.py` 6 个工具的 `except` 分支统一 `raise _err(ex)`；ToolError 由 MCP 框架序列化为 `CallToolResult(isError=True)`（本机 mcp 1.12.1 已核实：低层级 handler 仅在异常路径置 `isError=True`，直接回传 `CallToolResult` 会被 pydantic 模型迭代打散，不可用）。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_error_result_marks_is_error_through_protocol` 通过 —— 经低层级 handler 序列化后 `root.isError is True`；`test_success_result_is_not_error` 通过 —— 成功结果 `isError is False`。

### 2. 4xx 错误体原样回显、未截断（原 AI-10）

- **原问题**：`http_client.py:109-116`（改前）4xx 分支解包 `Result.message`，`message` 缺失时 `resp.text` 原样透出（line 113）；与 5xx 分支的 300 字符截断不对齐。
- **改动**：
  - `http_client.py:32-33` 新增 `MAX_ERROR_CHARS=512`（外层错误文案上限）、`BODY_DETAIL_LIMIT=300`（后端响应体细节上限）。
  - `http_client.py:59-76` 新增 `_safe_text`（压缩空白+截断+省略号）、`_sanitize`（脱敏）、`_clean_body`。
  - `http_client.py:232-242` 4xx 分支：优先取 `message/msg`，缺失时回退截断后的响应体；`http_client.py:229-231` 5xx 分支对齐同一套截断。
  - `http_client.py:89-99` `AIOpsError.__init__` 对外层消息强制截断+脱敏兜底。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_4xx_body_is_truncated_not_echoed_raw`、`test_5xx_body_is_truncated` 通过 —— 错误文案 ≤512 字符、带省略号、原始长报文不透出；`test_error_message_is_truncated` 通过 —— 最终 MCP 文本 ≤512。

### 3. 鉴权信息可能进入错误文案

- **原问题**：异常串若带出请求头（`Authorization: Bearer ...`、`apiKey/token/secret/password`），旧逻辑原样拼接，存在密钥暴露面。
- **改动**：
  - `http_client.py:36-44` 脱敏正则整段吃掉 Authorization 头（含 Bearer 后凭证）及常见密钥字段，替换为 `[REDACTED]`。
  - 客户端不记录任何请求头；错误文案与日志都不携带 Bearer Token。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_error_body_sanitizes_authorization_and_secrets`、`test_error_message_never_contains_configured_token` 通过 —— 断言 JWT / apiKey / 口令 / 配置 token 均不在错误文案中，`[REDACTED]` 存在。

### 4. 超时边界不清晰、connect/read 未分离

- **原问题**：`http_client.py:86`（改前）单个 `timeout` 值同时用于建连与读取；无分离配置；超时分类不可识别。
- **改动**：
  - `http_client.py:28-29` 默认值：建连 5s、读取 70s（后端 AI read-timeout 60s，留 10s 余量）。
  - `http_client.py:118-141` 构造函数：`connect_timeout` / `read_timeout` 可显式传入；环境变量 `AIOPS_API_CONNECT_TIMEOUT`、`AIOPS_API_READ_TIMEOUT` 分别覆盖；旧版 `AIOPS_API_TIMEOUT` 向后兼容（同时覆盖两者）；非法值/空值/≤0 回退默认。
  - `http_client.py:195` 请求使用 `(connect, read)` 元组超时；`http_client.py:199-216` 区分 `ConnectTimeout→connect`、`ReadTimeout→timeout`、`Timeout→timeout`、`ConnectionError→connect`。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_default_timeouts_separated_connect_and_read`、`test_connect_read_timeout_can_be_overridden_by_env`、`test_legacy_timeout_env_sets_both_connect_and_read`、`test_invalid_env_timeout_falls_back_to_default`、`test_request_passes_tuple_timeout_to_session`、`test_read_timeout_is_classified_as_timeout` 通过。

### 5. 超时/异常污染后续调用

- **原问题**：旧实现未明确失败状态是否缓存；一次超时后客户端是否可用无保障。
- **改动**：
  - 每个请求独立捕获异常，不写任何实例级失败缓存；`AIOpsClient` 除连接配置外无可变全局状态。
  - `http_client.py` 超时分类为可识别的 `category`，上层可据此判断重试。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_timeout_does_not_poison_subsequent_call` 通过 —— 第一次连接超时抛 `AIOpsError(category=connect/timeout)`，第二次正常返回数据，客户端未关闭、状态未污染；`test_timeout_in_one_call_does_not_break_others` 通过 —— 并发同批 10 次调用中 1 次超时、9 次成功。

### 6. Session / 连接生命周期未确定性释放（原 AI-11）

- **原问题**：`http_client.py:60`（改前）`self.session = requests.Session()`，类无 `close()`、无上下文管理器；`tools.py:19-21` 每次新建 Client 但不释放，长驻进程下连接/描述符缓慢累积。
- **改动**：
  - `http_client.py:169-184` 新增 `closed` 属性、幂等 `close()`、`__enter__/__exit__`；退出时 `session.close()` 释放连接池，异常路径同样关闭。
  - `http_client.py:191-192` 关闭后再请求抛 `AIOpsError(category=closed)`，禁止复用已关闭 Session。
  - `tools.py:153,216,235,266,285,312` 6 个工具统一 `with _client() as client:` 包裹调用。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_context_manager_closes_session_deterministically`、`test_close_is_idempotent`、`test_closed_client_rejects_reuse` 通过。

### 7. 并发安全策略与入参前置校验（原 AI-12）

- **原问题**：旧 `_client()` 虽每调用新建，但未约束 Session 并发使用边界；`query/service_name/alert_title/logs/metrics/knowledge_ids` 无长度/数量/非空前置校验，非法输入直达后端才被 400 拒绝。
- **改动**：
  - `tools.py:13-16,54-56` 明确并发策略：不持有模块级可变状态；`requests.Session` 非线程安全，**禁止多线程共享同一 Client**，并发场景每调用独立 Client，用完随上下文管理器关闭。
  - `tools.py:38-51` 入参上限对齐后端 DTO：诊断 `serviceName 128 / alertTitle 256 / alertLevel 32 / alertDescription 2000 / logs 8000 / metrics 4000 / environment 64`；检索 `query 2000`；诊断 `knowledgeIds ≤5`、检索 `knowledgeIds ≤10`。
  - `tools.py:98-127` 前置校验：必填非空、长度上限、知识库 ID 必须为正整数且不超限；非法输入在 MCP 层拒绝，不发 HTTP 请求，错误 `category=invalid_argument`。
- **验证**：
  - 命令：`.venv\Scripts\python.exe -m pytest -q`
  - 结果：`test_blank_required_argument_rejected_before_http_call`、`test_too_many_knowledge_ids_rejected_for_diagnose`、`test_too_many_knowledge_ids_rejected_for_search`、`test_non_positive_knowledge_ids_rejected` 通过（`fake_client.calls == []`，未触达后端）；`test_concurrent_tool_calls_are_isolated` 通过 —— 8 线程 ×20 次调用全部成功，参数各自独立记录、无串扰。

## 三、工具与后端真实接口对照（逐一复核控制器确认）

| MCP 工具 | 后端 REST 接口 | 控制器位置 | 真实联调 |
|---|---|---|---|
| `search_knowledge` | `POST /api/kb/search` | `KnowledgeRagController.java:58` | 已调通（返回 `{"total":0,"sources":[]}`，真实后端行为，非静态数据） |
| `diagnose_alert` | `POST /api/ai/diagnose` | `AiController.java:39` | **未触发联调**：避免消耗大模型额度；离线契约测试已覆盖参数收敛与错误语义 |
| `get_alert` | `GET /api/alerts/{id}` | `AlertsController.java:74` | 已调通（返回真实告警详情 id=3 / TestHighCPU） |
| `list_alerts` | `GET /api/alerts` | `AlertsController.java:60` | 已调通（返回 3 条真实告警） |
| `get_incident` | `GET /api/incidents/{id}` | `IncidentsController.java:47` | 已调通（返回真实 Incident id=2 / TestHighCPU） |
| `list_incidents` | `GET /api/incidents` | `IncidentsController.java:36` | 已调通（返回 2 条真实 Incident） |
| `AIOpsClient.login()`（内部方法，非 MCP 工具） | `POST /api/auth/login` | `AuthController.java:33` | 已调通（换取 152 字符 JWT） |

说明：MCP 工具层**不暴露登录工具**（by design）；Token 由调用方先调 `/api/auth/login` 获取，再通过 `AIOPS_API_TOKEN` 环境变量注入。

## 四、测试结果（真实输出）

- 命令：`aiops-mcp\.venv\Scripts\python.exe -m pytest -q`
- 结果：**32 passed in 2.45s**（基线 11 passed；新增 21 个用例，无失败、无跳过）
- 测试不依赖真实网络：HTTP 层用 `MagicMock` stub，工具层用 `FakeClient`；无任何用例直连后端。
- 编译检查：`.venv\Scripts\python.exe -m compileall -q src tests` 退出码 0。

## 五、真实联调状态

- 后端容器 `aiops-full-backend` @ `127.0.0.1:8080` 健康检查 200；未鉴权调用 `/api/alerts` 等正确返回 401 并被分类为 `category=auth`。
- 临时注册账号完成只读联调（list/get alerts、list/get incidents、search knowledge 均返回真实数据），**验完已从 `users` 表删除**，未留测试账号。
- `diagnose_alert` 真实 AI 诊断本轮未触发（原因：会调用大模型、消耗额度且长尾延迟；如需联调由总调度安排）。

## 六、需后端配合项

1. **无必须的后端代码改动**：MCP 已对齐现有 6 个 REST 端点，契约与后端 DTO 校验一致。
2. 若后续要在 MCP 暴露登录工具，`/api/auth/login` 已支持，无需改 Java；`AIOpsClient.login()` 内部方法可直接复用。
3. 审计 AI-01（自动诊断 RAG 恒空：`is_public` 恒 0 + `userId=null` 只查公开库）属后端检索链路问题，不在本轮 MCP 修复范围；MCP 侧以 Bearer Token 解析出的用户走本人库分支。
