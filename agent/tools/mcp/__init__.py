"""Generic MCP tool package.

Loaded by ``tools.registry.import_all()``. Does not perform network I/O at
import time — call ``tools.mcp.client.astartup()`` at process boot (and
``ensure_loaded()`` lazily on skill activation).
"""

from tools.mcp.client import astartup, default_manager, ensure_loaded, is_mcp_namespace

__all__ = ["astartup", "default_manager", "ensure_loaded", "is_mcp_namespace"]
