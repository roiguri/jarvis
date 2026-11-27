"""Every non-2xx response is `{"error": {"code", "message", "retry_after_s"?}}`
(architecture §5, Conventions), and a validation failure must never echo the
submitted request body back at the caller.

This builds its own inline app rather than the real one: `errors.py` has no
opinion on what routes exist, and pinning the envelope to whatever endpoints
happen to be mounted would make this suite fail for reasons that are not about
errors. The `Widget` model below stands in for any real request body — its only
job is to have a required field and an optional one, so a validation error is
easy to provoke on purpose.
"""

import httpx
import pytest
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel

from jarvis_app_backend.errors import install_error_handlers


class Widget(BaseModel):
    kind: str
    secret_field: str | None = None


@pytest.fixture
async def error_client() -> httpx.AsyncClient:
    app = FastAPI()
    install_error_handlers(app)

    @app.post("/echo")
    async def echo(widget: Widget) -> dict:
        return {"kind": widget.kind}

    @app.get("/boom")
    async def boom() -> None:
        raise HTTPException(403, "account disabled")

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        yield c


async def test_valid_body_passes(error_client):
    resp = await error_client.post("/echo", json={"kind": "card"})
    assert resp.status_code == 200


async def test_missing_required_field_returns_422_nested_under_error(error_client):
    resp = await error_client.post("/echo", json={})
    assert resp.status_code == 422

    body = resp.json()["error"]
    assert body["code"] == "validation_error"
    assert body["detail"] is not None  # carries the field-level errors


async def test_validation_errors_never_echo_the_submitted_input(error_client):
    """Regression (HIGH, found by security review): Pydantic's error dicts carry
    `input`, which for a missing-field error is the WHOLE request body. A login
    missing a field but carrying a real password echoed that password back in
    the response. The handler must return only type/loc/msg, never the
    submitted value."""
    secret = "PLAINTEXT-PASSWORD-should-never-appear"
    resp = await error_client.post("/echo", json={"secret_field": secret})
    assert resp.status_code == 422
    assert secret not in resp.text, "submitted input must not be reflected"
    for err in resp.json()["error"]["detail"]["errors"]:
        assert "input" not in err and "ctx" not in err
        assert set(err) <= {"type", "loc", "msg"}
    # still actionable — the client learns which field and why
    assert resp.json()["error"]["detail"]["errors"]


async def test_http_exceptions_render_the_error_envelope(error_client):
    resp = await error_client.get("/boom")
    assert resp.status_code == 403

    body = resp.json()["error"]
    assert body["code"] == "forbidden"
    assert body["message"] == "account disabled"


async def test_404_renders_the_error_envelope(error_client):
    resp = await error_client.get("/does-not-exist")
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "not_found"


async def test_retry_after_s_travels_in_the_body_not_a_header(error_client):
    """The countdown UI reads the response body, not response headers, so a
    rate-limited response must carry `retry_after_s` there instead of in a
    `Retry-After` header."""
    from jarvis_app_backend.errors import ApiException

    app = FastAPI()
    install_error_handlers(app)

    @app.get("/throttled")
    async def throttled() -> None:
        raise ApiException(429, "rate_limited", "Too many attempts.", retry_after_s=12)

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        resp = await c.get("/throttled")

    assert resp.status_code == 429
    assert "retry-after" not in resp.headers
    assert resp.json()["error"]["retry_after_s"] == 12


async def test_the_runtime_envelope_matches_the_contract_model(error_client):
    """`ApiError` is what `CONTRACT.md` publishes as the error shape, but the
    hub builds the actual body by hand in `_error_response`. Nothing else pins
    the two together, so a field renamed on one side would drift silently and
    Track B would validate against a shape the hub never sends. Validate a real
    body of each kind against the model."""
    from jarvis_app_backend.errors import ApiError, ApiException

    app = FastAPI()
    install_error_handlers(app)

    @app.get("/boom")
    async def boom() -> None:
        raise ApiException(429, "rate_limited", "Too many.", retry_after_s=7)

    @app.post("/echo")
    async def echo(widget: Widget) -> dict:
        return {}

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        for resp in (await c.get("/boom"), await c.post("/echo", json={}), await c.get("/nope")):
            # Raises if the runtime body has drifted from the documented shape.
            ApiError.model_validate(resp.json())
