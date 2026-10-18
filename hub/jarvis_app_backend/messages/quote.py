"""The quote a reply carries: `meta.reply_to`, built from the message being
answered at send time, and the line that quote becomes in the agent's text.

The snapshot is frozen on purpose. The bubble draws it without the original
being cached, and a later edit to the original must not rewrite what was
answered. It holds only what the bubble draws.
"""

from __future__ import annotations

import json
import re
import sqlite3
from datetime import UTC, datetime

from ..attachments.db import attachment_from_row, get_attachments_for_message
from ..attachments.models import Attachment
from .models import ReplyQuote, ReplyThumbnail

EXCERPT_MAX_CHARS = 300

_FENCE = re.compile(r"^\s*(```|~~~).*$", re.MULTILINE)
_IMAGE = re.compile(r"!\[([^\]]*)\]\([^)]*\)")
_LINK = re.compile(r"\[([^\]]*)\]\([^)]*\)")
_LINE_PREFIX = re.compile(r"^\s*(?:#{1,6}\s+|>+\s?|[-*+]\s+|\d+[.)]\s+)", re.MULTILINE)
_EMPHASIS = re.compile(r"(\*\*|__|~~|`)")
_STAR = re.compile(r"(?<![\w*])\*(\S(?:[^*]*\S)?)\*(?![\w*])")


def plain_excerpt(markdown: str) -> str:
    """`markdown` reduced to one line of plain text, capped at
    `EXCERPT_MAX_CHARS`. Deliberately small: it removes the markup a person
    would not read aloud, and leaves everything it is unsure of."""
    text = _FENCE.sub("", markdown)
    text = _IMAGE.sub(r"\1", text)
    text = _LINK.sub(r"\1", text)
    text = _LINE_PREFIX.sub("", text)
    text = _EMPHASIS.sub("", text)
    text = _STAR.sub(r"\1", text)
    return _cap(" ".join(text.split()))


def _is_video(attachment: Attachment) -> bool:
    return attachment.mime_type.lower().startswith("video/")


def _thumbnail(attachments: list[Attachment]) -> ReplyThumbnail | None:
    for attachment in attachments:
        if attachment.kind == "image":
            kind = "image"
        elif _is_video(attachment):
            kind = "video"
        else:
            continue
        return ReplyThumbnail(
            attachment_id=attachment.id, kind=kind, blur_preview=attachment.blur_preview
        )
    return None


def _attachment_label(attachment: Attachment) -> str:
    if attachment.kind == "image":
        return "Photo"
    if _is_video(attachment):
        return "Video"
    if attachment.kind == "audio":
        return "Voice note"
    return attachment.filename or "File"


def _cap(text: str) -> str:
    if len(text) > EXCERPT_MAX_CHARS:
        return text[: EXCERPT_MAX_CHARS - 1].rstrip() + "…"
    return text


def _excerpt(row: sqlite3.Row, attachments: list[Attachment]) -> str:
    """What the quote says, never empty. A photo or video reads `Photo · caption`
    (just `Photo` with none); otherwise the words, else the block's own summary,
    else a name for what the attachment is."""
    words = plain_excerpt(row["text"] or "")
    media = next((a for a in attachments if a.kind == "image" or _is_video(a)), None)
    if media is not None:
        label = _attachment_label(media)
        return _cap(f"{label} · {words}" if words else label)
    if words:
        return words
    if row["blocks"]:
        blocks = json.loads(row["blocks"])
        if blocks:
            summary = plain_excerpt(blocks[0].get("summary") or "")
            if summary:
                return summary
    if attachments:
        return _attachment_label(attachments[0])
    return "Message"


def build_reply_quote(conn: sqlite3.Connection, original: sqlite3.Row) -> ReplyQuote:
    attachments = [
        attachment_from_row(a) for a in get_attachments_for_message(conn, original["id"])
    ]
    return ReplyQuote(
        id=original["id"],
        role=original["role"],
        excerpt=_excerpt(original, attachments),
        thumbnail=_thumbnail(attachments),
    )


def _wire_utc(created_at: str) -> str:
    return datetime.fromisoformat(created_at).astimezone(UTC).strftime("%Y-%m-%dT%H:%MZ")


def fold_reply(text: str | None, quote: ReplyQuote, original_created_at: str | None) -> str:
    """The user's `text` with the quote line ahead of it, as the agent reads it.

    The hub knows no timezone, so the time is wire UTC and the agent converts.
    A reply with no words of its own is the line alone."""
    who = "You" if quote.role == "user" else "Jarvis"
    when = f" ({_wire_utc(original_created_at)})" if original_created_at else ""
    line = f'[In reply to {who}{when}: "{quote.excerpt}"]'
    return f"{line}\n{text}" if text else line
