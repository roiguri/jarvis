"""The quote a reply carries: `meta.reply_to`, built from the message being
answered at send time.

The snapshot is frozen on purpose. The bubble draws it without the original
being cached, and a later edit to the original must not rewrite what was
answered. It holds only what the bubble draws — the agent receives the full
original separately on `MessageUpdate.reply_to_message`.
"""

from __future__ import annotations

import json
import re
import sqlite3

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


def _single_attachment_label(attachment: Attachment) -> str:
    if attachment.kind == "image":
        return "Photo"
    if _is_video(attachment):
        return "Video"
    if attachment.kind == "audio":
        return "Voice note"
    name = (attachment.filename or "").strip()
    return name or "File"


def _attachments_label(attachments: list[Attachment]) -> str:
    if len(attachments) == 1:
        return _single_attachment_label(attachments[0])
    photos = videos = audios = files = 0
    for attachment in attachments:
        if attachment.kind == "image":
            photos += 1
        elif _is_video(attachment):
            videos += 1
        elif attachment.kind == "audio":
            audios += 1
        else:
            files += 1
    parts: list[str] = []
    if photos:
        parts.append("1 photo" if photos == 1 else f"{photos} photos")
    if videos:
        parts.append("1 video" if videos == 1 else f"{videos} videos")
    if audios:
        parts.append("1 voice note" if audios == 1 else f"{audios} voice notes")
    if files:
        parts.append("1 file" if files == 1 else f"{files} files")
    return ", ".join(parts)


def _cap(text: str) -> str:
    if len(text) > EXCERPT_MAX_CHARS:
        return text[: EXCERPT_MAX_CHARS - 1].rstrip() + "…"
    return text


def _excerpt(row: sqlite3.Row, attachments: list[Attachment]) -> str:
    """What the quote says, never empty. Every attachment kind prefixes any
    words (`Photo · caption`, `3 photos · caption`, `lab.pdf · caption`,
    `3 files`); otherwise the words, else the block's own summary, else
    `Message`."""
    words = plain_excerpt(row["text"] or "")
    if attachments:
        label = _attachments_label(attachments)
        return _cap(f"{label} · {words}" if words else label)
    if words:
        return words
    if row["blocks"]:
        blocks = json.loads(row["blocks"])
        if blocks:
            summary = plain_excerpt(blocks[0].get("summary") or "")
            if summary:
                return summary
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
