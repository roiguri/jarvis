"""`GET /v1/commands` — the slash menu the agent declared (architecture §5).

Returns whatever the agent last posted to `POST /bot/v1/commands`, and an empty
list until it declares — the commands are the agent's, never the hub's, so there
is nothing to show before one connects (honest UX §7b).
"""

from __future__ import annotations

from fastapi import APIRouter, Depends, Request

from ..auth.dependencies import AuthContext, require_device
from ..commands import Command

router = APIRouter()


@router.get("/commands", response_model=list[Command])
def get_commands(
    request: Request,
    ctx: AuthContext = Depends(require_device),
) -> list[Command]:
    return request.app.state.command_registry.all()
