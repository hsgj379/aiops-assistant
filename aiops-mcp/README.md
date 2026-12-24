# aiops-mcp

AIOps Assistant 的 Python MCP Server（基于官方 `mcp==1.12.1`）。  
为 LLM Agent 提供故障诊断、告警 / Incident 查询、知识库 RAG 检索等 6 个 Tool，底层通过 HTTP 调用 Spring Boot 后端。

---

## 1. 功能概览

| Tool | 说明 | 后端 API |
|---|---|---|
| `search_knowledge` | RAG 检索指定 query 最相关的知识库条目 | `POST /api/kb/search` |
| `diagnose_alert` | 触发 AI 故障诊断，返回根因分析 / 排查步骤 / 建议 | `POST /api/ai/diagnose` |
| `get_alert` | 查询单条告警详情（含关联 Incident + 最新诊断） | `GET /api/alerts/{id}` |
| `list_alerts` | 分页列出告警，可按 severity / status / service 过滤 | `GET /api/alerts` |
| `get_incident` | 查询单条 Incident 详情 | `GET /api/incidents/{id}` |
| `list_incidents` | 分页列出 Incident，可按 status 过滤 | `GET /api/incidents` |

所有 Tool 都需要后端 Spring Boot 运行中（默认 `http://127.0.0.1:8080`）。  
**需要 JWT 认证的端点**（以上 6 个里除了 `/api/webhook/**` 和 `/api/health` 以外都需要）通过环境变量 `AIOPS_API_TOKEN` 提供。

---

## 2. 环境变量

复制 [`.env.example`](.env.example) 为 `.env` 并填入：

```env
# AIOps Assistant 后端 API base URL
AIOPS_API_URL=http://127.0.0.1:8080

# 登录后拿到的 JWT Token
# （POST /api/auth/login 返回的 token 字段）
AIOPS_API_TOKEN=eyJhbGciOi...

# 建连超时（秒），默认 5；未设置时回退 AIOPS_API_TIMEOUT
AIOPS_API_CONNECT_TIMEOUT=5
# 读取超时（秒），默认 70，需大于后端 AI_TIMEOUT（默认 60s）；未设置时回退 AIOPS_API_TIMEOUT
AIOPS_API_READ_TIMEOUT=70
# 旧版统一超时（秒）：同时作为 connect / read 上限，被上面两个变量优先覆盖
AIOPS_API_TIMEOUT=70
```

获取 Token：

```bash
curl -X POST http://127.0.0.1:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}'
```

---

## 3. 安装

要求 Python 3.12+。

```bash
cd aiops-mcp
pip install -e .
```

---

## 4. 启动

MCP Server 用 **stdio** transport 启动（MCP CLI 默认模式）：

```bash
python -m aiops_mcp.server
# 或者安装后：
aiops-mcp
```

也可以用官方 `mcp` CLI 跑：

```bash
mcp run python -m aiops_mcp.server
```

Windows PowerShell 下建议先 `Set-Content` 或确保 `chcp 65001`，避免中文响应乱码。

---

## 5. MCP Client 配置示例

### Claude Desktop (`~/.claude/claude_desktop_config.json`)

```json
{
  "mcpServers": {
    "aiops-assistant": {
      "command": "python",
      "args": ["-m", "aiops_mcp.server"],
      "cwd": "G:/projects/code/aiops-assistant/aiops-mcp",
      "env": {
        "AIOPS_API_URL": "http://127.0.0.1:8080",
        "AIOPS_API_TOKEN": "eyJhbGciOi..."
      }
    }
  }
}
```

### Cline (`settings.json`)

```json
{
  "mcpServers": {
    "aiops-assistant": {
      "command": "python",
      "args": ["-m", "aiops_mcp.server"],
      "cwd": "G:/projects/code/aiops-assistant/aiops-mcp",
      "env": {
        "AIOPS_API_URL": "http://127.0.0.1:8080",
        "AIOPS_API_TOKEN": "eyJhbGciOi..."
      }
    }
  }
}
```

---

## 6. Tool 参数详解

### `search_knowledge`
```json
{
  "query": "Prometheus target scrape failed",
  "knowledge_ids": [1, 2],
  "top_k": 5
}
```

### `diagnose_alert`
```json
{
  "service_name": "order-service",
  "alert_title": "High 5xx Error Rate",
  "alert_level": "CRITICAL",
  "alert_description": "5xx rate > 10% for 5m",
  "environment": "prod-cluster-01",
  "use_rag": true
}
```

### `list_alerts` / `list_incidents`
```json
{ "severity": "CRITICAL", "status": "FIRING", "page": 0, "size": 20 }
```

### `get_alert` / `get_incident`
```json
{ "alert_id": 42 }
```

---

## 7. 错误处理

错误统一包装成 FastMCP 的 `ToolError` 抛出，由 MCP 框架序列化为
`CallToolResult(isError=True, content=[TextContent(...)])`，客户端可在协议层机器识别失败，
不必解析文本前缀。

错误文本结构（前缀 `[AIOps Error]` 便于日志检索，后跟一段 JSON）：

```json
{
  "category": "timeout",
  "status_code": null,
  "message": "读取超时 (GET /api/alerts): 等待后端响应超过 70s 上限"
}
```

| 情况 | category | status_code |
|---|---|---|
| 后端未启动 / 连接失败 | `connect` | `null` |
| 建连超时 | `connect` | `null` |
| 读取超时 | `timeout` | `null` |
| Token 过期 / 未认证 (401) | `auth` | `401` |
| 无权访问 (403) | `forbidden` | `403` |
| 资源不存在 (404) | `not_found` | `404` |
| 4xx / 5xx HTTP 错误 | `http` | 后端状态码 |
| 业务错误（Result.code != 200） | `business` | 业务码 |
| 入参非法（MCP 层前置校验拒绝） | `invalid_argument` | `null` |

安全边界：

- 外层错误文案上限 **512 字符**；后端响应体细节另限 300 字符，超出截断并带省略号，不原样回显；
- `Authorization` 头、`apiKey`、`token`、`secret`、`password` 等鉴权信息一律脱敏为 `[REDACTED]`，
  错误文案与日志都不会携带 Bearer Token；
- 一次超时 / 异常不会缓存失败状态，后续调用不受污染；
- Session 随 `with AIOpsClient()` 上下文管理器确定性关闭，异常路径同样释放。

---

## 8. 测试

```bash
# 离线契约测试（不依赖后端 / 网络）
.venv\Scripts\python.exe -m pytest -q

# 验证模块能正常加载 + 6 个 Tool 已注册
.venv\Scripts\python.exe -c "import asyncio; from aiops_mcp.server import mcp; print([t.name for t in asyncio.run(mcp.list_tools())])"

# 走一遍 list_alerts —— 需要后端 + Token
set AIOPS_API_URL=http://127.0.0.1:8080
set AIOPS_API_TOKEN=eyJhbGciOi...
.venv\Scripts\python.exe -c "
import asyncio
from aiops_mcp.server import mcp
async def main():
    result = await mcp.call_tool('list_alerts', {'severity': 'CRITICAL', 'page': 0, 'size': 5})
    for c in result:
        print(c.text)
asyncio.run(main())
"
```

---

## 9. 已知限制

- `POST /api/kb/search` 的 `topK` 范围是 1~10（后端校验），MCP Tool 层已经在 1~10 内再 clamp 一次。
- `diagnose_alert` 是**同步阻塞**调用（AI 模型响应慢时可能接近后端 `AI_TIMEOUT`，默认 60s）。读取超时默认 70s（比后端多留 10s 余量），建连超时默认 5s；分别可用 `AIOPS_API_READ_TIMEOUT` / `AIOPS_API_CONNECT_TIMEOUT` 调整，旧版 `AIOPS_API_TIMEOUT` 仍兼容（同时覆盖两者）。读超时不要设得比后端小，否则会出现「后端已成功、客户端却报超时」。
- 并发安全：`requests.Session` 不是线程安全的，**不要在多线程之间共享同一个 Client**；每个工具调用都使用独立 Client，用完随上下文管理器关闭。MCP 层不持有跨调用的可变全局状态。
- 登录入口：MCP 工具层**不暴露**登录工具。Token 由调用方先调 `POST /api/auth/login` 换取，再通过 `AIOPS_API_TOKEN` 环境变量注入；`AIOpsClient.login(username, password)` 仅作为客户端内部方法保留。
- mcp 1.12.1 在 Python 3.14 + pydantic 2.14 上需要对 `func_metadata.py` 做一行 `eval_type_backport → eval_type` 的兼容（见本仓库 `.gitignore` 上方备注）。本项目 `pyproject.toml` 声明 `python >= 3.12`，pydantic 建议 `2.10 ~ 2.13`。
