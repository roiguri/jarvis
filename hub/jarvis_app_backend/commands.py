"""The slash-menu commands the agent declares and the client reads.

`POST /bot/v1/commands` replaces the list; `GET /v1/commands` returns it. This
lives in memory on `app.state`, not in a table: the agent re-declares its
commands on every connect, so nothing needs to survive a hub restart — an empty
menu until the agent declares again is the correct, honest state (§7b), not a
loss. The commands are the agent's; none are baked into the hub, so a swapped-in
agent brings its own and the menu follows.
"""

from __future__ import annotations

from pydantic import BaseModel, ConfigDict

from .contract import contract_model


@contract_model
class Command(BaseModel):
    model_config = ConfigDict(extra="forbid")

    name: str
    description: str


class CommandRegistry:
    """Process-lifetime on `app.state`, like the `EventHub` — one worker, one
    registry. A declare replaces the whole list (the agent posts its full set),
    and both the rebind and the read are single operations on the event loop, so
    a read never sees a half-updated list."""

    def __init__(self) -> None:
        self._commands: list[Command] = []

    def declare(self, commands: list[Command]) -> None:
        self._commands = list(commands)

    def all(self) -> list[Command]:
        return self._commands
