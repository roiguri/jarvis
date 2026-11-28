"""`GET /v1/health`: unauthenticated, and its three fields.

No fixture builds a bespoke app here (unlike `test_errors.py`) — this is the
real app, the one `uvicorn` and `contract.py` both serve off `app.py`, and the
endpoint's shape is what onboarding actually sees.
"""

from __future__ import annotations

import httpx
import pytest
from jarvis_bot_contract import BOT_CONTRACT_VERSION

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.contract import contract_version
from jarvis_app_backend.routes.health import SERVICE_NAME


@pytest.fixture(autouse=True)
def _configured_db(storage_dir, db_path, monkeypatch):
    """Point the real app at this test's isolated storage, and create the
    schema — same reasoning as `test_auth.py`'s fixture of the same name.

    `ASGITransport` never runs ASGI lifespan, so nothing else here plays the
    lifespan's other job: seeding `app.state.history_epoch` from the
    freshly-created database. Done by hand, the way the lifespan itself would.
    """
    config_file = storage_dir.parent / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        app.state.history_epoch = db.read_history_epoch(conn)
    finally:
        conn.close()
    return db_path


@pytest.fixture
async def client() -> httpx.AsyncClient:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        yield c


async def test_health_answers_with_no_authorization_header(client):
    resp = await client.get("/v1/health")
    assert resp.status_code == 200


async def test_health_reports_the_service_identifier_contract_version_and_history_epoch(
    client, db_path
):
    resp = await client.get("/v1/health")
    conn = db.connect(db_path)
    try:
        stored_epoch = db.read_history_epoch(conn)
    finally:
        conn.close()
    assert resp.json() == {
        "service": SERVICE_NAME,
        "contract_version": contract_version(),
        "bot_contract_version": BOT_CONTRACT_VERSION,
        "history_epoch": stored_epoch,
    }
