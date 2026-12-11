"""
MCP Server 契约测试。

不依赖后端与百炼：只验证「工具契约」和「错误映射」这两件客户端能感知的事。

覆盖点：
1. register_tools 注册了 6 个工具，名称与 README 一致；
2. 必填参数在 JSON Schema 中被声明为 required（Agent 靠它决定传参）；
3. 参数越界时被服务端收敛（top_k、size），不把非法值打到后端；
4. 后端异常统一转成 [AIOps Error] 文本，而不是让 MCP 客户端看到裸异常。
"""
import asyncio
import inspect

import pytest
from mcp.server.fastmcp import FastMCP

from aiops_mcp import tools as tools_module
from aiops_mcp.http_client import AIOpsError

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


class FakeClient:
    """记录调用参数的假后端客户端。"""

    def __init__(self, result=None, error=None):
        self.result = result if result is not None else {"ok": True}
        self.error = error
        self.calls = []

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


def test_backend_error_mapped_to_text(monkeypatch):
    monkeypatch.setattr(
        tools_module,
        "_client",
        lambda: FakeClient(error=AIOpsError("后端不可达: connection refused")),
    )
    fn = tool_fn(build_server(), "get_alert")

    content = fn(alert_id=42)

    assert len(content) == 1
    assert content[0].text.startswith("[AIOps Error]")
    assert "connection refused" in content[0].text


def test_empty_search_result_has_placeholder(fake_client):
    fake_client.result = None
    fn = tool_fn(build_server(), "search_knowledge")

    content = fn(query="不存在的故障")

    assert content[0].text == "(无结果)"
