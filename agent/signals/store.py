"""In-memory store for typed ambient signals pushed by paired devices.

Hydrated from Hub's `GET /bot/v1/signals` on connect/reconnect and updated live
from `DeviceSignalUpdate` events. Keeps signal perception decoupled from both
`gateway/` (which only feeds raw dicts via a host-injected callback) and
`triggers/` (which subscribes via `on_change` listeners wired at startup).
"""

from __future__ import annotations

import logging
import threading
from collections.abc import Awaitable, Callable
from datetime import datetime, timedelta, timezone

from jarvis_bot_contract import DeviceSignal

logger = logging.getLogger(__name__)

SignalListener = Callable[[str], Awaitable[object]]


class SignalStore:
    """Thread-safe latest-snapshot store keyed by `(device_id, kind)`."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._signals: dict[tuple[str, str], DeviceSignal] = {}
        self._listeners: list[SignalListener] = []

    def add_listener(self, listener: SignalListener) -> None:
        if listener not in self._listeners:
            self._listeners.append(listener)

    def remove_listener(self, listener: SignalListener) -> None:
        if listener in self._listeners:
            self._listeners.remove(listener)

    def reset(self) -> None:
        """Clear all stored signals (for test isolation)."""
        with self._lock:
            self._signals.clear()

    def get(
        self,
        kind: str,
        *,
        max_age: timedelta | None = None,
        now: datetime | None = None,
    ) -> DeviceSignal | None:
        """Return the freshest stored signal of ``kind`` within ``max_age``, or None."""
        now_utc = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
        with self._lock:
            candidates = [s for (_, k), s in self._signals.items() if k == kind]
        if max_age is not None:
            candidates = [
                s for s in candidates
                if now_utc - s.observed_at.astimezone(timezone.utc) <= max_age
            ]
        if not candidates:
            return None
        return max(
            candidates,
            key=lambda s: (
                s.updated_at.astimezone(timezone.utc),
                s.observed_at.astimezone(timezone.utc),
                s.device_id,
            ),
        )

    def update(self, device_id: str, kind: str, signal_data: dict | None) -> bool:
        """Apply one signal upsert (`signal_data` dict) or clear (`None`).

        Returns True iff the stored entry was created, changed, or removed.
        """
        key = (device_id, kind)
        if signal_data is None:
            with self._lock:
                return self._signals.pop(key, None) is not None
        signal = DeviceSignal.model_validate(signal_data)
        with self._lock:
            prev = self._signals.get(key)
            self._signals[key] = signal
        return prev is None or prev.payload != signal.payload

    def replace_all(self, signals_data: list[dict]) -> set[str]:
        """Replace all stored signals from a full Hub snapshot.

        Returns the set of signal kinds present before or after the sync whose
        entries changed (or were newly hydrated).
        """
        parsed: dict[tuple[str, str], DeviceSignal] = {}
        for raw in signals_data:
            try:
                sig = DeviceSignal.model_validate(raw)
                parsed[(sig.device_id, sig.kind)] = sig
            except Exception:
                logger.warning("Skipping invalid device signal in snapshot: %r", raw)
        with self._lock:
            old = self._signals
            self._signals = parsed
        changed_kinds: set[str] = set()
        for key in set(old) | set(parsed):
            old_sig, new_sig = old.get(key), parsed.get(key)
            if old_sig is None or new_sig is None or old_sig.payload != new_sig.payload:
                changed_kinds.add(key[1])
        return changed_kinds

    async def apply_update(self, device_id: str, kind: str, signal_data: dict | None) -> None:
        changed = self.update(device_id, kind, signal_data)
        if changed:
            await self._notify(kind)

    async def apply_snapshot(self, signals_data: list[dict]) -> None:
        changed_kinds = self.replace_all(signals_data)
        for kind in sorted(changed_kinds):
            await self._notify(kind)

    async def _notify(self, kind: str) -> None:
        for listener in list(self._listeners):
            try:
                await listener(kind)
            except Exception:
                logger.exception("Signal listener failed for kind %r", kind)


_DEFAULT_STORE = SignalStore()


def default_signal_store() -> SignalStore:
    return _DEFAULT_STORE
