"""`GET /v1/health`: unauthenticated, and its two fields.

No fixture builds a bespoke app here (unlike `test_errors.py`) — this is the
real app, the one `uvicorn` and `contract.py` both serve off `app.py`, and the
endpoint's shape is what onboarding actually sees.
"""

from __future__ import annotations

import httpx
import pytest

from jarvis_app_backend.app import app
from jarvis_app_backend.contract import contract_version
from jarvis_app_backend.routes.health import SERVICE_NAME


@pytest.fixture
async def client() -> httpx.AsyncClient:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        yield c


async def test_health_answers_with_no_authorization_header(client):
    resp = await client.get("/v1/health")
    assert resp.status_code == 200


async def test_health_reports_the_service_identifier_and_live_contract_version(client):
    resp = await client.get("/v1/health")
    assert resp.json() == {
        "service": SERVICE_NAME,
        "contract_version": contract_version(),
    }
