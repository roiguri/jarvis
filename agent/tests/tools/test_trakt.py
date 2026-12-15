"""Unit tests for all media/trakt tools — reads, direct status lookup,
ambiguity resolution, calendar, and list add/remove with confirmation."""

from __future__ import annotations

import asyncio
from datetime import datetime

import httpx
import pytest

import timeutils
from tests.fakes import frozen_datetime
from timeutils import ISRAEL_TZ
from tools import registry
from tools.media.trakt import _auth
from tools.media.trakt import trakt as trakt_mod

NOW = datetime(2026, 12, 3, 10, 0, tzinfo=ISRAEL_TZ)


class _StubConfirmation:
    """Deterministic stand-in for gateway ConfirmationManager."""

    def __init__(self, approve: bool = True):
        self.approve = approve
        self.calls: list[dict] = []

    def request_confirmation_sync(
        self,
        *,
        description: str,
        action_fn,
        result_ok_text: str,
        result_cancel_text: str,
    ) -> str:
        self.calls.append({"description": description})
        if not self.approve:
            return result_cancel_text
        return asyncio.run(action_fn())


@pytest.fixture
def fake_trakt(monkeypatch):
    """Replace trakt_get/trakt_post with route-dispatched canned responses."""
    timeutils.clear_owner_tz()
    monkeypatch.setattr(trakt_mod, "datetime", frozen_datetime(NOW))

    gets: list[tuple[str, dict | None, bool]] = []
    posts: list[tuple[str, dict, bool]] = []
    routes_get: dict[str, object] = {}
    routes_post: dict[str, object] = {}

    def _get(path, *, params=None, auth=True, timeout=15.0):
        gets.append((path, params, auth))
        val = routes_get[path]
        return val(params) if callable(val) else val

    def _post(path, json_body, *, params=None, auth=True, timeout=15.0):
        posts.append((path, json_body, auth))
        val = routes_post[path]
        return val(json_body) if callable(val) else val

    monkeypatch.setattr(trakt_mod, "trakt_get", _get)
    monkeypatch.setattr(trakt_mod, "trakt_post", _post)
    return gets, posts, routes_get, routes_post


# --- Watchlist ----------------------------------------------------------------


def test_get_watchlist_all(fake_trakt):
    gets, _, routes_get, _ = fake_trakt
    routes_get["/sync/watchlist"] = [
        {
            "listed_at": "2026-11-20T18:00:00.000Z",
            "type": "movie",
            "movie": {"title": "Dune: Part Two", "year": 2024, "ids": {"trakt": 643782}},
        },
        {
            "listed_at": "2026-11-22T09:15:00.000Z",
            "type": "show",
            "show": {"title": "Severance", "year": 2022, "ids": {"trakt": 158947}},
        },
    ]
    out = trakt_mod.trakt_get_watchlist.invoke({})
    assert gets == [("/sync/watchlist", {"limit": 25}, True)]
    assert "Dune: Part Two (2024) [trakt_id: 643782] [movie] (added 2026-11-20)" in out
    assert "Severance (2022) [trakt_id: 158947] [show] (added 2026-11-22)" in out


def test_get_watchlist_empty_and_invalid(fake_trakt):
    _, _, routes_get, _ = fake_trakt
    routes_get["/sync/watchlist/movies"] = []
    assert "empty" in trakt_mod.trakt_get_watchlist.invoke({"media_type": "movies"})
    assert "must be" in trakt_mod.trakt_get_watchlist.invoke({"media_type": "anime"})


# --- Custom Lists -------------------------------------------------------------


def test_get_lists_index_and_items(fake_trakt):
    _, _, routes_get, _ = fake_trakt
    routes_get["/users/me/lists"] = [
        {
            "name": "Sci-Fi Picks",
            "privacy": "private",
            "item_count": 12,
            "ids": {"slug": "sci-fi-picks"},
        }
    ]
    out = trakt_mod.trakt_get_lists.invoke({})
    assert "Sci-Fi Picks (slug: sci-fi-picks) — 12 items [private]" in out

    routes_get["/users/me/lists/sci-fi-picks/items"] = [
        {"type": "movie", "movie": {"title": "Arrival", "year": 2016, "ids": {"trakt": 225857}}},
        {
            "type": "episode",
            "show": {"title": "Severance"},
            "episode": {"season": 1, "number": 9, "title": "The We We Are"},
        },
    ]
    out2 = trakt_mod.trakt_get_lists.invoke({"list_slug": "sci-fi-picks"})
    assert "Arrival (2016) [trakt_id: 225857] [movie]" in out2
    assert 'Severance S01E09 "The We We Are" [episode]' in out2


# --- History ------------------------------------------------------------------


def test_get_history_mixed_and_shows_alias(fake_trakt):
    gets, _, routes_get, _ = fake_trakt
    routes_get["/sync/history"] = [
        {
            "watched_at": "2026-12-01T21:30:00.000Z",
            "type": "episode",
            "show": {"title": "Severance", "year": 2022, "ids": {"trakt": 158947}},
            "episode": {"season": 2, "number": 4, "title": "Woe's Hollow"},
        },
        {
            "watched_at": "2026-11-29T20:00:00.000Z",
            "type": "movie",
            "movie": {"title": "Anora", "year": 2024, "ids": {"trakt": 912345}},
        },
    ]
    out = trakt_mod.trakt_get_history.invoke({})
    assert '2026-12-01: Severance S02E04 "Woe\'s Hollow"' in out
    assert "2026-11-29: Anora (2024) [trakt_id: 912345]" in out

    routes_get["/sync/history/episodes"] = []
    out2 = trakt_mod.trakt_get_history.invoke({"media_type": "shows"})
    assert gets[-1][0] == "/sync/history/episodes"
    assert "No Trakt watch history" in out2


# --- Direct Status & Ambiguity Handling --------------------------------------

SEVERANCE_PROGRESS = {
    "aired": 19,
    "completed": 13,
    "last_watched_at": "2026-12-01T21:30:00.000Z",
    "next_episode": {"season": 2, "number": 5, "title": "Trojan's Horse"},
    "seasons": [
        {
            "number": 1,
            "aired": 9,
            "completed": 9,
            "episodes": [
                {"number": i, "completed": True, "last_watched_at": "2025-01-10T20:00:00.000Z"}
                for i in range(1, 10)
            ],
        },
        {
            "number": 2,
            "aired": 10,
            "completed": 4,
            "episodes": [
                {
                    "number": i,
                    "completed": i <= 4,
                    "last_watched_at": "2026-12-01T21:30:00.000Z" if i <= 4 else None,
                }
                for i in range(1, 11)
            ],
        },
    ],
}


def test_check_status_show_overall_season_and_episode(fake_trakt):
    _, _, routes_get, _ = fake_trakt
    routes_get["/search/show"] = [
        {
            "type": "show",
            "score": 1000.0,
            "show": {"title": "Severance", "year": 2022, "ids": {"trakt": 158947}},
        }
    ]
    routes_get["/shows/158947/progress/watched"] = SEVERANCE_PROGRESS

    # Overall show
    out = trakt_mod.trakt_check_status.invoke({"title": "Severance", "media_type": "show"})
    assert "Severance (2022) [trakt_id: 158947] — 13/19 aired episodes watched" in out
    assert 'Next up: S02E05 "Trojan\'s Horse"' in out
    assert "S01: 9/9, S02: 4/10" in out

    # Specific season
    out_s2 = trakt_mod.trakt_check_status.invoke(
        {"title": "Severance", "media_type": "show", "season": 2}
    )
    assert "Season 2: 4/10 watched" in out_s2
    assert "- [x] S02E04 (watched 2026-12-01)" in out_s2
    assert "- [ ] S02E05 (unwatched)" in out_s2

    # Specific watched episode
    out_ep4 = trakt_mod.trakt_check_status.invoke(
        {"title": "Severance", "media_type": "show", "season": 2, "episode": 4}
    )
    assert "S02E04: Watched (last watched 2026-12-01)" in out_ep4
    assert "13/19" in out_ep4

    # Specific unwatched episode
    out_ep5 = trakt_mod.trakt_check_status.invoke(
        {"title": "Severance", "media_type": "show", "season": 2, "episode": 5}
    )
    assert "S02E05: Not watched yet." in out_ep5


def test_check_status_movie_watched_and_unwatched(fake_trakt):
    _, _, routes_get, _ = fake_trakt
    routes_get["/search/movie"] = [
        {
            "type": "movie",
            "score": 900.0,
            "movie": {"title": "Dune: Part Two", "year": 2024, "ids": {"trakt": 643782}},
        }
    ]
    routes_get["/sync/history/movies/643782"] = [{"watched_at": "2026-03-14T19:00:00.000Z"}]
    out = trakt_mod.trakt_check_status.invoke({"title": "Dune: Part Two", "media_type": "movie"})
    assert "Dune: Part Two (2024) [trakt_id: 643782] [movie]: Watched on 2026-03-14." == out

    routes_get["/sync/history/movies/643782"] = []
    out2 = trakt_mod.trakt_check_status.invoke({"title": "Dune: Part Two", "media_type": "movie"})
    assert "Not watched yet." in out2


def test_ambiguity_returns_candidates_and_year_or_id_disambiguates(fake_trakt):
    _, _, routes_get, _ = fake_trakt
    routes_get["/search/show"] = [
        {
            "type": "show",
            "score": 1000.0,
            "show": {"title": "The Office", "year": 2005, "ids": {"trakt": 2305}},
        },
        {
            "type": "show",
            "score": 950.0,
            "show": {"title": "The Office", "year": 2001, "ids": {"trakt": 2980}},
        },
    ]
    routes_get["/sync/history/shows/2305"] = [{"watched_at": "2024-05-01T20:00:00.000Z"}]
    routes_get["/sync/history/shows/2980"] = []
    routes_get["/sync/watchlist/shows"] = [
        {"show": {"title": "The Office", "year": 2001, "ids": {"trakt": 2980}}}
    ]
    # Ambiguous without year/trakt_id -> lists both with watched/watchlist tags
    amb = trakt_mod.trakt_check_status.invoke({"title": "The Office", "media_type": "show"})
    assert "Multiple shows matched 'The Office'" in amb
    assert "- The Office (2005) [trakt_id: 2305] (watched)" in amb
    assert "- The Office (2001) [trakt_id: 2980] (on watchlist)" in amb

    # Disambiguated with year
    routes_get["/shows/2305/progress/watched"] = {
        "aired": 201,
        "completed": 201,
        "last_watched_at": "2024-05-01T20:00:00.000Z",
        "next_episode": None,
        "seasons": [],
    }
    by_year = trakt_mod.trakt_check_status.invoke(
        {"title": "The Office", "media_type": "show", "year": 2005}
    )
    assert "The Office (2005) [trakt_id: 2305] — 201/201 aired episodes watched" in by_year
    assert "Caught up!" in by_year

    # Disambiguated with trakt_id directly
    routes_get["/shows/2305"] = {"title": "The Office", "year": 2005, "ids": {"trakt": 2305}}
    by_id = trakt_mod.trakt_check_status.invoke({"media_type": "show", "trakt_id": 2305})
    assert "The Office (2005) [trakt_id: 2305] — 201/201" in by_id


# --- Calendar -----------------------------------------------------------------


def test_get_calendar_shows_and_clamping(fake_trakt):
    gets, _, routes_get, _ = fake_trakt
    routes_get["/calendars/my/shows/2026-12-03/7"] = [
        {
            "first_aired": "2026-12-05T02:00:00.000Z",
            "show": {"title": "Severance"},
            "episode": {"season": 2, "number": 5, "title": "Trojan's Horse"},
        }
    ]
    out = trakt_mod.trakt_get_calendar.invoke({"media_type": "shows", "days": 7})
    assert '2026-12-05: Severance S02E05 "Trojan\'s Horse"' in out

    routes_get["/calendars/my/movies/2026-12-03/33"] = []
    out2 = trakt_mod.trakt_get_calendar.invoke({"media_type": "movies", "days": 99})
    assert gets[-1][0] == "/calendars/my/movies/2026-12-03/33"
    assert "No upcoming movies" in out2


# --- List Writes & Confirmation ----------------------------------------------


def test_add_item_watchlist_and_custom_list(fake_trakt):
    _, posts, routes_get, routes_post = fake_trakt
    routes_get["/search/movie"] = [
        {
            "type": "movie",
            "score": 1000.0,
            "movie": {"title": "Anora", "year": 2024, "ids": {"trakt": 912345}},
        }
    ]
    routes_post["/sync/watchlist"] = {"added": {"movies": 1}, "existing": {"movies": 0}}
    out = trakt_mod.trakt_add_item.invoke({"title": "Anora", "media_type": "movie"})
    assert out == "Added Anora (2024) [trakt_id: 912345] to Trakt watchlist."
    assert posts[-1] == ("/sync/watchlist", {"movies": [{"ids": {"trakt": 912345}}]}, True)

    routes_post["/users/me/lists/favorites/items"] = {
        "added": {"movies": 0},
        "existing": {"movies": 1},
    }
    out2 = trakt_mod.trakt_add_item.invoke(
        {"title": "Anora", "media_type": "movie", "list_slug": "favorites"}
    )
    assert out2 == "Anora (2024) [trakt_id: 912345] is already on Trakt list 'favorites'."


def test_remove_item_is_destructive_and_uses_confirmation(fake_trakt, monkeypatch):
    assert registry.is_destructive("trakt_remove_item")
    assert not registry.is_destructive("trakt_add_item")

    _, posts, routes_get, routes_post = fake_trakt
    routes_get["/search/show"] = [
        {
            "type": "show",
            "score": 1000.0,
            "show": {"title": "Severance", "year": 2022, "ids": {"trakt": 158947}},
        }
    ]
    routes_post["/sync/watchlist/remove"] = {"deleted": {"shows": 1}}

    import gateway.factory as gf

    # Cancelled: does NOT post
    stub_cancel = _StubConfirmation(approve=False)
    monkeypatch.setattr(gf, "get_confirmation", lambda: stub_cancel)
    out_cancel = trakt_mod.trakt_remove_item.invoke({"title": "Severance", "media_type": "show"})
    assert "cancelled" in out_cancel
    assert posts == []
    assert "Severance (2022) [trakt_id: 158947]" in stub_cancel.calls[0]["description"]

    # Approved: executes POST
    stub_ok = _StubConfirmation(approve=True)
    monkeypatch.setattr(gf, "get_confirmation", lambda: stub_ok)
    out_ok = trakt_mod.trakt_remove_item.invoke({"title": "Severance", "media_type": "show"})
    assert out_ok == "Removed Severance (2022) [trakt_id: 158947] from Trakt watchlist."
    assert posts == [("/sync/watchlist/remove", {"shows": [{"ids": {"trakt": 158947}}]}, True)]


def test_remove_item_ambiguous_does_not_prompt_confirmation(fake_trakt, monkeypatch):
    _, posts, routes_get, _ = fake_trakt
    routes_get["/search/show"] = [
        {
            "type": "show",
            "score": 1000.0,
            "show": {"title": "The Office", "year": 2005, "ids": {"trakt": 2305}},
        },
        {
            "type": "show",
            "score": 950.0,
            "show": {"title": "The Office", "year": 2001, "ids": {"trakt": 2980}},
        },
    ]
    import gateway.factory as gf

    stub = _StubConfirmation(approve=True)
    monkeypatch.setattr(gf, "get_confirmation", lambda: stub)
    out = trakt_mod.trakt_remove_item.invoke({"title": "The Office", "media_type": "show"})
    assert "Multiple shows matched 'The Office'" in out
    assert stub.calls == []
    assert posts == []


def test_auth_and_network_errors_surface_cleanly(fake_trakt):
    _, _, routes_get, _ = fake_trakt

    def _not_cfg(_):
        raise _auth.TraktNotConfigured("Trakt is not configured (missing TRAKT_CLIENT_ID).")

    routes_get["/sync/watchlist"] = _not_cfg
    assert "not configured" in trakt_mod.trakt_get_watchlist.invoke({})

    def _net_err(_):
        raise httpx.ConnectError("down")

    routes_get["/sync/watchlist"] = _net_err
    assert "unreachable" in trakt_mod.trakt_get_watchlist.invoke({})


def test_trakt_authorize_returns_url_and_code(monkeypatch):
    monkeypatch.setattr(
        _auth,
        "start_background_device_auth",
        lambda on_complete=None: {
            "device_code": "dc",
            "user_code": "ABCD1234",
            "verification_url": "https://auth.trakt.tv/activate",
            "expires_in": 600,
            "interval": 5,
        },
    )
    out = trakt_mod.trakt_authorize.invoke({})
    assert "https://auth.trakt.tv/activate" in out
    assert "ABCD1234" in out
    assert "10 minute(s)" in out
