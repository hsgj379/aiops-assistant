"""
MCP HTTP 客户端重试策略契约。

只对幂等 GET 自动重试：POST（诊断 / 检索）在服务端可能已经真的执行过（会调用大模型），
网关回 504 时重试等于再烧一次 token，且结果不确定 —— 写操作是否重试由调用方决定。
"""
from aiops_mcp.http_client import AIOpsClient


def test_retry_strategy_only_allows_idempotent_get():
    client = AIOpsClient(base_url="http://127.0.0.1:8080", token="test-token")
    adapter = client.session.get_adapter("http://127.0.0.1:8080")

    assert adapter.max_retries.allowed_methods == frozenset(["GET"])
    assert adapter.max_retries.total == 2
    assert set(adapter.max_retries.status_forcelist) == {502, 503, 504}
