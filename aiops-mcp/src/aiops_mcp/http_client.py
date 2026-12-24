"""
Spring Boot AIOps Assistant API HTTP Client.

所有方法返回 Result.data 里的内容（Spring Boot 通用响应体），
错误以 AIOpsError 异常形式抛出，由上层 MCP Tool 捕获并转换为 MCP 错误结果。

可靠性约定：
- 连接 / 读取超时分离，均可通过环境变量配置；
- 错误文案统一截断、脱敏，不回显原始响应体，也不泄露鉴权头；
- Session 通过上下文管理器确定性释放，异常路径同样关闭；
- 不保存任何跨调用的可变全局状态；requests.Session 本身不是线程安全的，
  每个并发调用都应使用独立 Client（见 tools.py 的 `with AIOpsClient()`）。
"""
from __future__ import annotations

import os
import re
from typing import Any, Optional

import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

# --- 超时默认值 ---------------------------------------------------------------
# 连接超时：建立 TCP 连接的上限，默认 5s；
# 读取超时：等待后端响应的上限，默认 70s（后端 AI read-timeout 60s，留 10s 余量，
# 否则 diagnose_alert 会在后端还在等模型时先抛「请求超时」，而后端其实已成功落库）。
DEFAULT_CONNECT_TIMEOUT = 5
DEFAULT_READ_TIMEOUT = 70

# 错误文案外层长度上限（字符）；后端响应体细节另限 BODY_DETAIL_LIMIT。
MAX_ERROR_CHARS = 512
BODY_DETAIL_LIMIT = 300

# 脱敏规则：请求头 / 响应体里出现的鉴权信息一律不进入错误文案。
_REDACT_PATTERNS = [
    # 整段吃掉 Authorization 头（含 Bearer 后的凭证），避免 token 残留在文案里
    re.compile(r"Authorization\s*:\s*(?:Bearer\s+)?[A-Za-z0-9._\-]+", re.IGNORECASE),
    re.compile(r"Bearer\s+[A-Za-z0-9._\-]+", re.IGNORECASE),
    re.compile(
        r"(?i)(?:api[-_]?key|access[-_]?token|token|secret|password|passwd)\s*[:=]\s*"
        r"[\"']?[A-Za-z0-9._\-]+[\"']?"
    ),
]


def _env_positive_int(name: str, fallback: int) -> int:
    """读取环境变量中的正整数；空值 / 非整数 / <=0 均回退 fallback。"""
    raw = (os.getenv(name) or "").strip()
    if not raw:
        return fallback
    try:
        value = int(raw)
        return value if value > 0 else fallback
    except ValueError:
        return fallback


def _safe_text(text: str, limit: int = BODY_DETAIL_LIMIT) -> str:
    """压缩空白后截断到 limit 字符，超出部分以省略号标记。"""
    if text is None:
        return ""
    text = re.sub(r"\s+", " ", str(text)).strip()
    return text[:limit] + ("..." if len(text) > limit else "")


def _sanitize(text: str) -> str:
    """脱敏：把鉴权头 / 密钥 / 口令替换为 [REDACTED]。"""
    redacted = str(text)
    for pattern in _REDACT_PATTERNS:
        redacted = pattern.sub("[REDACTED]", redacted)
    return redacted


def _clean_body(text: str, limit: int = BODY_DETAIL_LIMIT) -> str:
    return _safe_text(_sanitize(text), limit)


class AIOpsError(Exception):
    """Spring Boot API 返回的业务错误 / 连接错误 / 超时错误。

    Attributes:
        status_code: 后端 HTTP 状态码；本地连接 / 超时错误为 None。
        category: 错误分类，便于上层机器识别：
            auth / forbidden / not_found / connect / timeout / http /
            business / invalid_argument / closed / request。
    """

    def __init__(
        self,
        message: str,
        status_code: Optional[int] = None,
        category: str = "request",
    ) -> None:
        # 外层错误文案强制截断 + 脱敏，杜绝长报文 / 密钥进入 MCP 上下文。
        message = _clean_body(message, MAX_ERROR_CHARS)
        super().__init__(message)
        self.status_code = status_code
        self.category = category


class AIOpsClient:
    """
    AIOps Assistant HTTP Client.

    - base_url:       默认从环境变量 AIOPS_API_URL 读
    - token:          默认从环境变量 AIOPS_API_TOKEN 读（Bearer Token）
    - connect_timeout: 建连超时秒数；缺省 AIOPS_API_CONNECT_TIMEOUT，再回退 AIOPS_API_TIMEOUT，再回退 5s
    - read_timeout:    读超时秒数；缺省 AIOPS_API_READ_TIMEOUT，再回退 AIOPS_API_TIMEOUT，再回退 70s
                      （读超时必须大于后端 AI 读超时 60s，避免后端仍在诊断时客户端先超时）

    Session 生命周期：
    - 推荐 `with AIOpsClient() as client:` 用法，退出时确定性关闭；
    - 也可显式调用 close()；重复关闭是幂等的；
    - 关闭后再发请求会抛 AIOpsError(category="closed")，不允许复用已关闭的 Session。
    """

    def __init__(
        self,
        base_url: Optional[str] = None,
        token: Optional[str] = None,
        timeout: Optional[int] = None,
        connect_timeout: Optional[int] = None,
        read_timeout: Optional[int] = None,
    ) -> None:
        self.base_url = (base_url or os.getenv("AIOPS_API_URL", "http://127.0.0.1:8080")).rstrip("/")
        self.token = token or os.getenv("AIOPS_API_TOKEN", "")

        # 兼容旧参数 timeout：同时作为 connect / read 上限；
        # 未显式传入时再分别读 CONNECT / READ 环境变量，最后回退默认值。
        legacy_timeout = timeout if timeout is not None else _env_positive_int("AIOPS_API_TIMEOUT", 0)
        self.connect_timeout = (
            connect_timeout
            if connect_timeout is not None
            else (legacy_timeout or _env_positive_int("AIOPS_API_CONNECT_TIMEOUT", DEFAULT_CONNECT_TIMEOUT))
        )
        self.read_timeout = (
            read_timeout
            if read_timeout is not None
            else (legacy_timeout or _env_positive_int("AIOPS_API_READ_TIMEOUT", DEFAULT_READ_TIMEOUT))
        )

        self.session = requests.Session()
        self._closed = False

        if self.token:
            self.session.headers["Authorization"] = f"Bearer {self.token}"
        self.session.headers["Content-Type"] = "application/json"
        self.session.headers["Accept"] = "application/json"

        # 只对幂等的 GET 自动重试。
        # POST / PUT / DELETE 在服务端可能已经执行（诊断会真的调用大模型），网关回 504 时
        # 重试等于再烧一次 token，而且拿到的还是不确定结果；写操作是否重试交给调用方决定。
        retry_strategy = Retry(
            total=2,
            backoff_factor=0.5,
            status_forcelist=[502, 503, 504],
            allowed_methods=frozenset(["GET"]),
            raise_on_status=False,
        )
        adapter = HTTPAdapter(max_retries=retry_strategy)
        self.session.mount("http://", adapter)
        self.session.mount("https://", adapter)

    # ------------------------------------------------------------------
    # 生命周期
    # ------------------------------------------------------------------

    @property
    def closed(self) -> bool:
        return self._closed

    def close(self) -> None:
        """释放 Session 及其连接池；幂等，异常路径调用也安全。"""
        if not self._closed:
            self.session.close()
            self._closed = True

    def __enter__(self) -> "AIOpsClient":
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> bool:
        self.close()
        return False

    # ------------------------------------------------------------------
    # 底层 request
    # ------------------------------------------------------------------

    def request(self, method: str, path: str, **kwargs: Any) -> Any:
        if self._closed:
            raise AIOpsError("HTTP 客户端已关闭，不能复用", category="closed")

        url = f"{self.base_url}{path}"
        kwargs.setdefault("timeout", (self.connect_timeout, self.read_timeout))

        try:
            resp = self.session.request(method, url, **kwargs)
        except requests.exceptions.ConnectTimeout:
            raise AIOpsError(
                f"连接超时 ({method} {path}): 建立连接超过 {self.connect_timeout}s 上限",
                category="connect",
            )
        except requests.exceptions.ReadTimeout:
            raise AIOpsError(
                f"读取超时 ({method} {path}): 等待后端响应超过 {self.read_timeout}s 上限",
                category="timeout",
            )
        except requests.exceptions.Timeout:
            raise AIOpsError(f"请求超时 ({method} {path})", category="timeout")
        except requests.exceptions.ConnectionError:
            raise AIOpsError(
                f"无法连接到 {self.base_url} —— 后端是否已启动？", category="connect"
            )
        except requests.exceptions.RequestException as e:
            raise AIOpsError(f"HTTP 请求异常: {e}", category="request")

        # 认证类错误
        if resp.status_code == 401:
            raise AIOpsError(
                "认证失败 (401) —— 请检查 AIOPS_API_TOKEN 是否有效，或后端是否开启认证",
                status_code=401,
                category="auth",
            )
        if resp.status_code == 403:
            raise AIOpsError("无权访问 (403)", status_code=403, category="forbidden")
        if resp.status_code == 404:
            raise AIOpsError(f"资源不存在 (404): {method} {path}", status_code=404, category="not_found")
        if resp.status_code >= 500:
            detail = _clean_body(resp.text)
            raise AIOpsError(f"服务端错误 ({resp.status_code}): {detail}", status_code=resp.status_code, category="http")
        if resp.status_code >= 400:
            # 4xx 客户端错误 —— 优先解包 Result 里的 message；缺失时回退截断后的响应体，
            # 绝不把原始 body 整体透出。
            msg: Optional[str] = None
            try:
                body = resp.json()
                msg = body.get("message") or body.get("msg")
            except Exception:
                msg = None
            msg = _clean_body(str(msg)) if msg else _clean_body(resp.text)
            raise AIOpsError(f"请求错误 ({resp.status_code}): {msg}", status_code=resp.status_code, category="http")

        # 2xx：解包 Spring Boot Result
        try:
            body = resp.json()
        except ValueError:
            # 纯文本 / 空响应
            return {"raw": resp.text} if resp.text else None

        # Result.code != 200 的兜底（GlobalExceptionHandler 已经把错误变成 HTTP 4xx/5xx 了，
        # 这里是业务层自己手动 Result.fail(200 包装的异常) 的兜底）
        if isinstance(body, dict) and body.get("code") not in (None, 200):
            msg = _clean_body(str(body.get("message")))
            raise AIOpsError(
                f"业务错误 (code={body.get('code')}): {msg}",
                status_code=body.get("code"),
                category="business",
            )

        if isinstance(body, dict) and "data" in body:
            return body["data"]
        return body

    def get(self, path: str, params: Optional[dict] = None) -> Any:
        return self.request("GET", path, params=params)

    def post(self, path: str, json: Optional[dict] = None) -> Any:
        return self.request("POST", path, json=json)

    # ------------------------------------------------------------------
    # 业务方法
    # ------------------------------------------------------------------

    # --- 知识库检索 ---
    def search_knowledge(
        self,
        query: str,
        knowledge_ids: Optional[list[int]] = None,
        top_k: int = 5,
    ) -> Any:
        payload: dict[str, Any] = {"query": query, "topK": top_k}
        if knowledge_ids:
            payload["knowledgeIds"] = knowledge_ids
        return self.post("/api/kb/search", json=payload)

    # --- AI 诊断 ---
    def diagnose(self, payload: dict[str, Any]) -> Any:
        return self.post("/api/ai/diagnose", json=payload)

    # --- 告警 ---
    def get_alert(self, alert_id: int) -> Any:
        return self.get(f"/api/alerts/{alert_id}")

    def list_alerts(
        self,
        severity: Optional[str] = None,
        status: Optional[str] = None,
        service: Optional[str] = None,
        page: int = 0,
        size: int = 20,
    ) -> Any:
        params = {"page": page, "size": size}
        if severity:
            params["severity"] = severity
        if status:
            params["status"] = status
        if service:
            params["service"] = service
        return self.get("/api/alerts", params=params)

    # --- Incident ---
    def get_incident(self, incident_id: int) -> Any:
        return self.get(f"/api/incidents/{incident_id}")

    def list_incidents(
        self,
        status: Optional[str] = None,
        page: int = 0,
        size: int = 20,
    ) -> Any:
        params = {"page": page, "size": size}
        if status:
            params["status"] = status
        return self.get("/api/incidents", params=params)

    # --- 登录（供调用方在拿到用户名 / 密码时换取 Token；MCP 工具层不暴露登录入口） ---
    def login(self, username: str, password: str) -> str:
        """调用 POST /api/auth/login，成功后把 Bearer Token 写回当前 Session。

        Returns:
            登录返回的 token。

        Raises:
            AIOpsError: 登录失败或响应中未取到 token。
        """
        data = self.post("/api/auth/login", json={"username": username, "password": password})
        if isinstance(data, dict):
            token = data.get("token")
            if token:
                self.token = token
                self.session.headers["Authorization"] = f"Bearer {token}"
                return token
        raise AIOpsError("登录响应中未取到 token", category="auth")
