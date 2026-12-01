"""
AIOps Assistant MCP Server 入口。

通过 stdio transport 启动，适合 MCP CLI / Claude Desktop / Cline 等所有 MCP Client。
用法：
    python -m aiops_mcp.server
或安装后：
    aiops-mcp
"""
from __future__ import annotations

import os
import sys

from dotenv import load_dotenv
from mcp.server.fastmcp import FastMCP

# 先加载 .env（如果存在），让 AIOPS_API_URL / AIOPS_API_TOKEN 可读
load_dotenv()

mcp = FastMCP(
    "AIOpsAssistant",
    description=(
        "AIOps Assistant —— 为 LLM Agent 提供故障诊断、告警、Incident 查询、知识库 RAG 检索。"
        f"后端 API: {os.getenv('AIOPS_API_URL', 'http://127.0.0.1:8080')}"
    ),
)

from .tools import register_tools  # noqa: E402  —— mcp 实例必须先创建
register_tools(mcp)


def main() -> None:
    """stdio 模式启动。"""
    mcp.run(transport="stdio")


if __name__ == "__main__":
    # Windows 下 PowerShell 默认用 cp936，强制 UTF-8 避免中文输出乱码
    if sys.platform == "win32":
        try:
            sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[attr-defined]
            sys.stderr.reconfigure(encoding="utf-8")  # type: ignore[attr-defined]
        except Exception:
            pass
    main()
