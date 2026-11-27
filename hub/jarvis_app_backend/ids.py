"""Device identifiers: prefixed ULIDs.

Message ids are a server-monotonic integer (the sync cursor), not a ULID — a
prefixed ULID does not sort within a millisecond, which is exactly the bug
that rules it out for anything ordered. A device id never orders, never
paginates, and never appears in a cursor, so that argument does not reach it:
it stays a prefixed ULID, self-describing in logs (`d_...`).
"""

from __future__ import annotations

import os
import time
from typing import Annotated

from pydantic import StringConstraints

# Crockford base32: no I, L, O, or U (excluded to avoid transcription errors).
CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

ULID_BODY = r"[0-9A-HJKMNP-TV-Z]{26}"

DeviceId = Annotated[str, StringConstraints(pattern=rf"^d_{ULID_BODY}$")]

# Same shape as DeviceId, same reasoning: an attachment id never orders and
# never paginates, so a ULID's only job here is to be unguessable and
# self-describing in logs (`att_...`).
AttachmentId = Annotated[str, StringConstraints(pattern=rf"^att_{ULID_BODY}$")]

# Minted by the CLIENT, not this module: the idempotency key for POST
# /v1/messages. The pattern checks UUID *shape* (lowercase hex, dashed), not
# the version nibble — nothing here parses the version, because the key is
# opaque: it never orders, never appears in a cursor, and only reconciles a
# replay onto the row it already produced. Shape is enough to reject garbage;
# meaning it would need is meaning nothing reads.
ClientMsgId = Annotated[
    str,
    StringConstraints(pattern=r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"),
]


def new_ulid(prefix: str = "") -> str:
    """Mint a prefixed ULID: 48-bit millisecond timestamp + 80 random bits.

    Lexicographic sort approximates chronological sort only *across*
    milliseconds — within one, the low 80 bits are random, so two ids minted
    in the same millisecond sort by coin flip. That is why nothing ordered
    (messages, cursors) uses this; a device id has no such use and needs none.
    """
    value = (int(time.time() * 1000) << 80) | int.from_bytes(os.urandom(10), "big")
    chars = [""] * 26
    for i in range(25, -1, -1):
        chars[i] = CROCKFORD[value & 0x1F]
        value >>= 5
    return prefix + "".join(chars)
