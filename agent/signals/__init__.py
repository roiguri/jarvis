"""Agent-level ambient signal store and signal-driven gates."""

from signals import wake_up as _wake_up  # noqa: F401 — registers @gate("wake_up")
from signals.store import SignalStore, default_signal_store

__all__ = ["SignalStore", "default_signal_store"]
