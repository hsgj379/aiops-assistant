"""
MCP Server 契约测试（不依赖后端与百炼，全部用 FakeClient / stub）。

覆盖点：
1. register_tools 注册了 6 个工具，名称与 README 一致；
2. 必填参数在 JSON Schema 中被声明为 required（Agent 靠它决定传参）；
3. 参数越界时被服务端收敛（top_k、size），不把非法值打到后端；
4. 后端异常统一转成 ToolError，经 MCP 框架序列化为 CallToolResult(isError=True)；
5. 错误文案截断、脱敏，不泄露 Bearer Token；
6. 入参前置校验在 MCP 层即拒绝，不发 HTTP 请求；
7. 多线程并发调用互不干扰，不共享可变全局状态。
"""
import asyncio
import inspect
import json
from concurrent.futures import ThreadPoolExecutor

import pytest
from mcp.server.fastmcp import FastMCP
from mcp.server.fastmcp.exceptions import ToolError
from mcp.types import CallToolRequest, CallToolRequestParams

from aiops_mcp import tools as tools_module
from aiops_mcp.http_client import AIOpsError, MAX_ERROR_CHARS

EXPECTED_TOOLS = {
    "search_knowledge",
    "diagnose_alert",
    "get_alert",
    "list_alerts",
    "get_incident",
    "list_incidents",
}


def build_server() -> FastMCP:
    mcp = FastMCP("aiops-test")
    tools_module.register_tools(mcp)
    return mcp


def list_tools(mcp: FastMCP):
    """兼容 mcp 1.12 的 async list_tools。"""
    result = mcp.list_tools()
    if inspect.isawaitable(result):
        result = asyncio.run(result)
    return result


def tool_fn(mcp: FastMCP, name: str):
    """取注册后的原始函数，用于直接调用（绕过 MCP 传输层）。"""
    manager = mcp._tool_manager
    tool = manager._tools[name] if hasattr(manager, "_tools") else manager.get_tool(name)
    return getattr(tool, "fn", tool)


async def call_tool_protocol(mcp: FastMCP, name: str, arguments: dict):
    """走低层级 MCP 协议 handler，拿到最终 CallToolResult（含 isError）。"""
    handler = mcp._mcp_server.request_handlers[CallToolRequest]
    req = CallToolRequest(
        method="tools/call",
        params=CallToolRequestParams(name=name, arguments=arguments),
    )
    server_result = await handler(req)
    return server_result.root


class FakeClient:
    """记录调用参数的假后端客户端，实现上下文管理器协议。"""

    def __init__(self, result=None, error=None):
        self.result = result if result is not None else {"ok": True}
        self.error = error
        self.calls = []
        self._closed = False

    # 上下文管理器（对齐 AIOpsClient 生命周期约定）
    def __enter__(self) -> "FakeClient":
        return self

    def __exit__(self, exc_type, exc, tb) -> bool:
        self.close()
        return False

    def close(self) -> None:
        self._closed = True

    @property
    def closed(self) -> bool:
        return self._closed

    def _record(self, method, *args):
        self.calls.append((method, args))
        if self.error is not None:
            raise self.error
        return self.result

    def search_knowledge(self, query, knowledge_ids, top_k):
        return self._record("search_knowledge", query, knowledge_ids, top_k)

    def diagnose(self, payload):
        return self._record("diagnose", payload)

    def get_alert(self, alert_id):
        return self._record("get_alert", alert_id)

    def list_alerts(self, severity, status, service, page, size):
        return self._record("list_alerts", severity, status, service, page, size)

    def get_incident(self, incident_id):
        return self._record("get_incident", incident_id)

    def list_incidents(self, status, page, size):
        return self._record("list_incidents", status, page, size)


@pytest.fixture
def fake_client(monkeypatch):
    client = FakeClient()
    monkeypatch.setattr(tools_module, "_client", lambda: client)
    return client


# ----------------------------------------------------------------------
# 工具清单与 Schema
# ----------------------------------------------------------------------


def test_registers_expected_tools():
    mcp = build_server()
    names = {tool.name for tool in list_tools(mcp)}
    assert names == EXPECTED_TOOLS


def test_required_arguments_declared_in_schema():
    mcp = build_server()
    schemas = {tool.name: tool.inputSchema for tool in list_tools(mcp)}

    assert schemas["search_knowledge"]["required"] == ["query"]
    assert set(schemas["diagnose_alert"]["required"]) == {"service_name", "alert_title"}
    assert schemas["get_alert"]["required"] == ["alert_id"]
    assert schemas["get_incident"]["required"] == ["incident_id"]
    # 列表类工具全部参数可选，便于 Agent 直接空参调用
    assert schemas["list_alerts"].get("required", []) == []
    assert schemas["list_incidents"].get("required", []) == []


# ----------------------------------------------------------------------
# 参数收敛
# ----------------------------------------------------------------------


def test_search_knowledge_clamps_top_k(fake_client):
    fn = tool_fn(build_server(), "search_knowledge")

    fn(query="连接池耗尽", top_k=99)
    fn(query="连接池耗尽", top_k=0)

    assert fake_client.calls[0][1][2] == 10
    assert fake_client.calls[1][1][2] == 1


def test_list_alerts_clamps_size(fake_client):
    fn = tool_fn(build_server(), "list_alerts")

    fn(size=1000)

    method, args = fake_client.calls[0]
    assert method == "list_alerts"
    assert args[4] == 100  # size 被收敛到上限


def test_diagnose_alert_drops_empty_optional_fields(fake_client):
    fn = tool_fn(build_server(), "diagnose_alert")

    fn(service_name="payment-api", alert_title="5xx 突增", logs="", metrics=None)

    payload = fake_client.calls[0][1][0]
    assert payload["serviceName"] == "payment-api"
    assert payload["alertTitle"] == "5xx 突增"
    assert "logs" not in payload and "metrics" not in payload
    assert payload["useRag"] is True


def test_empty_search_result_has_placeholder(fake_client):
    fake_client.result = None
    fn = tool_fn(build_server(), "search_knowledge")

    content = fn(query="不存在的故障")

    assert content[0].text == "(无结果)"


# ----------------------------------------------------------------------
# 错误语义：isError / 截断 / 脱敏
# ----------------------------------------------------------------------


def test_backend_error_raises_tool_error(monkeypatch):
    monkeypatch.setattr(
        tools_module,
        "_client",
        lambda: FakeClient(error=AIOpsError("后端不可达: connection refused", category="connect")),
    )
    fn = tool_fn(build_server(), "get_alert")

    with pytest.raises(ToolError) as exc_info:
        fn(alert_id=42)

    text = str(exc_info.value)
    assert text.startswith("[AIOps Error]")
    payload = json.loads(text[len("[AIOps Error] "):])
    assert payload["category"] == "connect"
    assert "connection refused" in payload["message"]


def test_error_result_marks_is_error_through_protocol(monkeypatch):
    """经低层级 handler 序列化后，失败结果必须 CallToolResult.isError=True。"""
    monkeypatch.setattr(
        tools_module,
        "_client",
        lambda: FakeClient(error=AIOpsError("无法连接到后端", category="connect")),
    )
    mcp = build_server()

    result = asyncio.run(call_tool_protocol(mcp, "get_alert", {"alert_id": 42}))

    assert result.isError is True
    assert "无法连接到后端" in result.content[0].text


def test_success_result_is_not_error(monkeypatch):
    client = FakeClient(result={"items": [{"id": 1}]})
    monkeypatch.setattr(tools_module, "_client", lambda: client)
    mcp = build_server()

    result = asyncio.run(call_tool_protocol(mcp, "list_alerts", {}))

    assert result.isError is False
    assert '"items"' in result.content[0].text


def test_error_message_is_truncated(monkeypatch):
    long_message = "超长错误报文: " + "z" * 1000
    monkeypatch.setattr(
        tools_module,
        "_client",
        lambda: FakeClient(error=AIOpsError(long_message, category="http")),
    )
    fn = tool_fn(build_server(), "get_alert")

    with pytest.raises(ToolError) as exc_info:
        fn(alert_id=42)

    text = str(exc_info.value)
    # 最终 MCP 文本不超过外层上限；message 字段另受 MESSAGE_CAP 约束
    assert len(text) <= MAX_ERROR_CHARS
    payload = json.loads(text[len("[AIOps Error] "):])
    assert len(payload["message"]) <= MAX_ERROR_CHARS


def test_error_message_does_not_leak_token(monkeypatch):
    leaked = "Authorization: Bearer jwt-leaked-111; token: tok-secret-222"
    monkeypatch.setattr(
        tools_module,
        "_client",
        lambda: FakeClient(error=AIOpsError(leaked, category="http")),
    )
    fn = tool_fn(build_server(), "get_alert")

    with pytest.raises(ToolError) as exc_info:
        fn(alert_id=42)

    text = str(exc_info.value)
    assert "jwt-leaked-111" not in text
    assert "tok-secret-222" not in text


# ----------------------------------------------------------------------
# 入参前置校验（不发 HTTP 请求）
# ----------------------------------------------------------------------


def test_blank_required_argument_rejected_before_http_call(fake_client):
    fn = tool_fn(build_server(), "diagnose_alert")

    with pytest.raises(ToolError) as exc_info:
        fn(service_name="   ", alert_title="5xx 突增")

    payload = json.loads(str(exc_info.value)[len("[AIOps Error] "):])
    assert payload["category"] == "invalid_argument"
    # 非法输入未到达后端
    assert fake_client.calls == []


def test_too_many_knowledge_ids_rejected_for_diagnose(fake_client):
    fn = tool_fn(build_server(), "diagnose_alert")

    with pytest.raises(ToolError) as exc_info:
        fn(
            service_name="order-service",
            alert_title="High 5xx",
            knowledge_ids=[1, 2, 3, 4, 5, 6],
        )

    payload = json.loads(str(exc_info.value)[len("[AIOps Error] "):])
    assert payload["category"] == "invalid_argument"
    assert fake_client.calls == []


def test_too_many_knowledge_ids_rejected_for_search(fake_client):
    fn = tool_fn(build_server(), "search_knowledge")

    with pytest.raises(ToolError) as exc_info:
        fn(query="连接池耗尽", knowledge_ids=list(range(1, 12)))

    payload = json.loads(str(exc_info.value)[len("[AIOps Error] "):])
    assert payload["category"] == "invalid_argument"
    assert fake_client.calls == []


def test_non_positive_knowledge_ids_rejected(fake_client):
    fn = tool_fn(build_server(), "search_knowledge")

    with pytest.raises(ToolError) as exc_info:
        fn(query="连接池耗尽", knowledge_ids=[1, -2])

    payload = json.loads(str(exc_info.value)[len("[AIOps Error] "):])
    assert payload["category"] == "invalid_argument"
    assert fake_client.calls == []


# ----------------------------------------------------------------------
# 并发安全
# ----------------------------------------------------------------------


def test_concurrent_tool_calls_are_isolated(monkeypatch):
    """多线程并发调用：每个调用互不干扰，不共享可变全局状态。"""
    client = FakeClient(result={"items": ["result"]})
    monkeypatch.setattr(tools_module, "_client", lambda: client)
    fn = tool_fn(build_server(), "list_alerts")

    def one_call(i: int):
        return fn(severity="CRITICAL", page=i, size=5)

    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(one_call, range(20)))

    assert len(results) == 20
    # 20 次调用全部成功，参数各自独立记录，无串扰
    assert len(client.calls) == 20
    pages = [call[1][3] for call in client.calls]
    assert sorted(pages) == list(range(20))
    for content in results:
        assert json.loads(content[0].text) == {"items": ["result"]}


def test_timeout_in_one_call_does_not_break_others(monkeypatch):
    """并发场景下，一次超时 / 异常不影响同批其他调用。"""
    client = FakeClient()
    monkeypatch.setattr(tools_module, "_client", lambda: client)

    calls = []
    fail_next = {"n": 0}

    def fake_list_alerts(severity, status, service, page, size):
        calls.append(page)
        if fail_next["n"] == 0:
            fail_next["n"] += 1
            raise AIOpsError("读取超时", category="timeout")
        return {"items": [page]}

    client.list_alerts = fake_list_alerts
    fn = tool_fn(build_server(), "list_alerts")

    def one_call(i: int):
        try:
            return ("ok", fn(page=i, size=5))
        except ToolError:
            return ("err", None)

    with ThreadPoolExecutor(max_workers=4) as pool:
        outcomes = list(pool.map(one_call, range(10)))

    statuses = [status for status, _ in outcomes]
    assert statuses.count("err") == 1
    assert statuses.count("ok") == 9
    assert len(calls) == 10
