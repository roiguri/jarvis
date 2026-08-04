"""The apps the agent has declared.

`POST /bot/v1/apps` replaces the list; `GET /v1/apps` returns it. This lives in
memory on `app.state`, not in a table: the agent re-declares its apps on every
connect, so nothing needs to survive a hub restart — an empty Apps screen until
the agent declares again is the correct, honest state (§7b), not a loss. The
apps are the agent's; none are baked into the hub, so a swapped-in agent brings
its own and the screen follows.

The absence of a table is the point rather than an omission: a row here would
have to be reconciled against a declare that supersedes it seconds later, and a
stale row surviving a hub restart would advertise an app the current agent no
longer serves — a promise nothing can keep.
"""

from __future__ import annotations

from .models import AppManifest


class AppRegistry:
    """Process-lifetime on `app.state`, like the `EventHub` and the command
    registry — one worker, one registry. A declare replaces the whole list (the
    agent posts its full set), and both the rebind and the read are single
    operations on the event loop, so a read never sees a half-updated list."""

    def __init__(self) -> None:
        self._apps: list[AppManifest] = []

    def declare(self, apps: list[AppManifest]) -> None:
        self._apps = list(apps)

    def all(self) -> list[AppManifest]:
        return self._apps
