"""Unit tests for the Live call's mood reader."""

from __future__ import annotations

import asyncio
from types import SimpleNamespace

import pytest

from gateway.channels.jarvis_app.live_mood import MoodReader


class _FakeDecisions:
    """Answers each check with the next scripted (mood, confidence); the last one repeats."""

    def __init__(self, *answers: tuple[str, float] | Exception, gate: asyncio.Event | None = None):
        self._answers = list(answers)
        self._gate = gate
        self.inputs: list[str] = []

    async def create(self, *, model: str, input: str, questions: dict):
        self.inputs.append(input)
        if self._gate is not None:
            await self._gate.wait()
        answer = self._answers.pop(0) if len(self._answers) > 1 else self._answers[0]
        if isinstance(answer, Exception):
            raise answer
        return SimpleNamespace(
            answers={"mood": SimpleNamespace(choice=answer[0], confidence=answer[1])}
        )


def _reader(decisions: _FakeDecisions) -> tuple[MoodReader, list[str]]:
    sent: list[str] = []

    async def _send(mood: str) -> None:
        sent.append(mood)

    return MoodReader(SimpleNamespace(aio=SimpleNamespace(decisions=decisions)), _send), sent


async def _settle() -> None:
    for _ in range(10):
        await asyncio.sleep(0)


@pytest.mark.asyncio
async def test_mood_is_read_from_the_first_words_with_the_owners_words_as_context() -> None:
    decisions = _FakeDecisions(("happy", 0.95))
    reader, sent = _reader(decisions)
    reader.heard("I got the job!")
    reader.spoke("That is")
    await _settle()
    assert decisions.inputs == []
    reader.spoke(" wonderful news")
    await _settle()
    assert sent == ["happy"]
    assert decisions.inputs == ["User: I got the job!\nJarvis: That is wonderful news"]


@pytest.mark.parametrize(
    ("mood", "confidence", "expected"),
    [
        ("happy", 0.79, []),
        ("happy", 0.80, ["happy"]),
        ("concerned", 0.69, []),
        ("concerned", 0.70, ["concerned"]),
        ("neutral", 0.99, []),
        ("furious", 0.99, []),
    ],
)
@pytest.mark.asyncio
async def test_unsure_or_unknown_choices_stay_neutral(mood, confidence, expected) -> None:
    reader, sent = _reader(_FakeDecisions((mood, confidence)))
    reader.spoke("one two three four")
    await _settle()
    assert sent == expected


@pytest.mark.asyncio
async def test_first_mood_holds_until_bad_news_replaces_it() -> None:
    decisions = _FakeDecisions(
        ("happy", 0.95), ("neutral", 0.95), ("surprised", 0.95), ("concerned", 0.95)
    )
    reader, sent = _reader(decisions)
    reader.spoke("You passed history, great! ")
    await _settle()
    for _ in range(4):
        reader.spoke("and here are six more words ")
        await _settle()
    assert sent == ["happy", "concerned"]
    # Nothing can replace concerned, so there is nothing left to ask.
    assert len(decisions.inputs) == 4


@pytest.mark.asyncio
async def test_a_reply_that_ended_never_gets_a_late_mood() -> None:
    gate = asyncio.Event()
    reader, sent = _reader(_FakeDecisions(("concerned", 0.99), gate=gate))
    reader.spoke("Bad news about your flight")
    await _settle()
    reader.end_reply()
    gate.set()
    await _settle()
    assert sent == []
    reader.spoke("Bad news about your train")
    await _settle()
    assert sent == ["concerned"]


@pytest.mark.asyncio
async def test_question_stays_the_context_for_a_tool_answer_spoken_a_turn_later() -> None:
    decisions = _FakeDecisions(("neutral", 0.99))
    reader, _ = _reader(decisions)
    reader.heard("Is my flight on time?")
    reader.spoke("One moment.")
    reader.end_reply()
    reader.spoke("Yes, it leaves at nine.")
    await _settle()
    assert decisions.inputs[-1].startswith("User: Is my flight on time?\n")
    reader.end_reply()
    reader.heard("Thanks")
    reader.spoke("You are very welcome.")
    await _settle()
    assert decisions.inputs[-1].startswith("User: Thanks\n")


@pytest.mark.asyncio
async def test_failures_stay_neutral_and_are_logged_once(caplog) -> None:
    reader, sent = _reader(_FakeDecisions(RuntimeError("down")))
    for _ in range(3):
        reader.spoke("one two three four five six ")
        await _settle()
    assert sent == []
    assert len([r for r in caplog.records if "mood check failed" in r.message]) == 1


@pytest.mark.asyncio
async def test_slow_check_times_out_to_neutral(monkeypatch) -> None:
    monkeypatch.setattr("gateway.channels.jarvis_app.live_mood._CHECK_TIMEOUT_S", 0.01)
    reader, sent = _reader(_FakeDecisions(("happy", 0.99), gate=asyncio.Event()))
    reader.spoke("one two three four")
    await asyncio.sleep(0.05)
    assert sent == []
