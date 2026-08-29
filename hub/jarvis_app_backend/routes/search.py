"""`GET /v1/search` — messages whose text or block summary matches a term.

Newest-first and offset-paged, where history is cursor-paged: a cursor answers
*"what is next to this row"*, which a result set ordered by relevance to a term
cannot answer for a caller who has only seen page one. The term is the whole
state, so re-issuing it with a larger offset is the only thing a caller can
mean.

`def`, not `async def`, so the FTS query runs on the threadpool. One uvicorn
worker means the event loop is the server, and a match over a long history is
exactly the traversal that must not sit on it (architecture §4).
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Query

from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..messages.db import DEFAULT_PAGE_LIMIT, messages_from_rows, search_messages
from ..messages.models import MessagesPage

router = APIRouter()


@router.get("/search", response_model=MessagesPage)
def search(
    q: str = Query(min_length=1),
    limit: int = Query(default=DEFAULT_PAGE_LIMIT, ge=1),
    offset: int = Query(default=0, ge=0),
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> MessagesPage:
    """Matches for `q`, newest-first.

    `min_length=1` is the only thing rejected outright: a request that carries
    no term at all is malformed, where a term that happens to contain no
    searchable word — punctuation, an operator, a NUL — is a search that found
    nothing. Answering the second with a 422 would make the app report a
    keystroke as an error.

    `has_more` means *at least one more*, not a total. Counting the matches
    costs a second full traversal to fill a header, and the store does not owe
    a number nothing has asked it for.
    """
    rows, has_more = search_messages(conn, q, limit=limit, offset=offset)
    # One attachments query for the whole page, not one per row — the same
    # reason `GET /v1/messages` builds its page this way.
    return MessagesPage(items=messages_from_rows(conn, rows), has_more=has_more)
