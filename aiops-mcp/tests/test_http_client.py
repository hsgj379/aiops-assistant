"""
MCP HTTP 客户端可靠性契约测试（不依赖真实网络，全部用 stub / mock）。

覆盖点：
1. 重试策略只允许幂等 GET；
2. 连接 / 读取超时分离，环境变量可配置，旧 AIOPS_API_TIMEOUT 向后兼容；
3. 4xx / 5xx 错误体统一截断，不原样回显；鉴权头 / 密钥一律脱敏；
4. Session 通过上下文管理器确定性释放，关闭后不可复用；
5. 一次超时 / 异常不会污染后续调用；
6. 错误文案绝不携带配置的 Bearer Token。
"""
from unittest.mock import MagicMock

import pytest
import requests

from aiops_mcp.http_client import (
    AIOpsClient,
    AIOpsError,
    MAX_ERROR_CHARS,
)


class FakeResp:
    """模拟 requests.Response 的最小实现。"""

    def __init__(self, status_code: int, text: str = "", payload: dict | None = None):
        self.status_code = status_code
        self.text = text
        self._payload = payload

    def json(self) -> dict:
        if self._payload is None:
            raise ValueError("not json")
        return self._payload


def make_client(token: str = "test-token") -> AIOpsClient:
    return AIOpsClient(base_url="http://127.0.0.1:8080", token=token)


# ----------------------------------------------------------------------
# 1. 重试策略
# ----------------------------------------------------------------------


def test_retry_strategy_only_allows_idempotent_get():
    client = make_client()
    adapter = client.session.get_adapter("http://127.0.0.1:8080")

    assert adapter.max_retries.allowed_methods == frozenset(["GET"])
    assert adapter.max_retries.total == 2
    assert set(adapter.max_retries.status_forcelist) == {502, 503, 504}


# ----------------------------------------------------------------------
# 2. 超时配置
# ----------------------------------------------------------------------


def test_default_timeouts_separated_connect_and_read(monkeypatch):
    monkeypatch.delenv("AIOPS_API_TIMEOUT", raising=False)
    monkeypatch.delenv("AIOPS_API_CONNECT_TIMEOUT", raising=False)
    monkeypatch.delenv("AIOPS_API_READ_TIMEOUT", raising=False)

    client = make_client()

    # 连接超时默认 5s；读取超时默认 70s（后端 AI read-timeout 60s，留 10s 余量）
    assert client.connect_timeout == 5
    assert client.read_timeout == 70


def test_connect_read_timeout_can_be_overridden_by_env(monkeypatch):
    monkeypatch.setenv("AIOPS_API_CONNECT_TIMEOUT", "3")
    monkeypatch.setenv("AIOPS_API_READ_TIMEOUT", "60")
    monkeypatch.delenv("AIOPS_API_TIMEOUT", raising=False)

    client = make_client()
    assert client.connect_timeout == 3
    assert client.read_timeout == 60


def test_legacy_timeout_env_sets_both_connect_and_read(monkeypatch):
    """旧环境变量 AIOPS_API_TIMEOUT 向后兼容：同时作为 connect / read 上限。"""
    monkeypatch.setenv("AIOPS_API_TIMEOUT", "45")
    monkeypatch.delenv("AIOPS_API_CONNECT_TIMEOUT", raising=False)
    monkeypatch.delenv("AIOPS_API_READ_TIMEOUT", raising=False)

    client = make_client()
    assert client.connect_timeout == 45
    assert client.read_timeout == 45


def test_invalid_env_timeout_falls_back_to_default(monkeypatch):
    monkeypatch.setenv("AIOPS_API_TIMEOUT", "not-a-number")
    monkeypatch.delenv("AIOPS_API_CONNECT_TIMEOUT", raising=False)
    monkeypatch.delenv("AIOPS_API_READ_TIMEOUT", raising=False)

    client = make_client()
    assert client.connect_timeout == 5
    assert client.read_timeout == 70


def test_request_passes_tuple_timeout_to_session():
    client = make_client()
    client.session = MagicMock()
    client.session.request.return_value = FakeResp(200, payload={"data": "ok"})

    client.get("/api/alerts")

    _, kwargs = client.session.request.call_args
    assert kwargs["timeout"] == (client.connect_timeout, client.read_timeout)


# ----------------------------------------------------------------------
# 3. 错误体截断与脱敏
# ----------------------------------------------------------------------


def test_4xx_body_is_truncated_not_echoed_raw():
    client = make_client()
    long_body = "敏感堆栈片段: " + "x" * 1000
    client.session = MagicMock()
    client.session.request.return_value = FakeResp(400, text=long_body, payload={})

    with pytest.raises(AIOpsError) as exc_info:
        client.get("/api/alerts")

    err = exc_info.value
    assert err.status_code == 400
    assert err.category == "http"
    # 外层错误文案有上限，超长部分被截断并带省略号
    assert len(str(err)) <= MAX_ERROR_CHARS
    assert "..." in str(err)
    # 原始长报文不得整体透出
    assert "x" * 301 not in str(err)


def test_5xx_body_is_truncated():
    client = make_client()
    client.session = MagicMock()
    client.session.request.return_value = FakeResp(503, text="y" * 800)

    with pytest.raises(AIOpsError) as exc_info:
        client.get("/api/alerts")

    err = exc_info.value
    assert err.status_code == 503
    assert len(str(err)) <= MAX_ERROR_CHARS
    assert "..." in str(err)


def test_error_body_sanitizes_authorization_and_secrets():
    client = make_client(token="configured-token-abc123")
    leaked = (
        "Authorization: Bearer leaked-jwt-xyz789; "
        'apiKey: "sk-secret-456"; password: hunter2'
    )
    client.session = MagicMock()
    client.session.request.return_value = FakeResp(400, text=leaked, payload={})

    with pytest.raises(AIOpsError) as exc_info:
        client.get("/api/alerts")

    message = str(exc_info.value)
    for secret in ("leaked-jwt-xyz789", "sk-secret-456", "hunter2", "configured-token-abc123"):
        assert secret not in message
    assert "[REDACTED]" in message


def test_error_message_never_contains_configured_token():
    """即使异常串里带出请求头，配置的 Bearer Token 也不得进入错误文案。"""
    client = make_client(token="bearer-token-999")
    client.session = MagicMock()
    client.session.request.side_effect = requests.exceptions.ConnectionError(
        "Authorization: Bearer bearer-token-999; Connection failed"
    )

    with pytest.raises(AIOpsError) as exc_info:
        client.get("/api/alerts")

    assert "bearer-token-999" not in str(exc_info.value)


# ----------------------------------------------------------------------
# 4. Session 生命周期
# ----------------------------------------------------------------------


def test_context_manager_closes_session_deterministically():
    client = make_client()
    with client as c:
        assert c.closed is False
    assert client.closed is True


def test_close_is_idempotent():
    client = make_client()
    client.close()
    assert client.closed is True
    # 重复关闭不抛异常
    client.close()
    assert client.closed is True


def test_closed_client_rejects_reuse():
    client = make_client()
    client.close()

    with pytest.raises(AIOpsError) as exc_info:
        client.get("/api/alerts")

    assert exc_info.value.category == "closed"


# ----------------------------------------------------------------------
# 5. 超时不污染后续调用
# ----------------------------------------------------------------------


def test_timeout_does_not_poison_subsequent_call():
    client = make_client()
    client.session = MagicMock()
    client.session.request.side_effect = [
        requests.exceptions.ConnectTimeout("connect timed out"),
        FakeResp(200, payload={"data": {"items": [1, 2]}}),
    ]

    # 第一次：超时 / 连接错误，被包装成 AIOpsError，不缓存任何失败状态
    with pytest.raises(AIOpsError) as first:
        client.get("/api/alerts")
    assert first.value.category in ("connect", "timeout")

    # 第二次：客户端仍可用，返回正常结果
    result = client.get("/api/alerts")
    assert result == {"items": [1, 2]}
    assert client.closed is False


def test_read_timeout_is_classified_as_timeout():
    client = make_client()
    client.session = MagicMock()
    client.session.request.side_effect = requests.exceptions.ReadTimeout("read timed out")

    with pytest.raises(AIOpsError) as exc_info:
        client.get("/api/alerts")

    assert exc_info.value.category == "timeout"
