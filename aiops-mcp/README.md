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

| 情况 | Tool 返回 |
|---|---|
| 后端未启动 | `[AIOps Error] 无法连接到 http://...` |
| Token 过期 | `[AIOps Error] 认证失败 (401)` |
| 资源不存在 | `[AIOps Error] 资源不存在 (404): ...` |
| 超时（默认 70s，可用 `AIOPS_API_TIMEOUT` 覆盖） | `[AIOps Error] 请求超时 ...` |
| 业务异常 | `[AIOps Error] 请求错误 (xxx): <message>` |

所有错误都会被 Tool 捕获并格式化成 `TextContent`，不会抛到 MCP 框架层。

---

## 8. 测试

```bash
# 验证模块能正常加载 + 6 个 Tool 已注册
python -c "from aiops_mcp.server import mcp; print([t.name for t in mcp._tool_manager.tools.values()])"

# 走一遍 list_alerts —— 需要后端 + Token
set AIOPS_API_URL=http://127.0.0.1:8080
set AIOPS_API_TOKEN=eyJhbGciOi...
python -c "
from aiops_mcp.tools import list_alerts
r = list_alerts(severity='CRITICAL', page=0, size=5)
for c in r: print(c.text)
"
```

---

## 9. 已知限制

- `POST /api/kb/search` 的 `topK` 范围是 1~10（后端校验），MCP Tool 层已经在 1~10 内再 clamp 一次。
- `diagnose_alert` 是**同步阻塞**调用（AI 模型响应慢时可能接近后端 `AI_TIMEOUT`，默认 60s）。客户端默认超时 70s（比后端多留 10s 余量），可用环境变量 `AIOPS_API_TIMEOUT` 调整；不要设得比后端小，否则会出现「后端已成功、客户端却报超时」。
- mcp 1.12.1 在 Python 3.14 + pydantic 2.14 上需要对 `func_metadata.py` 做一行 `eval_type_backport → eval_type` 的兼容（见本仓库 `.gitignore` 上方备注）。本项目 `pyproject.toml` 声明 `python >= 3.12`，pydantic 建议 `2.10 ~ 2.13`。
