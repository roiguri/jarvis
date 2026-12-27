"""Which face Jarvis wears while he speaks in a Live call.

`MoodReader` follows the words of the current reply as Gemini transcribes them and asks a
Gemini Decision model which mood fits. Speech never waits for it: a slow, failed or unsure
check leaves the face neutral.
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
from collections.abc import Awaitable, Callable
from typing import Any

logger = logging.getLogger(__name__)

MOOD_MODEL = "gemini-decision-2"

NEUTRAL = "neutral"
CONCERNED = "concerned"

MOODS = {
    NEUTRAL: (
        "Ordinary information, instructions, facts or task confirmations, including factual "
        "talk about serious topics."
    ),
    "happy": "Clearly celebrates, congratulates or shares good news about the user.",
    CONCERNED: "Bad news for the user, sympathy, a warning, or good news mixed with bad news.",
    "surprised": "Expresses amazement at something unexpected or remarkable.",
    "unsure": "Says he does not know, could not find it, is guessing or cannot be certain.",
}

_INSTRUCTIONS = (
    "Jarvis is a voice assistant with a face. Choose the expression his face should show while "
    "he speaks the given reply. Judge the reply itself, in any language; the user's message is "
    "only context. Most replies are plain information or simple confirmations and are neutral. "
    "If a reply mixes good and bad news, choose concerned."
)

# A wrong smile is worse than a missing one, so happy has to be the surest.
_MIN_CONFIDENCE = 0.7
_MIN_CONFIDENCE_HAPPY = 0.8

# Words before the first check, and new words before each one after it. News often comes at the
# end of a sentence, so a neutral face is checked again with nearly every transcript chunk
# (about one a second); once a mood shows, only bad news still matters.
_FIRST_CHECK_WORDS = 4
_NEXT_CHECK_WORDS_NEUTRAL = 2
_NEXT_CHECK_WORDS_MOOD = 6

_CHECK_TIMEOUT_S = 2.0
_MAX_CONTEXT_CHARS = 500
_MAX_REPLY_CHARS = 2000


class MoodReader:
    """Reads the mood of one reply at a time and reports each change through `send`."""

    def __init__(self, genai_client: Any, send: Callable[[str], Awaitable[None]]) -> None:
        self._genai = genai_client
        self._send = send
        self._heard = ""
        self._heard_done = False
        self._reply = ""
        self._checked_words = 0
        self._mood = NEUTRAL
        self._task: asyncio.Task[None] | None = None
        self._warned = False

    def heard(self, text: str) -> None:
        """Words from the caller. They stay the context until they speak again, because an
        `ask_jarvis` answer is spoken a whole turn after the question."""
        if self._heard_done:
            self._heard = ""
            self._heard_done = False
        self._heard += text

    def spoke(self, text: str) -> None:
        """More words of the reply being spoken now."""
        self._heard_done = True
        self._reply += text
        if self._task is None and self._check_due():
            self._task = asyncio.create_task(self._check())

    def end_reply(self) -> None:
        """The reply finished or was cut off: a check still running belongs to nothing now."""
        if self._task is not None:
            self._task.cancel()
            self._task = None
        self._reply = ""
        self._checked_words = 0
        self._mood = NEUTRAL

    def _check_due(self) -> bool:
        if self._mood == CONCERNED:
            return False
        new_words = len(self._reply.split()) - self._checked_words
        if not self._checked_words:
            return new_words >= _FIRST_CHECK_WORDS
        return new_words >= (
            _NEXT_CHECK_WORDS_NEUTRAL if self._mood == NEUTRAL else _NEXT_CHECK_WORDS_MOOD
        )

    async def _check(self) -> None:
        while self._check_due():
            self._checked_words = len(self._reply.split())
            mood = await self._read_mood()
            # The first mood holds for the whole reply; only bad news further on replaces it.
            if mood != NEUTRAL and (self._mood == NEUTRAL or mood == CONCERNED):
                if mood != self._mood:
                    self._mood = mood
                    logger.info("live mood: %s after %d words", mood, self._checked_words)
                    await self._send(mood)
        self._task = None

    async def _read_mood(self) -> str:
        try:
            response = await asyncio.wait_for(
                self._genai.aio.decisions.create(
                    model=MOOD_MODEL,
                    input=(
                        f"User: {self._heard.strip()[-_MAX_CONTEXT_CHARS:]}\n"
                        f"Jarvis: {self._reply.strip()[-_MAX_REPLY_CHARS:]}"
                    ),
                    questions={
                        "mood": {
                            "type": "choice",
                            "instructions": _INSTRUCTIONS,
                            "criteria": MOODS,
                        }
                    },
                ),
                timeout=_CHECK_TIMEOUT_S,
            )
            answer = response.answers["mood"]
            mood, confidence = answer.choice, answer.confidence or 0.0
        except Exception as exc:
            # Once per call: an outage would otherwise log every few words.
            if not self._warned:
                self._warned = True
                logger.warning("live mood check failed, face stays neutral: %s", type(exc).__name__)
            return NEUTRAL
        needed = _MIN_CONFIDENCE_HAPPY if mood == "happy" else _MIN_CONFIDENCE
        return mood if mood in MOODS and confidence >= needed else NEUTRAL

    async def close(self) -> None:
        task = self._task
        self.end_reply()
        if task is not None:
            with contextlib.suppress(asyncio.CancelledError):
                await task
