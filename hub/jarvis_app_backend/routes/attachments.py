"""`POST /v1/attachments` — the client's pre-upload step (architecture §5:
attachments are ids on send, never inline parts). `GET /v1/attachments/{id}`
— fetching the bytes back, the other half of that same design: a client
reads an attachment by forming the URL itself from `base_url` + this path
(architecture §6), never from a `url` field on the wire.

`file` carries the bytes; `duration_ms`/`width`/`height`/`blur_preview` ride
alongside as optional form fields, uploader-computed passthrough the hub
only stores (architecture §4). `filename` is different: there is no form
field for it — the hub captures it straight from the multipart part header
Starlette already exposes on `UploadFile.filename`, since a client that had
to also restate it as a field could send one that disagrees with the part
it names. It is display-only text (the file chip's title), never a
filesystem path — the bytes are always named by the server-minted
`attachment_id` on disk — so `_sanitize_filename` only trims it defensively
for display: any path separators a client might smuggle in, and its length.

The upload must stream to disk and never buffer the whole body in memory or
block the loop (architecture §4 — one worker means the loop is the whole
server):

- Starlette already streams a file part to a `SpooledTemporaryFile` (spilling
  to disk past 1 MiB) using threadpool writes, so nothing here ever holds a
  whole upload in this process's memory. `File(...)`'s own `max_part_size`
  (`Request.form()`'s per-part ceiling) only bounds non-file form *fields* —
  a part with a filename is never size-checked by it — so there is no hidden
  ceiling on the attachment itself to route around; our own cap below is the
  only size check that applies to it.
- Copying the received part to its final home (`_persist`) reads and writes
  in fixed-size chunks, each write on the threadpool — a plain `write()` is a
  blocking syscall, and this route runs on the one event loop every other
  client and the bot long-poll share.

The fetch side carries the same rule the other way: `FileResponse` reads the
file in chunks off the loop as the response streams out, rather than loading
it whole before the first byte is sent.

`upload_attachment_core` and `download_attachment_core` are this module's
routes with the auth dependency lifted out — `routes/bot.py`'s
`/bot/v1/attachments` routes call the same two functions under `require_agent`
instead of `require_device`, so the streaming discipline above is written
once.
"""

from __future__ import annotations

import sqlite3
from pathlib import Path

from fastapi import APIRouter, Depends, File, Form, UploadFile, status
from fastapi.responses import FileResponse
from starlette.concurrency import run_in_threadpool

from .. import db
from ..attachments.db import attachment_from_row, get_attachment, insert_attachment
from ..attachments.models import Attachment, AttachmentKind
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..config import load_config
from ..errors import ApiException
from ..ids import new_ulid

router = APIRouter()

# Read-and-write granularity for `_persist`. Small enough to keep any one
# chunk's memory footprint trivial, large enough that a 50 MB attachment is a
# few dozen round trips through the threadpool, not thousands.
_CHUNK_BYTES = 1024 * 1024

# A display label, not a path segment — long enough for any real filename,
# short enough that a client can't use it to smuggle an unbounded string
# into the row.
_MAX_FILENAME_LEN = 255

# Dropped outright, not replaced with a space: C0 controls + DEL (null bytes,
# CR/LF, tabs, ...) and the Unicode bidi-override/isolate formatting chars
# (RLO/LRO/RLE/LRE/PDF and the RLI/LRI/FSI/PDI isolates, plus the bare
# LRM/RLM marks) — the set a spoofed filename uses to make a hidden
# extension render as something else (e.g. U+202E flipping "exe.cod" into
# what displays as "doc.exe").
_STRIP_CODEPOINTS = frozenset(
    {chr(c) for c in range(0x00, 0x20)}  # C0 controls
    | {"\x7f"}  # DEL
    | {chr(0x200E), chr(0x200F)}  # LRM, RLM
    | {chr(c) for c in range(0x202A, 0x202F)}  # LRE..RLO, PDF
    | {chr(c) for c in range(0x2066, 0x206A)}  # LRI, RLI, FSI, PDI
)


def _sanitize_filename(filename: str | None) -> str | None:
    """`filename` rides display-only, in the file chip's title — never as a
    filesystem path (the bytes are always named by the server-minted
    `attachment_id` on disk). It can still originate from a file an agent
    relays from an external source, so it's untrusted display text: keep
    only the last path segment (strip any `/` or `\\` a client might smuggle
    in), drop control and bidi-override characters that spoof how the name
    renders, then cap the length. An empty or whitespace-only result is
    treated as absent, the same as no filename at all."""
    if not filename:
        return None
    name = filename.replace("\\", "/").rsplit("/", 1)[-1].strip()
    name = "".join(ch for ch in name if ch not in _STRIP_CODEPOINTS).strip()
    if not name:
        return None
    return name[:_MAX_FILENAME_LEN]


def _kind_for_mime(mime_type: str) -> AttachmentKind:
    if mime_type.startswith("image/"):
        return "image"
    if mime_type.startswith("audio/"):
        return "audio"
    # Video, PDF, and anything else the allowlist admits render the same way
    # on the client: a file chip (architecture §5) — there is no separate
    # `video` kind for the same reason there is no `document` kind.
    return "file"


async def _persist(upload: UploadFile, dest: Path) -> None:
    await upload.seek(0)
    handle = await run_in_threadpool(dest.open, "wb")
    try:
        while True:
            chunk = await upload.read(_CHUNK_BYTES)
            if not chunk:
                break
            await run_in_threadpool(handle.write, chunk)
    finally:
        await run_in_threadpool(handle.close)


def _unlink_best_effort(path: Path) -> None:
    """Clean up a persisted-but-never-rowed file. Best-effort: a failure here
    would only hide the original error, and a stray blob with no row is a
    problem for the orphan sweep, not for this request's caller."""
    try:
        path.unlink()
    except OSError:
        pass


async def upload_attachment_core(
    *,
    file: UploadFile,
    duration_ms: int | None,
    width: int | None,
    height: int | None,
    blur_preview: str | None,
    device_id: str | None,
    conn: sqlite3.Connection,
) -> Attachment:
    """The streaming-upload core: validate, mint an id, persist the bytes,
    insert the row. Shared by the device-auth route below and the bot-auth
    one in `routes/bot.py` — `device_id` is the only thing that differs
    between the two callers (`None` for a bot upload, since the agent
    authenticates as one static token, not a per-row identity — see the
    `attachments` table's own comment in `schema.sql`)."""
    cfg = load_config()

    mime_type = file.content_type or ""
    if mime_type not in cfg.attachment_mime_allowlist:
        raise ApiException(
            422,
            "validation_error",
            f"`{mime_type}` is not an allowed attachment type.",
        )

    size = file.size or 0
    if size > cfg.attachment_max_bytes:
        raise ApiException(
            413,
            "payload_too_large",
            f"Attachment exceeds the {cfg.attachment_max_bytes}-byte cap.",
        )

    attachment_id = new_ulid("att_")
    dest = cfg.attachments_dir / attachment_id
    await _persist(file, dest)
    filename = _sanitize_filename(file.filename)

    def _write() -> sqlite3.Row:
        with db.transaction(conn):
            return insert_attachment(
                conn,
                attachment_id=attachment_id,
                device_id=device_id,
                kind=_kind_for_mime(mime_type),
                mime_type=mime_type,
                size=size,
                storage_path=str(dest),
                filename=filename,
                duration_ms=duration_ms,
                width=width,
                height=height,
                blur_preview=blur_preview,
            )

    try:
        row = await run_in_threadpool(_write)
    except Exception:
        # The bytes are already on disk at this point; a failed insert must
        # not leave them behind with no row to ever reference them.
        await run_in_threadpool(_unlink_best_effort, dest)
        raise

    return attachment_from_row(row)


async def download_attachment_core(attachment_id: str, conn: sqlite3.Connection) -> FileResponse:
    """The fetch core: any attachment id that exists is servable to any
    caller who cleared this process's auth dependency, whether that is
    `require_device` or `require_agent` — see the docstring on the route
    below for why the row itself carries no further ownership check here."""
    row = await run_in_threadpool(get_attachment, conn, attachment_id)
    if row is None:
        raise ApiException(404, "not_found", "No such attachment.")
    return FileResponse(row["storage_path"], media_type=row["mime_type"])


@router.post("/attachments", response_model=Attachment, status_code=status.HTTP_201_CREATED)
async def upload_attachment(
    file: UploadFile = File(...),
    duration_ms: int | None = Form(default=None),
    width: int | None = Form(default=None),
    height: int | None = Form(default=None),
    blur_preview: str | None = Form(default=None),
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Attachment:
    return await upload_attachment_core(
        file=file,
        duration_ms=duration_ms,
        width=width,
        height=height,
        blur_preview=blur_preview,
        device_id=ctx.device_id,
        conn=conn,
    )


@router.get("/attachments/{attachment_id}")
async def download_attachment(
    attachment_id: str,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> FileResponse:
    # Gated on a valid device token and nothing else: any attachment id that
    # exists is fetchable by any device on the account, whether or not it has
    # been linked to a message yet. Safe in practice because an id is never
    # guessable (an 80-bit-random ULID, architecture §5) and is only ever
    # handed to the device that uploaded it — not because this route checks
    # who that was. It is device-token auth'd, not public.
    return await download_attachment_core(attachment_id, conn)
