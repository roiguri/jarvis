"""Wire identifier patterns shared across `/bot/v1/*` payloads."""

from __future__ import annotations

from typing import Annotated

from pydantic import StringConstraints

# Crockford base32 body (26 chars; excludes I, L, O, U).
ULID_BODY = r"[0-9A-HJKMNP-TV-Z]{26}"

AttachmentId = Annotated[str, StringConstraints(pattern=rf"^att_{ULID_BODY}$")]

# Opaque client- or agent-minted UUID idempotency key for message sends.
ClientMsgId = Annotated[
    str,
    StringConstraints(pattern=r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"),
]
