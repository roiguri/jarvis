"""The `PushSender` seam: one interface, several backends behind it.

`send` is `async` so a real backend can await its HTTP call without ever
blocking the loop (architecture §4) — a synchronous send would stall every
SSE stream and every long-poll on the one uvicorn worker. Data values are
strings because FCM's data payload is string-valued; keeping that at the
seam means every backend receives the same already-stringified shape.

`PushResult` has three members because `FcmSender` can now tell them apart:
`OK` is a normal send; `UNREGISTERED` is FCM saying the token is dead, which
is the one outcome the notify layer acts on (it prunes the registration);
`ERROR` covers everything else FCM can return. This is still best-effort
(architecture §6b) — `ERROR` is swallowed, not retried or raised.
"""

from __future__ import annotations

import enum
import logging
from collections.abc import Awaitable, Callable
from typing import Protocol

import httpx

from .fcm_auth import build_token_provider

_log = logging.getLogger(__name__)


class PushResult(enum.Enum):
    OK = "ok"
    UNREGISTERED = "unregistered"
    ERROR = "error"


class PushSender(Protocol):
    async def send(
        self, token: str, data: dict[str, str], *, high_priority: bool
    ) -> PushResult: ...


class NoopSender:
    """Sends nothing. The default backend, and what every test gets unless
    it swaps in `RecordingSender` — a push send must never depend on a
    device actually receiving anything for the rest of the hub to work."""

    async def send(self, token: str, data: dict[str, str], *, high_priority: bool) -> PushResult:
        return PushResult.OK


class RecordingSender:
    """Records every call instead of sending it, so a test — or a hub log —
    can see what would have gone out without a network or a phone."""

    def __init__(self) -> None:
        self.calls: list[tuple[str, dict[str, str], bool]] = []

    async def send(self, token: str, data: dict[str, str], *, high_priority: bool) -> PushResult:
        self.calls.append((token, data, high_priority))
        _log.info(
            "push send recorded: token=%s data=%s high_priority=%s", token, data, high_priority
        )
        return PushResult.OK


class FcmSender:
    """The real backend: FCM HTTP v1, hand-rolled on `httpx` — not
    `firebase-admin`, which would drag in the ~35 packages of grpc,
    firestore, and storage client this architecture never calls for a data
    tickle.

    `token_provider` and `client` are both injected rather than built here,
    so a test can drive this fully offline against `httpx.MockTransport`
    and a fake token callable — no service-account file, no network, no
    Google project. `build_push_sender` wires the real pair (`fcm_auth`'s
    token provider, a real `httpx.AsyncClient`); this class never knows the
    difference.
    """

    def __init__(
        self,
        project_id: str,
        token_provider: Callable[[], Awaitable[str]],
        client: httpx.AsyncClient,
    ) -> None:
        self._project_id = project_id
        self._token_provider = token_provider
        self._client = client

    async def send(self, token: str, data: dict[str, str], *, high_priority: bool) -> PushResult:
        url = f"https://fcm.googleapis.com/v1/projects/{self._project_id}/messages:send"
        # No `notification` key: that is what makes this a *data* message —
        # a `notification` key would let the OS auto-display it instead of
        # handing the payload to the app (architecture §6b).
        body = {
            "message": {
                "token": token,
                "data": data,
                "android": {"priority": "HIGH" if high_priority else "NORMAL"},
            }
        }
        access_token = await self._token_provider()
        try:
            response = await self._client.post(
                url, json=body, headers={"Authorization": f"Bearer {access_token}"}
            )
        except httpx.HTTPError:
            _log.exception("push: FCM request failed")
            return PushResult.ERROR

        if response.status_code == 200:
            return PushResult.OK
        if response.status_code == 404:
            return PushResult.UNREGISTERED
        try:
            error_status = response.json().get("error", {}).get("status")
        except ValueError:
            error_status = None
        if error_status == "UNREGISTERED":
            return PushResult.UNREGISTERED
        _log.warning("push: FCM send failed status=%s body=%s", response.status_code, response.text)
        return PushResult.ERROR


def build_push_sender(config) -> PushSender:
    """Map `config.push_backend` to the sender it names."""
    if config.push_backend == "noop":
        return NoopSender()
    if config.push_backend == "recording":
        return RecordingSender()
    if config.push_backend == "fcm":
        # Deferred here rather than to `FcmSender.__init__`: a missing
        # credential should fail the whole hub at startup, not surface as a
        # silently-swallowed push failure on the first message sent.
        if not config.fcm_project_id or not config.fcm_credentials_path:
            raise ValueError(
                "push_backend: fcm requires fcm_project_id and fcm_credentials_path in config.yaml"
            )
        token_provider = build_token_provider(config.fcm_credentials_path)
        return FcmSender(config.fcm_project_id, token_provider, httpx.AsyncClient())
    raise ValueError(f"unknown push_backend: {config.push_backend!r}")
