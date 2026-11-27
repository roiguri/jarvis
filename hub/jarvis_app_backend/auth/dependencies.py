"""Bearer-token authentication for every non-public endpoint.

Handlers declare `ctx: AuthContext = Depends(require_device)` and receive the
resolved identity; they never see the token.
"""

from __future__ import annotations

import sqlite3
from collections.abc import Iterator
from dataclasses import dataclass

from fastapi import Depends, Request

from .. import db
from ..config import load_config
from ..errors import ApiException
from . import db as auth_db
from .tokens import hash_token, tokens_equal


@dataclass(frozen=True)
class AuthContext:
    user_id: str
    device_id: str


def auth_conn() -> Iterator[sqlite3.Connection]:
    conn = db.connect(load_config().db_path)
    try:
        yield conn
    finally:
        conn.close()


def _unauthorized(code: str, message: str) -> ApiException:
    return ApiException(401, code, message)


def require_device(
    request: Request,
    conn: sqlite3.Connection = Depends(auth_conn),
) -> AuthContext:
    header = request.headers.get("authorization", "")
    scheme, _, token = header.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise _unauthorized("invalid_token", "Missing or malformed bearer token.")

    row = auth_db.get_device_by_token_hash(conn, hash_token(token))
    # A missing row and a mismatched hash are the same answer to the caller.
    # The compare is redundant after an indexed lookup on the same value, but
    # it keeps the comparison constant-time if that lookup is ever loosened.
    if row is None or not tokens_equal(row["token_hash"], hash_token(token)):
        raise _unauthorized("invalid_token", "Unknown device token.")
    if row["revoked_at"] is not None:
        raise _unauthorized("device_revoked", "This device has been revoked.")

    user = auth_db.get_user(conn, row["user_id"])
    if user is None:
        raise _unauthorized("invalid_token", "Unknown device token.")

    auth_db.touch_device(conn, row["device_id"])
    return AuthContext(user_id=user["user_id"], device_id=row["device_id"])
