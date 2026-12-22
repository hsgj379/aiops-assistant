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


def test_default_timeout_covers_backend_ai_read_timeout(monkeypatch):
    """后端 AI read-timeout 默认 60s，客户端默认超时必须更大，否则诊断被提前掐断。"""
    monkeypatch.delenv("AIOPS_API_TIMEOUT", raising=False)
    client = AIOpsClient(base_url="http://127.0.0.1:8080", token="test-token")
    assert client.timeout == 70


def test_timeout_can_be_overridden_by_env(monkeypatch):
    monkeypatch.setenv("AIOPS_API_TIMEOUT", "90")
    client = AIOpsClient(base_url="http://127.0.0.1:8080", token="test-token")
    assert client.timeout == 90


def test_invalid_env_timeout_falls_back_to_default(monkeypatch):
    monkeypatch.setenv("AIOPS_API_TIMEOUT", "not-a-number")
    client = AIOpsClient(base_url="http://127.0.0.1:8080", token="test-token")
    assert client.timeout == 70
