"""Wire identifier patterns shared across `/bot/v1/*` payloads."""

from __future__ import annotations

from typing import Annotated

from pydantic import StringConstraints

# Crockford base32 body (26 chars; excludes I, L, O, U).
ULID_BODY = r"[0-9A-HJKMNP-TV-Z]{26}"

AttachmentId = Annotated[str, StringConstraints(pattern=rf"^att_{ULID_BODY}$")]
