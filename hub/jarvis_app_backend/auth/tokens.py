"""Device bearer tokens.

A token is 256 bits from `secrets.token_bytes` — uniform random, chosen by
nobody. That is why it gets a *fast* hash at rest while passwords get argon2id:
slowness only defends against guessing, and there is no dictionary of likely
tokens. An attacker holding the database cannot invert BLAKE2b, and cannot
enumerate a 2^256 space.

For the same reason there is no server-side pepper: it would defend against an
attack that cannot happen, while adding a way to lock every device out.
"""

from __future__ import annotations

import base64
import hashlib
import secrets

TOKEN_BYTES = 32  # 256 bits
_DIGEST_BYTES = 32


def _mint_token() -> str:
    return base64.urlsafe_b64encode(secrets.token_bytes(TOKEN_BYTES)).rstrip(b"=").decode("ascii")


def new_device_token() -> str:
    """Mint a token. Returned to the client exactly once, then never recoverable."""
    return _mint_token()


def new_agent_token() -> str:
    """The bot API's single static credential (architecture §7).

    Same 32-byte entropy as a device token, but a different credential with a
    different home: it lives in config.yaml (not the `devices` table), guards
    `/bot/v1/*`, and the CLI mints it and never logs it. Brute force is not the
    threat here — a 2^256 space cannot be walked — so entropy is the whole
    defense and there is deliberately no rate limit; leak is the risk the token
    is minted, not chosen, to bound.
    """
    return _mint_token()


def hash_token(token: str) -> bytes:
    return hashlib.blake2b(token.encode("utf-8"), digest_size=_DIGEST_BYTES).digest()


def tokens_equal(a: bytes, b: bytes) -> bool:
    """Constant-time compare, so a partial match can't be timed byte by byte."""
    return secrets.compare_digest(a, b)
