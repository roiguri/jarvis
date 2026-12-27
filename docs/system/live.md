# Jarvis Live Voice Mode

Cross-component architecture and invariants for real-time two-way voice calls across Android, Hub, and Agent.

## End-to-End Topology

```mermaid
sequenceDiagram
    participant Phone as Android (LiveSessionController + Telecom)
    participant Hub as Hub (LiveRelay · dumb pipe)
    participant Agent as Agent (JarvisLiveBridge + LiveEngine)
    participant Gemini as Gemini Live API
    participant Brain as Jarvis Brain (ask_jarvis)

    Phone->>Hub: WSS /v1/live?voice=...&call_id=...&mode=... (Bearer device token)
    Hub->>Hub: Auth off-loop, evict prior slot (4409), enqueue live_session_requested
    Agent->>Hub: GET /bot/v1/updates (long-poll)
    Hub-->>Agent: live_session_requested {session_id, voice, call_id, mode}
    Agent->>Hub: WSS /bot/v1/live/{session_id} (Bearer AGENT_TOKEN)
    Hub-->>Phone: Paired (verbatim binary/text frame relay)
    Agent->>Gemini: live.connect(prompt, voice, resume_handle)
    Agent-->>Phone: {"type":"ready","voice":...,"model":...}
    Phone<<->>Gemini: 0x01 16 kHz PCM up / 0x02 24 kHz PCM down + JSON control
    Gemini->>Agent: tool_call ask_jarvis(request) [NON_BLOCKING]
    Agent-->>Phone: {"type":"tool_status","state":"running","name":"ask_jarvis"}
    Agent->>Brain: run_owner_turn(..., channel="jarvis-app", source="live")
    Brain-->>Agent: authoritative tool result (written to thread & episodes)
    Agent->>Gemini: FunctionResponse(result, scheduling=WHEN_IDLE)
    Agent-->>Phone: {"type":"tool_status","state":"done","name":"ask_jarvis"}
    Gemini-->>Agent: spoken answer (transcript, audio)
    Agent-->>Phone: {"type":"mood","mood":...} (when not neutral)
    Gemini-->>Agent: turn_complete
    Agent->>Hub: POST /bot/v1/messages (spoken assistant reply, meta.source="live")
```

## 1. Hub Layer — Dumb Single-Slot Relay

Owning code: [`hub/jarvis_app_backend/live/`](../../hub/jarvis_app_backend/live/), [`packages/bot-contract/`](../../packages/bot-contract/).

- **Hub stays dumb on audio and Gemini:** `sanitize_voice`, `sanitize_call_id`, and `sanitize_mode` validate charset and length only. `LiveRelay.pump_pair()` forwards binary and text frames verbatim with a `64 KiB` cap (`1009` on overflow).
- **Single-slot eviction:** At most one Live session is active per Hub process. A newer phone connection installs immediately and evicts the previous slot in a tracked background task (`4409 replaced` on both client and agent sockets) so Wi-Fi ↔ 5G reconnects never stall on a half-open socket.
- **Pre-accept HTTP `401` denial:** Unauthorized WebSocket handshakes are rejected before `websocket.accept()` with a real HTTP `401` denial (`send_denial_response`). Device token checks run in a short threadpool DB call and close their SQLite connection before accept; agent token checks also run off the event loop.
- **Timeline & push rules:**
  - `POST /bot/v1/messages` accepts `role="user"` **only** when `meta.source="live"` and `blocks` is empty, stamps `delivered_at` immediately (so Chat renders `✓✓`), and allows linking unlinked device-owned attachments (`row["message_id"] is None`).
  - `notify_new_message()` skips push notifications whenever `meta.source == "live"`.

## 2. Agent Layer — Pluggable `LiveEngine` (`gemini_live` & `pipeline`)

Owning code: [`agent/gateway/live/`](../../agent/gateway/live/) (`transport.py`, `gemini.py`, `pipeline.py`, `mood.py`), [`agent/gateway/channels/jarvis_app/live.py`](../../agent/gateway/channels/jarvis_app/live.py) (`JarvisLiveBridge` + `HubLiveTransport`), [`agent/voice/`](../../agent/voice/), [`agent/live_session.py`](../../agent/live_session.py), [`agent/prompts/voice.md`](../../agent/prompts/voice.md), [`agent/prompts/live_gemini.md`](../../agent/prompts/live_gemini.md), [`agent/prompts/live_pipeline.md`](../../agent/prompts/live_pipeline.md), [`agent/gateway/base.py`](../../agent/gateway/base.py).

- **Gateway & channel boundary:** `gateway/live/` never imports `agent.py`, `live_session.py`, `episodes`, `main.py`, or any concrete channel under `gateway/channels/`. Channels implement the 3-method `LiveTransport` protocol (`receive`, `send_json`, `send_bytes`) and optionally pass `on_timeline` / `fetch_attachment` hooks (`HubLiveTransport` in `gateway/channels/jarvis_app/live.py`). Host domain hooks are injected via `LiveCallbacks` (`gateway/base.py`) from `agent/main.py`, which owns per-thread locks. Speech primitives (`EnergyUtteranceDetector`, `GeminiSTT`, `GeminiTTS`) live standalone under `agent/voice/`.
- **Pluggable `LiveEngine` dispatch (`JarvisLiveBridge`):**
  - Selects the engine per session from `mode` (`gemini_live` default, or `pipeline`; unknown values fall back safely to `gemini_live`), sharing the exact same `0x01`/`0x02` PCM + JSON wire protocol, `MoodReader`, and voice names (`Charon`, etc.).
  - **Shared voice prompt split:** `agent/prompts/voice.md` holds mode-agnostic spoken-conversation rules (persona, brevity, plain prose / no markdown, English+Hebrew, ASR mishearing fixes); `live_gemini.md` adds `ask_jarvis` delegation rules for `gemini_live`, and `live_pipeline.md` adds verbatim-TTS rules for `pipeline`.
- **Mode 1 — `gemini_live` (`GeminiLiveCall`, two-brain bridge):**
  - **Gemini Live** handles real-time speech, greetings, small talk, and short clarifying questions. Its prompt is assembled per call by `live_session.build_live_system_prompt()` using the canonical `_turn_stamp(now)` time format, `SOUL.md`, `USER.md`, `_memory_index()`, `episodes_today.background_today()`, the last 12 thread messages (excluding compaction summaries), plain-language `registry.capability_lines()`, and hot-reloaded `voice.md` + `live_gemini.md`.
  - **`ask_jarvis` (`NON_BLOCKING` tool)** delegates all facts, memory lookups, and actions to Jarvis's LangGraph brain via `run_owner_turn(..., channel="jarvis-app", source="live")`. Confirmations and forms route to the phone's `AppConfirmationUI` / `LiveElementDock`.
- **Mode 2 — `pipeline` (`PipelineLiveCall`, one-brain `VAD → STT → ask_jarvis → TTS`):**
  - Streams incoming `0x01` 16 kHz PCM into `EnergyUtteranceDetector` (`voice/vad.py`) → `GeminiSTT` (`voice/stt.py`, `gemini-3-flash-preview` on `v1beta` with `thinking_level=minimal`, emitting immediate `tool_status: running` on utterance end) → `LiveCallbacks.run_pipeline_turn` (`source="live_pipeline"`, `llm.PROFILES["live_pipeline"]` with `voice.md` + `live_pipeline.md`) → sentence-pipelined `GeminiTTS` (`voice/tts.py`, `gemini-3.8-flash-lite-tts`, same prebuilt voice e.g. `Charon`, 24 kHz mono PCM chunked `<= 16 KiB`).
  - **Stage & Speak photos:** Attached photos persist immediately to `file_store` and stay staged until the user speaks (so photo + spoken question land in one `ask_jarvis` turn), with `send_pending_photos` (tap-to-send) and `clear_pending_photos` (dismiss) controls.
  - **Barge-in safety:** Mid-TTS interruption cancels TTS immediately, emits `interrupted`, posts the spoken prefix with `…`, and passes `[Interrupted after speaking: "..."]` to the next turn while preserving the full answer in `threads.sqlite` / `episodes.sqlite`. Mid-turn speech while `ask_jarvis` is still running transcribes concurrently, lets the in-flight turn finish and post to Hub Chat cleanly, skips stale TTS, and immediately runs the superseding turn with turn 1 in history.
- **Long calls & resumption:**
  - Gemini session resumption + sliding-window context compression keep calls running past Gemini's ~10 min `GoAway` limit.
  - `CallMemory` caches the prompt, voice, `resume_handle`, and any `undelivered` tool answers keyed by the phone's `call_id` (10 min TTL), so phone reconnects resume the same Gemini conversation.
  - If a connection swap happens while `ask_jarvis` is running, the answer is spoken via `send_content` on the replacement connection (a resumed connection does not know prior tool-call IDs), guarded by `_deliver_lock`, and `tool_status: done` is always emitted.
  - `JARVIS_LIVE_ROTATE_AFTER_S` (staging-only env var, unset in prod) exercises the exact same resumption path on a short timer.
- **Typed chat messages & proactive sends:**
  - Messages typed in Chat during an active call route into the call via `inject_typed()` (slash commands and non-photo files stay on the text path).
  - Proactive messages and reminders delivered via `JarvisAppChannel` fire `notify_live()` post-delivery to speak briefly into the active call without re-posting.
- **Artifact-First Single-Ingress for Live photos:**
  - Every photo entering a Live call — whether via in-call WS `image_attachment` or typed Chat `inject_typed()` — is persisted immediately into Jarvis's canonical `file_store` through `LiveCallbacks.save_attachment` (`file_attachments.save_attachments` + `file_worker.kick()`, idempotent on `(jarvis-app, origin_id)`) before fanning out to Gemini Live vision.
  - Same-turn `ask_jarvis` calls receive the saved `file_ids` directly via `run_owner_turn(..., files=records)` so LangGraph inspects the full-resolution image inline; voice-only turns (including silent photo shares) flush the canonical `[file:…]` marker into `threads.sqlite` and `episodes.sqlite` before any follow-up `ask_jarvis` drains `TurnRecorder`, keeping Live and text attachments on one shared store.
- **Moods ([`mood.py`](../../agent/gateway/live/mood.py)):**
  - While Jarvis speaks, `MoodReader` sends the reply's transcript so far, plus the owner's last words as context, to a Gemini Decision model (`client.aio.decisions`), and emits `{"type":"mood","mood":"happy|concerned|surprised|unsure"}`. Neutral is never sent.
  - It reads the words actually spoken, not the `ask_jarvis` answer, so a mood can only appear on its own reply. Gemini sends speech about a second ahead of real time and the phone plays frames in order, so the face changes with the words around it.
  - The first mood holds for the whole reply, and only `concerned` can replace it, so mixed news ends up concerned. A slow, failed or low-confidence check stays neutral, and speech never waits.
- **ASR guardrails:**
  - `gateway/live/gemini.py` drops non-target scripts (`_has_unexpected_script`: CJK, kana, Hangul, Cyrillic, Arabic) from Live subtitles, timeline posts, and memory persistence when Gemini hallucinates on background noise.

### Memory & History Persistence

| Turn type | Hub Timeline (Chat UI) | LangGraph `threads.sqlite` | `episodes.sqlite` |
|---|---|---|---|
| **Voice-only turn** | User + assistant posted on `turn_complete` (`meta.source="live"`) | Appended via `live_session.flush_live_turns()` (`as_node="llm"`) | Written with `source="live"` |
| **Photo share (voice-only / silent)** | Photo linked via `attachment_ids` (`meta.source="live"`) | `[file:…]` marker + spoken ack flushed via `flush_live_turns()` | Written with `source="live"` + blob indexed in `file_store` |
| **`ask_jarvis` tool turn** | Spoken user words (+ `attachment_ids`) posted before run; Live's actual spoken answer posted on `turn_complete` (falls back to `ask_jarvis`'s answer only if the call closes unvoiced) | Written natively by `ask_jarvis()` (owner words + rewrite + inline `files` + tool steps + full answer) | Written natively by `ask_jarvis()` with `source="live"` (`live_pipeline` maps to `"live"`) |
| **Typed chat message** | User message already on timeline; spoken answer posted (`meta.source="live"`) | Written via `flush_live_turns()` (with `[file:…]` markers) or `ask_jarvis()` | Written with `source="live"` |
| **Proactive voicing** | Not double-posted (already on Hub via `JarvisAppChannel`) | Already in thread | Already in episodes |
| **Mid-sentence hang-up** | Partial spoken turn saved with `…` on `_finish()` (and any unvoiced `ask_jarvis` result posted as fallback) | Flushed before exit | Recorded with `source="live"` |

## 3. Android Layer — Telecom Call Engine, UI & 3D Avatar

Owning code: [`android/app/src/main/java/com/jarvis/app/data/live/`](../../android/app/src/main/java/com/jarvis/app/data/live/), [`android/app/src/main/java/com/jarvis/app/ui/live/`](../../android/app/src/main/java/com/jarvis/app/ui/live/), [`avatar/`](../../avatar/).

- **Telecom call engine (`LiveTelecom`, `LiveSessionController`, `LiveAudioEngine`):**
  - App-scoped `LiveSessionController` registers a self-managed outgoing call via `androidx.core:core-telecom` (`isLogExcluded = true`) with a `phoneCall|microphone` foreground service (`LiveCallService`) and `CallStyle` notification.
  - Full-duplex 16 kHz capture / 24 kHz playback on `USAGE_VOICE_COMMUNICATION` with hardware `AcousticEchoCanceler` and `NoiseSuppressor` (hardware `AutomaticGainControl` is intentionally omitted so quiet room hiss isn't boosted into phantom speech), plus a zero-fill RMS noise gate (`NOISE_GATE_RMS = 0.008f`, 400 ms hangover) that sends clean silence while keeping Gemini's server VAD stream unbroken.
  - **Audio routing:** Trusts Telecom when it already routed to an active Bluetooth or wired headset (never hijacks phone-initiated calls onto a paired Wear OS watch), and overrides Telecom's default `TYPE_EARPIECE` to `TYPE_SPEAKER`.
  - **Earpiece proximity protection:** Acquires `PROXIMITY_SCREEN_OFF_WAKE_LOCK` strictly while active, not on hold, and routed to raw `CallEndpointCompat.TYPE_EARPIECE`, releasing with `RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY` on any route change or hang-up.
  - **Idle watchdog (`LiveIdleWatchdog`):** 5 min silence → chime + 30s warning → auto hang-up (paused while on hold).
  - **Auth & reconnect:** One automatic reconnect preserving `call_id`; HTTP `401`/`403` skips reconnect and surfaces `"Session expired. Please sign in again."`.
- **UI & navigation (`LiveScreen`, `LiveActionBar`, `LiveElementDock`, `LiveCallChip`):**
  - `SettingsScreen` includes a `Voice engine` selector (`Live` / `Pipeline`, persisted in `LivePreferencesStore` as `LiveMode`, forwarded on `WSS /v1/live?...&mode=...`).
  - `LiveActionBar` + full-bleed `AttachSheet`/`AudioRouteSheet` overlay the subtitle slot at `BottomCenter` so opening menus never resizes Jarvis.
  - `LiveMicSoundwave` renders a subtle fixed-height (`22.dp`) `Canvas` mic-capture strip directly above `LiveActionBar` in both modes (honoring `rememberReducedMotion()`).
  - `LiveElementDock` surfaces mid-call confirmations, forms, proactive updates, and media attachments reusing `ConfirmationBlockCard`/`FormBlockCard` via `BlockActionCoordinator`, sharing `LIVE_DOCK_PILL_HEIGHT = 40.dp` visual pill height (with `48.dp` `TouchTargetBox` hit areas) with the photo pill (which supports **Stage & Speak** tap-to-send / dismiss in `Pipeline` mode).
  - **Cards belong to one call:** the dock shows only what was sent since the call started. Forms never expire, so an unanswered one would otherwise return in every later call; it stays answerable in the chat thread. `LiveSessionController.cards` holds the call's starting point and the closed and pointed-at cards, so they survive leaving and returning to the screen.
  - `LiveCallChip` projects only header-relevant fields (`LiveCallChipModel`) so root `JarvisNavHost` never recomposes on mic-level or caption ticks.
- **3D Filament Avatar (`JarvisAvatar3D`):**
  - Renders `assets/avatar3d/jarvis_3d.glb` (~4 MB, cached in memory in `FilamentRuntime`) on a Compose-composited `TextureView` driven by `AvatarEngine` + `PcmProsodyAnalyzer`, honoring `rememberReducedMotion()`, with automatic fallback to the 2D `JarvisAvatar` on preview or native init failure.
  - **Faces:** the model carries a pair of eyes and a mouth per mood (`Eye_<Face>_L/R`, `Mouth_<Face>`); the app shows one set and swaps it mid-blink. `turn_complete`, `interrupted` and a reconnect return him to neutral. Thinking always shows the neutral eyes, and an unknown mood shows as neutral.

    ![Neutral, happy, concerned, surprised and unsure faces](assets/live-moods.png)

  - **Thinking covers any wait, not only tools:** Gemini Live sends nothing between the end of the user's turn and its first word, so `LiveReplyWait` infers the pause from a quiet mic after a user transcript, a shared photo or a finished tool. It backs off when the user speaks again and gives up after 12 s, since Gemini may leave a remark unanswered.
  - **One wave per call:** the call outlives the Live screen, so `LiveSessionController.takeGreeting()` grants the greeting wave once, to the screen that started the call. Returning to the call or reconnecting does not repeat it.
  - **Pointing follows the voice:** cards are often posted while the tool still runs, so `LiveElementDock` holds the point gesture until Jarvis speaks, and drops it if the card was answered, opened or dismissed first.
  - Asset source and Blender (`bpy`) build/animation pipeline live under [`avatar/`](../../avatar/) (see [`avatar/README.md`](../../avatar/README.md)).
