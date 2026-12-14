"""A stand-in agent that long-polls the hub, so the app can be built and demoed
before the real agent's app channel exists.

It is a *client*: it connects out to the hub and polls `GET /bot/v1/updates`,
exactly as the real agent will. The poll loop is deliberately two tasks over a
queue — a fetcher that advances the offset the moment a batch is in hand and
re-polls, and a single consumer that runs turns one at a time. That shape is
load-bearing, not tidiness: the re-poll is what acks the previous batch (the
hub's ✓✓), and it must go out *while* a turn is still running, or the tick
collapses into the reply and a whole class of concurrency bug becomes invisible.
A serial poll→reply→poll would do exactly that. One consumer, not a task per
update, so two messages in a row never run their turns at once.

The turn is deliberately dumb — it echoes, and on a keyword it sends a demo
`card` or `confirmation` block, emits demo tool chips, or renders a markdown
torture-test message. One small fixture, several paths, no branching sprawl.
A "think delay" makes each turn take a beat: against an instant echo the ✓✓ and
the reply arrive together whether or not the hub is correct, so the gap a real
turn creates is the only thing that makes the tick observable — raise it with
`--think-delay` for a slow-turn demo.

App queries (memory's `list`/`read`, travel's `tile`, fitness's five, collections' `home` and `collection`) are
answered on path and are instant by default, which is its own problem: a screen's loading
state — the one place a client's honesty about "the agent hasn't answered yet"
actually shows — flashes past too fast to look at. `--query-delay` adds the
same kind of beat there, independently of `--think-delay`: a slow query and a
slow chat turn are different demos, and asking for one rarely means wanting
the other.

The `/confirm` demo sends a `confirmation` block and no message `text` of its
own — the question lives in the block's `payload.body`, not any
channel-native widget. A tap on it comes back as its own update kind (`type:
"action"`), not a message, and resolves by PATCHing the block's `state`
rather than sending a reply. A dict kept for the run's lifetime is this
process's only memory of which `callback_id`s are pending, each entry's
`message_id` and send time, and how each was answered; losing that memory (a
restart) looks identical to a `callback_id` this process never issued, and
both get the same honest answer — the decision is gone, so the block locks
as `expired` rather than a tap having no effect at all. The same memory also
sweeps itself: an entry untapped past `--confirm-ttl` seconds is PATCHed
`expired` on a timer, not only on restart, since a real agent's confirmation
store is the only thing that ever writes `expired` and the hub holds no
clock over a block.

The `/logset` demo sends a `form` and shares every one of those mechanisms —
one store, one sweep, one unknown-handle rule — because none of them was ever
about confirmations. What differs is only the vocabulary a resolution uses
(`logged` where a confirmation says `confirmed`/`cancelled`) and that a tap
arrives carrying `values`, the boxes as submitted. This fixture prints them
and resolves; it does not pretend to log a workout, since inventing an
outcome would prove less than showing the data crossed intact. The tap is
routed by the update's own `block_kind` — the field the hub stamps so an
agent can switch on a type rather than sniff a payload.

It is dev tooling, not shipped with the hub, so it needs the backend's dev
extras (which carry `httpx`): `pip install -e ./backend[dev]`.

Run it against a running hub:
    python scripts/fake_agent.py --base-url http://127.0.0.1:8000 --token <AGENT_TOKEN>
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import contextlib
import json
import os
import signal
import sys
import time
from datetime import UTC, datetime

import fake_agent_collections as collection_fixtures
import fake_agent_fitness as fitness
import httpx
from jarvis_bot_contract import (
    BOT_APP_QUERY_RESULTS_PATH,
    BOT_APPS_PATH,
    BOT_ATTACHMENTS_PATH,
    BOT_COMMANDS_PATH,
    BOT_EVENTS_PATH,
    BOT_MESSAGE_PATCH_PATH,
    BOT_MESSAGES_PATH,
    BOT_UPDATES_PATH,
)

DEFAULT_BASE_URL = "http://127.0.0.1:8000"

# The hanging poll's wait, matching the hub's own default. A module attribute so
# a test can shorten it; a live run takes the full value.
POLL_TIMEOUT_S = 25.0

# How long to wait after a failed poll before retrying, so a persistent error
# does not spin. A module attribute for the same reason as the timeout above.
POLL_ERROR_BACKOFF_S = 1.0

# How often the sweep re-checks the pending-block store for anything past its
# TTL. A module attribute for the same reason as the poll settings above — short
# enough that a live demo's expiry shows up promptly, independent of the TTL
# itself, which is the CLI's to set.
CONFIRM_SWEEP_INTERVAL_S = 1.0

# The "Jarvis is thinking" heartbeat: how often a beat goes out for the life of a
# turn, and the `ttl_ms` each one carries — matching `keep_typing()`'s own cadence
# in the agent repo's Telegram router. The ttl is ~2.5x the cadence, not 1x: the
# client hides the row once `ttl_ms` passes since the last beat, and a ttl equal to
# the cadence would retire the indicator on the ordinary jitter of a single slow or
# dropped beat, not just a genuinely dead turn. Two repos, no shared code, so the
# client reads `ttl_ms` off the wire rather than hardcoding a matching constant.
THINKING_BEAT_INTERVAL_S = 4.0
THINKING_BEAT_TTL_MS = 10_000

# `seed N` emits this many messages so a thread runs several pages deep on demand.
# The default is past the hub's 50-row page, so a bare `seed` already spans pages;
# the ceiling bounds an explicit count, so a fat-fingered number cannot flood the
# hub's single event loop.
SEED_DEFAULT = 120
SEED_MAX = 500

# `gallery N` posts a single message carrying N images, so ImageAttachmentGrid's
# received-side arrangement can be seen for any count. A bare `gallery` uses
# GALLERY_DEFAULT — the exact count where the grid's own arrangement switches
# (4 images render a plain 2x2; 5 add the "+N" overflow tile), the boundary
# most likely to be wrong. GALLERY_MIN/MAX bound an explicit count to the
# range that reaches this grid at all (below 2 a single image takes the
# existing one-image cell instead) without letting a fat-fingered number flood
# the hub with uploads.
GALLERY_DEFAULT = 5
GALLERY_MIN = 2
GALLERY_MAX = 8

# Declared once at startup so the client's slash menu (GET /v1/commands) has
# something real to show. The names line up with the keywords the turn reacts
# to, so a tapped command actually does the thing it advertises.
COMMANDS = [
    {"name": "card", "description": "Show a demo card"},
    {"name": "confirm", "description": "Ask a demo confirmation"},
    {"name": "logset", "description": "Send a demo workout form to log"},
    {"name": "markdown", "description": "Render the markdown torture test"},
    {"name": "depth", "description": "Render a list nested past the parser's depth guard"},
    {"name": "attach", "description": "Send a demo attachment bundle (image, voice, file)"},
    {"name": "gallery", "description": "Send a demo multi-image gallery (received)"},
]

# The apps this agent publishes (GET /v1/apps). Read-only, and the entry ids are
# names this agent routes on rather than paths the hub calls — the hub has no way
# to reach an agent except the poll the agent itself opens.
APPS = [
    {
        "ns": "memory",
        "name": "Memory",
        "entries": [
            {"id": "list", "method": "GET", "params": ["path"]},
            {"id": "read", "method": "GET", "params": ["path"]},
        ],
    },
    {
        "ns": "travel",
        "name": "Travel",
        "entries": [
            {"id": "tile", "method": "GET", "params": ["trip_id"]},
        ],
    },
    {
        "ns": "fitness",
        "name": "Fitness",
        "entries": [
            {"id": "dashboard", "method": "GET", "params": []},
            {"id": "history", "method": "GET", "params": ["before"]},
            {"id": "session", "method": "GET", "params": ["workout_id"]},
            {"id": "exercises", "method": "GET", "params": []},
            {"id": "exercise_log", "method": "GET", "params": ["exercise_name"]},
        ],
    },
    {
        "ns": "collections",
        "name": "Collections",
        "entries": [
            {"id": "home", "method": "GET", "params": []},
            {"id": "collection", "method": "GET", "params": ["collection_id"]},
            {"id": "file", "method": "GET", "params": ["file_id"]},
            {"id": "update_item", "method": "POST", "params": ["item_id", "changes"]},
            {"id": "quick_add", "method": "POST", "params": ["collection_id", "title", "section"]},
            {"id": "delete_item", "method": "POST", "params": ["item_id"]},
        ],
    },
]

# A stand-in for the agent's memory directory, with nesting, so the client's
# listing and its descent into a subdirectory both have something real to walk.
# Values are file contents; a nested dict is a directory.
# Shaped to exercise the memory screen rather than to be realistic: the files the client
# pins by name, a file it does not pin, and two levels of nesting — including one folder
# inside another, so descending twice is provable without a real agent.
MEMORY_TREE: dict = {
    "MEMORY.md": (
        "# Knowledge base\n\n"
        "## People\n"
        "- Dev — partner. Shares the grocery list.\n"
        "- Maya — sister, lives in Porto.\n\n"
        "## Logistics\n"
        "- Passport expires March 2027.\n\n"
        "> Long lines are worth having here so the raw view has something to scroll: "
        "this sentence deliberately runs past the width of a phone screen without wrapping.\n"
    ),
    "SOUL.md": (
        "# Soul\n\n"
        "> Be useful before being impressive.\n\n"
        "## Voice\n"
        "plain, warm, dry humour\n\n"
        "## Rules\n"
        "1. Ask before anything irreversible.\n"
        "2. Surface uncertainty rather than hedging.\n"
    ),
    "HEARTBEAT.md": "# Heartbeat\n\n| Job | Cadence |\n|---|---|\n| Morning brief | 07:00 |\n",
    "heartbeat_state.json": '{\n  "last_run": "2026-08-05T07:00:00Z",\n  "ok": true\n}\n',
    "PREFERENCES.md": "# Preferences\n\n- Oat milk, no sugar.\n- Dislikes coriander.\n",
    # Not pinned: it has no label client-side, so it belongs in the listing below.
    "USER.md": "# User\n\nPrefers **short** answers.\n",
    "daily": {
        "daily_2026-08-03.md": "# 2026-08-03\n\nShipped the registry.\n",
        "daily_2026-08-04.md": "# 2026-08-04\n\nWired the relay.\n",
        "archive": {
            "daily_2026-07-30.md": "# 2026-07-30\n\nDrafted the plan.\n",
        },
    },
    "heartbeat": {
        "morning.md": "# Morning\n\nCheck the calendar.\n",
    },
    # An empty folder, so the "nothing in here" state can be reached on purpose.
    "scratch": {},
}

# ---------------------------------------------------------------- travel fixtures
#
# One trip per status-pill state, plus the null trip, keyed by name and switched at
# runtime with the `travel <name>` chat command (see `_travel_trip_name`).
# The whole payload shape — days/lodging/wishlist included — is wired in now even
# though this build only draws the trip card, so every later slice has something real
# to render against without staging. `before` carries the detail the others do not:
# an item crossing midnight, an empty day, a place with no `maps_url`, and the day-tag
# cases — a tag beside a frame, a tag with no description, one tag spanning two days
# under a single `entry_id`, a day whose frame is the tag alone, and six on one day for
# the wrap.
#
# **Every day carries `tags`, empty where it has none**, which is what the agent sends:
# it is `tags.get(date, [])`, always present. Leaving the key off on a quiet day would
# have exercised only the client's own default and never the shape actually on the wire,
# and it is the *untagged* day that has to keep looking untouched. `during` is deliberately
# tagless throughout, so one whole trip proves the screen is unchanged where nothing is
# tagged; `before` interleaves the two, which is the case that matters when stepping along
# the date strip.

_TRAVEL_PLACE_RAMIRO = {
    "place_id": 1,
    "title": "Cervejaria Ramiro",
    "address": "Av. Alm. Reis 1 H, Lisboa",
    "maps_url": "https://maps.google.com/?cid=1",
    "lat": None,
    "lng": None,
    "category": "restaurant",
    "type_label": None,
}

# No `maps_url` — the case a card must render with no Maps action at all.
_TRAVEL_PLACE_MERCADO = {
    "place_id": 2,
    "title": "Mercado da Ribeira",
    "address": "Av. 24 de Julho, Lisboa",
    "maps_url": None,
    "lat": None,
    "lng": None,
    "category": "market",
    "type_label": None,
}

_TRAVEL_TRIP_BEFORE = {
    "trip": {
        "trip_id": "portugal_2027",
        "destination": "Lisbon & Porto",
        "destination_name": "Portugal",
        "country": "Portugal",
        "start_date": "2027-05-02",
        "end_date": "2027-05-12",
        "timezone": "Europe/Lisbon",
        "status": "draft",
        "is_current": True,
        "notes": None,
        "today": "2026-08-06",
        "position": "before",
    },
    "days": [
        {
            "date": "2027-05-01",
            "day_number": 0,
            "outside_window": True,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 1,
                    "item_type": "transit",
                    "title": "Night flight in",
                    "start_date": "2027-05-01",
                    "end_date": "2027-05-02",
                    "start_time": "22:40",
                    "end_time": "06:10",
                    "from_location": "Tel Aviv",
                    "to_location": "Lisbon",
                    "confirmation_code": "XY-9988",
                    "notes": None,
                    "crosses_midnight": True,
                    "place": None,
                    "role": "start",
                },
            ],
        },
        {
            "date": "2027-05-02",
            "day_number": 1,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 1,
                    "item_type": "transit",
                    "title": "Night flight in",
                    "start_date": "2027-05-01",
                    "end_date": "2027-05-02",
                    "start_time": "22:40",
                    "end_time": "06:10",
                    "from_location": "Tel Aviv",
                    "to_location": "Lisbon",
                    "confirmation_code": "XY-9988",
                    "notes": None,
                    "crosses_midnight": True,
                    "place": None,
                    "role": "end",
                },
                {
                    "entry_id": 3,
                    "item_type": "place",
                    "title": "Cervejaria Ramiro",
                    "start_date": "2027-05-02",
                    "end_date": None,
                    "start_time": "20:00",
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    # Long enough to overflow one line, so the expand tap has something to do.
                    "notes": (
                        "Go early — the queue outside is half an hour by eight, and they "
                        "do not take bookings for two."
                    ),
                    "crosses_midnight": False,
                    "place": _TRAVEL_PLACE_RAMIRO,
                    "role": "single",
                },
                {
                    # The festival's FIRST day. The agent tags a multi-day item
                    # start / continuation / end, and all three belong in the frame when the item
                    # carries no times — so this must read "day 1 of 3", not vanish.
                    "entry_id": 30,
                    "item_type": "place",
                    "title": "Festas de Lisboa",
                    "start_date": "2027-05-02",
                    "end_date": "2027-05-04",
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Alfama is the one to walk; the grilled sardines start around 19:00.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 30,
                        "title": "Festas de Lisboa",
                        "address": "Alfama, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=30",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                    "role": "start",
                },
                {
                    # No time on either end, and a `single` — so neither the timeline nor the
                    # frame takes it, and the day's pill is the only way to reach it. Carries a
                    # place, an address and a Maps link, so the drawer's card is a full one.
                    "entry_id": 7,
                    "item_type": "place",
                    "title": "Feira da Ladra",
                    "start_date": "2027-05-02",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Tuesdays and Saturdays only; the far end is where the tiles are.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 7,
                        "title": "Feira da Ladra",
                        "address": "Campo de Santa Clara, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=7",
                        "lat": None,
                        "lng": None,
                        "category": "market",
                        "type_label": None,
                    },
                    "role": "single",
                },
                {
                    # A second untimed one, so the pill reads "2 with no time" — and a note
                    # rather than a place, so the drawer proves it draws the same content
                    # variants the timeline does rather than one kind of card.
                    "entry_id": 8,
                    "item_type": "note",
                    "title": "Book the Sintra tickets",
                    "start_date": "2027-05-02",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Pena palace sells a timed entry and the morning slots go first.",
                    "crosses_midnight": False,
                    "place": None,
                    "role": "single",
                },
                {
                    # A note: no place, so no address and no Maps, and the room those leave is
                    # what its three collapsed lines spend. Its own text overflows even those.
                    "entry_id": 5,
                    "item_type": "note",
                    "title": "Pick up the Lisboa card",
                    "start_date": "2027-05-02",
                    "end_date": None,
                    "start_time": "09:30",
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": (
                        "The kiosk at Restauradores opens at nine and takes cash only. Three "
                        "days unlimited covers the trams and the lifts, and the 28 is included "
                        "— which is the whole reason to bother, since buying singles on board "
                        "costs three times as much and the driver will not break a note."
                    ),
                    "crosses_midnight": False,
                    "place": None,
                    "role": "single",
                },
            ],
        },
        {
            "date": "2027-05-03",
            "day_number": 2,
            "outside_window": False,
            "is_today": False,
            # Two tags on a day that already has a frame, and one of them carries no description
            # — the chip that must draw as a label and refuse the tap, rather than opening onto
            # nothing.
            "tags": [
                {
                    "entry_id": 70,
                    "title": "Slow day",
                    "notes": (
                        "Maya lands 21:00, so nothing is booked before noon and dinner stays "
                        "open. Treat everything on it as optional."
                    ),
                },
                {"entry_id": 71, "title": "Cash only", "notes": None},
            ],
            # No timed items on purpose: must read as "nothing planned", never as "failed to
            # load" — and the continuation below is deliberately NOT a stop, so the meta line
            # still says so while the frame above it is not empty. No pill either: a
            # continuation is the frame's, not the untimed drawer's.
            #
            # The real agent also emits this entry on 2 and 4 May with roles `start` and `end`.
            # Being untimed those two reach the frame as well, which is what makes the event
            # count "day 1 of 3" through "day 3 of 3" rather than appearing on the middle day
            # alone.
            "items": [
                {
                    "entry_id": 30,
                    "item_type": "place",
                    "title": "Festas de Lisboa",
                    "start_date": "2027-05-02",
                    "end_date": "2027-05-04",
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Alfama is the one to walk; the grilled sardines start around 19:00.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 30,
                        "title": "Festas de Lisboa",
                        "address": "Alfama, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=30",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                    "role": "continuation",
                },
            ],
        },
        {
            "date": "2027-05-04",
            "day_number": 3,
            "outside_window": False,
            "is_today": False,
            # `entry_id` 70 again, not a second tag of the same name: a tag spanning two days
            # arrives once per day it covers, exactly as a multi-day item does.
            "tags": [
                {
                    "entry_id": 70,
                    "title": "Slow day",
                    "notes": (
                        "Maya lands 21:00, so nothing is booked before noon and dinner stays "
                        "open. Treat everything on it as optional."
                    ),
                },
            ],
            "items": [
                {
                    "entry_id": 4,
                    "item_type": "place",
                    "title": "Mercado da Ribeira",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": "11:00",
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    # Short enough to fit: this is the card that must offer no tap at all.
                    "notes": "Cash only.",
                    "crosses_midnight": False,
                    "place": _TRAVEL_PLACE_MERCADO,
                    "role": "single",
                },
                {
                    # The festival's LAST day — "day 3 of 3" in the frame.
                    "entry_id": 30,
                    "item_type": "place",
                    "title": "Festas de Lisboa",
                    "start_date": "2027-05-02",
                    "end_date": "2027-05-04",
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Alfama is the one to walk; the grilled sardines start around 19:00.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 30,
                        "title": "Festas de Lisboa",
                        "address": "Alfama, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=30",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                    "role": "end",
                },
                # Eight untimed items on one day, which no real trip is likely to hold and which
                # is the point: the drawer has to scroll, stop at its own height rather than the
                # window's, and keep its heading fixed while it does. The lengths are deliberately
                # uneven — a note long enough to fold, several with none, one with no address —
                # so the rows are not all the same height when they scroll past.
                {
                    "entry_id": 60,
                    "item_type": "place",
                    "title": "Pasteis de Belem",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": (
                        "The queue on the street is for takeaway; the room at the back seats you "
                        "in two minutes and nobody standing outside seems to know it."
                    ),
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 60,
                        "title": "Pasteis de Belem",
                        "address": "R. de Belem 84, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=60",
                        "lat": None,
                        "lng": None,
                        "category": "dessert",
                        "type_label": None,
                    },
                    "role": "single",
                },
                {
                    "entry_id": 61,
                    "item_type": "place",
                    "title": "Miradouro da Senhora do Monte",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 61,
                        "title": "Miradouro da Senhora do Monte",
                        "address": "Largo Monte, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=61",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                    "role": "single",
                },
                {
                    "entry_id": 62,
                    "item_type": "place",
                    "title": "A Vida Portuguesa",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Soap and tinned fish; the Intendente shop is the quiet one.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 62,
                        "title": "A Vida Portuguesa",
                        "address": "Largo do Intendente 23, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=62",
                        "lat": None,
                        "lng": None,
                        "category": "shopping",
                        "type_label": None,
                    },
                    "role": "single",
                },
                {
                    "entry_id": 63,
                    "item_type": "note",
                    "title": "Cash for the market",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Most stalls are cash only and the nearest machine charges a fee.",
                    "crosses_midnight": False,
                    "place": None,
                    "role": "single",
                },
                {
                    "entry_id": 64,
                    "item_type": "place",
                    "title": "Ginjinha Sem Rival",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 64,
                        "title": "Ginjinha Sem Rival",
                        "address": "R. das Portas de Santo Antao 7, Lisboa",
                        "maps_url": None,
                        "lat": None,
                        "lng": None,
                        "category": "bar",
                        "type_label": None,
                    },
                    "role": "single",
                },
                {
                    "entry_id": 65,
                    "item_type": "transit",
                    "title": "Tram 28 end to end",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": "Martim Moniz",
                    "to_location": "Campo Ourique",
                    "confirmation_code": None,
                    "notes": "Board at the terminus or you will not get a seat.",
                    "crosses_midnight": False,
                    "place": None,
                    "role": "single",
                },
                {
                    "entry_id": 66,
                    "item_type": "place",
                    "title": "Fabrica Coffee Roasters",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 66,
                        "title": "Fabrica Coffee Roasters",
                        "address": "R. das Portas de Santo Antao 136, Lisboa",
                        "maps_url": "https://maps.google.com/?cid=66",
                        "lat": None,
                        "lng": None,
                        "category": "cafe",
                        "type_label": None,
                    },
                    "role": "single",
                },
                {
                    # No place at all, so no address and no Maps — the shortest row in the list,
                    # against the folding note at the top of it.
                    "entry_id": 67,
                    "item_type": "place",
                    "title": "Post the cards home",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": None,
                    "crosses_midnight": False,
                    "place": None,
                    "role": "single",
                },
                {
                    # A half route. The payload should not be able to express this (P25.22), so
                    # the client guards: the endpoint it has, and no arrow pointing at nothing.
                    "entry_id": 6,
                    "item_type": "transit",
                    "title": "Train back into town",
                    "start_date": "2027-05-04",
                    "end_date": None,
                    "start_time": "17:20",
                    "end_time": "17:55",
                    "from_location": "Cascais",
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": None,
                    "crosses_midnight": False,
                    "place": None,
                    "role": "single",
                },
            ],
        },
        # 5–6 May is a TWO-day untimed event. A two-day span has no `continuation` at all — the
        # agent emits only `start` and `end` — so this is the case that proves both edges of an
        # all-day event reach the frame, and it counts "day 1 of 2" then "day 2 of 2".
        {
            "date": "2027-05-05",
            "day_number": 4,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 41,
                    "item_type": "place",
                    "title": "Festival da Ribeira",
                    "start_date": "2027-05-05",
                    "end_date": "2027-05-06",
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Free stages along the quay; the headline act is the second night.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 41,
                        "title": "Festival da Ribeira",
                        "address": "Cais da Ribeira, Porto",
                        "maps_url": "https://maps.google.com/?cid=41",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                    "role": "start",
                },
            ],
        },
        # 6 May: checked out of Belmonte with nothing after it — a checkout beside a cliff, and
        # one of the two places the dashed divider between two cells is drawn.
        {
            "date": "2027-05-06",
            "day_number": 5,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    # The festival's last day — "day 2 of 2", beside a checkout and a cliff.
                    "entry_id": 41,
                    "item_type": "place",
                    "title": "Festival da Ribeira",
                    "start_date": "2027-05-05",
                    "end_date": "2027-05-06",
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "notes": "Free stages along the quay; the headline act is the second night.",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 41,
                        "title": "Festival da Ribeira",
                        "address": "Cais da Ribeira, Porto",
                        "maps_url": "https://maps.google.com/?cid=41",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                    "role": "end",
                },
            ],
        },
        # 7–10 May is the Porto stay, which carries no times at all. 7 May is a check-in with an
        # empty meta column, 8 May counts a night as usual, 9 May's last night falls back to the
        # night count rather than previewing a checkout it cannot name, and 10 May is a checkout
        # with no time beside the second cliff.
        # 7 May holds ONE untimed item and nothing else — the day that must not draw the empty
        # panel, since "nothing planned" beside a pill counting one errand is a claim the screen
        # cannot make. It is also the singular pill: "1 with no time".
        {
            "date": "2027-05-07",
            "day_number": 6,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 9,
                    "item_type": "place",
                    "title": "Livraria Lello",
                    "start_date": "2027-05-07",
                    "end_date": None,
                    "start_time": None,
                    "end_time": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    # No maps_url and no coordinates: the drawer's card must render with no
                    # Maps action, exactly as the timeline's does.
                    "notes": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 9,
                        "title": "Livraria Lello",
                        "address": "R. das Carmelitas 144, Porto",
                        "maps_url": None,
                        "lat": None,
                        "lng": None,
                        "category": "shopping",
                        "type_label": None,
                    },
                    "role": "single",
                },
            ],
        },
        # 8 May stays wholly empty — the control for the day above it: no pill, and the dashed
        # empty panel still drawn.
        {
            "date": "2027-05-08",
            "day_number": 7,
            "outside_window": False,
            "is_today": False,
            # Six tags on one day — the wrap case, and the only fixture day that reaches it.
            # Deliberately a day the Porto stay covers, so the chips wrap *above* a real frame
            # row rather than in isolation: what has to hold is that the rows stay reachable as
            # the chips take more lines, and past the frame's max height it scrolls inside
            # itself rather than eating the day's timeline. Names are the length real ones run
            # to, one deliberately long enough to take a line on its own.
            "tags": [
                {"entry_id": 80, "title": "Rest day", "notes": "Nothing before noon."},
                {"entry_id": 81, "title": "Cash only", "notes": None},
                {
                    "entry_id": 82,
                    "title": "Rain from 16:00",
                    "notes": "The forecast turned yesterday; the river walk is first to drop.",
                },
                {"entry_id": 83, "title": "Laundry", "notes": "Drop before 16:30 to get it back."},
                {"entry_id": 84, "title": "Maya's last day", "notes": None},
                {
                    "entry_id": 85,
                    "title": "Museums closed on Mondays",
                    "notes": "Serralves and the photography museum both; the market is open.",
                },
            ],
            "items": [],
        },
        {
            "date": "2027-05-09",
            "day_number": 8,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 40,
                    "item_type": "transit",
                    "title": "Sud Expresso sleeper",
                    "start_date": "2027-05-09",
                    "end_date": "2027-05-11",
                    "start_time": "21:10",
                    "end_time": "08:45",
                    "from_location": "Porto Campanha",
                    "to_location": "Hendaye",
                    "confirmation_code": "CP-4471",
                    "notes": "Berth 12, carriage 4. Breakfast is served from Vilar Formoso.",
                    "crosses_midnight": True,
                    "place": None,
                    "role": "start",
                },
            ],
        },
        {
            "date": "2027-05-10",
            "day_number": 9,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 40,
                    "item_type": "transit",
                    "title": "Sud Expresso sleeper",
                    "start_date": "2027-05-09",
                    "end_date": "2027-05-11",
                    "start_time": "21:10",
                    "end_time": "08:45",
                    "from_location": "Porto Campanha",
                    "to_location": "Hendaye",
                    "confirmation_code": "CP-4471",
                    "notes": "Berth 12, carriage 4. Breakfast is served from Vilar Formoso.",
                    "crosses_midnight": True,
                    "place": None,
                    "role": "continuation",
                },
            ],
        },
        # 11 May: no lodging touches this night at all — the cliff on its own.
        {
            "date": "2027-05-11",
            "day_number": 10,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 40,
                    "item_type": "transit",
                    "title": "Sud Expresso sleeper",
                    "start_date": "2027-05-09",
                    "end_date": "2027-05-11",
                    "start_time": "21:10",
                    "end_time": "08:45",
                    "from_location": "Porto Campanha",
                    "to_location": "Hendaye",
                    "confirmation_code": "CP-4471",
                    "notes": "Berth 12, carriage 4. Breakfast is served from Vilar Formoso.",
                    "crosses_midnight": True,
                    "place": None,
                    "role": "end",
                },
            ],
        },
        # 12 May: the trip's last day. You leave, so having no bed is correct rather than a gap,
        # and the frame must draw NOTHING here.
        {
            "date": "2027-05-12",
            "day_number": 11,
            "outside_window": False,
            "is_today": False,
            # The trip's last day: no stay covers it, and being the last it is not a night, so
            # nothing draws a lodging row. **The frame therefore exists here only because of the
            # tag** — the case that would silently render nothing if the frame kept returning
            # early on an empty row list.
            "tags": [
                {
                    "entry_id": 72,
                    "title": "Fly home",
                    "notes": "Bags at the desk until the airport bus; nothing planned after lunch.",
                },
            ],
            "items": [],
        },
    ],
    # Two bookings rather than one, so 4 May is a handover: Chiado checks out and Belmonte
    # checks in on the same day, which the frame must draw as ONE row split in two.
    #
    # `start_time`/`end_time` on a lodging row are check-in and check-out, and they belong to
    # `start_date` and `end_date` respectively — which may be days apart, unlike every other
    # item type. Three nights total (2, 3, 4 May); 5 May is the departure, not a night.
    "lodging": [
        {
            "entry_id": 20,
            "item_type": "lodging",
            "title": "Hotel do Chiado",
            "start_date": "2027-05-02",
            "end_date": "2027-05-04",
            "start_time": "15:00",
            "end_time": "11:00",
            # The agent stamps `role` onto every lodging row ("stay"), and the client requires
            # it — one Kotlin type reads both `days[].items` and `lodging`.
            "role": "stay",
            "confirmation_code": "BK-9",
            "notes": "Breakfast 07:00-10:00; laundry back by 20:00 if dropped before 16:30.",
            "place": {
                "place_id": 20,
                "title": "Hotel do Chiado",
                "address": "R. Nova do Almada 114, Lisboa",
                "maps_url": "https://maps.google.com/?cid=20",
                "lat": None,
                "lng": None,
                "category": "lodging",
                "type_label": None,
            },
        },
        {
            "entry_id": 21,
            "item_type": "lodging",
            "title": "Palacio Belmonte",
            "start_date": "2027-05-04",
            "end_date": "2027-05-06",
            "start_time": "14:00",
            "end_time": "10:00",
            "role": "stay",
            "confirmation_code": None,
            # No note beyond the address, so the slip is address-only here.
            "notes": None,
            "place": {
                "place_id": 21,
                "title": "Palacio Belmonte",
                "address": "Paco de Belmonte 14, Lisboa",
                "maps_url": "https://maps.google.com/?cid=21",
                "lat": None,
                "lng": None,
                "category": "lodging",
                "type_label": None,
            },
        },
        {
            # No check-in or check-out time — the state the payload is in until lodging times get
            # a defined meaning agent-side. Address, note and Maps are all present, so the only
            # difference on glass is an empty meta column: the row itself is unaffected, and it
            # still covers its nights exactly as a timed booking does.
            "entry_id": 22,
            "item_type": "lodging",
            "title": "Torel Avantgarde, Porto",
            "start_date": "2027-05-07",
            "end_date": "2027-05-10",
            "start_time": None,
            "end_time": None,
            "role": "stay",
            "confirmation_code": None,
            "notes": "Ask for a room on the river side; the funicular is two minutes downhill.",
            "place": {
                "place_id": 22,
                "title": "Torel Avantgarde",
                "address": "R. da Restauracao 336, Porto",
                "maps_url": "https://maps.google.com/?cid=22",
                "lat": None,
                "lng": None,
                "category": "lodging",
                "type_label": None,
            },
        },
    ],
    # Every one of the agent's eleven categories, so each chip's label and glyph can be
    # checked on glass in one pass — plus an `unsorted` group, which must NOT get a chip of
    # its own but fold into `Other` and take its count with it.
    #
    # Deliberately NOT in title order within a group, and the groups are not in the strip's
    # order either — the client sorts by title and orders the chips itself, and neither is
    # provable against a fixture that already arrives sorted.
    "wishlist": [
        {
            "category": "sights",
            "items": [
                {
                    "wishlist_id": 1,
                    "place_id": None,
                    "title": "Torre de Belem",
                    "city": "Lisboa",
                    "address": "Av. Brasilia, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=1",
                    "lat": None,
                    "lng": None,
                    "type_label": "Historic site",
                    "notes": None,
                    "priority": None,
                },
                {
                    "wishlist_id": 2,
                    "place_id": None,
                    "title": "Mosteiro dos Jeronimos",
                    "city": "Lisboa",
                    "address": "Praca do Imperio, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=2",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
                {
                    # The one category BOTH cities hold, so switching city with `Sights`
                    # chosen has something to survive into.
                    "wishlist_id": 16,
                    "place_id": None,
                    "title": "Livraria Lello",
                    "city": "Porto",
                    "address": "R. das Carmelitas 144, Porto",
                    "maps_url": "https://maps.google.com/?cid=16",
                    "lat": None,
                    "lng": None,
                    "type_label": "Bookstore",
                    "notes": "Ticket from the shop up the street; it comes off the book price.",
                    "priority": None,
                },
            ],
        },
        {
            "category": "restaurant",
            "items": [
                {
                    "wishlist_id": 3,
                    "place_id": 1,
                    "title": "Cervejaria Ramiro",
                    "city": "Lisboa",
                    "address": "Av. Alm. Reis 1 H, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=3",
                    "lat": None,
                    "lng": None,
                    "type_label": "Seafood restaurant",
                    "notes": "go early",
                    "priority": 2,
                },
                {
                    "wishlist_id": 4,
                    "place_id": None,
                    "title": "A Cevicheria",
                    "city": "Lisboa",
                    "address": "R. Dom Pedro V 129, Lisboa",
                    # No maps_url but real coordinates — the geo: fallback.
                    "maps_url": None,
                    "lat": 38.7157,
                    "lng": -9.1496,
                    "type_label": None,
                    # Long enough to overflow the card's one collapsed line.
                    "notes": "No bookings at all — the queue starts on the pavement and the "
                    "octopus is the thing to order.",
                    "priority": None,
                },
                {
                    # No address at all: the card must draw with no footer rather than an empty one.
                    "wishlist_id": 5,
                    "place_id": None,
                    "title": "Ze dos Cornos",
                    "city": None,
                    "address": None,
                    "maps_url": None,
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": "Lunch only.",
                    "priority": None,
                },
            ],
        },
        {
            "category": "cafe",
            "items": [
                {
                    # Porto, and the only save in its category — so switching to Porto with
                    # a category Porto does not hold has to fall back rather than show nothing.
                    "wishlist_id": 6,
                    "place_id": None,
                    "title": "Combi Coffee",
                    "city": "Porto",
                    "address": "R. do Morgado de Mateus 29, Porto",
                    "maps_url": "https://maps.google.com/?cid=6",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
        {
            "category": "dessert",
            "items": [
                {
                    "wishlist_id": 7,
                    "place_id": None,
                    "title": "Manteigaria",
                    "city": "Lisboa",
                    "address": "R. do Loreto 2, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=7",
                    "lat": None,
                    "lng": None,
                    "type_label": "Pastry shop",
                    "notes": "Nata straight off the tray.",
                    "priority": None,
                },
            ],
        },
        {
            "category": "bar",
            "items": [
                {
                    "wishlist_id": 8,
                    "place_id": None,
                    "title": "Pavilhao Chines",
                    "city": "Lisboa",
                    "address": "R. Dom Pedro V 89, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=8",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
        {
            "category": "market",
            "items": [
                {
                    "wishlist_id": 9,
                    "place_id": 2,
                    "title": "Mercado da Ribeira",
                    "city": "Lisboa",
                    "address": "Av. 24 de Julho, Lisboa",
                    "maps_url": None,
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
        {
            "category": "outdoors",
            "items": [
                {
                    "wishlist_id": 10,
                    "place_id": None,
                    "title": "Miradouro da Senhora do Monte",
                    "city": "Lisboa",
                    "address": "Largo Monte, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=10",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": "Best at sunset, and it gets busy.",
                    "priority": None,
                },
            ],
        },
        {
            "category": "shopping",
            "items": [
                {
                    "wishlist_id": 11,
                    "place_id": None,
                    "title": "Casa Oriental",
                    "city": "Porto",
                    "address": "Campo dos Martires da Patria 111, Porto",
                    "maps_url": "https://maps.google.com/?cid=11",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
        # A saved hotel. The two vocabularies overlap on purpose: this wears the same label as
        # a `lodging` itinerary row, which is the point.
        {
            "category": "lodging",
            "items": [
                {
                    "wishlist_id": 12,
                    "place_id": None,
                    "title": "Palacio Belmonte",
                    "city": "Lisboa",
                    "address": "Paco de Belmonte 14, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=12",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": "For the trip after this one.",
                    "priority": None,
                },
            ],
        },
        {
            "category": "transit",
            "items": [
                {
                    "wishlist_id": 13,
                    "place_id": None,
                    "title": "Elevador da Bica",
                    "city": "Lisboa",
                    "address": "R. de Sao Paulo 234, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=13",
                    "lat": None,
                    "lng": None,
                    "type_label": "Funicular",
                    "notes": None,
                    "priority": None,
                },
            ],
        },
        {
            "category": "other",
            "items": [
                {
                    "wishlist_id": 14,
                    "place_id": None,
                    "title": "The tram 28 terminus",
                    "city": None,
                    "address": None,
                    "maps_url": None,
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": "Maya said start here, not at Praca.",
                    "priority": None,
                },
            ],
        },
        # The synthetic heading. Must fold into `Other` above rather than draw its own chip,
        # taking the count to 2 — which is the only way to see the fold happened.
        {
            "category": "unsorted",
            "items": [
                {
                    "wishlist_id": 15,
                    "place_id": None,
                    "title": "LX Factory",
                    "city": "Lisboa",
                    "address": "R. Rodrigues de Faria 103, Lisboa",
                    "maps_url": "https://maps.google.com/?cid=15",
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
    ],
}

# "Day 3 of 8" — an 8-day trip, today is day 3, not a round number so an off-by-one in the
# pill's arithmetic would actually show up. `destination_name` deliberately repeats
# `destination`: an untitled trip.
_TRAVEL_TRIP_DURING = {
    "trip": {
        "trip_id": "kyoto_2026",
        "destination": "Kyoto",
        "destination_name": "Kyoto",
        "country": "Japan",
        "start_date": "2026-08-04",
        "end_date": "2026-08-16",
        "timezone": "Asia/Tokyo",
        "status": "confirmed",
        "is_current": True,
        "notes": None,
        "today": "2026-08-06",
        "position": "during",
    },
    "days": [
        {
            "date": "2026-08-03",
            "day_number": 0,
            "outside_window": True,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 1,
                    "item_type": "transit",
                    "title": "Night flight in",
                    "role": "start",
                    "start_date": "2026-08-03",
                    "start_time": "22:40",
                    "end_time": "06:10",
                    "notes": None,
                    "from_location": "Tel Aviv",
                    "to_location": "Tokyo",
                    "confirmation_code": "LY-8801",
                    "crosses_midnight": True,
                    "place": None,
                }
            ],
        },
        {
            "date": "2026-08-04",
            "day_number": 1,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 1,
                    "item_type": "transit",
                    "title": "Night flight in",
                    "role": "end",
                    "start_date": "2026-08-04",
                    "start_time": "22:40",
                    "end_time": "06:10",
                    "notes": None,
                    "from_location": "Tel Aviv",
                    "to_location": "Tokyo",
                    "confirmation_code": "LY-8801",
                    "crosses_midnight": True,
                    "place": None,
                },
                {
                    "entry_id": 30,
                    "item_type": "place",
                    "title": "Ryumeikan check-in",
                    "role": "single",
                    "start_date": "2026-08-04",
                    "start_time": "17:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 101,
                        "title": "Ryumeikan Tokyo",
                        "address": "1-3-22 Yaesu, Chuo City",
                        "maps_url": "https://maps.google.com/?cid=101",
                        "lat": None,
                        "lng": None,
                        "category": "lodging",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 31,
                    "item_type": "place",
                    "title": "Tonkatsu Maisen",
                    "role": "single",
                    "start_date": "2026-08-04",
                    "start_time": "19:30",
                    "end_time": None,
                    "notes": "Ask for the hire katsu, not the rosu.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 102,
                        "title": "Tonkatsu Maisen",
                        "address": "4-8-5 Jingumae, Shibuya City",
                        "maps_url": "https://maps.google.com/?cid=102",
                        "lat": None,
                        "lng": None,
                        "category": "restaurant",
                        "type_label": "Tonkatsu restaurant",
                    },
                },
            ],
        },
        {
            "date": "2026-08-05",
            "day_number": 2,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 32,
                    "item_type": "place",
                    "title": "Koffee Mameya",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "08:30",
                    "end_time": None,
                    "notes": "No seating, standing counter only.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 103,
                        "title": "Koffee Mameya",
                        "address": "4-15-3 Jingumae, Shibuya City",
                        "maps_url": "https://maps.google.com/?cid=103",
                        "lat": None,
                        "lng": None,
                        "category": "cafe",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 33,
                    "item_type": "place",
                    "title": "teamLab Borderless",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "10:00",
                    "end_time": "12:30",
                    "notes": "Timed entry \u2014 the 10:00 slot is on the booking.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 104,
                        "title": "teamLab Borderless",
                        "address": "1-2-4 Azabudai, Minato City",
                        "maps_url": "https://maps.google.com/?cid=104",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 34,
                    "item_type": "place",
                    "title": "Tsukiji Outer Market",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "13:00",
                    "end_time": None,
                    "notes": "Cash only at most stalls.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 105,
                        "title": "Tsukiji Outer Market",
                        "address": "4-16-2 Tsukiji, Chuo City",
                        "maps_url": "https://maps.google.com/?cid=105",
                        "lat": None,
                        "lng": None,
                        "category": "market",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 35,
                    "item_type": "place",
                    "title": "Nakamise street",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "15:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 106,
                        "title": "Nakamise",
                        "address": "1-36-3 Asakusa, Taito City",
                        "maps_url": "https://maps.google.com/?cid=106",
                        "lat": None,
                        "lng": None,
                        "category": "shopping",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 36,
                    "item_type": "place",
                    "title": "Sakurai Tea",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "16:30",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 107,
                        "title": "Sakurai",
                        "address": "5-6-23 Minamiaoyama, Minato City",
                        "maps_url": "https://maps.google.com/?cid=107",
                        "lat": None,
                        "lng": None,
                        "category": "dessert",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 37,
                    "item_type": "place",
                    "title": "Yoyogi Park walk",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "18:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 108,
                        "title": "Yoyogi Park",
                        "address": "2-1 Yoyogikamizonocho, Shibuya City",
                        "maps_url": "https://maps.google.com/?cid=108",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 38,
                    "item_type": "place",
                    "title": "Bar Benfiddich",
                    "role": "single",
                    "start_date": "2026-08-05",
                    "start_time": "21:00",
                    "end_time": None,
                    "notes": "No menu; tell them what you like.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 109,
                        "title": "Bar Benfiddich",
                        "address": "1-13-7 Nishishinjuku, Shinjuku City",
                        "maps_url": "https://maps.google.com/?cid=109",
                        "lat": None,
                        "lng": None,
                        "category": "bar",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-06",
            "day_number": 3,
            "outside_window": False,
            "is_today": True,
            "tags": [],
            "items": [
                {
                    "entry_id": 39,
                    "item_type": "place",
                    "title": "Meiji Jingu",
                    "role": "single",
                    "start_date": "2026-08-06",
                    "start_time": "09:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 110,
                        "title": "Meiji Jingu",
                        "address": "1-1 Yoyogikamizonocho, Shibuya City",
                        "maps_url": "https://maps.google.com/?cid=110",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 40,
                    "item_type": "place",
                    "title": "Yanaka backstreets",
                    "role": "single",
                    "start_date": "2026-08-06",
                    "start_time": "12:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 111,
                        "title": "Yanaka Ginza",
                        "address": "3-13-1 Yanaka, Taito City",
                        "maps_url": None,
                        "lat": 35.7276,
                        "lng": 139.7657,
                        "category": None,
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 41,
                    "item_type": "place",
                    "title": "Sunamachi Onsen",
                    "role": "single",
                    "start_date": "2026-08-06",
                    "start_time": "15:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 112,
                        "title": "Sunamachi Onsen",
                        "address": "1-3-2 Kitasuna, Koto City",
                        "maps_url": "https://maps.google.com/?cid=112",
                        "lat": None,
                        "lng": None,
                        "category": "other",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 42,
                    "item_type": "place",
                    "title": "Pick up a yukata",
                    "role": "single",
                    "start_date": "2026-08-06",
                    "start_time": None,
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 113,
                        "title": "Asakusa",
                        "address": "Asakusa, Taito City",
                        "maps_url": "https://maps.google.com/?cid=113",
                        "lat": None,
                        "lng": None,
                        "category": "shopping",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-07",
            "day_number": 4,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [],
        },
        {
            "date": "2026-08-08",
            "day_number": 5,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 900,
                    "item_type": "transit",
                    "title": "Sunrise Seto sleeper",
                    "role": "start",
                    "start_date": "2026-08-08",
                    "start_time": "22:15",
                    "end_time": "07:27",
                    "notes": "Berth 4, car 3.",
                    "from_location": "Kyoto",
                    "to_location": "Takamatsu",
                    "confirmation_code": "JR-7781",
                    "crosses_midnight": True,
                    "place": None,
                },
                {
                    "entry_id": 43,
                    "item_type": "transit",
                    "title": "Nozomi to Kyoto",
                    "role": "single",
                    "start_date": "2026-08-08",
                    "start_time": "09:20",
                    "end_time": "11:38",
                    "notes": None,
                    "from_location": "Tokyo",
                    "to_location": "Kyoto",
                    "confirmation_code": "JR-2291",
                    "crosses_midnight": False,
                    "place": None,
                },
                {
                    "entry_id": 44,
                    "item_type": "place",
                    "title": "Nazuna Kyoto check-in",
                    "role": "single",
                    "start_date": "2026-08-08",
                    "start_time": "12:30",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 114,
                        "title": "Nazuna Kyoto Gosho",
                        "address": "432-1 Sasaya-cho, Nakagyo Ward",
                        "maps_url": "https://maps.google.com/?cid=114",
                        "lat": None,
                        "lng": None,
                        "category": "lodging",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 45,
                    "item_type": "place",
                    "title": "Nishiki Market",
                    "role": "single",
                    "start_date": "2026-08-08",
                    "start_time": "14:00",
                    "end_time": None,
                    "notes": "Closed Wednesdays.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 115,
                        "title": "Nishiki Market",
                        "address": "609 Nishidaimonjicho, Nakagyo Ward",
                        "maps_url": "https://maps.google.com/?cid=115",
                        "lat": None,
                        "lng": None,
                        "category": "market",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 46,
                    "item_type": "place",
                    "title": "Kissa Master",
                    "role": "single",
                    "start_date": "2026-08-08",
                    "start_time": "16:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 116,
                        "title": "Kissa Master",
                        "address": "252 Kamiosakacho, Nakagyo Ward",
                        "maps_url": "https://maps.google.com/?cid=116",
                        "lat": None,
                        "lng": None,
                        "category": "cafe",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-09",
            "day_number": 6,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 900,
                    "item_type": "transit",
                    "title": "Sunrise Seto sleeper",
                    "role": "end",
                    "start_date": "2026-08-09",
                    "start_time": "22:15",
                    "end_time": "07:27",
                    "notes": "Berth 4, car 3.",
                    "from_location": "Kyoto",
                    "to_location": "Takamatsu",
                    "confirmation_code": "JR-7781",
                    "crosses_midnight": True,
                    "place": None,
                },
                {
                    "entry_id": 47,
                    "item_type": "place",
                    "title": "Fushimi Inari",
                    "role": "single",
                    "start_date": "2026-08-09",
                    "start_time": "07:30",
                    "end_time": None,
                    "notes": "Go early, the gates are packed by nine.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 117,
                        "title": "Fushimi Inari",
                        "address": "68 Fukakusa Yabunouchicho, Fushimi Ward",
                        "maps_url": "https://maps.google.com/?cid=117",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 48,
                    "item_type": "note",
                    "title": "Gion Matsuri runs all week",
                    "role": "continuation",
                    "start_date": "2026-08-09",
                    "start_time": None,
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": None,
                },
                {
                    "entry_id": 49,
                    "item_type": "place",
                    "title": "Arashiyama Bamboo",
                    "role": "single",
                    "start_date": "2026-08-09",
                    "start_time": "15:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 118,
                        "title": "Arashiyama Bamboo Grove",
                        "address": "Ukyo Ward, Kyoto",
                        "maps_url": "https://maps.google.com/?cid=118",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 50,
                    "item_type": "place",
                    "title": "Pontocho dinner",
                    "role": "single",
                    "start_date": "2026-08-09",
                    "start_time": "19:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 119,
                        "title": "Pontocho",
                        "address": "Pontocho, Nakagyo Ward",
                        "maps_url": "https://maps.google.com/?cid=119",
                        "lat": None,
                        "lng": None,
                        "category": "restaurant",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-10",
            "day_number": 7,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 51,
                    "item_type": "place",
                    "title": "Kiyomizu-dera",
                    "role": "single",
                    "start_date": "2026-08-10",
                    "start_time": "09:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 120,
                        "title": "Kiyomizu-dera",
                        "address": "1-294 Kiyomizu, Higashiyama Ward",
                        "maps_url": "https://maps.google.com/?cid=120",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 52,
                    "item_type": "note",
                    "title": "Confirm the airport transfer",
                    "role": "single",
                    "start_date": "2026-08-10",
                    "start_time": None,
                    "end_time": None,
                    "notes": "Booking is under the hotel's name.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": None,
                },
                {
                    "entry_id": 53,
                    "item_type": "place",
                    "title": "Arabica Higashiyama",
                    "role": "single",
                    "start_date": "2026-08-10",
                    "start_time": "11:30",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 121,
                        "title": "Arabica",
                        "address": "87-5 Hoshinocho, Higashiyama Ward",
                        "maps_url": "https://maps.google.com/?cid=121",
                        "lat": None,
                        "lng": None,
                        "category": "cafe",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-11",
            "day_number": 8,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 54,
                    "item_type": "place",
                    "title": "Nara day trip",
                    "role": "single",
                    "start_date": "2026-08-11",
                    "start_time": "08:00",
                    "end_time": "17:00",
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 122,
                        "title": "Nara Park",
                        "address": "Nara",
                        "maps_url": "https://maps.google.com/?cid=122",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                }
            ],
        },
        {
            "date": "2026-08-12",
            "day_number": 9,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 55,
                    "item_type": "place",
                    "title": "Kuromon Ichiba",
                    "role": "single",
                    "start_date": "2026-08-12",
                    "start_time": "10:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 123,
                        "title": "Kuromon Ichiba",
                        "address": "2-4-1 Nipponbashi, Chuo Ward, Osaka",
                        "maps_url": "https://maps.google.com/?cid=123",
                        "lat": None,
                        "lng": None,
                        "category": "market",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 56,
                    "item_type": "place",
                    "title": "Dotonbori",
                    "role": "single",
                    "start_date": "2026-08-12",
                    "start_time": "18:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 124,
                        "title": "Dotonbori",
                        "address": "Dotonbori, Chuo Ward, Osaka",
                        "maps_url": "https://maps.google.com/?cid=124",
                        "lat": None,
                        "lng": None,
                        "category": "bar",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-13",
            "day_number": 10,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [],
        },
        {
            "date": "2026-08-14",
            "day_number": 11,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 57,
                    "item_type": "place",
                    "title": "Mount Takao",
                    "role": "single",
                    "start_date": "2026-08-14",
                    "start_time": "08:30",
                    "end_time": "14:00",
                    "notes": "Cable car to the halfway point, walk from there.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 125,
                        "title": "Mount Takao",
                        "address": "Takaomachi, Hachioji",
                        "maps_url": "https://maps.google.com/?cid=125",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                }
            ],
        },
        {
            "date": "2026-08-15",
            "day_number": 12,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 58,
                    "item_type": "place",
                    "title": "Ghibli Museum",
                    "role": "single",
                    "start_date": "2026-08-15",
                    "start_time": "10:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 126,
                        "title": "Ghibli Museum",
                        "address": "1-1-83 Shimorenjaku, Mitaka",
                        "maps_url": "https://maps.google.com/?cid=126",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                },
                {
                    "entry_id": 59,
                    "item_type": "place",
                    "title": "Marion Crepes",
                    "role": "single",
                    "start_date": "2026-08-15",
                    "start_time": "14:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 127,
                        "title": "Marion Crepes",
                        "address": "1-6-15 Jingumae, Shibuya City",
                        "maps_url": "https://maps.google.com/?cid=127",
                        "lat": None,
                        "lng": None,
                        "category": "dessert",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-08-16",
            "day_number": 13,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 60,
                    "item_type": "transit",
                    "title": "Flight home",
                    "role": "start",
                    "start_date": "2026-08-16",
                    "start_time": "11:05",
                    "end_time": None,
                    "notes": None,
                    "from_location": "Osaka",
                    "to_location": "Tel Aviv",
                    "confirmation_code": "LY-8802",
                    "crosses_midnight": False,
                    "place": None,
                }
            ],
        },
    ],
    "lodging": [
        {
            "entry_id": 2,
            "item_type": "lodging",
            "title": "Hotel Ryumeikan Tokyo",
            "role": "stay",
            "start_date": "2026-08-04",
            "end_date": "2026-08-08",
            "start_time": None,
            "end_time": None,
            "notes": None,
            "from_location": None,
            "to_location": None,
            "confirmation_code": "BK-4417",
            "crosses_midnight": False,
            "place": None,
        }
    ],
    "wishlist": [],
}

_TRAVEL_TRIP_AFTER = {
    "trip": {
        "trip_id": "iceland_2026",
        "destination": "Reykjavik",
        "destination_name": "Iceland",
        "country": "Iceland",
        "start_date": "2026-01-10",
        "end_date": "2026-01-15",
        "timezone": "Atlantic/Reykjavik",
        "status": "confirmed",
        "is_current": True,
        "notes": None,
        "today": "2026-08-06",
        "position": "after",
    },
    # A finished trip keeps its history: the agent seeds a day span from the trip's own
    # dates and never trims it by position, so a trip that is over answers with the days
    # it had. An empty `days` here would be a state the payload cannot produce.
    "days": [
        {
            "date": "2026-01-10",
            "day_number": 1,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 70,
                    "item_type": "transit",
                    "title": "Flight to Keflavik",
                    "role": "single",
                    "start_date": "2026-01-10",
                    "start_time": "08:20",
                    "end_time": "12:55",
                    "notes": None,
                    "from_location": "Tel Aviv",
                    "to_location": "Keflavik",
                    "confirmation_code": "FI-5512",
                    "crosses_midnight": False,
                    "place": None,
                },
                {
                    "entry_id": 71,
                    "item_type": "place",
                    "title": "Reykjavik Roasters",
                    "role": "single",
                    "start_date": "2026-01-10",
                    "start_time": "15:30",
                    "end_time": None,
                    "notes": "First coffee after landing.",
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 140,
                        "title": "Reykjavik Roasters",
                        "address": "Karastigur 1, Reykjavik",
                        "maps_url": "https://maps.google.com/?cid=140",
                        "lat": None,
                        "lng": None,
                        "category": "cafe",
                        "type_label": None,
                    },
                },
            ],
        },
        {
            "date": "2026-01-11",
            "day_number": 2,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 72,
                    "item_type": "place",
                    "title": "Golden Circle drive",
                    "role": "single",
                    "start_date": "2026-01-11",
                    "start_time": "09:00",
                    "end_time": "17:00",
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 141,
                        "title": "Thingvellir National Park",
                        "address": "Thingvellir, Blaskogabyggd",
                        "maps_url": "https://maps.google.com/?cid=141",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                }
            ],
        },
        # A day nothing was planned on, kept because the trip's window covers it.
        {
            "date": "2026-01-12",
            "day_number": 3,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [],
        },
        {
            "date": "2026-01-13",
            "day_number": 4,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 73,
                    "item_type": "place",
                    "title": "Blue Lagoon",
                    "role": "single",
                    "start_date": "2026-01-13",
                    "start_time": "11:00",
                    "end_time": "14:00",
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": "BL-3390",
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 142,
                        "title": "Blue Lagoon",
                        "address": "Nordurljosavegur 9, Grindavik",
                        "maps_url": "https://maps.google.com/?cid=142",
                        "lat": None,
                        "lng": None,
                        "category": "outdoors",
                        "type_label": None,
                    },
                }
            ],
        },
        {
            "date": "2026-01-14",
            "day_number": 5,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 74,
                    "item_type": "place",
                    "title": "Hallgrimskirkja tower",
                    "role": "single",
                    "start_date": "2026-01-14",
                    "start_time": "10:00",
                    "end_time": None,
                    "notes": None,
                    "from_location": None,
                    "to_location": None,
                    "confirmation_code": None,
                    "crosses_midnight": False,
                    "place": {
                        "place_id": 143,
                        "title": "Hallgrimskirkja",
                        "address": "Hallgrimstorg 1, Reykjavik",
                        "maps_url": "https://maps.google.com/?cid=143",
                        "lat": None,
                        "lng": None,
                        "category": "sights",
                        "type_label": None,
                    },
                }
            ],
        },
        {
            "date": "2026-01-15",
            "day_number": 6,
            "outside_window": False,
            "is_today": False,
            "tags": [],
            "items": [
                {
                    "entry_id": 75,
                    "item_type": "transit",
                    "title": "Flight home",
                    "role": "single",
                    "start_date": "2026-01-15",
                    "start_time": "16:40",
                    "end_time": None,
                    "notes": None,
                    "from_location": "Keflavik",
                    "to_location": "Tel Aviv",
                    "confirmation_code": "FI-5513",
                    "crosses_midnight": False,
                    "place": None,
                }
            ],
        },
    ],
    "lodging": [
        {
            "entry_id": 76,
            "item_type": "lodging",
            "title": "Kex Hostel",
            "role": "stay",
            "start_date": "2026-01-10",
            "end_date": "2026-01-15",
            "start_time": None,
            "end_time": None,
            "notes": None,
            "from_location": None,
            "to_location": None,
            "confirmation_code": "KX-118",
            "crosses_midnight": False,
            "place": None,
        }
    ],
    "wishlist": [],
}

_TRAVEL_TRIP_UNDATED = {
    "trip": {
        "trip_id": "someday_bucket",
        "destination": "New Zealand",
        "destination_name": "New Zealand",
        "country": "New Zealand",
        "start_date": None,
        "end_date": None,
        "timezone": "Pacific/Auckland",
        "status": "draft",
        "is_current": True,
        "notes": None,
        "today": "2026-08-06",
        "position": "undated",
    },
    "days": [],
    "lodging": [],
    # An undated trip opens on the wishlist, so it is never truly empty even though it
    # has no days at all.
    #
    # **One city and two placeless saves**, which is the case a rail keyed on city count alone
    # would hide: `All`, `Fiordland` and `Anywhere` are three different lists here, so the rail
    # has to appear even though only one city is named.
    "wishlist": [
        {
            "category": "sights",
            "items": [
                {
                    "wishlist_id": 3,
                    "place_id": None,
                    "title": "Milford Sound",
                    "city": "Fiordland",
                    "address": None,
                    "maps_url": None,
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
        {
            "category": "outdoors",
            "items": [
                {
                    # An intention with no place yet — the agent allows a wishlist row carrying
                    # a title and nothing else, and it is filed under no city by definition.
                    "wishlist_id": 4,
                    "place_id": None,
                    "title": "A walk that ends at a glacier",
                    "city": None,
                    "address": None,
                    "maps_url": None,
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": "Anywhere on the South Island. Half a day at most.",
                    "priority": None,
                },
            ],
        },
        {
            "category": "bar",
            "items": [
                {
                    "wishlist_id": 5,
                    "place_id": None,
                    "title": "Somewhere with a view",
                    "city": None,
                    "address": None,
                    "maps_url": None,
                    "lat": None,
                    "lng": None,
                    "type_label": None,
                    "notes": None,
                    "priority": None,
                },
            ],
        },
    ],
}

# No trip pinned — legitimate and empty, not an error.
_TRAVEL_TRIP_NONE: dict = {"trip": None, "days": [], "lodging": [], "wishlist": []}

TRAVEL_TRIPS: dict[str, dict] = {
    "before": _TRAVEL_TRIP_BEFORE,
    "during": _TRAVEL_TRIP_DURING,
    "after": _TRAVEL_TRIP_AFTER,
    "undated": _TRAVEL_TRIP_UNDATED,
    "none": _TRAVEL_TRIP_NONE,
}

# ---------------------------------------------------------------- fitness fixtures
#
# The data lives in `fake_agent_fitness.py`. This file is the protocol — the poll loop,
# the queues, the delivery — and the fixtures are the half that grows every time a screen
# needs a state to be seen; keeping them apart stops each making the other harder to read.

CARD_BLOCK = {
    "kind": "card",
    "summary": "Signal Lost — Sci-fi thriller, 2h 04m",
    "payload": {
        "title": "Signal Lost",
        "subtitle": "Sci-fi thriller · 2h 04m",
        "body": "A deep-space relay goes quiet.",
        "actions": [
            {"action_id": "add", "label": "Add to watchlist"},
            {"action_id": "skip", "label": "Not tonight"},
        ],
    },
}

CONFIRM_BLOCK = {
    "kind": "confirmation",
    "summary": "Delete all your reminders?",
    "payload": {"callback_id": "demo-confirm-1", "body": "Delete all your reminders?"},
}


def _confirm_block(callback_id: str) -> dict:
    """`CONFIRM_BLOCK`, stamped with `callback_id` in place of its literal one.

    Two confirmations outstanding at once must never share a handle — `pending`
    (and the hub's own PATCH guard) key on `callback_id` alone, so a repeated one
    collapses two live decisions into one entry, and the second tap re-affirms the
    first's outcome instead of deriving its own."""
    return {**CONFIRM_BLOCK, "payload": {**CONFIRM_BLOCK["payload"], "callback_id": callback_id}}


# The workout the form design is drawn around, reproduced field for field so a
# card on the phone can be held against the mock rather than against a
# paraphrase of it. Every box carries a `default`: a form arrives already
# filled with the agent's guess, to be corrected or accepted, which is what
# makes it a log rather than a questionnaire. Rows of two name both their boxes
# (`reps`/`kg`) because the hub requires it — two bare boxes on one row are
# indistinguishable, and the row's label names neither.
FORM_BLOCK = {
    "kind": "form",
    "summary": "Push day: 4 exercises to log",
    "payload": {
        "callback_id": "demo-logset-1",
        "title": "Push day",
        "subtitle": "4 exercises",
        "submit_label": "Log workout",
        "rows": [
            {
                "label": "Bench press",
                "fields": [
                    {"field_id": "bench_reps", "type": "number", "unit": "reps", "default": 8},
                    {"field_id": "bench_weight", "type": "number", "unit": "kg", "default": 60},
                ],
            },
            {
                "label": "Incline press",
                "fields": [
                    {"field_id": "incline_reps", "type": "number", "unit": "reps", "default": 10},
                    {"field_id": "incline_weight", "type": "number", "unit": "kg", "default": 42.5},
                ],
            },
            {
                "label": "Cable fly",
                "fields": [
                    {"field_id": "fly_weight", "type": "number", "unit": "kg", "default": 22.5},
                ],
            },
            {
                "label": "Core finisher",
                "fields": [{"field_id": "core", "type": "text", "default": "plank 3×45s"}],
            },
        ],
    },
}


def _form_block(callback_id: str) -> dict:
    """`FORM_BLOCK`, stamped with `callback_id` in place of its literal one —
    the same reason `_confirm_block` does it, and the same store keys on it."""
    return {**FORM_BLOCK, "payload": {**FORM_BLOCK["payload"], "callback_id": callback_id}}


# ---------------------------------------------------------------- attachment fixtures
#
# One of each attachment kind the client renders differently — an image
# (inline), a voice note with duration_ms (inline player), and a file
# (chip) — sent as a single bundle on "attach". Real, decodable bytes in
# each of the three formats — not placeholder content standing in for one —
# so a client renders the actual thing rather than an error path.

# A real 240x160 JPEG (a plain gradient, encoded once with Pillow and
# embedded here as a literal) rather than a runtime image-encoding
# dependency this script would otherwise need just to produce a fixture.
DEMO_IMAGE_WIDTH = 240
DEMO_IMAGE_HEIGHT = 160
_DEMO_IMAGE_JPEG_B64 = """
/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAkGBwgHBgkIBwgKCgkLDRYPDQwMDRsUFRAWIB0iIiAd
Hx8kKDQsJCYxJx8fLT0tMTU3Ojo6Iys/RD84QzQ5Ojf/2wBDAQoKCg0MDRoPDxo3JR8lNzc3Nzc3
Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzc3Nzf/wAARCACgAPADASIA
AhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQA
AAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3
ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWm
p6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEA
AwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSEx
BhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElK
U1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3
uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDyILTg
tShacEr9AcjjjIjC04LUgWnBKlyN4yIwtOC1KFpwWocjeMiMLTgtSBKeEqXI3jIiC04JUoSnBaly
NoyIwtOC1IEp4WocjeMiILTwtSBKcEqXI3jIjC04LUgSnhKlyN4yIgtPC1IEpwWocjeMiMLTgtSB
aeEqXI2jIiC08LUgWnBKlyN4yIwtOC1KEpwWpcjeMiILTwtSBacEqHI3jMjC04LUoWnBKlyN4yIw
tOC1IFpwSpcjeMjhAtPC1IFpwWvZcj8XjIjC04LUoWnBalyNoyIgtPC1IFpwWocjeMiMLTgtShac
FqXI3jIiC08LUgWnBalyN4yIwtOC1KFpwWpcjeMiMLTgtSBaeFqHI2jIiC04LUoWnBalyN4yIwtO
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
""".strip().replace("\n", "")
DEMO_IMAGE_JPEG = base64.b64decode(_DEMO_IMAGE_JPEG_B64)

# `blur_preview` is the bytes of a tiny downscaled thumbnail, not a perceptual hash
# (architecture §5) — a ~24px-longest-side WebP of `DEMO_IMAGE_JPEG` above, made the
# same way any uploader would: resize with Pillow, re-encode, base64 for the wire.
# Real, decodable bytes so the client exercises its actual blur-up decode against this
# exact fixture, not a placeholder standing in for one.
DEMO_IMAGE_BLUR_PREVIEW = (
    "UklGRmwAAABXRUJQVlA4IGAAAAAQBACdASoYABAAPrVOoUmnJKOhMAgA4BaJbACdMoRwN6AAPy1B"
    "GmAhwAD+8t0IEsjDDvyw1PgB/ukL2xddofTbHPMJzmYAMMeyDqk7nuYBKowTG7lUOz+CTqSZfdQA"
    "AAA="
)


# A real ~2.5s 440Hz tone, encoded once with a real Opus encoder (ffmpeg +
# libopus: `ffmpeg -f lavfi -i "sine=frequency=440:duration=2.5" -c:a libopus
# -b:a 16k demo-voice.ogg`) and embedded as a literal, the same reasoning as
# `DEMO_IMAGE_JPEG` above — a hand-built container with no encoded audio
# packets would round-trip and pass mime validation, but would decode to
# silence at 0:00 in a real player, which a wire-carried `duration_ms` would
# then contradict (architecture §7b). `DEMO_VOICE_DURATION_MS` is this exact
# clip's own decoded duration (120312 samples / 48000 Hz, read back with
# ffprobe), not a number chosen to look plausible.
_DEMO_VOICE_OGG_B64 = """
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
""".strip().replace("\n", "")
DEMO_VOICE_OGG = base64.b64decode(_DEMO_VOICE_OGG_B64)
DEMO_VOICE_DURATION_MS = 2506


def _build_demo_pdf(text: bytes) -> bytes:
    """A minimal, spec-conformant one-page PDF (a title/pages/page/font/
    content-stream object graph plus a real `xref` table) rather than
    arbitrary bytes wearing a PDF mime type — a real PDF viewer opens this
    one and shows `text`."""
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 4 0 R >> >> "
        b"/MediaBox [0 0 200 100] /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    stream = b"BT /F1 14 Tf 12 60 Td (" + text + b") Tj ET"
    objects.append(
        b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream"
    )

    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n".encode() + body + b"\nendobj\n"

    xref_offset = len(out)
    n = len(objects) + 1
    out += f"xref\n0 {n}\n".encode() + b"0000000000 65535 f \n"
    for offset in offsets:
        out += f"{offset:010d} 00000 n \n".encode()
    out += f"trailer\n<< /Size {n} /Root 1 0 R >>\nstartxref\n{xref_offset}\n%%EOF".encode()
    return bytes(out)


DEMO_FILE_PDF = _build_demo_pdf(b"Jarvis demo attachment")

# Every renderer-stressing case in one message, so bidi and rich-text rendering
# has real content to exercise: a heading ladder, all six levels, so the type scale
# is visibly distinct level to level; bold, italic, strikethrough and their
# nesting; emphasis inside an RTL (Hebrew) sentence; Hebrew/English mixups both ways,
# with numbers; flat and nested bullet lists (LTR, RTL, and mixed-direction), a
# numbered list, a list mixing bullet and number markers across nesting levels, and
# a list nested past RichText.kt's own depth guard; a nested blockquote (English
# outer, Hebrew inner, so nesting and per-block direction both show); GFM tables
# with a bold cell, a wide table and a mixed Hebrew/English table, both wide or
# long enough to force horizontal scroll; fenced code across several languages
# with a language hint, including one line long enough to force horizontal
# scroll; inline code, including one inside a Hebrew sentence; a link, plus a
# scheme-rejected one shown as inert text and one whose text is its own target
# (dedup); and a Hebrew paragraph. Later slices light up the structure (real
# table cells); the styling and bidi already do.
#
# Headings divide it into sections so a device capture reads top to bottom, one
# feature area at a time - not a rendering requirement, just this fixture's own
# organization.
#
# The "mixed bullets and numbers" case: commonmark has no single-level list that
# mixes marker types - a marker switch starts a new list, not a mixed one - so this
# nests a bullet sub-list one level under a numbered item instead, the representation
# markdown actually allows.
#
# The "max nesting depth" case stays well under MAX_NODE_DEPTH on purpose: crossing
# it degrades the WHOLE parsed document (see RichText.kt's guard KDoc), which would
# blank out every other section in this same message. What crossing the guard looks
# like is [MARKDOWN_LIST_DEPTH_GUARD]'s own, separate message instead.
MARKDOWN_TORTURE = """\
## Headings demo

# Heading level 1
## Heading level 2
### Heading level 3
#### Heading level 4
##### Heading level 5
###### Heading level 6

## Emphasis

**Bold**, *italic*, and ***both at once***, then **bold that turns *italic* midway**:

This part is ~~struck through~~ and this part is not.

## Inline code

Run `git status` before you commit anything.

הרץ `git commit` כדי לשמור.

## Links

A [link](https://example.com), a [rejected one](javascript:alert(1)), and a bare [mailto:me@example.com](mailto:me@example.com).

## Blockquotes

> A quoted aside, first level.
> > תגובה מקוננת בעברית, ברמה שנייה.

## Lists

### All-English bullet list

- Coffee
- Tea
- Water

### All-Hebrew bullet list

- קפה
- תה
- מים

### Mixed-language bullet list

- Mixed list, first in English
- פריט בעברית באמצע הרשימה
- Back to English

### Numbered list

1. First
2. Second
3. Third

### Nested list

- one
  - one-a
  - one-b
- two

### Hebrew list with nesting

- פריט ראשון בעברית
- פריט שני
  - תת-פריט מקונן

### Mixed bullets and numbers

1. First numbered item
2. Second numbered item
   - a bullet sub-item
   - another bullet sub-item
3. Third numbered item

### Max nesting depth

- depth 1
  - depth 2
    - depth 3
      - depth 4
        - depth 5
          - depth 6
            - depth 7
              - depth 8

8 levels deep, comfortably under the parser's nesting guard. Send "depth" to this bot to see the guard trip on a much deeper list.

## Tables

| **Feature** | Status |
|-------------|--------|
| **tables**  | yes    |
| code        | yes    |

| **שם** | תפקיד |
|--------|-------|
| רועי | מפתח |
| ג'רוויס | **עוזר** |

| ID | Name | Status | Assigned To | Notes |
|----|------|--------|-------------|-------|
| 1042 | Migrate SQLite schema to add per-message delivery receipts | In Progress | Roi | Blocked on the contract review scheduled for next sprint, needs another pass |
| 1043 | Fix Android notification channel priority for background sync | Done | Jarvis | Verified on Pixel 7, landscape and portrait both pass |
| 1044 | Add horizontal scroll support for wide code blocks and tables | In Review | Roi | Needs on-device confirmation before merging to main |

| Task | Owner | Priority |
|------|-------|----------|
| Review pull request | Roi | High |
| בדיקת קוד לפני מיזוג | רועי | גבוהה |
| Deploy to production | Jarvis | Medium |
| פריסה לסביבת הייצור | ג'רוויס | בינונית |

## Code block

```python
def hello() -> str:
    return "world"
```

```javascript
function hello(name) {
  const API_ENDPOINT = "https://api.internal.example.com/v2/workspaces/jarvis-hub/notifications/preferences";
  return `Hello, ${name}!`;
}
```

```rust
fn hello() -> &'static str {
    "world"
}
```

```bash
#!/usr/bin/env bash
find . -type f -name "*.kt" -not -path "*/build/*" -not -path "*/.gradle/*" -exec grep -l "TODO" {} \\;
```

## Hebrew paragraphs

שלום עולם, זה טקסט בעברית שאמור להיות מיושר לימין.

משפט בעברית עם **מילה מודגשת**, עוד *מילה נטויה*, וגם ~~מחיקה~~.

עברית עם המילה English ומספר 42 באמצע המשפט.

## Mixed-direction sentence

A mixed sentence: the agent said שלום and then carried on in English.
"""

# A separate message, not folded into MARKDOWN_TORTURE: RichText.kt's node-depth
# guard (MAX_NODE_DEPTH = 64) is computed once over the WHOLE parsed document, so
# tripping it degrades everything in the message to one literal block, not just the
# list that crossed the limit - see the guard's own KDoc in RichText.kt. Embedding a
# guard-crossing list inside the combined torture message would blank out every
# other section's demo in the same capture, so this ships as its own trigger
# instead. 35 nesting levels of a flat bullet chain reaches a parse-tree depth of
# 2*35+2 = 72, past the 64-level guard (empirically: 30 levels parses fine at
# depth 62; 31 crosses at depth 64) - every "- depth N" line below should render as
# raw, unstyled text, dashes and indentation intact, not as real list items.
MARKDOWN_LIST_DEPTH_GUARD = (
    "List nesting depth guard demo: the flat chain below nests 35 levels deep, past "
    "RichText.kt's MAX_NODE_DEPTH. The guard degrades the WHOLE message to one literal "
    "block, so every line - including this one - should render as raw text, not as a "
    "styled list.\n\n" + "\n".join("  " * level + f"- depth {level + 1}" for level in range(35))
)


async def _get_updates(client: httpx.AsyncClient, offset: int) -> list[dict]:
    r = await client.get(BOT_UPDATES_PATH, params={"offset": offset, "timeout": POLL_TIMEOUT_S})
    r.raise_for_status()
    return r.json()


async def _bot_send(client: httpx.AsyncClient, body: dict) -> dict:
    r = await client.post(BOT_MESSAGES_PATH, json=body)
    r.raise_for_status()
    return r.json()


async def _bot_patch(client: httpx.AsyncClient, message_id: int, state: str) -> None:
    r = await client.patch(
        BOT_MESSAGE_PATCH_PATH.format(message_id=message_id),
        json={"state": state},
    )
    r.raise_for_status()


async def _upload_attachment(
    client: httpx.AsyncClient, *, filename: str, content: bytes, content_type: str, **fields
) -> dict:
    data = {k: str(v) for k, v in fields.items() if v is not None}
    r = await client.post(
        BOT_ATTACHMENTS_PATH,
        files={"file": (filename, content, content_type)},
        data=data,
    )
    r.raise_for_status()
    return r.json()


async def _send_attachment_bundle(client: httpx.AsyncClient) -> None:
    """One message carrying one of each attachment kind the client renders
    differently: an inline image, a voice note with `duration_ms`, and a
    file chip."""
    image = await _upload_attachment(
        client,
        filename="demo-photo.jpg",
        content=DEMO_IMAGE_JPEG,
        content_type="image/jpeg",
        width=DEMO_IMAGE_WIDTH,
        height=DEMO_IMAGE_HEIGHT,
        blur_preview=DEMO_IMAGE_BLUR_PREVIEW,
    )
    voice = await _upload_attachment(
        client,
        filename="demo-voice.ogg",
        content=DEMO_VOICE_OGG,
        content_type="audio/ogg",
        duration_ms=DEMO_VOICE_DURATION_MS,
    )
    file_ = await _upload_attachment(
        client, filename="demo-file.pdf", content=DEMO_FILE_PDF, content_type="application/pdf"
    )
    await _bot_send(
        client,
        {
            "text": "One of each: a photo, a voice note, and a file.",
            "attachment_ids": [image["id"], voice["id"], file_["id"]],
        },
    )


async def _send_gallery_bundle(client: httpx.AsyncClient, count: int) -> None:
    """One message carrying `count` images, so `ImageAttachmentGrid` (the 2 /
    3 / 4 / 5+ received-side mosaic, with its `+N` overflow tile) has an
    inbound fixture to render at all. Reuses `DEMO_IMAGE_JPEG` — the same
    literal `_send_attachment_bundle` sends, for the same reason — uploaded
    `count` separate times so each image gets its own attachment id, the way
    a real multi-photo send would."""
    attachment_ids = []
    for i in range(count):
        image = await _upload_attachment(
            client,
            filename=f"demo-photo-{i + 1}.jpg",
            content=DEMO_IMAGE_JPEG,
            content_type="image/jpeg",
            width=DEMO_IMAGE_WIDTH,
            height=DEMO_IMAGE_HEIGHT,
            blur_preview=DEMO_IMAGE_BLUR_PREVIEW,
        )
        attachment_ids.append(image["id"])
    await _bot_send(
        client, {"text": f"A gallery of {count} photos.", "attachment_ids": attachment_ids}
    )


async def _emit_chip(client: httpx.AsyncClient, chip_type: str, data: dict) -> None:
    r = await client.post(BOT_EVENTS_PATH, json={"type": chip_type, "data": data})
    r.raise_for_status()


async def _thinking_beat_loop(client: httpx.AsyncClient) -> None:
    """Re-assert "working" on a cadence for the life of a turn — mirrors `keep_typing()`
    in the agent repo's Telegram router. Self-retiring: nothing here ever posts a "done",
    so a turn's own end is left to speak for itself — the loop simply stops (cancelled by
    its caller) and the client discovers that the same way it discovers a killed agent,
    by the beat not coming back.
    """
    while True:
        await _emit_chip(client, "agent_thinking", {"ttl_ms": THINKING_BEAT_TTL_MS})
        await asyncio.sleep(THINKING_BEAT_INTERVAL_S)


async def _declare_commands(client: httpx.AsyncClient) -> None:
    r = await client.post(BOT_COMMANDS_PATH, json=COMMANDS)
    r.raise_for_status()


async def _declare_apps(client: httpx.AsyncClient) -> None:
    r = await client.post(BOT_APPS_PATH, json=APPS)
    r.raise_for_status()


def _resolve_memory_path(path: str):
    """Walk `MEMORY_TREE` to what `path` names, or None. A real agent resolves
    against a filesystem and must reject traversal itself — the hub relays a
    parameter value without inspecting it, so nothing upstream has checked what
    this addresses."""
    node: dict = MEMORY_TREE
    for part in [p for p in path.split("/") if p]:
        if not isinstance(node, dict) or part not in node:
            return None
        node = node[part]
    return node


def _memory_list(path: str) -> dict:
    node = _resolve_memory_path(path)
    if not isinstance(node, dict):
        raise _AppError("not_found", f"No such directory: {path or '/'}")
    entries = []
    for name, value in sorted(node.items()):
        if isinstance(value, dict):
            entries.append({"name": name, "kind": "dir"})
        else:
            entries.append(
                {
                    "name": name,
                    "kind": "file",
                    "size": len(value.encode()),
                    "modified": "2026-08-04T09:00:00Z",
                }
            )
    return {"path": path, "entries": entries}


def _memory_read(path: str) -> dict:
    node = _resolve_memory_path(path)
    if not isinstance(node, str):
        raise _AppError("not_found", f"No such memory file: {path}")
    return {"path": path, "content": node, "modified": "2026-08-04T09:00:00Z"}


class _AppError(Exception):
    """An app-level failure, carried back as the relay's `error` result."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


async def _answer_app_query(
    client: httpx.AsyncClient, update: dict, app_state: dict[str, str], query_delay: float
) -> None:
    """Answer one `app_query` and post the result.

    Runs on its own consumer, never the one that runs turns: a data read names
    no conversation and needs no model, so queueing it behind a turn would make
    opening an app take as long as whatever the agent happened to be saying.

    [query_delay] stands in for that "a real agent takes a moment" gap — zero by
    default, since most of this fixture's own tests and demos want an instant
    answer, and raised with `--query-delay` when a screen's loading state needs
    to sit still long enough to actually look at. Applied uniformly, success or
    error, the same way `--think-delay` covers every reply a turn can send.
    """
    if query_delay:
        await asyncio.sleep(query_delay)

    params = update.get("params") or {}
    try:
        if update["ns"] == "memory":
            if update["entry_id"] == "list":
                body = {"data": _memory_list(params.get("path", ""))}
            elif update["entry_id"] == "read":
                path = params.get("path")
                if not path:
                    raise _AppError("invalid_request", "`path` is required.")
                body = {"data": _memory_read(path)}
            else:
                raise _AppError("not_found", f"No such entry: {update['entry_id']}")
        elif update["ns"] == "travel":
            if update["entry_id"] == "tile":
                body = {"data": TRAVEL_TRIPS[app_state["trip"]]}
            else:
                raise _AppError("not_found", f"No such entry: {update['entry_id']}")
        elif update["ns"] == "fitness":
            state = app_state["fitness"]
            entry = update["entry_id"]
            if entry == "dashboard":
                body = {"data": fitness.dashboard(state)}
            elif entry == "history":
                body = {"data": fitness.history(state, (params.get("before") or "").strip())}
            elif entry == "exercises":
                body = {"data": fitness.exercises(state)}
            elif entry == "session":
                workout_id = (params.get("workout_id") or "").strip()
                if not workout_id.isdigit():
                    raise _AppError("invalid_request", "workout_id must be a positive integer.")
                detail = fitness.SESSIONS.get(int(workout_id))
                if detail is None:
                    raise _AppError("not_found", f"No workout {workout_id}")
                body = {"data": detail}
            elif entry == "exercise_log":
                name = (params.get("exercise_name") or "").strip()
                if not name:
                    raise _AppError("invalid_request", "exercise_name is required")
                # Exact match, case-insensitive — the agent's rule, not the chat
                # tool's substring LIKE. The client always got this name from an
                # `exercises` row, so a near-miss here is a client bug worth seeing.
                entries = fitness.exercise_log(name)
                if entries is None:
                    raise _AppError("not_found", f"No logs for exercise {name!r}")
                body = {"data": {"exercise_name": name, "entries": entries}}
            else:
                raise _AppError("not_found", f"No such entry: {entry}")
        elif update["ns"] == "collections":
            # `home` and `collection` are answered; the three writes are declared (the
            # contract lists them) but answer like any entry this agent has no handler for.
            state = app_state["collections"]
            dropped = _dropped_collections(app_state)
            edits = _collection_edits(app_state)
            added = _collection_added(app_state)
            if update["entry_id"] == "home":
                body = {"data": collection_fixtures.home(state, dropped, edits, added)}
            elif update["entry_id"] == "collection":
                raw_id = (params.get("collection_id") or "").strip()
                if not raw_id.isdigit():
                    raise _AppError("invalid_request", "collection_id must be a positive integer.")
                detail = collection_fixtures.collection_detail(
                    state, dropped, int(raw_id), edits, added
                )
                if detail is None:
                    raise _AppError("not_found", f"No collection {raw_id}")
                body = {"data": detail}
            elif update["entry_id"] == "file":
                body = {"data": await _resolve_collection_file(client, app_state, params)}
            elif update["entry_id"] == "update_item":
                body = {"data": _update_collection_item(app_state, params)}
            elif update["entry_id"] == "delete_item":
                body = {"data": _delete_collection_item(app_state, params)}
            elif update["entry_id"] == "quick_add":
                body = {"data": _quick_add_collection_item(app_state, params)}
            else:
                raise _AppError("not_found", f"No such entry: {update['entry_id']}")
        else:
            raise _AppError("not_found", f"No such app: {update['ns']}")
    except _AppError as exc:
        body = {"error": {"code": exc.code, "message": exc.message}}

    # A 404 here means nobody is waiting any more — the query timed out, or the
    # hub restarted since it was queued. Expected, not an error to retry.
    r = await client.post(
        BOT_APP_QUERY_RESULTS_PATH.format(query_id=update["query_id"]),
        json=body,
    )
    if r.status_code not in (204, 404):
        r.raise_for_status()


async def _app_query_loop(
    client: httpx.AsyncClient,
    queue: asyncio.Queue,
    app_state: dict[str, str],
    query_delay: float,
) -> None:
    """Drains app queries only. Separate from the turn consumer so a query is
    never stuck behind a turn — the property the whole relay depends on. The
    `await asyncio.sleep` inside `_answer_app_query` costs this loop nothing
    else on the event loop while it waits — the poll loop, the turn consumer
    and the sweep all keep running underneath it."""
    while True:
        update = await queue.get()
        try:
            await _answer_app_query(client, update, app_state, query_delay)
        except Exception as exc:  # noqa: BLE001 — one bad query must not kill the loop
            print(f"[fake-agent] app query failed: {exc}", file=sys.stderr)
        finally:
            queue.task_done()


def _seed_count(text: str) -> int | None:
    """If `text` is the `seed [N]` command, the number of messages to emit; else None.

    `seed` counts only as the leading word — `seed the lawn later` is a sentence, not
    the command, so a non-numeric argument falls through to the ordinary echo rather
    than seeding a default flood. A bare `seed` uses [SEED_DEFAULT]; an explicit count
    is clamped to `[1, SEED_MAX]`.
    """
    parts = text.split()
    if not parts or parts[0].lower() != "seed":
        return None
    if len(parts) == 1:
        return SEED_DEFAULT
    try:
        n = int(parts[1])
    except ValueError:
        return None
    return max(1, min(n, SEED_MAX))


def _gallery_count(text: str) -> int | None:
    """If `text` is the `gallery [N]` command, the number of images to send; else None.

    Mirrors `_seed_count` above: `gallery` counts only as the leading word, and a
    non-numeric argument falls through to the ordinary echo rather than a default
    gallery. A bare `gallery` uses [GALLERY_DEFAULT]; an explicit count is clamped
    to `[GALLERY_MIN, GALLERY_MAX]`.
    """
    parts = text.split()
    if not parts or parts[0].lower() != "gallery":
        return None
    if len(parts) == 1:
        return GALLERY_DEFAULT
    try:
        n = int(parts[1])
    except ValueError:
        return None
    return max(GALLERY_MIN, min(n, GALLERY_MAX))


def _travel_trip_name(text: str) -> str | None:
    """If `text` is the `travel <name>` command naming a known [TRAVEL_TRIPS] fixture,
    that name; else None. Mirrors `_seed_count`: the leading word decides, so `travel
    agency` is a sentence, not the command, and an unknown name falls through to the
    ordinary echo rather than switching to nothing."""
    parts = text.split()
    if len(parts) != 2 or parts[0].lower() != "travel":
        return None
    name = parts[1].lower()
    return name if name in TRAVEL_TRIPS else None


def _fitness_tile_name(text: str) -> str | None:
    """The `fitness <name>` counterpart of [_travel_trip_name], over [fake_agent_fitness.STATES]."""
    parts = text.split()
    if len(parts) != 2 or parts[0].lower() != "fitness":
        return None
    name = parts[1].lower()
    return name if name in fitness.STATES else None


def _dropped_collections(app_state: dict[str, str]) -> frozenset[int]:
    """The ids `collections drop <id>` has removed since the state was last switched."""
    raw = app_state.get("collections_dropped", "")
    return frozenset(int(part) for part in raw.split(",") if part)


def _collection_added(app_state: dict[str, str]) -> list[dict]:
    """The items `quick_add` has created this run, each with its `collection_id`."""
    raw = app_state.get("collections_added", "")
    return json.loads(raw) if raw else []


def _collection_edits(app_state: dict[str, str]) -> dict[int, dict[str, str]]:
    """The status edits and deletes made this run, by item id."""
    raw = app_state.get("collections_edits", "")
    return {int(k): v for k, v in json.loads(raw).items()} if raw else {}


# What `collections fail <code>` can arm, and the sentence each failure carries.
_ARMED_FAILURES = {
    "not_found": "No item here: it may have been deleted in chat.",
    "invalid_request": "The agent refused that change.",
    "internal": "The agent hit an internal error.",
}


def _spend_armed_failure(app_state: dict[str, str]) -> None:
    """A failure armed with `collections fail <code>` is spent by the next write, whatever it is,
    so each error toast can be provoked once from the phone and the app left working after."""
    armed = app_state.get("collections_fail", "")
    if armed:
        app_state["collections_fail"] = ""
        raise _AppError(armed, _ARMED_FAILURES[armed])


def _delete_collection_item(app_state: dict[str, str], params: dict[str, str]) -> dict:
    """Answers `delete_item`: `{"deleted": id}`, or the refusal a real agent would give."""
    _spend_armed_failure(app_state)
    raw_id = (params.get("item_id") or "").strip()
    if not raw_id.isdigit():
        raise _AppError("invalid_request", "item_id must be a positive integer.")
    try:
        deleted, edits = collection_fixtures.delete_item(
            app_state["collections"],
            _dropped_collections(app_state),
            _collection_edits(app_state),
            _collection_added(app_state),
            int(raw_id),
            datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        )
    except collection_fixtures.FixtureError as exc:
        raise _AppError(exc.code, exc.message) from exc
    app_state["collections_edits"] = json.dumps({str(k): v for k, v in edits.items()})
    return {"deleted": deleted}


def _quick_add_collection_item(app_state: dict[str, str], params: dict[str, str]) -> dict:
    """Answers `quick_add`: `{item}`, or the refusal a real agent would give."""
    _spend_armed_failure(app_state)
    try:
        item, added = collection_fixtures.quick_add(
            app_state["collections"],
            _dropped_collections(app_state),
            _collection_edits(app_state),
            _collection_added(app_state),
            params,
            datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        )
    except collection_fixtures.FixtureError as exc:
        raise _AppError(exc.code, exc.message) from exc
    app_state["collections_added"] = json.dumps(added)
    return {"item": item}


async def _resolve_collection_file(
    client: httpx.AsyncClient, app_state: dict[str, str], params: dict[str, str]
) -> dict:
    """Answers `collections/file`: uploads the demo blob once per run and caches its
    hub attachment metadata in `app_state`, returning the same shape as the real agent."""
    file_id = (params.get("file_id") or "").strip()
    if not file_id:
        raise _AppError("invalid_request", "file_id is required")
    entry = collection_fixtures.FILE_FIXTURES.get(file_id)
    if entry is None:
        raise _AppError("not_found", f"No file {file_id}")
    meta = entry["meta"]
    blob_kind = entry["blob"]
    if blob_kind is None or meta["state"] not in ("available", "trash"):
        raise _AppError("not_found", f"File {file_id} is {meta['state']}")

    cache = json.loads(app_state.get("collections_files") or "{}")
    if file_id in cache:
        return cache[file_id]

    if blob_kind == "image":
        content = DEMO_IMAGE_JPEG
        extra = {
            "width": DEMO_IMAGE_WIDTH,
            "height": DEMO_IMAGE_HEIGHT,
            "blur_preview": DEMO_IMAGE_BLUR_PREVIEW,
        }
        hub_kind = "image"
    elif blob_kind == "audio":
        content = DEMO_VOICE_OGG
        extra = {"duration_ms": DEMO_VOICE_DURATION_MS}
        hub_kind = "audio"
    else:
        content = DEMO_FILE_PDF
        extra = {}
        hub_kind = "file"

    uploaded = await _upload_attachment(
        client,
        filename=meta["filename"] or "file",
        content=content,
        content_type=meta["mime_type"] or "application/octet-stream",
        **extra,
    )
    resolved = {
        "attachment_id": uploaded["id"],
        "kind": hub_kind,
        "mime_type": meta["mime_type"],
        "filename": meta["filename"],
        "size": len(content),
        **extra,
    }
    cache[file_id] = resolved
    app_state["collections_files"] = json.dumps(cache)
    return resolved


def _update_collection_item(app_state: dict[str, str], params: dict[str, str]) -> dict:
    """Answers `update_item`: `{item}`, or the refusal a real agent would give."""
    _spend_armed_failure(app_state)
    raw_id = (params.get("item_id") or "").strip()
    if not raw_id.isdigit():
        raise _AppError("invalid_request", "item_id must be a positive integer.")
    try:
        item, edits = collection_fixtures.update_item(
            app_state["collections"],
            _dropped_collections(app_state),
            _collection_edits(app_state),
            int(raw_id),
            params.get("changes", ""),
            datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
            _collection_added(app_state),
        )
    except collection_fixtures.FixtureError as exc:
        raise _AppError(exc.code, exc.message) from exc
    app_state["collections_edits"] = json.dumps({str(k): v for k, v in edits.items()})
    return {"item": item}


def _collections_fail_code(text: str) -> str | None:
    """If `text` is `collections fail <code>` naming a failure that can be armed, that code."""
    parts = text.split()
    if len(parts) != 3 or parts[0].lower() != "collections" or parts[1].lower() != "fail":
        return None
    return parts[2].lower() if parts[2].lower() in _ARMED_FAILURES else None


def _collections_drop_id(text: str, app_state: dict[str, str]) -> int | None:
    """If `text` is `collections drop <id>` naming a collection the current state still has,
    that id; else None. Dropping one is how a stale home on the phone is made to hit
    `not_found` on tap: the list on screen still shows it, and the agent no longer does."""
    parts = text.split()
    if len(parts) != 3 or parts[0].lower() != "collections" or parts[1].lower() != "drop":
        return None
    if not parts[2].isdigit():
        return None
    wanted = int(parts[2])
    live = collection_fixtures.home(app_state["collections"], _dropped_collections(app_state))
    return wanted if any(c["collection_id"] == wanted for c in live["collections"]) else None


def _collections_state_name(text: str) -> str | None:
    """The `collections <state>` counterpart of [_travel_trip_name], over
    [fake_agent_collections.STATES]."""
    parts = text.split()
    if len(parts) != 2 or parts[0].lower() != "collections":
        return None
    name = parts[1].lower()
    return name if name in collection_fixtures.STATES else None


async def _run_turn(
    client: httpx.AsyncClient,
    update: dict,
    think_delay: float,
    pending: dict[str, dict],
    app_state: dict[str, str],
) -> None:
    text = update["message"].get("text") or ""
    lowered = text.lower()

    travel_name = _travel_trip_name(text)
    if travel_name is not None:
        # A dev-only knob, not a demo block: switches which fixture `tile` answers
        # with, so every travel pill state and the null trip are reachable without
        # staging. Not declared as a slash command — this is for whoever is driving
        # `fake_agent` locally, not for the app's own menu.
        app_state["trip"] = travel_name
        if think_delay:
            await asyncio.sleep(think_delay)
        await _bot_send(client, {"text": f"Travel trip set to: {travel_name}"})
        return

    fitness_name = _fitness_tile_name(text)
    if fitness_name is not None:
        app_state["fitness"] = fitness_name
        if think_delay:
            await asyncio.sleep(think_delay)
        await _bot_send(client, {"text": f"Fitness state set to: {fitness_name}"})
        return

    collections_name = _collections_state_name(text)
    if collections_name is not None:
        app_state["collections"] = collections_name
        # Switching state also brings back anything `collections drop` removed.
        app_state["collections_dropped"] = ""
        app_state["collections_edits"] = ""
        app_state["collections_added"] = ""
        app_state["collections_fail"] = ""
        if think_delay:
            await asyncio.sleep(think_delay)
        await _bot_send(client, {"text": f"Collections state set to: {collections_name}"})
        return

    fail_code = _collections_fail_code(text)
    if fail_code is not None:
        app_state["collections_fail"] = fail_code
        if think_delay:
            await asyncio.sleep(think_delay)
        await _bot_send(client, {"text": f"The next collections write will fail with: {fail_code}"})
        return

    dropped_id = _collections_drop_id(text, app_state)
    if dropped_id is not None:
        app_state["collections_dropped"] = ",".join(
            str(i) for i in sorted(_dropped_collections(app_state) | {dropped_id})
        )
        if think_delay:
            await asyncio.sleep(think_delay)
        await _bot_send(client, {"text": f"Collection {dropped_id} dropped"})
        return

    seed_n = _seed_count(text)
    if seed_n is not None:
        # A deep thread on demand: N separate assistant messages. Each is its own
        # send, so each becomes its own hub row with its own id — the length is real
        # history, not one long message.
        if think_delay:
            await asyncio.sleep(think_delay)
        for i in range(1, seed_n + 1):
            await _bot_send(client, {"text": f"Seeded message {i} of {seed_n}"})
        return

    gallery_n = _gallery_count(text)
    if gallery_n is not None:
        if think_delay:
            await asyncio.sleep(think_delay)
        await _send_gallery_bundle(client, gallery_n)
        return

    if "attach" in lowered:
        if think_delay:
            await asyncio.sleep(think_delay)
        await _send_attachment_bundle(client)
        return

    # Tool chips go out during the "thinking" gap, before the reply — the demo
    # of the ephemeral stream, and what a streaming client renders as activity.
    if "card" in lowered:
        await _emit_chip(client, "tool_call_started", {"name": "search_library", "query": text})
        await _emit_chip(
            client, "tool_call_result", {"name": "search_library", "ok": True, "summary": "1 hit"}
        )

    if think_delay:
        await asyncio.sleep(think_delay)

    callback_id = None
    if "card" in lowered:
        body = {"text": "Here's one for tonight:", "blocks": [CARD_BLOCK]}
    elif "confirm" in lowered:
        # No `text` here, deliberately: the question already lives in
        # CONFIRM_BLOCK's own `payload.body`, so a `text` repeating it would
        # be the same string twice on one message. This also exercises the
        # notification-body fallback onto the block's `summary`, since there
        # is no `text` for it to prefer.
        #
        # A fresh `callback_id` per send, derived from the very update that
        # triggered it — already unique per the hub's own numbering, so two
        # pending sent for two different messages are never the same
        # `pending` entry (see `_confirm_block`).
        callback_id = f"demo-confirm-{update['update_id']}"
        body = {"blocks": [_confirm_block(callback_id)]}
    elif "logset" in lowered:
        # Unlike the confirmation above this one does carry `text`: a form's
        # own payload has a title and rows but no prose, so without it the
        # message would open on a bare card with nothing said around it.
        callback_id = f"demo-logset-{update['update_id']}"
        body = {
            "text": "Got it — push day. Fill in what you hit.",
            "blocks": [_form_block(callback_id)],
        }
    elif "markdown" in lowered:
        body = {"text": MARKDOWN_TORTURE}
    elif "depth" in lowered:
        body = {"text": MARKDOWN_LIST_DEPTH_GUARD}
    else:
        reply_to = update.get("reply_to_message")
        if reply_to is not None:
            att_ids = [a["id"] for a in reply_to.get("attachments") or []]
            att_note = f" [{len(att_ids)} attachment(s): {', '.join(att_ids)}]" if att_ids else ""
            orig_text = reply_to.get("text") or ""
            body = {
                "text": (
                    f"Reply to #{reply_to['id']} ({reply_to['role']}{att_note}): "
                    f"{orig_text!r} -> {text or '(no text)'}"
                )
            }
        else:
            body = {"text": f"You said: {text}" if text else "You said nothing at all."}

    sent = await _bot_send(client, body)
    if callback_id is not None:
        # Registered only now, off the send's own response — a sweep has no tap to
        # read `message_id` from, unlike `_resolve_action`, so the entry has to carry
        # it. Still race-free against a tap: nothing dequeues and answers the
        # resulting action update until this turn returns, the same one-consumer
        # guarantee the module docstring gives the poll loop.
        pending[callback_id] = {
            "message_id": sent["id"],
            "sent_at": time.monotonic(),
            "state": None,
        }


async def _resolve_action(
    client: httpx.AsyncClient, update: dict, pending: dict[str, dict]
) -> None:
    """Answer a tap on a live block by PATCHing its `state` alone — the wire
    body carries nothing else, so there is no block content to send back
    even for the one demo shape this fixture ever sends (architecture §5).

    `confirmation` and `form` resolve here — the two kinds this fixture sends.
    Which one a tap belongs to is read off the update's own `block_kind`, the
    field the hub stamps for exactly this purpose, rather than inferred from
    the shape of anything: a typed switch is what the stamp exists to allow.
    The vocabularies differ (`confirmed`/`cancelled` against `logged`) and only
    the outcome derivation knows that; everything around it — the store, the
    unknown-handle rule, the write-after-PATCH discipline — is the same for
    both, which is why there is one store and not two. `card` and `buttons`
    are still absent because this fixture sends neither.

    A form's `values` arrive on the update and are printed rather than
    interpreted: a fixture that pretended to log a workout would be inventing
    an outcome, where the point here is to prove the data crossed intact.

    `pending` maps a `callback_id` this process itself
    handed out to an entry carrying `message_id`, `sent_at` (for the sweep —
    unused by a tap, which gets `message_id` off the action update instead),
    and `state`, `None` while still pending. A `callback_id` missing from it
    entirely is indistinguishable from one this process forgot (a restart) —
    both mean the pending decision is gone, so both answer `expired`. A
    `callback_id` already resolved re-affirms the same outcome rather than
    deriving a fresh one from this tap, so a second tap on a decided
    confirmation cannot flip it — that distinction is the one the hub's own
    PATCH guard exists to enforce, and conflating it here would just send it
    a PATCH doomed to trip that guard on every tap after the first.

    A tap can itself lose a race — to the sweep, or to another tap — so the
    store is written only once the PATCH for `state` has actually gone
    through, the same discipline the sweep applies to its own writes. Writing
    it first would leave the store claiming an outcome the hub refused: this
    PATCH can be rejected exactly as the sweep's can, and the exception still
    propagates to the caller (`_consume_loop` logs it and moves on) rather
    than being swallowed here — only the store write is deferred, not the
    error.
    """
    kind = update["block_kind"]
    if kind not in ("confirmation", "form"):
        return

    callback_id = update["callback_id"]
    entry = pending.get(callback_id)
    if entry is None:
        state = "expired"
    elif entry["state"] is not None:
        state = entry["state"]
    elif kind == "form":
        values = update.get("values")
        print(f"fake_agent: form {callback_id} submitted {values}", file=sys.stderr)
        state = "logged"
    else:
        state = "confirmed" if update["action_id"] == "confirm" else "cancelled"

    await _bot_patch(client, update["message_id"], state)

    if entry is not None:
        entry["state"] = state


async def _fetch_loop(
    client: httpx.AsyncClient,
    queue: asyncio.Queue,
    app_queue: asyncio.Queue,
    stop: asyncio.Event,
) -> None:
    offset = 0
    # Set by a failed poll, cleared once the declarations have been re-sent. The
    # hub holds commands and apps in memory, so a hub restart forgets both while
    # this process keeps polling as if nothing happened — declaring only at
    # startup would leave the client's menu and app list empty until this
    # process itself restarts, which may be days.
    redeclare_needed = False
    while not stop.is_set():
        if redeclare_needed:
            # Before the poll, not after it. A poll that succeeds then *hangs*
            # for its full timeout waiting for an update, so re-declaring on its
            # return would leave the menu and app list empty for that whole
            # window even though the hub came back at the start of it. The
            # declare is its own probe: it fails fast while the hub is still
            # down, and the flag stays set so the next pass retries it.
            try:
                await _declare_commands(client)
                await _declare_apps(client)
                redeclare_needed = False
                print("fake_agent: reconnected, re-declared commands and apps", file=sys.stderr)
            except Exception:
                await asyncio.sleep(POLL_ERROR_BACKOFF_S)
                continue

        try:
            updates = await _get_updates(client, offset)
        except Exception as exc:
            # A dropped connection or a non-2xx on the poll must not silently
            # kill this task — the consumer would then sit idle forever with no
            # symptom. Log, back off, and keep polling. (CancelledError is a
            # BaseException, so a real shutdown still unwinds cleanly.)
            print(f"fake_agent: poll failed, retrying: {exc}", file=sys.stderr)
            redeclare_needed = True
            await asyncio.sleep(POLL_ERROR_BACKOFF_S)
            continue

        for update in updates:
            # Advance and hand off before doing any work: the next poll (which
            # acks this batch) must not wait behind the turn.
            offset = update["update_id"] + 1
            # Two queues, because a data read must not queue behind a turn: a
            # client is parked on the query with a timeout running, while a turn
            # can take as long as it likes.
            if update.get("type") == "app_query":
                await app_queue.put(update)
            else:
                await queue.put(update)


async def _consume_loop(
    client: httpx.AsyncClient,
    queue: asyncio.Queue,
    think_delay: float,
    pending: dict[str, dict],
    app_state: dict[str, str],
) -> None:
    while True:
        update = await queue.get()
        try:
            if update["type"] == "action":
                await _resolve_action(client, update, pending)
            elif update["type"] == "message":
                # The beat runs alongside the turn, not inside it — cancelled the moment
                # `_run_turn` returns or raises, so a turn that finishes (or dies) never
                # leaves a heartbeat ticking behind it for the next one to inherit.
                beat = asyncio.create_task(_thinking_beat_loop(client))
                try:
                    await _run_turn(client, update, think_delay, pending, app_state)
                finally:
                    beat.cancel()
                    with contextlib.suppress(asyncio.CancelledError):
                        await beat
        except Exception as exc:  # one bad turn must not take the agent down
            print(f"fake_agent: turn failed: {exc}", file=sys.stderr)
        finally:
            queue.task_done()


async def _sweep_pending(client: httpx.AsyncClient, pending: dict[str, dict], ttl_s: float) -> None:
    """PATCH every pending entry past `ttl_s` to `expired` — the sweep ARCH §5
    attributes to the agent's own confirmation store, since the hub holds no
    clock over a block and nothing else ever writes `expired` short of a
    restart forgetting the handle outright.

    A sweep can lose a race to a tap: `_resolve_action` may resolve the same
    block first, and the hub makes a resolved `state` terminal, so this PATCH
    then lands on an already-decided block and the hub answers 422. That is
    the correct outcome (`APP_CHANNEL_PLAN` B2) — not an error to surface,
    log, or retry — so it is swallowed, and the entry is left exactly as
    `_resolve_action` already set it rather than overwritten with `expired`;
    `entry["state"]` is only ever set here after a PATCH that actually
    succeeded.
    """
    now = time.monotonic()
    for entry in pending.values():
        if entry["state"] is not None or now - entry["sent_at"] < ttl_s:
            continue
        try:
            await _bot_patch(client, entry["message_id"], "expired")
        except httpx.HTTPStatusError as exc:
            if exc.response.status_code != 422:
                print(f"fake_agent: sweep PATCH failed: {exc}", file=sys.stderr)
            continue
        entry["state"] = "expired"


async def _sweep_loop(client: httpx.AsyncClient, pending: dict[str, dict], ttl_s: float) -> None:
    while True:
        await asyncio.sleep(CONFIRM_SWEEP_INTERVAL_S)
        try:
            await _sweep_pending(client, pending, ttl_s)
        except Exception as exc:
            # A dropped connection or any other failure mid-sweep must not silently
            # kill this task — every confirmation still in the store would then never
            # expire, with the whole process still up and answering polls. Log and
            # retry on the next tick, the same shape `_fetch_loop` uses for its own
            # poll: the interval above is already the backoff, so a failure costs one
            # tick, not the rest of the process. (CancelledError is a BaseException,
            # so a real shutdown still unwinds cleanly.)
            print(f"fake_agent: sweep failed, retrying: {exc}", file=sys.stderr)


async def run(
    client: httpx.AsyncClient,
    *,
    think_delay: float,
    query_delay: float = 0.0,
    confirm_ttl_s: float,
    stop: asyncio.Event,
) -> None:
    """Declare commands and apps, then poll, answer, and sweep until `stop` is set.

    On stop it drains: the fetcher is cancelled (stop fetching, drop any hanging
    poll — nothing is lost, since anything fetched is already on the queue), the
    consumer finishes what is queued, and only then does this return. The sweeper
    carries nothing that must be drained — it only ever PATCHes an entry already
    sitting in the store — so it is cancelled alongside the consumer rather than
    awaited for a final pass.
    """
    await _declare_commands(client)
    await _declare_apps(client)
    queue: asyncio.Queue = asyncio.Queue()
    app_queue: asyncio.Queue = asyncio.Queue()
    pending: dict[str, dict] = {}
    # Which `TRAVEL_TRIPS` fixture `tile` answers with. A dict, mutated in place, for
    # the same reason `pending` is: the turn consumer writes it and the query
    # consumer reads it, and threading it explicitly avoids a module-level global.
    app_state: dict[str, str] = {
        "trip": "before",
        "fitness": "full",
        "collections": "normal",
        "collections_dropped": "",
    }
    fetcher = asyncio.create_task(_fetch_loop(client, queue, app_queue, stop))
    consumer = asyncio.create_task(_consume_loop(client, queue, think_delay, pending, app_state))
    app_consumer = asyncio.create_task(_app_query_loop(client, app_queue, app_state, query_delay))
    sweeper = asyncio.create_task(_sweep_loop(client, pending, confirm_ttl_s))

    await stop.wait()

    fetcher.cancel()
    with contextlib.suppress(asyncio.CancelledError):
        await fetcher
    await queue.join()
    await app_queue.join()
    consumer.cancel()
    with contextlib.suppress(asyncio.CancelledError):
        await consumer
    app_consumer.cancel()
    with contextlib.suppress(asyncio.CancelledError):
        await app_consumer
    sweeper.cancel()
    with contextlib.suppress(asyncio.CancelledError):
        await sweeper


def _parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(prog="fake_agent")
    parser.add_argument(
        "--base-url", default=os.environ.get("FAKE_AGENT_BASE_URL", DEFAULT_BASE_URL)
    )
    parser.add_argument("--token", default=os.environ.get("FAKE_AGENT_TOKEN"))
    parser.add_argument(
        "--think-delay",
        type=float,
        default=float(os.environ.get("FAKE_AGENT_THINK_DELAY", "0.3")),
        help="seconds each turn spends 'thinking'; raise it for a slow-turn demo",
    )
    parser.add_argument(
        "--query-delay",
        type=float,
        default=float(os.environ.get("FAKE_AGENT_QUERY_DELAY", "0")),
        help="seconds each app query (memory list/read, travel tile, fitness dashboard/"
        "history/session/exercises/exercise_log) takes "
        "to answer; "
        "raise it to see a screen's loading state instead of an instant flash",
    )
    parser.add_argument(
        "--confirm-ttl",
        type=float,
        default=float(os.environ.get("FAKE_AGENT_CONFIRM_TTL", "300")),
        help="seconds an untapped confirmation stays live before the sweep expires it",
    )
    return parser.parse_args(argv)


async def _main_async(args: argparse.Namespace) -> None:
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGTERM, signal.SIGINT):
        loop.add_signal_handler(sig, stop.set)

    headers = {"Authorization": f"Bearer {args.token}"}
    async with httpx.AsyncClient(base_url=args.base_url, headers=headers, timeout=None) as client:
        print(
            f"fake_agent: polling {args.base_url} "
            f"(think-delay {args.think_delay}s, query-delay {args.query_delay}s, "
            f"confirm-ttl {args.confirm_ttl}s)"
        )
        await run(
            client,
            think_delay=args.think_delay,
            query_delay=args.query_delay,
            confirm_ttl_s=args.confirm_ttl,
            stop=stop,
        )
    print("fake_agent: drained and stopped")


def main(argv: list[str] | None = None) -> int:
    args = _parse_args(argv)
    if not args.token:
        sys.exit("error: no agent token (pass --token or set FAKE_AGENT_TOKEN)")
    asyncio.run(_main_async(args))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
