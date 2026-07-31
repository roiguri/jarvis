"""`PushSender` and its two network-free backends.

No message fires a push yet (that is slice 3's `notify` layer) — this only
pins the seam itself: what each backend returns, what `RecordingSender`
remembers, and what `build_push_sender` selects.
"""

from __future__ import annotations

import pytest

from jarvis_app_backend.config import Config
from jarvis_app_backend.push.sender import (
    NoopSender,
    PushResult,
    RecordingSender,
    build_push_sender,
)


async def test_noop_sender_returns_ok_and_sends_nothing():
    sender = NoopSender()
    result = await sender.send("tok-abc", {"type": "sync"}, high_priority=True)
    assert result is PushResult.OK


async def test_recording_sender_records_the_exact_call():
    sender = RecordingSender()
    result = await sender.send("tok-abc", {"type": "sync"}, high_priority=True)
    assert result is PushResult.OK
    assert sender.calls == [("tok-abc", {"type": "sync"}, True)]


async def test_recording_sender_records_each_call_separately():
    sender = RecordingSender()
    await sender.send("tok-1", {"type": "sync"}, high_priority=True)
    await sender.send("tok-2", {"type": "sync"}, high_priority=False)
    assert sender.calls == [
        ("tok-1", {"type": "sync"}, True),
        ("tok-2", {"type": "sync"}, False),
    ]


def test_build_push_sender_selects_noop():
    assert isinstance(build_push_sender(Config(push_backend="noop")), NoopSender)


def test_build_push_sender_selects_recording():
    assert isinstance(build_push_sender(Config(push_backend="recording")), RecordingSender)


def test_build_push_sender_rejects_an_unknown_backend_bypassing_config():
    """`Config` itself already refuses an unknown `push_backend` (see
    `test_config.py`) — this pins `build_push_sender`'s own guard for a
    caller that reaches it with something `Config` never validated, e.g. a
    hand-built stand-in in a future test."""

    class _FakeConfig:
        push_backend = "carrier-pigeon"

    with pytest.raises(ValueError):
        build_push_sender(_FakeConfig())
