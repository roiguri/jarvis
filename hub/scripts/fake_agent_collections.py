"""Collections fixtures for `fake_agent` — the data behind `gateway/apps/collections.py`.

Split out of `fake_agent.py` for the reason `fake_agent_fitness.py` is: that file is the
*protocol*, this is *data*, and it is the half that grows every time a screen needs a state
to be seen.

**One collection is one dict holding its schema and its items, and every summary is
computed from it.** `open_count` and `item_count` are what the agent derives from the rows,
so deriving them here — rather than writing each number beside the data it should match —
makes a home row that disagrees with its own collection inexpressible.

The collections between them cover every schema shape a client has to draw: open/done with
sections, custom states carrying money and a url, custom states with `closed: []` (no tabs),
no status at all (rating, choice, tags, date), an empty collection, an archived one, and
Hebrew in a name, a title and a note.

Timestamps are UTC ISO 8601 with a `Z`, as the agent sends them, and fixed rather than
taken from the clock so a screen reads the same on every run.
"""

from __future__ import annotations

import copy
import json
from typing import Any

_OPEN_DONE = {"states": ["open", "done"], "closed": ["done"]}


def _item(
    item_id: int,
    title: str,
    position: int,
    *,
    status: str | None = None,
    section: str | None = None,
    notes: str | None = None,
    fields: dict[str, Any] | None = None,
    updated_at: str | None = None,
) -> dict[str, Any]:
    """`updated_at` is left equal to `created_at` unless given: an item nobody has edited."""
    created_at = "2026-10-01T09:00:00Z"
    return {
        "item_id": item_id,
        "title": title,
        "notes": notes,
        "section": section,
        "status": status,
        "fields": fields or {},
        "position": position,
        "created_at": created_at,
        "updated_at": updated_at or created_at,
    }


# File-field fixtures: maps each fake `file:…` id to its enriched metadata and
# which demo blob `fake_agent.py` uploads when `collections/file` resolves it.
FILE_FIXTURES: dict[str, dict[str, Any]] = {
    "file:demo_armchair": {
        "meta": {
            "id": "file:demo_armchair",
            "kind": "image",
            "mime_type": "image/jpeg",
            "filename": "patton-olive.jpg",
            "size": 4812,
            "state": "available",
        },
        "blob": "image",
    },
    "file:demo_quote": {
        "meta": {
            "id": "file:demo_quote",
            "kind": "document",
            "mime_type": "application/pdf",
            "filename": "patton-quote.pdf",
            "size": 1024,
            "state": "available",
        },
        "blob": "pdf",
    },
    "file:demo_shoes": {
        "meta": {
            "id": "file:demo_shoes",
            "kind": "image",
            "mime_type": "image/jpeg",
            "filename": "trail-shoes.jpg",
            "size": 4812,
            "state": "available",
        },
        "blob": "image",
    },
    "file:demo_receipt": {
        "meta": {
            "id": "file:demo_receipt",
            "kind": "image",
            "mime_type": "image/jpeg",
            "filename": "lamp-receipt.jpg",
            "size": 4812,
            "state": "available",
        },
        "blob": "image",
    },
    "file:demo_voice": {
        "meta": {
            "id": "file:demo_voice",
            "kind": "audio",
            "mime_type": "audio/ogg",
            "filename": "showroom-note.ogg",
            "size": 4200,
            "state": "available",
        },
        "blob": "audio",
    },
    "file:demo_expired": {
        "meta": {
            "id": "file:demo_expired",
            "kind": "image",
            "mime_type": "image/jpeg",
            "filename": "lamp-box.jpg",
            "size": 112000,
            "state": "expired",
        },
        "blob": None,
    },
}


# Custom states, a url, a money field, and file fields, sectioned. `section_order` is the
# agent's own order of a collection's sections and is not part of any payload.
_SHOPPING = {
    "collection_id": 1,
    "name": "Shopping",
    "archived": False,
    "updated_at": "2026-10-04T22:05:40Z",
    "section_order": ["Furniture & Home", "Sport"],
    "schema": {
        "fields": [
            {"name": "url", "type": "url"},
            {"name": "price", "type": "money"},
            {"name": "image", "type": "file"},
            {"name": "receipt", "type": "file"},
            {"name": "voice_note", "type": "file"},
        ],
        "status": {"states": ["considering", "bought", "dropped"], "closed": ["bought", "dropped"]},
        "sections": True,
    },
    "items": [
        _item(
            1,
            'כורסה (Armchair) - Patton "Suits"',
            1,
            status="considering",
            section="Furniture & Home",
            notes="Color: Olive Green (ירוק-זית)\nMeasurements: 74.5W x 77D x 74.5H cm",
            fields={
                "url": "https://patton.co.il/products/suits",
                "price": {"amount": 3400, "currency": "ILS"},
                "image": FILE_FIXTURES["file:demo_armchair"]["meta"],
                "receipt": FILE_FIXTURES["file:demo_quote"]["meta"],
                "voice_note": FILE_FIXTURES["file:demo_voice"]["meta"],
            },
            updated_at="2026-10-04T22:05:40Z",
        ),
        _item(
            2,
            "Desk lamp",
            2,
            status="bought",
            section="Furniture & Home",
            fields={
                "price": {"amount": 45, "currency": "USD"},
                "image": FILE_FIXTURES["file:demo_expired"]["meta"],
                "receipt": FILE_FIXTURES["file:demo_receipt"]["meta"],
            },
        ),
        _item(
            3,
            "Trail shoes",
            1,
            status="considering",
            section="Sport",
            fields={
                "price": {"amount": 520, "currency": "ILS"},
                "image": FILE_FIXTURES["file:demo_shoes"]["meta"],
            },
        ),
        _item(4, "Phone case", 1, status="dropped"),
    ],
}

# The plain open/done default, with sections, tags and unsectioned rows that sort last. The
# tags are arranged so that some pairs never meet ("docs" with "weather" or "tech"), which is
# what lets a client show a tag that would leave nothing as unavailable.
_PACKING = {
    "collection_id": 2,
    "name": "Packing List",
    "archived": False,
    "updated_at": "2026-10-04T18:30:00Z",
    "section_order": ["Documents", "Clothes"],
    "schema": {
        "fields": [{"name": "tags", "type": "tags"}],
        "status": _OPEN_DONE,
        "sections": True,
    },
    "items": [
        _item(
            10,
            "Passport",
            1,
            status="open",
            section="Documents",
            fields={"tags": ["essential", "docs"]},
        ),
        _item(
            11,
            "Travel insurance printout",
            2,
            status="done",
            section="Documents",
            fields={"tags": ["docs"]},
        ),
        _item(
            14,
            "Boarding pass",
            3,
            status="open",
            section="Documents",
            fields={"tags": ["docs", "essential"]},
        ),
        _item(
            12,
            "Rain jacket",
            1,
            status="open",
            section="Clothes",
            fields={"tags": ["weather", "clothes"]},
            notes=(
                "The packable one from the hallway closet, not the heavy shell.\n"
                "Check the zip before the trip, it caught last time, and put the "
                "stuff sack in the same bag so the two do not get separated again.\n\n"
                "If the forecast turns dry, swap it for the windbreaker."
            ),
        ),
        _item(15, "Wool socks", 2, status="open", section="Clothes", fields={"tags": ["clothes"]}),
        _item(13, "Charger", 1, status="open", fields={"tags": ["tech", "essential"]}),
        _item(16, "Power bank", 2, status="done", fields={"tags": ["tech"]}),
    ],
}

# No status at all: every item's status and closed are null, and there is nothing to tab.
_WINE = {
    "collection_id": 3,
    "name": "Wine Log",
    "archived": False,
    "updated_at": "2026-10-02T20:00:00Z",
    "schema": {
        "fields": [
            {"name": "rating", "type": "rating"},
            {"name": "colour", "type": "choice", "options": ["red", "white", "rosé", "orange"]},
            {"name": "tags", "type": "tags"},
            {"name": "tasted_on", "type": "date"},
        ],
        "status": None,
        "sections": False,
    },
    "items": [
        _item(
            20,
            "2019 Rioja Reserva",
            1,
            fields={
                "rating": 4,
                "colour": "red",
                "tags": ["spanish", "oak"],
                "tasted_on": "2026-10-01",
            },
            updated_at="2026-10-02T20:00:00Z",
        ),
        _item(
            21,
            "Albariño Rías Baixas",
            2,
            notes="Crisp, saline.",
            fields={"rating": 5, "colour": "white", "tags": ["spanish"], "tasted_on": "2026-09-20"},
        ),
    ],
}

# Custom states with nothing closed: the screen has no tabs, so every row is simply listed.
_WATCH = {
    "collection_id": 4,
    "name": "Watch Next",
    "archived": False,
    "updated_at": "2026-09-28T07:10:00Z",
    "schema": {
        "fields": [{"name": "year", "type": "number"}],
        "status": {"states": ["queued", "watching", "finished"], "closed": []},
        "sections": False,
    },
    "items": [
        _item(30, "Perfect Days", 1, status="queued", fields={"year": 2023}),
        _item(31, "Past Lives", 2, status="watching", fields={"year": 2023}),
    ],
}

# A Hebrew name, so the home row and the header have to lay out right-to-left text.
_HEBREW = {
    "collection_id": 5,
    "name": "רשימת קניות",
    "archived": False,
    "updated_at": "2026-10-04T08:00:00Z",
    "schema": {"fields": [], "status": _OPEN_DONE, "sections": False},
    "items": [
        _item(
            40,
            "חלב שיבולת שועל",
            1,
            status="open",
            notes=(
                "בלי סוכר\nהמותג הרגיל\n\n"
                "אם אין שיבולת שועל, חלב שקדים בלי תוספות מתוקות הוא בסדר גמור. "
                "לבדוק את התאריך על האריזה לפני הקנייה, ולהעדיף את האריזה הקטנה "
                "אם היא לא יקרה יותר מדי.\n"
                "Dev prefers the barista edition (the one with the green cap)."
            ),
            updated_at="2026-10-04T08:30:00Z",
        ),
        _item(41, "Bread", 2, status="done"),
    ],
}

# A two-state status that is not open/done: one open state and one closed, so its rows are ticked
# from the list and named for the states it has.
_READING = {
    "collection_id": 8,
    "name": "Reading Queue",
    "archived": False,
    "updated_at": "2026-10-03T19:00:00Z",
    "schema": {
        "fields": [{"name": "url", "type": "url"}],
        "status": {"states": ["unread", "read"], "closed": ["read"]},
        "sections": False,
    },
    "items": [
        _item(
            60,
            "Piranesi",
            1,
            status="unread",
            fields={"url": "https://example.com/piranesi"},
        ),
        _item(61, "The Remains of the Day", 2, status="read"),
        _item(62, "ספר החיים", 3, status="unread"),
    ],
}

# Legitimately empty: a collection with a status and no rows has an open count of zero,
# which is not the same as having no status.
_EMPTY = {
    "collection_id": 6,
    "name": "Someday",
    "archived": False,
    "updated_at": "2026-09-01T12:00:00Z",
    "schema": {"fields": [], "status": _OPEN_DONE, "sections": False},
    "items": [],
}

# Archived collections are listed with `archived: true` and read-only.
_ARCHIVED = {
    "collection_id": 7,
    "name": "Old Projects",
    "archived": True,
    "updated_at": "2026-03-10T10:00:00Z",
    "schema": {"fields": [], "status": _OPEN_DONE, "sections": False},
    "items": [
        _item(50, "Repaint the shed", 1, status="open"),
        _item(51, "Fix the gate", 2, status="done"),
    ],
}

_ALL = [_SHOPPING, _PACKING, _WINE, _WATCH, _HEBREW, _READING, _EMPTY, _ARCHIVED]

# What `home` answers with, by the name the `collections <state>` chat command switches to.
STATES: dict[str, list[dict[str, Any]]] = {
    "normal": _ALL,
    # Nothing at all — legitimate and empty, not an error.
    "empty": [],
    # Only archived ones: the live list is empty while the archived toggle still exists.
    "archived": [_ARCHIVED],
}


def _closed(collection: dict[str, Any], item: dict[str, Any]) -> bool | None:
    """`closed` is the agent's own answer: whether the item's status is one the schema
    closes, and null when there is no status at all. The client never derives it."""
    status = collection["schema"]["status"]
    return None if status is None else item["status"] in status["closed"]


def _summary(collection: dict[str, Any]) -> dict[str, Any]:
    items = collection["items"]
    has_status = collection["schema"]["status"] is not None
    return {
        "collection_id": collection["collection_id"],
        "name": collection["name"],
        "archived": collection["archived"],
        "has_status": has_status,
        "open_count": sum(1 for it in items if not _closed(collection, it)) if has_status else None,
        "item_count": len(items),
        "updated_at": collection["updated_at"],
    }


class FixtureError(Exception):
    """A refusal the real agent would word the same way: a code and a sentence to read."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


Edits = dict[int, dict[str, str]]

# Items `quick_add` has created this run, each with the `collection_id` it was added to.
Added = list[dict[str, Any]]


def _live(
    state: str,
    dropped: frozenset[int],
    edits: Edits | None = None,
    added: Added | None = None,
) -> list[dict[str, Any]]:
    """The collections this state holds, minus the dropped, with every added item and status
    edit applied.

    Copies rather than mutates: the fixture data is module-level and shared by every run in the
    process, and a change belongs to the run that made it.
    """
    edits = edits or {}
    live = []
    for original in STATES.get(state, STATES["normal"]):
        if original["collection_id"] in dropped:
            continue
        collection = copy.deepcopy(original)
        for new in added or []:
            if new["collection_id"] != collection["collection_id"]:
                continue
            item = {k: v for k, v in new.items() if k != "collection_id"}
            collection["items"].append(item)
            collection["updated_at"] = max(collection["updated_at"], item["updated_at"])
            order = collection.setdefault("section_order", [])
            if item["section"] and item["section"] not in order:
                order.append(item["section"])
        kept = []
        for item in collection["items"]:
            edit = edits.get(item["item_id"])
            if edit and "deleted" in edit:
                # A delete is an edit with no status: the item is gone from the copy, and the
                # collection is stamped as changed at that moment.
                collection["updated_at"] = max(collection["updated_at"], edit["deleted"])
                continue
            if edit:
                item["status"] = edit["status"]
                item["updated_at"] = edit["updated_at"]
                collection["updated_at"] = max(collection["updated_at"], edit["updated_at"])
            kept.append(item)
        collection["items"] = kept
        live.append(collection)
    return live


def home(
    state: str,
    dropped: frozenset[int] = frozenset(),
    edits: Edits | None = None,
    added: Added | None = None,
) -> dict[str, Any]:
    """Every collection's summary, sorted by name as the agent sorts them."""
    collections = _live(state, dropped, edits, added)
    return {
        "collections": [
            _summary(c) for c in sorted(collections, key=lambda c: c["name"].casefold())
        ]
    }


def _display_order(collection: dict[str, Any]) -> list[dict[str, Any]]:
    """By section in the collection's own order with unsectioned rows last, then by position."""
    order = collection.get("section_order", [])
    sectioned = collection["schema"]["sections"]

    def key(item: dict[str, Any]) -> tuple[int, int]:
        section = item["section"] if sectioned else None
        rank = order.index(section) if section in order else len(order)
        return (rank if section else len(order) + 1, item["position"])

    return sorted(collection["items"], key=key)


def collection_detail(
    state: str,
    dropped: frozenset[int],
    collection_id: int,
    edits: Edits | None = None,
    added: Added | None = None,
) -> dict[str, Any] | None:
    """One collection's summary, schema and items in display order, or None when it is gone."""
    found = next(
        (c for c in _live(state, dropped, edits, added) if c["collection_id"] == collection_id),
        None,
    )
    if found is None:
        return None
    return {
        "collection": {**_summary(found), "schema": found["schema"]},
        "items": [{**it, "closed": _closed(found, it)} for it in _display_order(found)],
    }


def update_item(
    state: str,
    dropped: frozenset[int],
    edits: Edits,
    item_id: int,
    changes_json: str,
    now: str,
    added: Added | None = None,
) -> tuple[dict[str, Any], Edits]:
    """Applies a `changes` object to one item, as the agent's `update_item` does for status.

    Returns the item as it now stands and the edits to remember. Refusals carry the agent's own
    codes: `not_found` for an item that is not there, `invalid_request` for anything the change
    itself gets wrong, worded to be read. Only `status` is understood — the sheet that calls this
    changes nothing else.
    """
    try:
        changes = json.loads(changes_json)
    except (TypeError, ValueError) as exc:
        raise FixtureError("invalid_request", "`changes` must be a JSON object.") from exc
    if not isinstance(changes, dict) or not changes:
        raise FixtureError("invalid_request", "`changes` must be a non-empty JSON object.")
    unsupported = sorted(set(changes) - {"status"})
    if unsupported:
        raise FixtureError(
            "invalid_request",
            f"This agent can only change `status` here, not {', '.join(unsupported)}.",
        )

    collection = next(
        (
            c
            for c in _live(state, dropped, edits, added)
            if any(i["item_id"] == item_id for i in c["items"])
        ),
        None,
    )
    if collection is None:
        raise FixtureError("not_found", f"No item {item_id}.")
    if collection["archived"]:
        raise FixtureError(
            "invalid_request",
            f"`{collection['name']}` is archived, so its items cannot be changed.",
        )
    status = collection["schema"]["status"]
    if status is None:
        raise FixtureError("invalid_request", f"`{collection['name']}` has no status to change.")
    wanted = changes["status"]
    if wanted not in status["states"]:
        raise FixtureError(
            "invalid_request",
            f"`{wanted}` is not a status of `{collection['name']}`; choose one of: "
            + ", ".join(status["states"])
            + ".",
        )

    new_edits = {**edits, item_id: {"status": wanted, "updated_at": now}}
    updated = next(
        c
        for c in _live(state, dropped, new_edits, added)
        if c["collection_id"] == collection["collection_id"]
    )
    item = next(i for i in updated["items"] if i["item_id"] == item_id)
    return {**item, "closed": _closed(updated, item)}, new_edits


def quick_add(
    state: str,
    dropped: frozenset[int],
    edits: Edits,
    added: Added,
    params: dict[str, str],
    now: str,
) -> tuple[dict[str, Any], Added]:
    """Creates an item the way the agent's `quick_add` does, or refuses in its words.

    The status is the collection's first open state (none, with no status); the position is the
    end of the section it lands in; `updated_at` is stamped on the item and so on the collection.
    A section is refused on a collection that has none and accepted on one that has — including a
    name no item uses yet, which is how a section comes to exist. Returns the item as it now stands
    and the added items to remember.
    """
    raw_id = (params.get("collection_id") or "").strip()
    if not raw_id.isdigit():
        raise FixtureError("invalid_request", "`collection_id` must be a positive integer.")
    collection = next(
        (c for c in _live(state, dropped, edits, added) if c["collection_id"] == int(raw_id)),
        None,
    )
    if collection is None:
        raise FixtureError("not_found", f"No collection {raw_id}.")
    if collection["archived"]:
        raise FixtureError(
            "invalid_request", f"`{collection['name']}` is archived, so items cannot be added."
        )
    title = (params.get("title") or "").strip()
    if not title:
        raise FixtureError("invalid_request", "`title` is required.")
    section = (params.get("section") or "").strip() or None
    if section is not None and not collection["schema"]["sections"]:
        raise FixtureError(
            "invalid_request",
            f"`{collection['name']}` has no sections, so `section` is not allowed.",
        )

    status = collection["schema"]["status"]
    first_open = (
        next((s for s in status["states"] if s not in status["closed"]), status["states"][0])
        if status
        else None
    )
    every_id = [i["item_id"] for c in STATES["normal"] for i in c["items"]]
    every_id += [a["item_id"] for a in added]
    position = 1 + max(
        (i["position"] for i in collection["items"] if (i["section"] or None) == section),
        default=0,
    )
    item = _item(max(every_id, default=0) + 1, title, position, status=first_open, section=section)
    item["created_at"] = item["updated_at"] = now
    new_added = [*added, {"collection_id": collection["collection_id"], **item}]
    shown = next(
        c
        for c in _live(state, dropped, edits, new_added)
        if c["collection_id"] == collection["collection_id"]
    )
    return {**item, "closed": _closed(shown, item)}, new_added


def delete_item(
    state: str,
    dropped: frozenset[int],
    edits: Edits,
    added: Added,
    item_id: int,
    now: str,
) -> tuple[int, Edits]:
    """Deletes one item the way the agent's `delete_item` does: gone for good, and `{"deleted": id}`.

    Returns the id and the edits to remember. `not_found` for an item that is not there — which
    includes one already deleted — and `invalid_request` for an archived collection, in words.
    """
    collection = next(
        (
            c
            for c in _live(state, dropped, edits, added)
            if any(i["item_id"] == item_id for i in c["items"])
        ),
        None,
    )
    if collection is None:
        raise FixtureError("not_found", f"No item {item_id}.")
    if collection["archived"]:
        raise FixtureError(
            "invalid_request",
            f"`{collection['name']}` is archived, so its items cannot be deleted.",
        )
    return item_id, {**edits, item_id: {"deleted": now}}
