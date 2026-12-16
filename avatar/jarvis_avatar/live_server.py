"""Standalone local HTTP server for the 60fps Jarvis Live Avatar Playground."""

from __future__ import annotations

import base64
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import mimetypes
from pathlib import Path
import re
import tempfile
import wave

from .script_parser import ScriptCue, parse_script
from .tts import prepare_audio


def infer_conversational_cues(clean_text: str) -> list[ScriptCue]:
    """Infer lightweight natural gesture cues from English or Hebrew text when no explicit tags exist."""
    low = clean_text.lower()
    cues: list[ScriptCue] = []
    if re.search(
        r"\b(hello|hi|hey|good morning|good afternoon|good evening|welcome|goodbye|bye)\b|"
        r"(שלום|היי|בוקר טוב|ערב טוב|אהלן|להתראות)",
        low,
    ):
        cues.append(ScriptCue(fraction=0.0, gesture=1))  # wave
        if len(clean_text) > 22:
            cues.append(ScriptCue(fraction=0.28, gesture=2))  # explain
    elif re.search(
        r"\b(look|here|check|see this|over here|right here|schedule|chart)\b|"
        r"(תראה|הנה|כאן|לוח זמנים|תבדוק)",
        low,
    ):
        cues.append(ScriptCue(fraction=0.15, gesture=3))  # point
    elif len(clean_text) > 18:
        cues.append(ScriptCue(fraction=0.08, gesture=2))  # explain
    return cues


def _wav_duration_s(wav_path: Path) -> float:
    with wave.open(str(wav_path), "rb") as wf:
        sr = wf.getframerate()
        return wf.getnframes() / float(sr) if sr > 0 else 0.0


def serve_live_playground(
    *,
    parts_dir: Path,
    demo_media: Path | None = None,
    host: str = "127.0.0.1",
    port: int = 8765,
) -> ThreadingHTTPServer:
    """Create a local HTTP server serving `live.html`, `/parts/*`, `/demo-audio`, and `POST /api/speak`."""
    html_path = Path(__file__).resolve().parent / "live.html"
    parts_root = parts_dir.resolve()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args) -> None:  # noqa: A002
            pass

        def _send_bytes(self, data: bytes, content_type: str, status: int = 200) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)

        def _send_file(self, path: Path, content_type: str | None = None) -> None:
            if not path.is_file():
                self.send_error(404)
                return
            ctype = content_type or mimetypes.guess_type(str(path))[0] or "application/octet-stream"
            self._send_bytes(path.read_bytes(), ctype)

        def _send_json(self, obj: dict, status: int = 200) -> None:
            self._send_bytes(json.dumps(obj).encode("utf-8"), "application/json; charset=utf-8", status=status)

        def do_HEAD(self) -> None:  # noqa: N802
            self.send_response(200)
            self.end_headers()

        def do_GET(self) -> None:  # noqa: N802
            route = self.path.split("?", 1)[0]
            if route in ("/", "/index.html"):
                self._send_file(html_path, "text/html; charset=utf-8")
                return
            if route.startswith("/parts/"):
                rel = route[len("/parts/") :]
                target = (parts_root / rel).resolve()
                if target.parent == parts_root and target.suffix == ".png":
                    self._send_file(target, "image/png")
                    return
                self.send_error(404)
                return
            if route == "/demo-audio" and demo_media is not None and demo_media.is_file():
                self._send_file(demo_media)
                return
            if route == "/roi-compare":
                compare_mp3 = parts_root.parent.parent / "out" / "roi_pronunciation_compare.mp3"
                if compare_mp3.is_file():
                    self._send_file(compare_mp3, "audio/mpeg")
                    return
            self.send_error(404)

        def do_POST(self) -> None:  # noqa: N802
            route = self.path.split("?", 1)[0]
            if route != "/api/speak":
                self.send_error(404)
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                body = json.loads(self.rfile.read(length).decode("utf-8")) if length > 0 else {}
                raw_text = str(body.get("text", "")).strip()
                preset = str(body.get("preset", "jarvis"))
                if not raw_text:
                    self._send_json({"error": "text is required"}, status=400)
                    return

                parsed = parse_script(raw_text)
                cues = parsed.cues if parsed.cues else infer_conversational_cues(parsed.clean_text)

                with tempfile.TemporaryDirectory(prefix="jarvis_live_tts_") as tmp:
                    wav_path = Path(tmp) / "reply.wav"
                    prepare_audio(
                        text=parsed.clean_text,
                        out_wav=wav_path,
                        provider="edge",
                        preset=preset,
                    )
                    dur_s = _wav_duration_s(wav_path)
                    audio_b64 = base64.b64encode(wav_path.read_bytes()).decode("ascii")

                self._send_json(
                    {
                        "clean_text": parsed.clean_text,
                        "duration_s": round(dur_s, 3),
                        "audio_b64": audio_b64,
                        "cues": [
                            {
                                "time_s": round(c.fraction * dur_s, 3),
                                "gesture": c.gesture,
                                "mode": c.mode,
                            }
                            for c in cues
                        ],
                    }
                )
            except Exception as exc:
                self._send_json({"error": str(exc)}, status=500)

    return ThreadingHTTPServer((host, port), Handler)
