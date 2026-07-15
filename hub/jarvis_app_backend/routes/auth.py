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

from fastapi import APIRouter, Depends, Response, status
from pydantic import BaseModel, ConfigDict

from ..auth import db
from ..auth.db import USER_ID_PATTERN
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..auth.passwords import hash_password, needs_rehash, verify_dummy, verify_password
from ..auth.tokens import hash_token, new_device_token
from ..contract import contract_model
from ..errors import ApiException
from ..ids import DeviceId

router = APIRouter()

_log = logging.getLogger(__name__)

_INVALID = "Invalid username or password."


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
    conn: sqlite3.Connection = Depends(auth_conn),
) -> LoginResponse:
    username = body.username

    # A username that violates the charset can never exist, so refusing it
    # without hashing leaks nothing — the pattern is public, and any attacker
    # can apply it themselves.
    if not USER_ID_PATTERN.match(username):
        raise ApiException(status.HTTP_401_UNAUTHORIZED, "invalid_credentials", _INVALID)

    user = db.get_user(conn, username)

    # An unknown user must cost the same as a wrong password. Returning early
    # here would make login a username oracle: ~0ms for "no such user" vs
    # argon2's ~75ms for "wrong password", measurable over the network — so an
    # unknown user still pays the hash, against a hash nobody's password is.
    if user is None or user["password_hash"] is None:
        verify_dummy()
        raise ApiException(status.HTTP_401_UNAUTHORIZED, "invalid_credentials", _INVALID)

    if not verify_password(user["password_hash"], body.password):
        raise ApiException(status.HTTP_401_UNAUTHORIZED, "invalid_credentials", _INVALID)

    # Transparently upgrade a hash made with weaker parameters. We hold the
    # plaintext exactly here, once, and nowhere else in the process.
    #
    # Opportunistic, in two senses. Policy is not enforced (this password
    # predates it and was just proven correct — rejecting it would lock out
    # the account). And any failure is swallowed: a login with the right
    # password must never fail because an *optimization* couldn't run.
    if needs_rehash(user["password_hash"]):
        try:
            db.set_password_hash(conn, username, hash_password(body.password, enforce_policy=False))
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
