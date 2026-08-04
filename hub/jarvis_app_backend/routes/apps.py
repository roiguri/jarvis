"""`GET /v1/apps` — the apps the agent declared (architecture §5).

Returns whatever the agent last posted to `POST /bot/v1/apps`, and an empty list
until it declares — the apps are the agent's, never the hub's, so there is
nothing to show before one connects (honest UX §7b).
"""

from __future__ import annotations

from fastapi import APIRouter, Depends, Request

from ..apps.models import AppManifest
from ..auth.dependencies import AuthContext, require_device

router = APIRouter()


@router.get("/apps", response_model=list[AppManifest])
def get_apps(
    request: Request,
    ctx: AuthContext = Depends(require_device),
) -> list[AppManifest]:
    return request.app.state.app_registry.all()
