"""The slash-menu commands the agent declares (`POST /bot/v1/commands`) and the
client reads (`GET /v1/commands`). `Command` lives in `jarvis_bot_contract` and
is registered on the `/v1/*` client contract here; `CommandRegistry` is hub
runtime state."""

from __future__ import annotations

from jarvis_bot_contract import Command

from .contract import contract_model

contract_model(Command)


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


__all__ = ["Command", "CommandRegistry"]
