"""`PushSender` and its backends: what each one returns, what
`RecordingSender` remembers, and what `build_push_sender` selects.

`FcmSender`'s own request/response behaviour is pinned in
`test_fcm_sender.py`; what belongs here is only the selection and wiring
`build_push_sender` does — including refusing to build one without the
config an operator has to supply.
"""

from __future__ import annotations

from pathlib import Path

import pytest

from jarvis_app_backend.config import Config
from jarvis_app_backend.push.sender import (
    FcmSender,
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


def test_build_push_sender_rejects_fcm_without_project_id_or_credentials():
    """Named here so the failure is a loud, immediate startup error rather
    than a push that silently never goes out on the first message sent."""
    with pytest.raises(ValueError):
        build_push_sender(Config(push_backend="fcm"))


def test_build_push_sender_selects_fcm_when_configured(monkeypatch):
    """The credential load itself belongs to `fcm_auth` (and is pinned in
    `test_fcm_sender.py`) — this only pins that `build_push_sender` reaches
    for it and wires the result into an `FcmSender`, without touching a real
    service-account file."""

    async def _fake_token_provider() -> str:
        return "unused"

    monkeypatch.setattr(
        "jarvis_app_backend.push.sender.build_token_provider",
        lambda credentials_path: _fake_token_provider,
    )

    sender = build_push_sender(
        Config(
            push_backend="fcm",
            fcm_project_id="test-project",
            fcm_credentials_path=Path("unused-in-this-test.json"),
        )
    )

    assert isinstance(sender, FcmSender)
