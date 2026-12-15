"""Unit tests for `gateway.webhook.server` (`/webhook/arr` and `/webhook/jellyfin`)."""

from __future__ import annotations

import httpx
import pytest

from gateway.webhook.server import create_webhook_app


class _FakeNotifier:
    def __init__(self, *, pending_movies: bool = False) -> None:
        self.pending_movies = pending_movies
        self.events: list[tuple] = []

    def has_pending_download(self, key: str) -> bool:
        return key == "Movies" and self.pending_movies

    async def reset_timer(self, key: str) -> None:
        self.events.append(("reset_timer", key))

    async def add_upgrade(self, key: str, label: str) -> None:
        self.events.append(("add_upgrade", key, label))

    async def record_arr_download(self, key: str, count: int) -> None:
        self.events.append(("record_arr_download", key, count))

    async def record_failure(self, key: str, label: str) -> None:
        self.events.append(("record_failure", key, label))

    async def dispatch_system_alert(self, event_type: str, payload: dict) -> None:
        self.events.append(("system_alert", event_type))

    async def dispatch_unknown_event(self, event_type: str, payload: dict) -> None:
        self.events.append(("unknown_event", event_type))

    async def add_ready_item(
        self, key: str, item_name: str, *, image_id: str | None = None
    ) -> None:
        self.events.append(("add_ready_item", key, item_name, image_id))


def _client(notifier: _FakeNotifier) -> httpx.AsyncClient:
    app = create_webhook_app(notifier)
    return httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://webhook.test")


@pytest.mark.asyncio
async def test_arr_invalid_json_returns_400():
    notifier = _FakeNotifier()
    async with _client(notifier) as c:
        r = await c.post("/webhook/arr", content=b"{not-json")
    assert r.status_code == 400


@pytest.mark.asyncio
async def test_arr_test_skip_grab_and_system_routes():
    notifier = _FakeNotifier()
    async with _client(notifier) as c:
        assert (await c.post("/webhook/arr", json={"eventType": "Test"})).json()["status"] == "ok"
        assert (await c.post("/webhook/arr", json={"eventType": "Rename"})).json()[
            "status"
        ] == "skipped"

        grab = await c.post(
            "/webhook/arr",
            json={
                "eventType": "Grab",
                "series": {"title": "Silo"},
                "episodes": [{"seasonNumber": 2, "episodeNumber": 3}],
            },
        )
        assert grab.json() == {"status": "timer_reset", "keys": ["Silo__S02"]}

        sys_r = await c.post("/webhook/arr", json={"eventType": "ManualInteractionRequired"})
        assert sys_r.json()["status"] == "system_alert_dispatched"

        unk_r = await c.post("/webhook/arr", json={"eventType": "BrandNewEvent"})
        assert unk_r.json()["status"] == "unknown_event_forwarded"

    assert ("reset_timer", "Silo__S02") in notifier.events
    assert ("system_alert", "ManualInteractionRequired") in notifier.events
    assert ("unknown_event", "BrandNewEvent") in notifier.events


@pytest.mark.asyncio
async def test_arr_download_import_upgrade_and_failure():
    notifier = _FakeNotifier()
    async with _client(notifier) as c:
        # New multi-episode import
        imp = await c.post(
            "/webhook/arr",
            json={
                "eventType": "Download",
                "isUpgrade": False,
                "series": {"title": "Severance"},
                "episodes": [
                    {"seasonNumber": 2, "episodeNumber": 1},
                    {"seasonNumber": 2, "episodeNumber": 2},
                ],
            },
        )
        assert imp.json() == {"status": "arr_download_recorded", "keys": ["Severance__S02"]}

        # Movie upgrade
        upg = await c.post(
            "/webhook/arr",
            json={
                "eventType": "Download",
                "isUpgrade": True,
                "movie": {"title": "Dune", "year": 2021},
            },
        )
        assert upg.json() == {"status": "upgrade_buffered", "keys": ["Movies"]}

        # Movie failure
        fail = await c.post(
            "/webhook/arr",
            json={
                "eventType": "DownloadFailed",
                "movie": {"title": "Inception", "year": 2010},
            },
        )
        assert fail.json()["status"] == "failure_recorded"

    assert ("record_arr_download", "Severance__S02", 2) in notifier.events
    assert ("add_upgrade", "Movies", "Dune (2021)") in notifier.events
    assert ("record_failure", "Movies", "Inception (2010)") in notifier.events


@pytest.mark.asyncio
async def test_jellyfin_routing_episodes_season_skip_and_movie_pending_guard():
    # 1. Without pending Radarr movie download, bare movie ItemAdded is ignored
    notifier = _FakeNotifier(pending_movies=False)
    async with _client(notifier) as c:
        assert (await c.post("/webhook/jellyfin", content=b"bad")).status_code == 400
        assert (await c.post("/webhook/jellyfin", json={})).json()["status"] == "ignored"
        assert (
            await c.post(
                "/webhook/jellyfin", json={"NotificationType": "ItemAdded", "Name": "Season 2"}
            )
        ).json()["reason"] == "season container"
        assert (
            await c.post(
                "/webhook/jellyfin", json={"NotificationType": "ItemAdded", "Name": "Dune"}
            )
        ).json()["reason"] == "no pending movie download"

        ep = await c.post(
            "/webhook/jellyfin",
            json={
                "NotificationType": "ItemAdded",
                "Name": "Hello, Ms. Cobel",
                "SeriesName": "Severance",
                "SeasonNumber": 2,
                "IndexNumber": 1,
                "ItemId": "ep-1",
                "SeriesId": "ser-1",
            },
        )
        assert ep.json() == {
            "status": "buffered",
            "key": "Severance__S02",
            "item": "S02E01 - Hello, Ms. Cobel",
            "image_id": "ser-1",
        }

    # 2. With pending Radarr movie download, movie ItemAdded IS buffered with item_id poster
    notifier_pending = _FakeNotifier(pending_movies=True)
    async with _client(notifier_pending) as c:
        mov = await c.post(
            "/webhook/jellyfin",
            json={
                "NotificationType": "ItemAdded",
                "Name": "Dune",
                "ItemId": "mov-42",
            },
        )
        assert mov.json() == {
            "status": "buffered",
            "key": "Movies",
            "item": "Dune",
            "image_id": "mov-42",
        }
