"""`FcmSender` — the hand-rolled FCM HTTP v1 backend.

Everything here runs against `httpx.MockTransport` and a fake token
provider: no real service-account credential, no real Google project, no
network. The live proof against real FCM infra is a separate, later step —
this only pins the request this sender builds and how it reads FCM's
response back.
"""

from __future__ import annotations

import json
import threading
from pathlib import Path

import httpx

from jarvis_app_backend.push import fcm_auth
from jarvis_app_backend.push.sender import FcmSender, PushResult

PROJECT_ID = "test-project"
FAKE_TOKEN = "fake-access-token"
DEVICE_TOKEN = "fake-device-token"


async def _token() -> str:
    return FAKE_TOKEN


async def test_sends_a_data_only_high_priority_body_with_the_bearer_token():
    captured: dict = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["url"] = str(request.url)
        captured["authorization"] = request.headers["authorization"]
        captured["body"] = json.loads(request.content)
        return httpx.Response(200, json={"name": "projects/test-project/messages/0"})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        sender = FcmSender(PROJECT_ID, _token, client)
        result = await sender.send(DEVICE_TOKEN, {"type": "sync"}, high_priority=True)

    assert result is PushResult.OK
    assert captured["url"] == f"https://fcm.googleapis.com/v1/projects/{PROJECT_ID}/messages:send"
    assert captured["authorization"] == f"Bearer {FAKE_TOKEN}"
    assert captured["body"] == {
        "message": {
            "token": DEVICE_TOKEN,
            "data": {"type": "sync"},
            "android": {"priority": "HIGH"},
        }
    }
    # Data-only is the point: a `notification` key would let the OS
    # auto-display the push instead of handing it to the app.
    assert "notification" not in captured["body"]["message"]


async def test_a_404_maps_to_unregistered():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(404, json={"error": {"status": "UNREGISTERED"}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        sender = FcmSender(PROJECT_ID, _token, client)
        result = await sender.send(DEVICE_TOKEN, {"type": "sync"}, high_priority=True)

    assert result is PushResult.UNREGISTERED


async def test_an_unregistered_error_status_maps_to_unregistered_even_off_404():
    """FCM's v1 API documents `error.status` as the authoritative signal —
    this pins that a non-404 status carrying it is still read as
    unregistered, not folded into the generic error bucket."""

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(400, json={"error": {"status": "UNREGISTERED"}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        sender = FcmSender(PROJECT_ID, _token, client)
        result = await sender.send(DEVICE_TOKEN, {"type": "sync"}, high_priority=True)

    assert result is PushResult.UNREGISTERED


async def test_a_500_maps_to_error():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(500, json={"error": {"status": "INTERNAL"}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        sender = FcmSender(PROJECT_ID, _token, client)
        result = await sender.send(DEVICE_TOKEN, {"type": "sync"}, high_priority=True)

    assert result is PushResult.ERROR


async def test_a_non_json_error_body_still_maps_to_error_not_a_raise():
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(503, text="upstream timeout")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        sender = FcmSender(PROJECT_ID, _token, client)
        result = await sender.send(DEVICE_TOKEN, {"type": "sync"}, high_priority=True)

    assert result is PushResult.ERROR


# --------------------------------------------------------------- fcm_auth


class _FakeCredentials:
    """Stands in for `google.oauth2.service_account.Credentials`: no real
    key material, just the three attributes `build_token_provider` reads —
    `.valid`, `.refresh`, `.token`."""

    def __init__(self) -> None:
        self.valid = False
        self.token: str | None = None
        self.refreshed_on_thread: threading.Thread | None = None
        self.refresh_calls = 0

    def refresh(self, request) -> None:
        self.refresh_calls += 1
        self.refreshed_on_thread = threading.current_thread()
        self.valid = True
        self.token = "minted-token"


async def test_token_refresh_runs_off_the_event_loop_thread(monkeypatch):
    fake_credentials = _FakeCredentials()
    monkeypatch.setattr(
        fcm_auth.Credentials,
        "from_service_account_file",
        lambda filename, scopes: fake_credentials,
    )
    calling_thread = threading.current_thread()

    provider = fcm_auth.build_token_provider(Path("unused-in-this-test.json"))
    token = await provider()

    assert token == "minted-token"
    assert fake_credentials.refresh_calls == 1
    # The refresh happened — but not on the thread that awaited it, which is
    # what `run_in_threadpool` is for: a bare `.refresh()` here would show
    # the same thread on both sides of this assertion.
    assert fake_credentials.refreshed_on_thread is not None
    assert fake_credentials.refreshed_on_thread is not calling_thread


async def test_token_is_cached_and_not_refreshed_again_while_valid(monkeypatch):
    fake_credentials = _FakeCredentials()
    monkeypatch.setattr(
        fcm_auth.Credentials,
        "from_service_account_file",
        lambda filename, scopes: fake_credentials,
    )

    provider = fcm_auth.build_token_provider(Path("unused-in-this-test.json"))
    first = await provider()
    second = await provider()

    assert first == second == "minted-token"
    assert fake_credentials.refresh_calls == 1
