"""
6 个 MCP Tool 的实现。

所有 Tool 都用 FastMCP 的 @mcp.tool() 装饰器。错误统一捕获 AIOpsError 并格式化为 TextContent 返回，
避免 Tool 抛异常导致 MCP Client 只看到泛化的 "tool error"。

注意：为兼容 mcp 1.12.1 在 Python 3.12~3.14 上的 inspect 行为，
所有类型注解都用 typing.Optional / typing.List 风格，避免 PEP 604 联合类型。
"""
import json
from typing import Any, List, Optional

from mcp.server.fastmcp import FastMCP
from mcp.types import TextContent

from .http_client import AIOpsClient, AIOpsError


def _client() -> AIOpsClient:
    """每次调用时创建新 Client，避免长连接跨进程（MCP CLI 用 stdio 短生命周期）。"""
    return AIOpsClient()


def _safe_json_dumps(obj: Any, indent: int = 2) -> str:
    try:
        return json.dumps(obj, ensure_ascii=False, indent=indent, default=str)
    except Exception:
        return str(obj)


def _ok(text: str) -> List[TextContent]:
    return [TextContent(type="text", text=text)]


def _err(ex: Exception) -> List[TextContent]:
    return [TextContent(type="text", text="[AIOps Error] {}".format(ex))]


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
            top_k = max(1, min(top_k, 10))
            result = _client().search_knowledge(query, knowledge_ids, top_k)
            text = _safe_json_dumps(result) if result else "(无结果)"
            return _ok(text)
        except Exception as ex:
            return _err(ex)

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
            # 去掉 None 字段
            payload = {k: v for k, v in payload.items() if v is not None and v != ""}
            result = _client().diagnose(payload)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            return _err(ex)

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
            result = _client().get_alert(alert_id)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            return _err(ex)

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
            size = max(1, min(size, 100))
            result = _client().list_alerts(severity, status, service, page, size)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            return _err(ex)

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
            result = _client().get_incident(incident_id)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            return _err(ex)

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
            size = max(1, min(size, 100))
            result = _client().list_incidents(status, page, size)
            return _ok(_safe_json_dumps(result))
        except Exception as ex:
            return _err(ex)
