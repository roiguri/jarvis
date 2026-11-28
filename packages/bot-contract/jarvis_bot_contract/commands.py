"""Slash-menu command declaration wire shape (`POST /bot/v1/commands`)."""

from __future__ import annotations

from pydantic import BaseModel, ConfigDict


class Command(BaseModel):
    model_config = ConfigDict(extra="forbid")

    name: str
    description: str
