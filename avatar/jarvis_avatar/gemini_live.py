"""Real-time Gemini Live WebSocket bridge + unified HTTP/WS server for Jarvis Live Studio.

Streams 16 kHz PCM16 microphone audio from the browser to Gemini 4 Live
(`gemini-4-live`) and streams 24 kHz PCM16 native voice audio + lifecycle
events (`interrupted`, `turn_complete`, `transcript`, `reaction`) back to the
avatar in real time.
"""

from __future__ import annotations

import asyncio
import base64
from collections import OrderedDict
from datetime import datetime
import json
import mimetypes
import os
from pathlib import Path
import ssl
import tempfile
import wave

from aiohttp import WSMsgType, web
from google import genai
from google.genai import types

from .analyze import analyze_audio
from .live_server import MAX_CACHED_TTS, MAX_EXPORTS_KEPT, infer_conversational_cues
from .renderer import ASPECT_SIZES, render_video
from .script_parser import parse_script
from .tts import VOICE_PRESETS, prepare_audio

LIVE_MODELS = (
    "gemini-4-live",
    "gemini-3.8-live",
    "gemini-2.5-flash-native-audio-latest",
)

LIVE_VOICES = ("Charon", "Orus", "Fenrir", "Puck", "Kore", "Aoede", "Leda", "Zephyr")

JARVIS_SYSTEM_INSTRUCTION = (
    "You are Jarvis, Roi's calm, warm, sharp personal AI assistant. "
    "Speak naturally and concisely — like a trusted British companion (warm, witty, composed). "
    "Pronounce Roi's name as 'Rowey' (or Hebrew 'רועי'). "
    "If Roi speaks Hebrew, reply naturally in Hebrew; if English, reply in English; switch seamlessly if he mixes both. "
    "Keep answers conversational and punchy (1–3 sentences unless asked for detail)."
)


def load_gemini_api_key() -> str | None:
    """Load GOOGLE_API_KEY / GEMINI_API_KEY from env or ~/.secrets/jarvis/agent.env."""
    for env_var in ("GOOGLE_API_KEY", "GEMINI_API_KEY"):
        val = os.environ.get(env_var, "").strip()
        if val:
            return val
    for path in (
        Path.home() / ".secrets" / "jarvis" / "agent.env",
        Path.home() / ".secrets" / "gemini_api_key",
    ):
        if path.is_file():
            raw = path.read_text(encoding="utf-8").strip()
            for line in raw.splitlines():
                line = line.strip()
                if not line or line.startswith("#"):
                    continue
                if "=" in line:
                    k, v = line.split("=", 1)
                    if k.strip() in ("GOOGLE_API_KEY", "GEMINI_API_KEY"):
                        v = v.strip().strip('"').strip("'")
                        if v:
                            return v
                elif len(line) > 20:
                    return line
    return None


def _wav_duration_s(wav_path: Path) -> float:
    with wave.open(str(wav_path), "rb") as wf:
        sr = wf.getframerate()
        return wf.getnframes() / float(sr) if sr > 0 else 0.0


def create_live_app(*, parts_dir: Path, exports_dir: Path | None = None) -> web.Application:
    """Create the unified aiohttp app serving Live Studio HTTP + `/ws/live` Gemini Live WebSocket."""
    html_path = Path(__file__).resolve().parent / "live.html"
    parts_root = parts_dir.resolve()
    exports_root = (exports_dir or (parts_root.parent.parent / "out")).resolve()

    tts_cache: OrderedDict[tuple[str, str], tuple[bytes, float]] = OrderedDict()
    export_lock = asyncio.Lock()

    async def _get_or_synth_wav(clean_text: str, preset: str) -> tuple[bytes, float]:
        key = (clean_text, preset)
        cached = tts_cache.get(key)
        if cached is not None:
            tts_cache.move_to_end(key)
            return cached

        def _synth() -> tuple[bytes, float]:
            with tempfile.TemporaryDirectory(prefix="jarvis_live_tts_") as tmp:
                wav_path = Path(tmp) / "reply.wav"
                prepare_audio(text=clean_text, out_wav=wav_path, provider="edge", preset=preset)
                return wav_path.read_bytes(), _wav_duration_s(wav_path)

        wav_bytes, dur_s = await asyncio.to_thread(_synth)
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
            old.unlink(missing_ok=True)

    async def handle_index(_request: web.Request) -> web.Response:
        return web.Response(
            body=html_path.read_bytes(),
            content_type="text/html",
            charset="utf-8",
            headers={"Cache-Control": "no-store"},
        )

    async def handle_part(request: web.Request) -> web.Response:
        rel = request.match_info["name"]
        target = (parts_root / rel).resolve()
        if target.parent != parts_root or target.suffix != ".png" or not target.is_file():
            raise web.HTTPNotFound()
        return web.Response(
            body=target.read_bytes(),
            content_type="image/png",
            headers={"Cache-Control": "public, max-age=86400"},
        )

    async def handle_export_file(request: web.Request) -> web.StreamResponse:
        rel = request.match_info["name"]
        target = (exports_root / rel).resolve()
        if target.parent != exports_root or target.suffix != ".mp4" or not target.is_file():
            raise web.HTTPNotFound()
        return web.FileResponse(target, headers={"Cache-Control": "no-store"})

    async def handle_speak(request: web.Request) -> web.Response:
        try:
            body = await request.json()
            raw_text = str(body.get("text", "")).strip()
            if not raw_text:
                return web.json_response({"error": "text is required"}, status=400)
            preset = str(body.get("preset", "jarvis"))
            if preset not in VOICE_PRESETS:
                preset = "jarvis"
            parsed = parse_script(raw_text)
            cues = parsed.cues if parsed.cues else infer_conversational_cues(parsed.clean_text)
            wav_bytes, dur_s = await _get_or_synth_wav(parsed.clean_text, preset)
            return web.json_response(
                {
                    "clean_text": parsed.clean_text,
                    "duration_s": round(dur_s, 3),
                    "audio_b64": base64.b64encode(wav_bytes).decode("ascii"),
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
        except Exception as exc:
            return web.json_response({"error": f"Speech synthesis failed: {exc}"}, status=500)

    async def handle_export(request: web.Request) -> web.Response:
        try:
            body = await request.json()
            raw_text = str(body.get("text", "")).strip()
            if not raw_text:
                return web.json_response({"error": "text is required"}, status=400)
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

            if export_lock.locked():
                return web.json_response({"error": "Another export is already running; please wait."}, status=429)

            async with export_lock:
                parsed = parse_script(raw_text)
                cues = parsed.cues if parsed.cues else infer_conversational_cues(parsed.clean_text)
                exports_root.mkdir(parents=True, exist_ok=True)
                stamp = datetime.now().strftime("%Y%m%d_%H%M%S_%f")[:20]
                filename = f"jarvis_trial_{stamp}.mp4"
                out_mp4 = exports_root / filename
                wav_bytes, _ = await _get_or_synth_wav(parsed.clean_text, preset)

                def _render() -> int:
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
                            tmp_mp4.unlink(missing_ok=True)
                            raise
                        _prune_old_exports()
                        return len(frames)

                n_frames = await asyncio.to_thread(_render)
                return web.json_response(
                    {
                        "filename": filename,
                        "download_url": f"/exports/{filename}",
                        "frames": n_frames,
                        "size_kb": round(out_mp4.stat().st_size / 1024, 1),
                    }
                )
        except Exception as exc:
            return web.json_response({"error": f"Export failed: {exc}"}, status=500)

    async def handle_ws_live(request: web.Request) -> web.WebSocketResponse:
        ws = web.WebSocketResponse(max_msg_size=4 * 1024 * 1024)
        await ws.prepare(request)

        api_key = load_gemini_api_key()
        if not api_key:
            await ws.send_json({"type": "error", "message": "GOOGLE_API_KEY not found in env or ~/.secrets/jarvis/agent.env"})
            await ws.close()
            return ws

        model = request.query.get("model", "gemini-4-live")
        if model not in LIVE_MODELS:
            model = "gemini-4-live"
        voice = request.query.get("voice", "Charon")
        if voice not in LIVE_VOICES:
            voice = "Charon"

        client = genai.Client(api_key=api_key, http_options={"api_version": "v1beta"})
        config = types.LiveConnectConfig(
            response_modalities=[types.Modality.AUDIO],
            speech_config=types.SpeechConfig(
                voice_config=types.VoiceConfig(
                    prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=voice)
                )
            ),
            output_audio_transcription=types.AudioTranscriptionConfig(),
            input_audio_transcription=types.AudioTranscriptionConfig(),
            system_instruction=JARVIS_SYSTEM_INSTRUCTION,
        )

        try:
            async with client.aio.live.connect(model=model, config=config) as session:
                await ws.send_json({"type": "ready", "model": model, "voice": voice})
                print(f"[LIVE] connected model={model} voice={voice}", flush=True)

                async def _browser_to_gemini() -> None:
                    async for msg in ws:
                        if msg.type == WSMsgType.BINARY and msg.data:
                            await session.send_realtime_input(
                                audio=types.Blob(data=msg.data, mime_type="audio/pcm;rate=16000")
                            )
                        elif msg.type == WSMsgType.TEXT:
                            try:
                                payload = json.loads(msg.data)
                            except json.JSONDecodeError:
                                continue
                            if payload.get("type") == "text" and payload.get("text"):
                                await session.send_client_content(
                                    turns=types.Content(
                                        role="user",
                                        parts=[types.Part(text=str(payload["text"]))],
                                    ),
                                    turn_complete=True,
                                )
                        elif msg.type in (WSMsgType.CLOSE, WSMsgType.ERROR):
                            break

                async def _gemini_to_browser() -> None:
                    turn_pcm = 0
                    while not ws.closed:
                        async for resp in session.receive():
                            if ws.closed:
                                return
                            sc = resp.server_content
                            if not sc:
                                continue
                            if sc.interrupted:
                                print(f"[LIVE] interrupted (after {turn_pcm} pcm bytes)", flush=True)
                                turn_pcm = 0
                                await ws.send_json({"type": "interrupted"})
                            if sc.model_turn:
                                for part in sc.model_turn.parts:
                                    if part.inline_data and part.inline_data.data:
                                        turn_pcm += len(part.inline_data.data)
                                        await ws.send_bytes(part.inline_data.data)
                            if sc.input_transcription and sc.input_transcription.text:
                                await ws.send_json(
                                    {"type": "transcript", "role": "user", "text": sc.input_transcription.text}
                                )
                            if sc.output_transcription and sc.output_transcription.text:
                                await ws.send_json(
                                    {"type": "transcript", "role": "model", "text": sc.output_transcription.text}
                                )
                            if sc.turn_complete:
                                print(f"[LIVE] turn_complete ({turn_pcm} pcm bytes, {turn_pcm/48000:.2f}s)", flush=True)
                                turn_pcm = 0
                                await ws.send_json({"type": "turn_complete"})

                t_in = asyncio.create_task(_browser_to_gemini())
                t_out = asyncio.create_task(_gemini_to_browser())
                done, pending = await asyncio.wait({t_in, t_out}, return_when=asyncio.FIRST_COMPLETED)
                for p in pending:
                    p.cancel()
                for d in done:
                    exc = d.exception()
                    if exc and not isinstance(exc, asyncio.CancelledError) and not ws.closed:
                        await ws.send_json({"type": "error", "message": str(exc)})
        except Exception as exc:
            if not ws.closed:
                await ws.send_json({"type": "error", "message": f"Gemini Live error: {exc}"})
        finally:
            if not ws.closed:
                await ws.close()
        return ws

    app = web.Application(client_max_size=64 * 1024)
    app.router.add_get("/", handle_index)
    app.router.add_get("/index.html", handle_index)
    app.router.add_get("/parts/{name}", handle_part)
    app.router.add_get("/exports/{name}", handle_export_file)
    app.router.add_post("/api/speak", handle_speak)
    app.router.add_post("/api/export", handle_export)
    app.router.add_get("/ws/live", handle_ws_live)
    return app


def run_live_studio(
    *,
    parts_dir: Path,
    exports_dir: Path | None = None,
    host: str = "127.0.0.1",
    port: int = 8765,
    ssl_cert: Path | None = None,
    ssl_key: Path | None = None,
) -> None:
    """Run the unified HTTP + Gemini Live WebSocket studio."""
    app = create_live_app(parts_dir=parts_dir, exports_dir=exports_dir)
    ssl_ctx: ssl.SSLContext | None = None
    scheme = "http"
    if ssl_cert and ssl_key:
        ssl_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ssl_ctx.load_cert_chain(str(ssl_cert), str(ssl_key))
        scheme = "https"
    print(f"Jarvis Live Studio (HTTP + Gemini 4 Live WS) running at {scheme}://{host}:{port}/ (Ctrl+C to stop)")
    web.run_app(app, host=host, port=port, ssl_context=ssl_ctx, print=None)
