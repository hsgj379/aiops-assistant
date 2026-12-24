"""
6 个 MCP Tool 的实现。

所有 Tool 都用 FastMCP 的 @mcp.tool() 装饰器。错误统一捕获 AIOpsError，
包装成 FastMCP 的 ToolError 抛出 —— 由 MCP 框架序列化为 ``CallToolResult(isError=True)``，
让 MCP Client（Claude / Cline 等）能在协议层机器识别失败，而不是只能解析文本前缀。

错误响应结构（写在 TextContent 文本里，前缀 ``[AIOps Error]`` 便于日志检索）：
::

    [AIOps Error] {"category": "timeout", "status_code": null, "message": "..."}

并发安全策略：
- 不持有任何模块级可变状态；每次工具调用通过 ``_client()`` 取一个独立 AIOpsClient；
- requests.Session 不是线程安全的，一个 Session 不允许被多个线程并发使用；
  并发场景下每个调用各自拿独立 Client，用完随上下文管理器一起关闭。

注意：为兼容 mcp 1.12.1 在 Python 3.12~3.14 上的 inspect 行为，
所有类型注解都用 typing.Optional / typing.List 风格，避免 PEP 604 联合类型。
"""
import json
from typing import Any, List, Optional

from mcp.server.fastmcp import FastMCP
from mcp.server.fastmcp.exceptions import ToolError
from mcp.types import TextContent

from .http_client import AIOpsClient, AIOpsError, MAX_ERROR_CHARS

# 结构化 payload 中 message 字段的上限；给 JSON 结构键 / 前缀留固定开销，
# 保证最终 MCP 文本不超过 MAX_ERROR_CHARS。
MESSAGE_CAP = MAX_ERROR_CHARS - 120

# 入参长度上限，对齐后端 DTO 校验：
# AiDiagnoseRequest.java（serviceName 128 / alertTitle 256 / alertLevel 32 /
# alertDescription 2000 / logs 8000 / metrics 4000 / environment 64）
# KnowledgeSearchRequest.java（query 2000）
_LIMITS = {
    "service_name": 128,
    "alert_title": 256,
    "alert_level": 32,
    "alert_description": 2000,
    "logs": 8000,
    "metrics": 4000,
    "environment": 64,
    "query": 2000,
}

# 诊断接口最多限定 5 个知识库；检索接口最多 10 个。
_KNOWLEDGE_IDS_MAX_DIAGNOSE = 5
_KNOWLEDGE_IDS_MAX_SEARCH = 10


def _client() -> AIOpsClient:
    """每次调用创建独立 Client（独立 Session，不跨调用共享可变状态）。"""
    return AIOpsClient()


def _safe_json_dumps(obj: Any, indent: int = 2) -> str:
    try:
        return json.dumps(obj, ensure_ascii=False, indent=indent, default=str)
    except Exception:
        return str(obj)


def _ok(text: str) -> List[TextContent]:
    return [TextContent(type="text", text=text)]


def _err(ex: Exception) -> ToolError:
    """把后端 / 本地异常包装成携带结构化错误信息的 ToolError。

    ToolError 抛出后由 MCP 框架转成 CallToolResult(isError=True)；
    错误文案在外层再做一次长度兜底，避免长报文进入上下文。
    """
    if isinstance(ex, AIOpsError):
        category = ex.category
        status_code = ex.status_code
        message = str(ex)
    else:
        category = "internal"
        status_code = None
        message = f"未预期的异常: {type(ex).__name__}: {ex}"

    payload = {
        "category": category,
        "status_code": status_code,
        "message": message[:MESSAGE_CAP],
    }
    return ToolError("[AIOps Error] " + _safe_json_dumps(payload))


# ----------------------------------------------------------------------
# 入参前置校验（非法输入在 MCP 层即拒绝，不发 HTTP 请求）
# ----------------------------------------------------------------------


def _require_nonblank(name: str, value: Optional[str]) -> None:
    if value is None or str(value).strip() == "":
        raise AIOpsError(f"参数 {name} 不能为空", category="invalid_argument")


def _check_length(name: str, value: Optional[str], limit: int) -> None:
    if value is not None and len(str(value)) > limit:
        raise AIOpsError(f"参数 {name} 长度超过上限 {limit}", category="invalid_argument")


def _check_knowledge_ids(
    knowledge_ids: Optional[List[int]], max_count: int
) -> Optional[List[int]]:
    if knowledge_ids is None:
        return None
    bad = (
        not isinstance(knowledge_ids, list)
        or any(
            not isinstance(i, int) or isinstance(i, bool) or i <= 0
            for i in knowledge_ids
        )
    )
    if bad:
        raise AIOpsError("knowledge_ids 必须是正整数列表", category="invalid_argument")
    if len(knowledge_ids) > max_count:
        raise AIOpsError(f"knowledge_ids 最多 {max_count} 个", category="invalid_argument")
    return knowledge_ids


def register_tools(mcp: FastMCP) -> None:
    """把 6 个 Tool 注册到 FastMCP 实例上。"""

    # ------------------------------------------------------------------
    # 1. search_knowledge —— 知识库 RAG 检索
    # ------------------------------------------------------------------
    @mcp.tool()
    def search_knowledge(
        query: str,
        knowledge_ids: Optional[List[int]] = None,
        top_k: int = 5,
    ) -> List[TextContent]:
        """
        在 AIOps 知识库中检索与 query 最相关的条目（RAG 检索）。

        Args:
            query:       检索文本（必填）
            knowledge_ids: 限定检索的知识库 ID 列表，不传则搜所有可见知识库
            top_k:       返回的候选条数，默认 5，范围 1~10
        """
        try:
            _require_nonblank("query", query)
            _check_length("query", query, _LIMITS["query"])
            knowledge_ids = _check_knowledge_ids(knowledge_ids, _KNOWLEDGE_IDS_MAX_SEARCH)
            top_k = max(1, min(top_k, 10))

            with _client() as client:
                result = client.search_knowledge(query, knowledge_ids, top_k)

            text = _safe_json_dumps(result) if result else "(无结果)"
            return _ok(text)
        except Exception as ex:
            raise _err(ex)

    # ------------------------------------------------------------------
    # 2. diagnose_alert —— 触发 AI 故障诊断
    # ------------------------------------------------------------------
    @mcp.tool()
    def diagnose_alert(
        service_name: str,
        alert_title: str,
        alert_level: Optional[str] = None,
        alert_description: Optional[str] = None,
        logs: Optional[str] = None,
        metrics: Optional[str] = None,
        environment: Optional[str] = None,
        use_rag: bool = True,
        knowledge_ids: Optional[List[int]] = None,
    ) -> List[TextContent]:
        """
        对一条告警触发 AI 诊断，返回根因分析、可能原因、排查步骤和建议。

        Args:
            service_name:       服务名称（必填）
            alert_title:        告警标题（必填）
            alert_level:        告警级别，如 CRITICAL / WARN / INFO
            alert_description:  告警详情 / Prometheus annotations
            logs:               相关日志文本（可传一大段）
            metrics:            相关指标观察
            environment:        集群 / 命名空间 / 环境
            use_rag:            是否启用知识库检索增强，默认 True
            knowledge_ids:      限定检索的知识库 ID
        """
        try:
            _require_nonblank("service_name", service_name)
            _require_nonblank("alert_title", alert_title)
            _check_length("service_name", service_name, _LIMITS["service_name"])
            _check_length("alert_title", alert_title, _LIMITS["alert_title"])
            _check_length("alert_level", alert_level, _LIMITS["alert_level"])
            _check_length("alert_description", alert_description, _LIMITS["alert_description"])
            _check_length("logs", logs, _LIMITS["logs"])
            _check_length("metrics", metrics, _LIMITS["metrics"])
            _check_length("environment", environment, _LIMITS["environment"])
            knowledge_ids = _check_knowledge_ids(knowledge_ids, _KNOWLEDGE_IDS_MAX_DIAGNOSE)

            payload = {
                "serviceName": service_name,
                "alertTitle": alert_title,
                "alertLevel": alert_level,
                "alertDescription": alert_description,
                "logs": logs,
                "metrics": metrics,
                "environment": environment,
                "useRag": use_rag,
                "knowledgeIds": knowledge_ids or [],
            }
            # 去掉 None / 空字符串字段
            payload = {k: v for k, v in payload.items() if v is not None and v != ""}

            with _client() as client:
                result = client.diagnose(payload)

            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            raise _err(ex)

    # ------------------------------------------------------------------
    # 3. get_alert —— 告警详情
    # ------------------------------------------------------------------
    @mcp.tool()
    def get_alert(alert_id: int) -> List[TextContent]:
        """
        获取指定 ID 的告警详情，包含告警元数据、关联 Incident 和最新诊断结果。

        Args:
            alert_id: 告警 ID
        """
        try:
            with _client() as client:
                result = client.get_alert(alert_id)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            raise _err(ex)

    # ------------------------------------------------------------------
    # 4. list_alerts —— 告警列表（分页）
    # ------------------------------------------------------------------
    @mcp.tool()
    def list_alerts(
        severity: Optional[str] = None,
        status: Optional[str] = None,
        service: Optional[str] = None,
        page: int = 0,
        size: int = 20,
    ) -> List[TextContent]:
        """
        分页列出告警。可按 severity / status / service 过滤。

        Args:
            severity: 告警级别过滤，如 CRITICAL / WARN / PENDING
            status:   告警状态过滤，如 FIRING / ACKED / RESOLVED / CLOSED
            service:  服务名模糊过滤
            page:     页码，从 0 开始，默认 0
            size:     每页条数，默认 20
        """
        try:
            page = max(0, page)
            size = max(1, min(size, 100))

            with _client() as client:
                result = client.list_alerts(severity, status, service, page, size)

            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            raise _err(ex)

    # ------------------------------------------------------------------
    # 5. get_incident —— Incident 详情
    # ------------------------------------------------------------------
    @mcp.tool()
    def get_incident(incident_id: int) -> List[TextContent]:
        """
        获取指定 ID 的 Incident 详情，包含聚合进来的所有 FIRING 告警、当前状态和生命周期。

        Args:
            incident_id: Incident ID
        """
        try:
            with _client() as client:
                result = client.get_incident(incident_id)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            raise _err(ex)

    # ------------------------------------------------------------------
    # 6. list_incidents —— Incident 列表（分页）
    # ------------------------------------------------------------------
    @mcp.tool()
    def list_incidents(
        status: Optional[str] = None,
        page: int = 0,
        size: int = 20,
    ) -> List[TextContent]:
        """
        分页列出 Incident。可按 status 过滤。

        Args:
            status: Incident 状态过滤，如 OPEN / INVESTIGATING / RESOLVED / CLOSED
            page:   页码，从 0 开始，默认 0
            size:   每页条数，默认 20
        """
        try:
            page = max(0, page)
            size = max(1, min(size, 100))

            with _client() as client:
                result = client.list_incidents(status, page, size)

            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            raise _err(ex)
