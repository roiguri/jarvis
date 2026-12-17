"""Parse inline gesture/mode cues from script text.

Example:
    "[wave] Good evening, sir. [explain] All systems are nominal."

Strips cue tags before sending text to TTS and returns normalized cue positions
(as character-offset fractions 0.0..1.0) so the audio analyzer can place them
at accurate timestamps along the spoken audio.
"""

from __future__ import annotations

from dataclasses import dataclass
import re

GESTURE_MAP: dict[str, int] = {
    "none": 0,
    "wave": 1,
    "explain": 2,
    "point": 3,
}

MODE_MAP: dict[str, int] = {
    "idle": 0,
    "listening": 1,
    "thinking": 2,
    "speaking": 3,
}

EXPRESSION_MAP: dict[str, int] = {
    "neutral": 0,
    "happy": 1,
    "curious": 2,
    "focused": 3,
    "empathetic": 4,
    "warm": 4,
    "sorry": 4,
    "surprised": 5,
    "alert": 5,
}

_TAG_RE = re.compile(r"\[([a-zA-Z_]+)\]")


@dataclass(frozen=True)
class ScriptCue:
    """A gesture, mode, or expression cue anchored to a fractional position in the text."""

    fraction: float  # 0.0..1.0 along spoken text length
    gesture: int | None = None
    mode: int | None = None
    expression: int | None = None


@dataclass(frozen=True)
class ParsedScript:
    clean_text: str
    cues: list[ScriptCue]


def parse_script(raw_text: str) -> ParsedScript:
    """Extract [wave], [explain], [point], [happy], [curious], [focused], etc. from text."""
    raw_cues: list[tuple[int, int | None, int | None, int | None]] = []
    out_parts: list[str] = []
    pos = 0
    clean_len = 0

    def _append_collapsed(chunk: str) -> None:
        nonlocal clean_len
        collapsed = re.sub(r"\s+", " ", chunk)
        if not collapsed:
            return
        # Avoid leading whitespace before first word or duplicate spaces across tags
        if clean_len == 0:
            collapsed = collapsed.lstrip(" ")
        elif out_parts and out_parts[-1].endswith(" ") and collapsed.startswith(" "):
            collapsed = collapsed.lstrip(" ")
        if collapsed:
            out_parts.append(collapsed)
            clean_len += len(collapsed)

    for match in _TAG_RE.finditer(raw_text):
        _append_collapsed(raw_text[pos : match.start()])

        tag = match.group(1).lower()
        if tag in GESTURE_MAP:
            raw_cues.append((clean_len, GESTURE_MAP[tag], None, None))
        elif tag in MODE_MAP:
            raw_cues.append((clean_len, None, MODE_MAP[tag], None))
        elif tag in EXPRESSION_MAP:
            raw_cues.append((clean_len, None, None, EXPRESSION_MAP[tag]))
        else:
            # Unknown tag: preserve literally
            _append_collapsed(match.group(0))
        pos = match.end()

    _append_collapsed(raw_text[pos:])

    clean_text = "".join(out_parts).strip()
    denom = max(1, len(clean_text))
    cues = [
        ScriptCue(
            fraction=min(1.0, max(0.0, char_idx / denom)),
            gesture=g,
            mode=m,
            expression=e,
        )
        for char_idx, g, m, e in raw_cues
    ]
    return ParsedScript(clean_text=clean_text, cues=cues)
