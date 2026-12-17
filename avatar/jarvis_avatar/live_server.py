"""Standalone local HTTP server for the Jarvis Live Avatar & Video Trial Studio."""

from __future__ import annotations

import base64
from collections import OrderedDict
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import mimetypes
from pathlib import Path
import re
import tempfile
import threading
import wave

from .analyze import analyze_audio
from .renderer import ASPECT_SIZES, render_video
from .script_parser import ScriptCue, parse_script
from .tts import VOICE_PRESETS, prepare_audio

MAX_BODY_BYTES = 64 * 1024
MAX_CACHED_TTS = 8
MAX_EXPORTS_KEPT = 15


def infer_conversational_cues(clean_text: str) -> list[ScriptCue]:
    """Infer lightweight one-shot gesture and expression cues from plain text."""
    low = clean_text.lower()
    cues: list[ScriptCue] = []
    if re.search(
        r"\b(hello|hi|hey|good morning|good afternoon|good evening|welcome|goodbye|bye)\b|"
        r"(שלום|היי|בוקר טוב|ערב טוב|אהלן|להתראות)",
        low,
    ):
        cues.append(ScriptCue(fraction=0.0, gesture=1, expression=1))  # wave + happy
        if "?" in clean_text:
            q_idx = clean_text.find("?")
            frac = max(0.35, min(0.75, (q_idx - 12) / max(1, len(clean_text))))
            cues.append(ScriptCue(fraction=frac, expression=2))  # curious on question
    elif re.search(
        r"\b(look|here|check|see this|over here|right here|schedule|chart)\b|"
        r"(תראה|הנה|כאן|לוח זמנים|תבדוק)",
        low,
    ):
        cues.append(ScriptCue(fraction=0.12, gesture=3, expression=3))  # point + focused
    elif re.search(r"\b(sorry|apologize|unfortunately|don't worry|understand|tough)\b|(מצטער|סליחה|אל תדאג)", low):
        cues.append(ScriptCue(fraction=0.05, expression=4))  # empathetic
    elif re.search(r"\b(whoa|wow|unexpected|no way|really\?!)\b|(וואו|באמת\?!)", low):
        cues.append(ScriptCue(fraction=0.02, expression=5))  # surprised
    elif "?" in clean_text:
        cues.append(ScriptCue(fraction=0.15, expression=2))  # curious
    elif "!" in clean_text or re.search(r"\b(great|awesome|ready|done|congrats|welcome)\b", low):
        cues.append(ScriptCue(fraction=0.05, expression=1))  # happy
    return cues


def _wav_duration_s(wav_path: Path) -> float:
    with wave.open(str(wav_path), "rb") as wf:
        sr = wf.getframerate()
        return wf.getnframes() / float(sr) if sr > 0 else 0.0


def serve_live_playground(
    *,
    parts_dir: Path,
    exports_dir: Path | None = None,
    host: str = "127.0.0.1",
    port: int = 8765,
) -> ThreadingHTTPServer:
    """Serve `live.html`, `/parts/*`, `POST /api/speak`, `POST /api/export`, and `GET /exports/*`."""
    html_path = Path(__file__).resolve().parent / "live.html"
    parts_root = parts_dir.resolve()
    exports_root = (exports_dir or (parts_root.parent.parent / "out")).resolve()

    tts_cache: OrderedDict[tuple[str, str], tuple[bytes, float]] = OrderedDict()
    tts_lock = threading.Lock()
    export_sem = threading.Semaphore(1)

    def _get_or_synth_wav(clean_text: str, preset: str) -> tuple[bytes, float]:
        key = (clean_text, preset)
        with tts_lock:
            cached = tts_cache.get(key)
            if cached is not None:
                tts_cache.move_to_end(key)
                return cached
        with tempfile.TemporaryDirectory(prefix="jarvis_live_tts_") as tmp:
            wav_path = Path(tmp) / "reply.wav"
            prepare_audio(text=clean_text, out_wav=wav_path, provider="edge", preset=preset)
            dur_s = _wav_duration_s(wav_path)
            wav_bytes = wav_path.read_bytes()
        with tts_lock:
            tts_cache[key] = (wav_bytes, dur_s)
            tts_cache.move_to_end(key)
            while len(tts_cache) > MAX_CACHED_TTS:
                tts_cache.popitem(last=False)
        return wav_bytes, dur_s

    def _prune_old_exports() -> None:
        if not exports_root.is_dir():
            return
        mp4s = sorted(exports_root.glob("jarvis_trial_*.mp4"), key=lambda p: p.stat().st_mtime, reverse=True)
        for old in mp4s[MAX_EXPORTS_KEPT:]:
            try:
                old.unlink()
            except OSError:
                pass

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args) -> None:  # noqa: A002
            pass

        def _send_bytes(
            self,
            data: bytes,
            content_type: str,
            status: int = 200,
            extra_headers: dict[str, str] | None = None,
        ) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.end_headers()
            self.wfile.write(data)

        def _send_file(
            self,
            path: Path,
            content_type: str | None = None,
            download_name: str | None = None,
            cache_control: str = "no-store",
        ) -> None:
            if not path.is_file():
                self.send_error(404)
                return
            ctype = content_type or mimetypes.guess_type(str(path))[0] or "application/octet-stream"
            headers = {"Cache-Control": cache_control}
            if download_name:
                headers["Content-Disposition"] = f'attachment; filename="{download_name}"'
            self.send_response(200)
            data = path.read_bytes()
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            for k, v in headers.items():
                self.send_header(k, v)
            self.end_headers()
            self.wfile.write(data)

        def _send_json(self, obj: dict, status: int = 200) -> None:
            self._send_bytes(json.dumps(obj).encode("utf-8"), "application/json; charset=utf-8", status=status)

        def _read_json(self) -> dict:
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError as exc:
                raise ValueError("Invalid Content-Length") from exc
            if length < 0 or length > MAX_BODY_BYTES:
                raise OverflowError(f"Request body exceeds {MAX_BODY_BYTES} bytes")
            return json.loads(self.rfile.read(length).decode("utf-8")) if length > 0 else {}

        def _stream_mp4_with_range(self, path: Path) -> None:
            if not path.is_file():
                self.send_error(404)
                return
            total = path.stat().st_size
            range_hdr = self.headers.get("Range")
            start, end = 0, total - 1
            status = 200
            if range_hdr and range_hdr.startswith("bytes="):
                spec = range_hdr[6:].split(",", 1)[0].strip()
                parts = spec.split("-", 1)
                try:
                    if parts[0]:
                        start = int(parts[0])
                        end = int(parts[1]) if parts[1] else total - 1
                    else:
                        suffix = int(parts[1])
                        start = max(0, total - suffix)
                        end = total - 1
                except ValueError:
                    self.send_error(416)
                    return
                if start < 0 or start > end or end >= total:
                    self.send_error(416)
                    return
                status = 206
            length = end - start + 1
            self.send_response(status)
            self.send_header("Content-Type", "video/mp4")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(length))
            if status == 206:
                self.send_header("Content-Range", f"bytes {start}-{end}/{total}")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            with path.open("rb") as fh:
                fh.seek(start)
                rem = length
                while rem > 0:
                    chunk = fh.read(min(65536, rem))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    rem -= len(chunk)

        def do_HEAD(self) -> None:  # noqa: N802
            route = self.path.split("?", 1)[0]
            if route in ("/", "/index.html"):
                self.send_response(200)
                self.end_headers()
                return
            self.send_error(404)

        def do_GET(self) -> None:  # noqa: N802
            route = self.path.split("?", 1)[0]
            if route in ("/", "/index.html"):
                self._send_file(html_path, "text/html; charset=utf-8")
                return
            if route.startswith("/parts/"):
                rel = route[len("/parts/") :]
                target = (parts_root / rel).resolve()
                if target.parent == parts_root and target.suffix == ".png":
                    self._send_file(target, "image/png", cache_control="public, max-age=86400")
                    return
                self.send_error(404)
                return
            if route.startswith("/exports/"):
                rel = route[len("/exports/") :]
                target = (exports_root / rel).resolve()
                if target.parent == exports_root and target.suffix == ".mp4":
                    self._stream_mp4_with_range(target)
                    return
                self.send_error(404)
                return
            self.send_error(404)

        def do_POST(self) -> None:  # noqa: N802
            route = self.path.split("?", 1)[0]
            if route == "/api/speak":
                self._handle_speak()
                return
            if route == "/api/export":
                self._handle_export()
                return
            self.send_error(404)

        def _handle_speak(self) -> None:
            try:
                body = self._read_json()
                raw_text = str(body.get("text", "")).strip()
                if not raw_text:
                    self._send_json({"error": "text is required"}, status=400)
                    return
                preset = str(body.get("preset", "jarvis"))
                if preset not in VOICE_PRESETS:
                    preset = "jarvis"

                parsed = parse_script(raw_text)
                cues = parsed.cues if parsed.cues else infer_conversational_cues(parsed.clean_text)
                wav_bytes, dur_s = _get_or_synth_wav(parsed.clean_text, preset)
                audio_b64 = base64.b64encode(wav_bytes).decode("ascii")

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
                                "expression": c.expression,
                            }
                            for c in cues
                        ],
                    }
                )
            except OverflowError as exc:
                self._send_json({"error": str(exc)}, status=413)
            except ValueError as exc:
                self._send_json({"error": str(exc)}, status=400)
            except Exception as exc:
                self._send_json({"error": f"Speech synthesis failed: {exc}"}, status=500)

        def _handle_export(self) -> None:
            try:
                body = self._read_json()
                raw_text = str(body.get("text", "")).strip()
                if not raw_text:
                    self._send_json({"error": "text is required"}, status=400)
                    return

                crop = str(body.get("crop", "full"))
                theme = str(body.get("theme", "dark"))
                aspect = str(body.get("aspect", "9:16"))
                preset = str(body.get("preset", "jarvis"))
                captions_on = bool(body.get("captions", True))
                if crop not in ("full", "bust"):
                    crop = "full"
                if theme not in ("dark", "light"):
                    theme = "dark"
                if aspect not in ASPECT_SIZES:
                    aspect = "9:16"
                if preset not in VOICE_PRESETS:
                    preset = "jarvis"

                if not export_sem.acquire(blocking=False):
                    self._send_json({"error": "Another export is already running; please wait."}, status=429)
                    return
                try:
                    parsed = parse_script(raw_text)
                    cues = parsed.cues if parsed.cues else infer_conversational_cues(parsed.clean_text)

                    exports_root.mkdir(parents=True, exist_ok=True)
                    stamp = datetime.now().strftime("%Y%m%d_%H%M%S_%f")[:20]
                    filename = f"jarvis_trial_{stamp}.mp4"
                    out_mp4 = exports_root / filename

                    wav_bytes, _ = _get_or_synth_wav(parsed.clean_text, preset)
                    with tempfile.TemporaryDirectory(prefix="jarvis_export_") as tmp:
                        wav_path = Path(tmp) / "speech.wav"
                        tmp_mp4 = exports_root / f".{filename}.tmp"
                        wav_path.write_bytes(wav_bytes)
                        frames = analyze_audio(wav_path, fps=24, cues=cues)
                        try:
                            render_video(
                                parts_dir=parts_root,
                                audio_wav=wav_path,
                                frames=frames,
                                out_mp4=tmp_mp4,
                                fps=24,
                                aspect=aspect,
                                crop=crop,
                                theme=theme,
                                caption=parsed.clean_text if captions_on else None,
                            )
                            tmp_mp4.replace(out_mp4)
                        except Exception:
                            if tmp_mp4.exists():
                                tmp_mp4.unlink(missing_ok=True)
                            raise
                    _prune_old_exports()
                finally:
                    export_sem.release()

                self._send_json(
                    {
                        "filename": filename,
                        "download_url": f"/exports/{filename}",
                        "frames": len(frames),
                        "size_kb": round(out_mp4.stat().st_size / 1024, 1),
                    }
                )
            except OverflowError as exc:
                self._send_json({"error": str(exc)}, status=413)
            except ValueError as exc:
                self._send_json({"error": str(exc)}, status=400)
            except Exception as exc:
                self._send_json({"error": f"Export failed: {exc}"}, status=500)

    return ThreadingHTTPServer((host, port), Handler)
