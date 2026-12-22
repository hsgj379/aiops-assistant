"""
Spring Boot AIOps Assistant API HTTP Client.

所有方法返回 Result.data 里的内容（Spring Boot 通用响应体），
错误以 AIOpsError 异常形式抛出，由上层 MCP Tool 捕获并转换为 TextContent。
"""
from __future__ import annotations

import os
from typing import Any, Optional

import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

# 后端 AI read-timeout 默认 60s（AI_TIMEOUT）；客户端默认比它多留 10s 余量，
# 否则 diagnose_alert 会在后端还在等模型时先抛「请求超时」，而后端其实已成功落库。
DEFAULT_TIMEOUT_SECONDS = 70


def _default_timeout() -> int:
    raw = (os.getenv("AIOPS_API_TIMEOUT") or "").strip()
    if not raw:
        return DEFAULT_TIMEOUT_SECONDS
    try:
        value = int(raw)
        return value if value > 0 else DEFAULT_TIMEOUT_SECONDS
    except ValueError:
        return DEFAULT_TIMEOUT_SECONDS


class AIOpsError(Exception):
    """Spring Boot API 返回的业务错误 / 连接错误。"""

    def __init__(self, message: str, status_code: Optional[int] = None):
        super().__init__(message)
        self.status_code = status_code


class AIOpsClient:
    """
    AIOps Assistant HTTP Client.

    - base_url: 默认从环境变量 AIOPS_API_URL 读
    - token:    默认从环境变量 AIOPS_API_TOKEN 读（Bearer Token）
    - timeout:  单次请求超时秒数；缺省从 AIOPS_API_TIMEOUT 读，未设置时 70s
                （必须大于后端 AI 读超时 60s，避免后端仍在诊断时客户端先超时）
    """

    def __init__(
        self,
        base_url: Optional[str] = None,
        token: Optional[str] = None,
        timeout: Optional[int] = None,
    ) -> None:
        self.base_url = (base_url or os.getenv("AIOPS_API_URL", "http://127.0.0.1:8080")).rstrip("/")
        self.token = token or os.getenv("AIOPS_API_TOKEN", "")
        self.timeout = timeout if timeout is not None else _default_timeout()

        self.session = requests.Session()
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
    # 底层 request
    # ------------------------------------------------------------------

    def request(self, method: str, path: str, **kwargs: Any) -> Any:
        url = f"{self.base_url}{path}"
        kwargs.setdefault("timeout", self.timeout)

        try:
            resp = self.session.request(method, url, **kwargs)
        except requests.exceptions.Timeout as e:
            raise AIOpsError(f"请求超时 ({method} {path}): {e}")
        except requests.exceptions.ConnectionError:
            raise AIOpsError(f"无法连接到 {self.base_url} —— 后端是否已启动？")
        except requests.exceptions.RequestException as e:
            raise AIOpsError(f"HTTP 请求异常: {e}")

        # 认证类错误
        if resp.status_code == 401:
            raise AIOpsError(
                "认证失败 (401) —— 请检查 AIOPS_API_TOKEN 是否有效，或后端是否开启认证"
            )
        if resp.status_code == 403:
            raise AIOpsError("无权访问 (403)")
        if resp.status_code == 404:
            raise AIOpsError(f"资源不存在 (404): {method} {path}")
        if resp.status_code >= 500:
            detail = _safe_text(resp.text, 300)
            raise AIOpsError(f"服务端错误 ({resp.status_code}): {detail}")
        if resp.status_code >= 400:
            # 4xx 客户端错误 —— 解包 Result 里的 message
            try:
                body = resp.json()
                msg = body.get("message") or body.get("msg") or resp.text
            except Exception:
                msg = _safe_text(resp.text, 300)
            raise AIOpsError(f"请求错误 ({resp.status_code}): {msg}")

        # 2xx：解包 Spring Boot Result
        try:
            body = resp.json()
        except ValueError:
            # 纯文本 / 空响应
            return {"raw": resp.text} if resp.text else None

        # Result.code != 200 的兜底（GlobalExceptionHandler 已经把错误变成 HTTP 4xx/5xx 了，
        # 这里是业务层自己手动 Result.fail(200 包装的异常) 的兜底）
        if isinstance(body, dict) and body.get("code") not in (None, 200):
            raise AIOpsError(f"业务错误 (code={body.get('code')}): {body.get('message')}")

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


def _safe_text(text: str, limit: int = 300) -> str:
    text = text.strip().replace("\n", " ")
    return text[:limit] + ("..." if len(text) > limit else "")
