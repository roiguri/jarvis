"""`GET /v1/health` — unauthenticated: the onboarding "verify server" probe
(architecture §5). Every field the old endpoint returned was individually
vetoed — it called out to the agent, negotiated capabilities, and answered
questions this design no longer asks the hub. What is left is two fields:
`service`, a fixed identifier so a URL can be confirmed as a jarvis-app hub
before a password is ever typed at it (an opaque hash alone identifies
nothing), and `contract_version`, a hash of the live models and mounted
routes, which the agent compares at its own startup to catch a hub/agent
contract skew as a loud warning instead of a silent one (architecture §7c).
"""

from __future__ import annotations

from typing import Literal

from fastapi import APIRouter
from pydantic import BaseModel

from ..contract import contract_model, contract_version

router = APIRouter()

SERVICE_NAME = "jarvis-app-hub"


@contract_model
class HealthResponse(BaseModel):
    service: Literal["jarvis-app-hub"]
    contract_version: str


@router.get("/health", response_model=HealthResponse)
async def health() -> HealthResponse:
    return HealthResponse(service=SERVICE_NAME, contract_version=contract_version())
