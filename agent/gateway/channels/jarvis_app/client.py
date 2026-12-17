"""
HubClient — httpx client for the jarvis-app hub's bot API.

Talks to the hub the way python-telegram-bot talks to Telegram's Bot API:
long-poll for updates, POST replies. Everything hub-specific — endpoints, bearer
auth, and the contract version this adapter was written against — lives here; the
channel and router deal in Python objects, never URLs.
"""

from __future__ import annotations

import asyncio
import logging
import uuid

import httpx
from jarvis_bot_contract import (
    BOT_APP_QUERY_RESULTS_PATH,
    BOT_APPS_PATH,
    BOT_ATTACHMENT_DOWNLOAD_PATH,
    BOT_ATTACHMENTS_PATH,
    BOT_COMMANDS_PATH,
    BOT_EVENTS_PATH,
    BOT_LIVE_SESSION_PATH,
    BOT_MESSAGE_PATCH_PATH,
    BOT_MESSAGES_PATH,
    BOT_SIGNALS_PATH,
    BOT_UPDATES_PATH,
    AppManifest,
    AppQueryResult,
    BotEvent,
    BotPatchRequest,
    BotSendRequest,
    Command,
)

from gateway.base import media_upload_timeout_s

logger = logging.getLogger(__name__)

# The hanging poll's server-side wait. The client read timeout sits a little above
# it so a genuinely dead connection eventually errors instead of hanging forever.
POLL_TIMEOUT_S = 25.0

# Keep idle pooled connections open longer than typical LLM turn durations so
# replies reuse a warm TCP/TLS connection instead of opening a fresh handshake
# after httpx's 5s default expiry.
KEEPALIVE_EXPIRY_S = 60.0

# Bounded exponential backoff between retry attempts on transient send failures
# (5xx or transport errors). 4xx errors are never retried.
SEND_RETRY_DELAYS_S: tuple[float, ...] = (0.5, 1.0, 2.0, 4.0)


class HubUnavailable(Exception):
    """The hub could not be reached or returned a server error — raised so the
    router enters degraded mode instead of the fetch loop dying."""


class MessageAlreadyResolved(Exception):
    """A PATCH tried to move a block's state to a value that differs from what
    the hub already has stored — the terminal-state guard refused it (wire
    error code "already_resolved"). Carries the state that actually stands, so
    the caller can log the settled value instead of a bare failure."""

    def __init__(self, state: str) -> None:
        self.state = state
        super().__init__(f"block already resolved to {state!r}")


class HubClient:
    def __init__(self, base_url: str, token: str, *, poll_timeout: float = POLL_TIMEOUT_S) -> None:
        self._base_url = base_url.rstrip("/")
        self._token = token
        self._poll_timeout = poll_timeout
        self._client = httpx.AsyncClient(
            base_url=self._base_url,
            headers={"Authorization": f"Bearer {token}"},
            # Connect fails fast; the read window covers the long-poll plus slack.
            timeout=httpx.Timeout(10.0, read=poll_timeout + 5.0),
            limits=httpx.Limits(keepalive_expiry=KEEPALIVE_EXPIRY_S),
        )

    def live_ws_url(self, session_id: str) -> str:
        """Build the `ws://` or `wss://` URL for `/bot/v1/live/{session_id}`."""
        if self._base_url.startswith("https://"):
            ws_base = "wss://" + self._base_url[len("https://") :]
        elif self._base_url.startswith("http://"):
            ws_base = "ws://" + self._base_url[len("http://") :]
        else:
            ws_base = self._base_url
        return ws_base + BOT_LIVE_SESSION_PATH.format(session_id=session_id)

    def ws_auth_headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self._token}"}

    async def aclose(self) -> None:
        await self._client.aclose()

    async def get_health(self) -> dict:
        """The hub's self-report, including bot_contract_version. Not wrapped in
        HubUnavailable — its one caller is a startup check that treats any failure
        as 'skip the check', not 'degrade'."""
        r = await self._client.get("/v1/health")
        r.raise_for_status()
        return r.json()

    async def get_updates(self, offset: int) -> list[dict]:
        """Long-poll for updates at or after `offset`. Raises HubUnavailable on a
        server error or transport failure so the fetch loop can back off."""
        try:
            r = await self._client.get(
                BOT_UPDATES_PATH,
                params={"offset": offset, "timeout": self._poll_timeout},
            )
            r.raise_for_status()
        except httpx.HTTPStatusError as e:
            if e.response.status_code >= 500:
                raise HubUnavailable(f"hub returned {e.response.status_code}") from e
            raise
        except httpx.HTTPError as e:
            raise HubUnavailable(str(e)) from e
        return r.json()

    async def get_signals(self) -> list[dict]:
        """Fetch latest active device signals from the hub for startup hydration."""
        try:
            r = await self._client.get(BOT_SIGNALS_PATH)
            r.raise_for_status()
        except httpx.HTTPStatusError as e:
            if e.response.status_code >= 500:
                raise HubUnavailable(f"hub returned {e.response.status_code}") from e
            raise
        except httpx.HTTPError as e:
            raise HubUnavailable(str(e)) from e
        return r.json().get("signals", [])

    async def send_message(self, body: dict) -> dict:
        """POST an assistant message to the hub and return the created Message
        (in particular its `id`, needed to later PATCH a block's state). `body`
        is validated against `jarvis_bot_contract.BotSendRequest` before send.

        Stamps an idempotency key (`client_msg_id`) once per logical send and
        retries transient transport/5xx failures with bounded backoff so a brief
        hub flap does not drop a reply or double-post it. Raises HubUnavailable
        if all attempts fail; 4xx errors propagate immediately without retry."""
        payload = BotSendRequest.model_validate(body).model_dump(mode="json", exclude_unset=True)
        if not payload.get("client_msg_id"):
            payload["client_msg_id"] = str(uuid.uuid4())

        total_attempts = 1 + len(SEND_RETRY_DELAYS_S)
        for attempt in range(total_attempts):
            try:
                r = await self._client.post(BOT_MESSAGES_PATH, json=payload)
                r.raise_for_status()
                return r.json()
            except httpx.HTTPStatusError as e:
                if e.response.status_code < 500:
                    raise
                err: Exception = HubUnavailable(f"hub returned {e.response.status_code}")
                cause: Exception = e
            except httpx.HTTPError as e:
                err = HubUnavailable(str(e) or type(e).__name__)
                cause = e

            if attempt < len(SEND_RETRY_DELAYS_S):
                delay = SEND_RETRY_DELAYS_S[attempt]
                logger.warning(
                    "jarvis-app send_message attempt %d/%d failed (%s); retrying in %.1fs",
                    attempt + 1,
                    total_attempts,
                    err,
                    delay,
                )
                await asyncio.sleep(delay)
            else:
                raise err from cause
        raise AssertionError("unreachable")  # pragma: no cover

    async def patch_message_state(self, message_id: int, state: str) -> None:
        """PATCH a sent message's sole interactive block to `state` (e.g.
        confirmed/cancelled/expired for a confirmation). The hub's terminal-state
        guard makes re-sending the value already stored a harmless no-op; a
        PATCH to a *different* value than what is stored raises
        MessageAlreadyResolved carrying the value that stands. Raises
        HubUnavailable on a server error or transport failure."""
        payload = BotPatchRequest(state=state).model_dump(mode="json")
        try:
            r = await self._client.patch(
                BOT_MESSAGE_PATCH_PATH.format(message_id=message_id), json=payload
            )
            r.raise_for_status()
        except httpx.HTTPStatusError as e:
            if e.response.status_code >= 500:
                raise HubUnavailable(f"hub returned {e.response.status_code}") from e
            if e.response.status_code == 422:
                try:
                    error = e.response.json()["error"]
                except (ValueError, KeyError):
                    error = {}
                if error.get("code") == "already_resolved":
                    raise MessageAlreadyResolved(error["detail"]["state"]) from e
            raise
        except httpx.HTTPError as e:
            raise HubUnavailable(str(e)) from e

    async def upload_attachment(
        self,
        payload: bytes,
        *,
        filename: str,
        mime_type: str,
        width: int | None = None,
        height: int | None = None,
        blur_preview: str | None = None,
        duration_ms: int | None = None,
    ) -> str:
        """Upload one blob and return its `att_…` id, to be referenced by a later
        send_message(attachment_ids=[…]). The hub infers kind from the mime type.
        Optional metadata lets the app render without reflow (width/height reserve
        the aspect ratio), show a blur-up placeholder (blur_preview) and a voice
        note's or video's length (duration_ms); all are
        omitted when absent and the hub does not validate them. Raises
        HubUnavailable on a server error or transport failure so a proactive media
        send degrades to a failed send rather than crashing the caller."""
        # Numeric metadata rides the multipart body as decimal strings (FastAPI
        # coerces them back to int); blur_preview is passed through verbatim.
        data: dict[str, str] = {}
        if width is not None:
            data["width"] = str(width)
        if height is not None:
            data["height"] = str(height)
        if blur_preview:
            data["blur_preview"] = blur_preview
        if duration_ms is not None:
            data["duration_ms"] = str(duration_ms)
        limit = media_upload_timeout_s(len(payload))
        try:
            r = await self._client.post(
                BOT_ATTACHMENTS_PATH,
                files={"file": (filename, payload, mime_type)},
                data=data or None,
                timeout=httpx.Timeout(limit, connect=10.0),
            )
            r.raise_for_status()
        except httpx.HTTPStatusError as e:
            if e.response.status_code >= 500:
                raise HubUnavailable(f"hub returned {e.response.status_code}") from e
            raise
        except httpx.TimeoutException as e:
            raise HubUnavailable(
                f"the upload timed out after {limit:.0f}s ({len(payload) / (1024 * 1024):.1f} MB)"
            ) from e
        except httpx.HTTPError as e:
            raise HubUnavailable(str(e) or type(e).__name__) from e
        return r.json()["id"]

    async def download_attachment(self, attachment_id: str) -> bytes:
        """Fetch an inbound attachment's bytes by id. Raises HubUnavailable on a
        server error or transport failure so the router can skip that one
        attachment without taking the turn down."""
        try:
            r = await self._client.get(
                BOT_ATTACHMENT_DOWNLOAD_PATH.format(attachment_id=attachment_id)
            )
            r.raise_for_status()
        except httpx.HTTPStatusError as e:
            if e.response.status_code >= 500:
                raise HubUnavailable(f"hub returned {e.response.status_code}") from e
            raise
        except httpx.HTTPError as e:
            raise HubUnavailable(str(e)) from e
        return r.content

    async def declare_commands(self, commands: list[dict]) -> None:
        """Publish the bot's slash-command list to the hub so the app can show a
        command menu. Each entry is validated against `jarvis_bot_contract.Command`.
        A declare replaces the whole list, so re-sending is idempotent."""
        payload = [Command.model_validate(c).model_dump(mode="json") for c in commands]
        r = await self._client.post(BOT_COMMANDS_PATH, json=payload)
        r.raise_for_status()

    async def post_app_result(self, query_id: str, body: dict) -> bool:
        """Answer a parked app query. `body` is validated against
        `jarvis_bot_contract.AppQueryResult` (exactly one of data/error).

        Returns False when nobody is waiting any more (404 `unknown_query`): the
        query timed out, the client hung up, or the hub restarted after queuing
        it. That is expected traffic, not a fault — the caller logs and drops it,
        and must never retry, since no retry can find a park that is gone.
        Raises HubUnavailable on a server error or transport failure.
        """
        payload = AppQueryResult.model_validate(body).model_dump(mode="json", exclude_unset=True)
        try:
            r = await self._client.post(
                BOT_APP_QUERY_RESULTS_PATH.format(query_id=query_id), json=payload
            )
            r.raise_for_status()
        except httpx.HTTPStatusError as e:
            if e.response.status_code >= 500:
                raise HubUnavailable(f"hub returned {e.response.status_code}") from e
            if e.response.status_code == 404:
                try:
                    code = e.response.json()["error"]["code"]
                except (ValueError, KeyError, TypeError):
                    code = None
                if code == "unknown_query":
                    return False
            raise
        except httpx.HTTPError as e:
            raise HubUnavailable(str(e)) from e
        return True

    async def post_event(self, event_type: str, data: dict) -> None:
        """Relay one ephemeral event to the client's stream. Validated against
        `jarvis_bot_contract.BotEvent` before send."""
        payload = BotEvent(type=event_type, data=data).model_dump(mode="json")
        r = await self._client.post(BOT_EVENTS_PATH, json=payload)
        r.raise_for_status()

    async def declare_apps(self, apps: list[dict]) -> None:
        """Publish the app manifest to the hub so the app can draw its Apps
        screen. Validated against `jarvis_bot_contract.AppManifest` before send."""
        payload = [AppManifest.model_validate(a).model_dump(mode="json") for a in apps]
        r = await self._client.post(BOT_APPS_PATH, json=payload)
        r.raise_for_status()
