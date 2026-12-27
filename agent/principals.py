"""Caller identity and principal registry (owner + household).

Loads ``$JARVIS_ROOT/secrets/principals.yaml`` when present (strictly validated
on load so a typo fails loudly rather than misclassifying a caller). When the
file is absent, channels register their existing single-owner fallback via
``register_fallback_owner`` so existing deployments behave identically with zero
migration.

Channel-agnostic by design: never reads channel-specific env vars here.
"""

from __future__ import annotations

import logging
import os
import threading
from dataclasses import dataclass

import yaml

import config

logger = logging.getLogger(__name__)

OWNER_TIER = "owner"
HOUSEHOLD_TIER = "household"
VALID_TIERS = frozenset({OWNER_TIER, HOUSEHOLD_TIER})
DEFAULT_IDLE_RESET_MINUTES = 10
OWNER_THREAD_ID = "owner"


@dataclass(frozen=True)
class Caller:
    """Resolved identity of who is speaking on a turn."""

    id: str
    tier: str
    display_name: str
    room: str | None = None
    idle_reset_minutes: int = DEFAULT_IDLE_RESET_MINUTES
    speaker_hint: str | None = None
    initial_skills: tuple[str, ...] = ()

    @property
    def is_owner(self) -> bool:
        return self.tier == OWNER_TIER

    @property
    def thread_id(self) -> str:
        if self.is_owner:
            return OWNER_THREAD_ID
        return f"household:{self.room}" if self.room else f"household:{self.id}"

    @property
    def label(self) -> str:
        base = f"{self.display_name} ({self.room})" if self.room else self.display_name
        if self.speaker_hint:
            return f"{base}, voice: {self.speaker_hint}"
        return base


OWNER_CALLER = Caller(id="owner", tier=OWNER_TIER, display_name="Roi")


class PrincipalRegistry:
    """Maps ``(channel, sender_id, chat_id)`` to a ``Caller`` (default-deny)."""

    def __init__(self, *, configured: bool = False) -> None:
        self._configured = configured
        self._by_chat: dict[tuple[str, str], Caller] = {}
        self._by_sender: dict[tuple[str, str], Caller] = {}
        self._owner: Caller | None = None
        self._lock = threading.Lock()

    @property
    def configured(self) -> bool:
        """True when loaded from a ``principals.yaml`` file."""
        return self._configured

    def has_entries(self, channel: str | None = None) -> bool:
        with self._lock:
            if channel is None:
                return bool(self._by_chat or self._by_sender)
            return any(ch == channel for ch, _ in self._by_chat) or any(
                ch == channel for ch, _ in self._by_sender
            )

    def owner_caller(self) -> Caller:
        with self._lock:
            return self._owner or OWNER_CALLER

    def register_fallback_owner(self, channel: str, sender_id: str) -> None:
        """Register an env-derived owner identity when ``principals.yaml`` is absent."""
        with self._lock:
            if self._configured:
                return
            owner = self._owner or OWNER_CALLER
            self._owner = owner
            self._by_sender[(channel, str(sender_id))] = owner

    def resolve(
        self,
        channel: str,
        *,
        sender_id: str | None = None,
        chat_id: str | None = None,
    ) -> Caller | None:
        """Resolve an inbound sender/chat to a ``Caller``, or None (deny).

        Group ``chat_id`` ceiling: a mapped ``(channel, chat_id)`` takes
        precedence over ``sender_id`` so a household group runs as ``household``
        even when the owner posts in it.
        """
        with self._lock:
            if chat_id is not None:
                match = self._by_chat.get((channel, str(chat_id)))
                if match is not None:
                    return match
            if sender_id is not None:
                match = self._by_sender.get((channel, str(sender_id)))
                if match is not None:
                    return match
            return self._by_sender.get((channel, "*"))

    @classmethod
    def from_file(cls, path: str) -> PrincipalRegistry:
        if not os.path.isfile(path):
            return cls(configured=False)
        with open(path, encoding="utf-8") as f:
            raw = yaml.safe_load(f) or {}
        if not isinstance(raw, dict):
            raise ValueError(f"{path}: expected a YAML mapping at top level")
        entries = raw.get("principals")
        if not isinstance(entries, list) or not entries:
            raise ValueError(f"{path}: 'principals' must be a non-empty list")

        reg = cls(configured=True)
        seen_ids: set[str] = set()
        for idx, item in enumerate(entries):
            if not isinstance(item, dict):
                raise ValueError(f"{path}: principals[{idx}] must be a mapping")
            pid = str(item.get("id") or "").strip()
            if not pid:
                raise ValueError(f"{path}: principals[{idx}] missing non-empty 'id'")
            if pid in seen_ids:
                raise ValueError(f"{path}: duplicate principal id {pid!r}")
            seen_ids.add(pid)

            tier = str(item.get("tier") or "").strip()
            if tier not in VALID_TIERS:
                raise ValueError(
                    f"{path}: principal {pid!r} has invalid tier {tier!r} "
                    f"(expected one of {sorted(VALID_TIERS)})"
                )
            display_name = str(item.get("display_name") or pid).strip()
            raw_room = item.get("room")
            room = str(raw_room).strip() if raw_room is not None and str(raw_room).strip() else None
            if room and tier == OWNER_TIER:
                raise ValueError(f"{path}: owner principal {pid!r} must not set 'room'")

            raw_idle = item.get("idle_reset_minutes", DEFAULT_IDLE_RESET_MINUTES)
            if isinstance(raw_idle, bool) or not isinstance(raw_idle, int) or raw_idle <= 0:
                raise ValueError(
                    f"{path}: principal {pid!r} idle_reset_minutes must be a positive integer"
                )

            raw_skills = item.get("initial_skills")
            if raw_skills is None:
                initial_skills: tuple[str, ...] = ()
            elif isinstance(raw_skills, list) and all(
                isinstance(s, str) and s.strip() for s in raw_skills
            ):
                initial_skills = tuple(s.strip() for s in raw_skills)
            else:
                raise ValueError(
                    f"{path}: principal {pid!r} initial_skills must be a list of non-empty strings"
                )

            identities = item.get("identities")
            if not isinstance(identities, list) or not identities:
                raise ValueError(f"{path}: principal {pid!r} must declare at least one identity")

            caller = Caller(
                id=pid,
                tier=tier,
                display_name=display_name,
                room=room,
                idle_reset_minutes=raw_idle,
                initial_skills=initial_skills,
            )
            if caller.is_owner and reg._owner is None:
                reg._owner = caller

            for ident_idx, ident in enumerate(identities):
                if not isinstance(ident, dict):
                    raise ValueError(
                        f"{path}: principal {pid!r} identities[{ident_idx}] must be a mapping"
                    )
                channel = str(ident.get("channel") or "").strip()
                if not channel:
                    raise ValueError(
                        f"{path}: principal {pid!r} identities[{ident_idx}] missing 'channel'"
                    )
                has_chat = ident.get("chat_id") is not None and str(ident.get("chat_id")).strip()
                has_sender = (
                    ident.get("sender_id") is not None and str(ident.get("sender_id")).strip()
                )
                if bool(has_chat) == bool(has_sender):
                    raise ValueError(
                        f"{path}: principal {pid!r} identities[{ident_idx}] must set "
                        "exactly one of 'sender_id' or 'chat_id'"
                    )
                if has_chat:
                    key = (channel, str(ident["chat_id"]).strip())
                    if key in reg._by_chat:
                        raise ValueError(
                            f"{path}: duplicate chat identity {key!r} on principal {pid!r}"
                        )
                    reg._by_chat[key] = caller
                else:
                    key = (channel, str(ident["sender_id"]).strip())
                    if key in reg._by_sender:
                        raise ValueError(
                            f"{path}: duplicate sender identity {key!r} on principal {pid!r}"
                        )
                    reg._by_sender[key] = caller

        logger.info(
            "Loaded %d principal(s) from %s (%d sender, %d chat bindings)",
            len(seen_ids),
            path,
            len(reg._by_sender),
            len(reg._by_chat),
        )
        return reg


_REGISTRY_LOCK = threading.Lock()
_REGISTRY: PrincipalRegistry | None = None


def get_registry() -> PrincipalRegistry:
    global _REGISTRY
    with _REGISTRY_LOCK:
        if _REGISTRY is None:
            _REGISTRY = PrincipalRegistry.from_file(config.PRINCIPALS_FILE)
        return _REGISTRY


def set_registry(registry: PrincipalRegistry | None) -> None:
    """Test hook to install or clear the process principal registry."""
    global _REGISTRY
    with _REGISTRY_LOCK:
        _REGISTRY = registry
