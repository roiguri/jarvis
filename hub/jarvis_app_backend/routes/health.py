"""`GET /v1/health` — unauthenticated: the onboarding "verify server" probe
(architecture §5). Every field the old endpoint returned was individually
vetoed — it called out to the agent, negotiated capabilities, and answered
questions this design no longer asks the hub. What is left: `service`, a
fixed identifier so a URL can be confirmed as a jarvis-app hub before a
password is ever typed at it (an opaque hash alone identifies nothing);
`contract_version`, a hash of the live models and mounted routes, which the
agent compares at its own startup to catch a hub/agent contract skew as a
loud warning instead of a silent one (architecture §7c); and
`history_epoch`, the database's lineage id (D20), letting a client tell a
rebuilt hub apart from a restarted one even though a rebuild reuses ids.

This is on the hot connect path — every client connect, plus the client's
contract-version tripwire — so `history_epoch` is read once at startup
(`app.py`'s lifespan) into `app.state`, never from the database on this
handler's own request.
"""

from __future__ import annotations

from typing import Literal

from fastapi import APIRouter, Request
from jarvis_bot_contract import BOT_CONTRACT_VERSION
from pydantic import BaseModel

from ..contract import contract_model, contract_version

router = APIRouter()

SERVICE_NAME: Literal["jarvis-app-hub"] = "jarvis-app-hub"


@contract_model
class HealthResponse(BaseModel):
    service: Literal["jarvis-app-hub"]
    contract_version: str
    bot_contract_version: str
    history_epoch: str


@router.get("/health", response_model=HealthResponse)
async def health(request: Request) -> HealthResponse:
    return HealthResponse(
        service=SERVICE_NAME,
        contract_version=contract_version(),
        bot_contract_version=BOT_CONTRACT_VERSION,
        history_epoch=request.app.state.history_epoch,
    )
