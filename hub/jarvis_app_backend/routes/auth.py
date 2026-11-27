"""POST /v1/auth/login, POST /v1/auth/logout.

`login` is a sync `def`, not `async def` — deliberately. FastAPI runs a sync
handler in anyio's threadpool, so argon2 never touches the event loop even
though nothing here awaits; that holds the one-worker rule (architecture §4)
by a different route than an explicit `run_in_threadpool` would, and both are
correct.
"""

from __future__ import annotations

import logging
import sqlite3

from fastapi import APIRouter, Depends, Request, Response, status
from pydantic import BaseModel, ConfigDict

from ..auth import db
from ..auth.db import USER_ID_PATTERN
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..auth.passwords import hash_password, needs_rehash, verify_dummy, verify_password
from ..auth.throttle import HashCapacityError
from ..auth.tokens import hash_token, new_device_token
from ..contract import contract_model
from ..errors import ApiException
from ..ids import DeviceId

router = APIRouter()

_log = logging.getLogger(__name__)

_INVALID = "Invalid username or password."


def _client_ip(request: Request) -> str | None:
    """The address the login rate limiter keys on.

    Two paths reach this route with different trust properties (architecture
    §6): the Funnel edge stamps `tailscale-funnel-request: ?1` on everything it
    forwards and sets the client's real address into `X-Forwarded-For`, so on
    that path the header is trustworthy. The tailnet path carries no
    `X-Forwarded-For` at all. Trusting the header unconditionally would let a
    forged one buy its own bucket on the path where nothing guarantees it came
    from the edge, so it is read only when the Funnel header confirms that;
    otherwise the raw peer address is the only honest answer.

    With exactly one trusted proxy in front, only the rightmost entry of a
    (possibly multi-hop) `X-Forwarded-For` is the one that proxy itself
    appended — the last hop a client cannot forge. Everything to its left is
    client-supplied and must be ignored, so this reads the last entry, never
    the first. This is correct whether the edge appends its value or replaces
    the whole header with one entry; leftmost would be correct only if it
    replaces. (Which the edge actually does is verified against the real
    deployment, not here.)

    That fallback is only honest if `request.client` is really the TCP peer.
    ASGI servers can rewrite it from `X-Forwarded-For` themselves, ahead of
    any application code, whenever the connecting peer matches their own
    trusted-proxy list — and a loopback-bound server's peer is loopback on
    every request, legitimate or not. If that rewriting is on, this function
    never sees the difference: the "raw peer" it reads has already been
    laundered through the same header it was supposed to distrust. Whatever
    starts this process must disable that rewriting so the only place XFF is
    trusted is here.
    """
    if request.headers.get("tailscale-funnel-request") == "?1":
        forwarded = request.headers.get("x-forwarded-for")
        if forwarded and forwarded.strip():
            last = forwarded.split(",")[-1].strip()
            if last:
                return last
    return request.client.host if request.client else None


@contract_model
class LoginRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    username: str
    password: str  # plaintext over TLS; hashed at rest with argon2id
    device_name: str


@contract_model
class UserInfo(BaseModel):
    user_id: str
    display_name: str


@contract_model
class LoginResponse(BaseModel):
    device_id: DeviceId
    device_token: str  # store in Android Keystore only; returned exactly once
    user: UserInfo


@router.post("/auth/login", response_model=LoginResponse)
def login(
    body: LoginRequest,
    request: Request,
    conn: sqlite3.Connection = Depends(auth_conn),
) -> LoginResponse:
    username = body.username
    client_ip = _client_ip(request)

    # Both limiters gate entry, before the charset check and before any
    # hashing: a rejected attempt must cost nothing, or a flood is merely
    # slower instead of pointless. Same generic 429 either way, so which
    # limit tripped is not observable.
    limiter = request.app.state.rate_limiter
    ip_limiter = request.app.state.ip_rate_limiter
    retry_after = limiter.retry_after(username)
    if client_ip is not None:
        ip_wait = ip_limiter.retry_after(client_ip)
        retry_after = max(retry_after or 0, ip_wait or 0) or None
    if retry_after is not None:
        raise ApiException(
            status.HTTP_429_TOO_MANY_REQUESTS,
            "rate_limited",
            "Too many login attempts. Try again shortly.",
            retry_after_s=retry_after,
        )

    def _record_failure() -> None:
        limiter.record_failure(username)
        if client_ip is not None:
            ip_limiter.record_failure(client_ip)

    # A username that violates the charset can never exist, so refusing it
    # without hashing leaks nothing — the pattern is public, and any attacker
    # can apply it themselves. Not recorded as a failure either, so this path
    # can't grow the limiter's dict for free.
    if not USER_ID_PATTERN.match(username):
        raise ApiException(status.HTTP_401_UNAUTHORIZED, "invalid_credentials", _INVALID)

    user = db.get_user(conn, username)

    # Every argon2 call below runs inside a slot: at most a few at once, so a
    # flood of logins queues instead of allocating 64 MiB apiece until the
    # process OOMs. Waiting too long is a transient 503, never a lockout.
    try:
        with request.app.state.hash_throttle.slot():
            # An unknown user must cost the same as a wrong password.
            # Returning early here would make login a username oracle: ~0ms
            # for "no such user" vs argon2's ~75ms for "wrong password",
            # measurable over the network — so an unknown user still pays
            # the hash, against a hash nobody's password is.
            if user is None or user["password_hash"] is None:
                verify_dummy()
                _record_failure()
                raise ApiException(status.HTTP_401_UNAUTHORIZED, "invalid_credentials", _INVALID)

            if not verify_password(user["password_hash"], body.password):
                _record_failure()
                raise ApiException(status.HTTP_401_UNAUTHORIZED, "invalid_credentials", _INVALID)
    except HashCapacityError as exc:
        raise ApiException(
            status.HTTP_503_SERVICE_UNAVAILABLE,
            "service_unavailable",
            "The server is busy. Try again in a moment.",
            retry_after_s=1,
        ) from exc

    # Correct password: this is a legitimate user, so clear their own bucket.
    # The IP bucket is deliberately NOT reset — otherwise an attacker holding
    # one valid account could clear their per-IP counter between sprays. It
    # expires on its own window instead.
    limiter.reset(username)

    # Transparently upgrade a hash made with weaker parameters. We hold the
    # plaintext exactly here, once, and nowhere else in the process.
    #
    # Opportunistic, in two senses. Policy is not enforced (this password
    # predates it and was just proven correct — rejecting it would lock out
    # the account). And any failure is swallowed: a login with the right
    # password must never fail because an *optimization* couldn't run.
    if needs_rehash(user["password_hash"]):
        try:
            with request.app.state.hash_throttle.slot():
                db.set_password_hash(
                    conn, username, hash_password(body.password, enforce_policy=False)
                )
        except Exception:  # noqa: BLE001 - never fail a valid login over a rehash
            _log.warning("password rehash failed for user %s; keeping the old hash", username)

    token = new_device_token()
    device_id = db.create_device(
        conn,
        user_id=username,
        token_hash=hash_token(token),
        device_name=body.device_name,
    )

    return LoginResponse(
        device_id=device_id,
        device_token=token,  # the only time this value leaves the server
        user=UserInfo(user_id=user["user_id"], display_name=user["display_name"]),
    )


@router.post("/auth/logout", status_code=status.HTTP_200_OK)
def logout(
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Response:
    """Revoke *this* device. Other devices keep working; history is retained."""
    db.revoke_device(conn, ctx.device_id)
    return Response(status_code=status.HTTP_200_OK)
