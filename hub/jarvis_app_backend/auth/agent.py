"""The bot API's guard: one static token (architecture §7).

Where `require_device` resolves a per-device identity from the database,
`require_agent` compares one presented bearer against the single token in
config.yaml — there is no identity to resolve and no row to look up. The bot
surface is public (Funnel publishes the port, so `/bot/v1/*` is reachable from
the internet alongside the client API), and this token is the only thing in
front of it. §7 accepts that on two conditions that are part of the decision,
not hygiene: the token is high-entropy and it never leaks. Brute force is
therefore not the threat, and there is deliberately no rate limit — a limiter
would guard a 2^256 space that cannot be walked while adding a way to lock the
one real agent out.

An unset `agent_token` **closes** the surface rather than opening it: with no
credential configured there is no valid credential, so every request is
unauthorized (honest UX §7b — a bot API with no token must refuse, never
accept all).
"""

from __future__ import annotations

import secrets

from fastapi import Request

from ..config import load_config
from ..errors import ApiException
from .dependencies import bearer_token


def require_agent(request: Request) -> None:
    check_agent_token(request.headers.get("authorization", ""))


def check_agent_token(header: str) -> None:
    """The one agent-token check, shared by `/bot/v1/*` and the bot Live WebSocket."""
    token = bearer_token(header)
    configured = load_config().agent_token
    if not configured:
        # No token set ⇒ the surface is closed. Not a distinct code: to a caller
        # there is simply no valid credential, and nothing to guess toward.
        raise ApiException(401, "invalid_token", "The bot API is not configured.")

    # Constant-time compare, though the secret is unguessable: cheap hygiene that
    # keeps the comparison honest if the token model is ever loosened.
    if not secrets.compare_digest(token, configured):
        raise ApiException(401, "invalid_token", "Invalid agent token.")
