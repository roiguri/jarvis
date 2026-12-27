"""Unit tests for Jarvis Live: the bridge and its per-call state, Gemini session resumption,
the turn recorder, router dispatch, and the agent's Live prompt/record helpers."""

from __future__ import annotations

import asyncio
import json
from contextlib import asynccontextmanager
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest
from langchain_core.messages import AIMessage, HumanMessage
from websockets.exceptions import ConnectionClosed
from websockets.frames import Close

from gateway.channels.jarvis_app.client import HubClient
from gateway.channels.jarvis_app.live import (
    FRAME_MIC_PCM_16K,
    FRAME_VOICE_PCM_24K,
    TOOL_FAILURE_ANSWER,
    WS_CLOSE_UNKNOWN_SESSION,
    JarvisLiveBridge,
    LiveCallbacks,
)
from gateway.channels.jarvis_app.router import JarvisAppInboundRouter


class _FakeHubWS:
    """Phone side of the relay: yields `incoming`, then stays open until `hangup` is set."""

    def __init__(self, incoming: list[bytes | str], hangup: asyncio.Event | None = None) -> None:
        self._incoming = list(incoming)
        self._hangup = hangup
        self.sent: list[bytes | str] = []

    def __aiter__(self):
        return self

    async def __anext__(self) -> bytes | str:
        if self._incoming:
            return self._incoming.pop(0)
        if self._hangup is not None:
            await self._hangup.wait()
        else:
            await asyncio.sleep(0.05)
        raise StopAsyncIteration

    async def send(self, data: bytes | str) -> None:
        self.sent.append(data)

    def json_types(self) -> list[str]:
        return [json.loads(m)["type"] for m in self.sent if isinstance(m, str)]


class _FakeGeminiSession:
    def __init__(self, responses: list[object]) -> None:
        self._responses = list(responses)
        self.realtime_inputs: list[dict] = []
        self.tool_responses: list[dict] = []
        self.client_contents: list[dict] = []

    async def send_realtime_input(self, **kwargs) -> None:
        self.realtime_inputs.append(kwargs)

    async def send_tool_response(self, **kwargs) -> None:
        self.tool_responses.append(kwargs)

    async def send_client_content(self, **kwargs) -> None:
        self.client_contents.append(kwargs)

    async def receive(self):
        while self._responses:
            yield self._responses.pop(0)
        await asyncio.sleep(0.02)


def _make_fake_genai(*sessions: _FakeGeminiSession):
    """Each `connect` hands out the next session; the last one repeats."""

    class _FakeLive:
        def __init__(self) -> None:
            self.configs: list[object] = []
            self.models: list[str] = []

        @asynccontextmanager
        async def connect(self, *, model: str, config):
            self.models.append(model)
            self.configs.append(config)
            yield sessions[min(len(self.configs) - 1, len(sessions) - 1)]

    live = _FakeLive()
    client = SimpleNamespace(aio=SimpleNamespace(live=live))
    return lambda _api_key: client, live


def _hub_client(**overrides):
    base = dict(
        live_ws_url=lambda sid: f"ws://hub/bot/v1/live/{sid}",
        ws_auth_headers=lambda: {"Authorization": "Bearer tok"},
        send_message=AsyncMock(),
        download_attachment=AsyncMock(),
    )
    base.update(overrides)
    return SimpleNamespace(**base)


def _connector(*sockets: _FakeHubWS):
    queue = list(sockets)

    @asynccontextmanager
    async def _connect(url, additional_headers=None):
        yield queue.pop(0)

    return _connect


def _content(*, user=None, assistant=None, audio=None, turn_complete=False, interrupted=False):
    return SimpleNamespace(
        server_content=SimpleNamespace(
            model_turn=(
                SimpleNamespace(parts=[SimpleNamespace(inline_data=SimpleNamespace(data=audio))])
                if audio
                else None
            ),
            input_transcription=SimpleNamespace(text=user) if user else None,
            output_transcription=SimpleNamespace(text=assistant) if assistant else None,
            interrupted=interrupted,
            turn_complete=turn_complete,
        ),
        tool_call=None,
        go_away=None,
        session_resumption_update=None,
    )


def _resumption(handle: str):
    return SimpleNamespace(
        server_content=None,
        tool_call=None,
        go_away=None,
        session_resumption_update=SimpleNamespace(new_handle=handle, resumable=True),
    )


def _go_away():
    return SimpleNamespace(
        server_content=None,
        tool_call=None,
        go_away=SimpleNamespace(time_left="5s"),
        session_resumption_update=None,
    )


def _tool_call(request: str, call_id: str = "call_1"):
    return SimpleNamespace(
        server_content=None,
        tool_call=SimpleNamespace(
            function_calls=[
                SimpleNamespace(id=call_id, name="ask_jarvis", args={"request": request})
            ]
        ),
        go_away=None,
        session_resumption_update=None,
    )


def _callbacks(**overrides) -> LiveCallbacks:
    base = dict(
        build_prompt=AsyncMock(return_value="You are Jarvis."),
        run_turn=AsyncMock(return_value="ok"),
        record_turns=AsyncMock(return_value=1),
    )
    base.update(overrides)
    return LiveCallbacks(**base)


def _bridge(hub_client, callbacks, connector, genai_factory, **kw) -> JarvisLiveBridge:
    return JarvisLiveBridge(
        hub_client,
        callbacks,
        model="gemini-4-live",
        api_key="test-key",
        ws_connector=connector,
        genai_client_factory=genai_factory,
        **kw,
    )


def test_hub_client_live_ws_url() -> None:
    c_https = HubClient("https://hub.example.ts.net/", "tok")
    assert c_https.live_ws_url("live_123") == "wss://hub.example.ts.net/bot/v1/live/live_123"
    assert c_https.ws_auth_headers() == {"Authorization": "Bearer tok"}

    c_http = HubClient("http://127.0.0.1:8000", "tok")
    assert c_http.live_ws_url("live_123") == "ws://127.0.0.1:8000/bot/v1/live/live_123"


@pytest.mark.asyncio
async def test_voice_only_turn_relays_audio_and_is_recorded_once() -> None:
    hub_client = _hub_client()
    callbacks = _callbacks(run_turn=AsyncMock(side_effect=AssertionError("no tool on chitchat")))
    hub_ws = _FakeHubWS([bytes([FRAME_MIC_PCM_16K]) + b"\x01\x02\x03\x04"])
    session = _FakeGeminiSession(
        [
            _content(
                user="Hey Jarvis",
                assistant="Hey Roi, how can I help?",
                audio=b"\xaa\xbb",
                turn_complete=True,
            )
        ]
    )
    genai_factory, fake_live = _make_fake_genai(session)

    await _bridge(hub_client, callbacks, _connector(hub_ws), genai_factory).run_session(
        "live_01", voice="Orus"
    )

    assert fake_live.models == ["gemini-4-live"]
    assert "ready" in hub_ws.json_types()
    assert bytes([FRAME_VOICE_PCM_24K]) + b"\xaa\xbb" in hub_ws.sent
    assert session.realtime_inputs[0]["audio"].data == b"\x01\x02\x03\x04"
    posted = [call.args[0] for call in hub_client.send_message.call_args_list]
    assert posted == [
        {"role": "user", "meta": {"source": "live"}, "text": "Hey Jarvis"},
        {"role": "assistant", "meta": {"source": "live"}, "text": "Hey Roi, how can I help?"},
    ]
    callbacks.record_turns.assert_awaited_once_with([("Hey Jarvis", "Hey Roi, how can I help?")])


@pytest.mark.asyncio
async def test_each_turn_is_recorded_as_it_finishes_not_at_hangup() -> None:
    hangup = asyncio.Event()
    callbacks = _callbacks()
    session = _FakeGeminiSession(
        [_content(user="I fly to Lisbon Friday", assistant="Noted.", turn_complete=True)]
    )
    genai_factory, _ = _make_fake_genai(session)
    bridge = _bridge(_hub_client(), callbacks, _connector(_FakeHubWS([], hangup)), genai_factory)

    task = asyncio.create_task(bridge.run_session("live_rec"))
    for _ in range(50):
        if callbacks.record_turns.await_count:
            break
        await asyncio.sleep(0.01)
    # In the thread while the call is still running, so text chat sees it immediately.
    assert bridge.is_active
    callbacks.record_turns.assert_awaited_once_with([("I fly to Lisbon Friday", "Noted.")])
    hangup.set()
    await task


@pytest.mark.asyncio
async def test_ask_jarvis_runs_after_earlier_turns_are_recorded_with_the_owners_words() -> None:
    events: list[str] = []
    hub_client = _hub_client(
        send_message=AsyncMock(
            side_effect=lambda p: events.append(f"post:{p['role']}:{p.get('text') or 'photo'}")
        ),
        download_attachment=AsyncMock(return_value=b"\xff\xd8\xffjpeg"),
    )

    async def _record(turns):
        events.append(f"record:{turns[0][0]}")
        return 1

    async def _run_turn(request: str, spoken: str, file_ids: list[str]) -> str:
        events.append(f"run:{request}|{spoken}")
        return "Severance S02E09 is ready on Plex."

    callbacks = _callbacks(run_turn=_run_turn, record_turns=_record)
    hub_ws = _FakeHubWS(
        [
            json.dumps(
                {"type": "image_attachment", "attachment_id": "att_01HZX3K5V8Q2M4N6P7R9S0T1VW"}
            )
        ]
    )
    session = _FakeGeminiSession(
        [
            _content(user="Hi there", assistant="Hi Roi!", turn_complete=True),
            _content(user="Check Severance"),
            _tool_call("Check if Severance downloaded"),
        ]
    )
    genai_factory, _ = _make_fake_genai(session)

    await _bridge(hub_client, callbacks, _connector(hub_ws), genai_factory).run_session("live_02")

    # Photo bytes reach Gemini's native vision.
    assert any(
        getattr(part, "inline_data", None) is not None
        for call in session.client_contents
        for turn in (call.get("turns") or [])
        for part in (getattr(turn, "parts", None) or [])
    )
    # Earlier chitchat is in the thread before the run; the run gets Gemini's request AND
    # the owner's own words; the owner's words post before the run, the fallback answer after.
    assert events.index("record:Hi there") < events.index(
        "run:Check if Severance downloaded|Check Severance"
    )
    assert events.index("post:user:Check Severance") < events.index(
        "run:Check if Severance downloaded|Check Severance"
    )
    assert events.count("post:user:Hi there") == 1
    assert events.count("post:user:Check Severance") == 1
    assert events[-1] == "post:assistant:Severance S02E09 is ready on Plex."
    [response] = session.tool_responses[0]["function_responses"]
    assert response.response == {"result": "Severance S02E09 is ready on Plex."}
    assert response.scheduling.name == "WHEN_IDLE"


@pytest.mark.asyncio
async def test_spoken_tool_answer_is_posted_once_without_raw_tool_dump() -> None:
    hangup = asyncio.Event()
    hub_client = _hub_client()
    callbacks = _callbacks(
        run_turn=AsyncMock(return_value="- **Plex:** Severance S02E09 (`file:abc`) is ready.")
    )
    session = _FakeGeminiSession(
        [
            _content(user="Check Severance"),
            _tool_call("Check if Severance downloaded"),
            _content(assistant="One sec.", turn_complete=True),
        ]
    )
    genai_factory, _ = _make_fake_genai(session)

    bridge = _bridge(hub_client, callbacks, _connector(_FakeHubWS([], hangup)), genai_factory)
    task = asyncio.create_task(bridge.run_session("live_dup"))
    for _ in range(100):
        if session.tool_responses:
            break
        await asyncio.sleep(0.01)
    assert session.tool_responses
    # Gemini voices the tool answer in natural speech after receiving the FunctionResponse.
    session._responses.append(
        _content(assistant="Good news, the new Severance is ready.", turn_complete=True)
    )
    for _ in range(100):
        if hub_client.send_message.await_count >= 2:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    posted = [call.args[0] for call in hub_client.send_message.call_args_list]
    assert posted == [
        {"role": "user", "meta": {"source": "live"}, "text": "Check Severance"},
        {
            "role": "assistant",
            "meta": {"source": "live"},
            "text": "Good news, the new Severance is ready.",
        },
    ]
    callbacks.record_turns.assert_not_awaited()


@pytest.mark.asyncio
async def test_tool_answer_after_a_connection_swap_is_spoken_on_the_new_connection() -> None:
    hangup = asyncio.Event()
    hub_ws = _FakeHubWS([], hangup)
    first = _FakeGeminiSession([_resumption("h1"), _tool_call("Weather Friday"), _go_away()])
    second = _FakeGeminiSession([])
    genai_factory, _ = _make_fake_genai(first, second)

    async def _slow_turn(request: str, spoken: str, file_ids: list[str]) -> str:
        await asyncio.sleep(0.1)  # finishes after the GoAway swap
        return "Sunny, 22 degrees."

    bridge = _bridge(
        _hub_client(), _callbacks(run_turn=_slow_turn), _connector(hub_ws), genai_factory
    )
    task = asyncio.create_task(bridge.run_session("live_swap"))
    for _ in range(100):
        if second.client_contents:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    # The resumed connection never saw the call id, so the answer goes in as content.
    assert first.tool_responses == [] and second.tool_responses == []
    [content] = second.client_contents
    assert "Sunny, 22 degrees." in content["turns"][0].parts[0].text
    # The phone leaves "thinking" whichever way the answer went.
    assert hub_ws.json_types().count("tool_status") == 2


@pytest.mark.asyncio
async def test_tool_failure_is_spoken_as_a_fixed_sentence_not_the_exception() -> None:
    hub_client = _hub_client()
    callbacks = _callbacks(
        run_turn=AsyncMock(side_effect=RuntimeError("sqlite: database is locked"))
    )
    session = _FakeGeminiSession(
        [_content(user="Remind me at five"), _tool_call("Set a reminder at 17:00")]
    )
    genai_factory, _ = _make_fake_genai(session)

    await _bridge(hub_client, callbacks, _connector(_FakeHubWS([])), genai_factory).run_session(
        "live_err"
    )

    texts = [call.args[0].get("text", "") for call in hub_client.send_message.call_args_list]
    assert TOOL_FAILURE_ANSWER in texts
    assert not any("sqlite" in t for t in texts)
    [response] = session.tool_responses[0]["function_responses"]
    assert response.response == {"result": TOOL_FAILURE_ANSWER}


@pytest.mark.asyncio
async def test_goaway_resumes_on_a_new_connection_with_the_latest_handle() -> None:
    hangup = asyncio.Event()
    hub_ws = _FakeHubWS([], hangup)
    first = _FakeGeminiSession([_resumption("h1"), _resumption("h2"), _go_away()])
    second = _FakeGeminiSession(
        [_content(user="Still there?", assistant="Yes.", turn_complete=True)]
    )
    genai_factory, fake_live = _make_fake_genai(first, second)
    callbacks = _callbacks()
    bridge = _bridge(_hub_client(), callbacks, _connector(hub_ws), genai_factory)

    task = asyncio.create_task(bridge.run_session("live_long"))
    for _ in range(100):
        if callbacks.record_turns.await_count:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    handles = [cfg.session_resumption.handle for cfg in fake_live.configs[:2]]
    assert handles == [None, "h2"]
    assert all(
        cfg.context_window_compression.sliding_window is not None for cfg in fake_live.configs
    )
    # One `ready` for the phone, however many Gemini connections it took.
    assert hub_ws.json_types().count("ready") == 1
    callbacks.record_turns.assert_awaited_once_with([("Still there?", "Yes.")])
    callbacks.build_prompt.assert_awaited_once()


@pytest.mark.asyncio
async def test_same_call_id_after_a_phone_reconnect_resumes_without_rebuilding_the_prompt() -> None:
    first = _FakeGeminiSession([_resumption("h-call")])
    second = _FakeGeminiSession([])
    genai_factory, fake_live = _make_fake_genai(first, second)
    callbacks = _callbacks()
    bridge = _bridge(
        _hub_client(), callbacks, _connector(_FakeHubWS([]), _FakeHubWS([])), genai_factory
    )

    await bridge.run_session("live_a", voice="Charon", call_id="call_1")
    await bridge.run_session("live_b", voice="Charon", call_id="call_1")

    assert [cfg.session_resumption.handle for cfg in fake_live.configs] == [None, "h-call"]
    callbacks.build_prompt.assert_awaited_once()


@pytest.mark.asyncio
async def test_expired_or_new_call_id_starts_fresh() -> None:
    now = [0.0]
    first = _FakeGeminiSession([_resumption("h-old")])
    genai_factory, fake_live = _make_fake_genai(first, _FakeGeminiSession([]))
    callbacks = _callbacks()
    bridge = _bridge(
        _hub_client(),
        callbacks,
        _connector(_FakeHubWS([]), _FakeHubWS([])),
        genai_factory,
        clock=lambda: now[0],
    )

    await bridge.run_session("live_a", call_id="call_1")
    now[0] += 11 * 60
    await bridge.run_session("live_b", call_id="call_1")

    assert [cfg.session_resumption.handle for cfg in fake_live.configs] == [None, None]
    assert callbacks.build_prompt.await_count == 2


@pytest.mark.asyncio
async def test_bridge_4404_stale_session_is_harmless() -> None:
    @asynccontextmanager
    async def _fail_4404(url, additional_headers=None):
        raise ConnectionClosed(Close(WS_CLOSE_UNKNOWN_SESSION, "unknown_session"), None)
        yield  # pragma: no cover

    bridge = JarvisLiveBridge(
        _hub_client(), _callbacks(), api_key="test-key", ws_connector=_fail_4404
    )
    await bridge.run_session("live_stale")


@pytest.mark.asyncio
async def test_router_dispatches_live_session_immediately_with_call_id() -> None:
    started: list[tuple[str, str | None, str | None, str | None]] = []
    ready = asyncio.Event()

    async def _on_live(sid: str, voice: str | None, call_id: str | None, mode: str | None) -> None:
        started.append((sid, voice, call_id, mode))
        ready.set()

    router = JarvisAppInboundRouter(
        channel=SimpleNamespace(),
        client=SimpleNamespace(),
        on_message=AsyncMock(),
        confirmation_ui=SimpleNamespace(),
        on_live_session=_on_live,
    )
    router._dispatch_live_session(
        {
            "type": "live_session_requested",
            "session_id": "live_abc",
            "voice": "Charon",
            "call_id": "call_9",
            "mode": "pipeline",
        }
    )
    await asyncio.wait_for(ready.wait(), timeout=2.0)
    assert started == [("live_abc", "Charon", "call_9", "pipeline")]


@pytest.mark.asyncio
async def test_router_sends_typed_messages_into_an_active_call() -> None:
    on_typed = AsyncMock(return_value=True)
    router = JarvisAppInboundRouter(
        channel=SimpleNamespace(),
        client=SimpleNamespace(),
        on_message=AsyncMock(),
        confirmation_ui=SimpleNamespace(),
        on_live_typed=on_typed,
    )
    photo = {"id": "att_01HZX3K5V8Q2M4N6P7R9S0T1VW", "kind": "image", "mime_type": "image/jpeg"}
    pdf = {
        "id": "att_01HZX3K5V8Q2M4N6P7R9S0T1VX",
        "kind": "document",
        "mime_type": "application/pdf",
    }

    async def _route(text: str, attachments=(), reply=None) -> bool:
        update = {"reply_to_message": reply} if reply else {}
        return await router._route_to_live(update, {"attachments": list(attachments)}, text)

    assert await _route("Weather Friday?") is True
    assert await _route("And this?", [photo], {"text": "Lisbon trip"}) is True
    assert on_typed.await_args_list[0].args == ("Weather Friday?", [], None)
    assert on_typed.await_args_list[1].args == (
        "And this?",
        ["att_01HZX3K5V8Q2M4N6P7R9S0T1VW"],
        "Lisbon trip",
    )
    # Commands and files the call cannot take stay on the text path.
    assert await _route("/tz Lisbon") is False
    assert await _route("Read this", [pdf]) is False
    assert on_typed.await_count == 2
    # No call to take it: the router runs the text turn.
    on_typed.return_value = False
    assert await _route("Still there?") is False


@pytest.mark.asyncio
async def test_typed_message_is_answered_in_the_call_without_reposting_it() -> None:
    hangup = asyncio.Event()
    hub_client = _hub_client()
    callbacks = _callbacks()
    session = _FakeGeminiSession([])
    genai_factory, _ = _make_fake_genai(session)
    bridge = _bridge(hub_client, callbacks, _connector(_FakeHubWS([], hangup)), genai_factory)

    assert await bridge.inject_typed("Weather Friday?", [], None) is False  # no call yet
    task = asyncio.create_task(bridge.run_session("live_typed"))
    for _ in range(50):
        if bridge.is_active and bridge._active._gemini is not None:
            break
        await asyncio.sleep(0.01)
    assert await bridge.inject_typed("Weather Friday?", [], None) is True
    session._responses.append(_content(assistant="Sunny, 22.", turn_complete=True))
    for _ in range(50):
        if callbacks.record_turns.await_count:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    [content] = session.client_contents
    assert content["turns"][0].parts[-1].text.endswith("Weather Friday?")
    # Roi's message is already on the timeline; only the answer is posted.
    posted = [call.args[0] for call in hub_client.send_message.call_args_list]
    assert posted == [{"role": "assistant", "meta": {"source": "live"}, "text": "Sunny, 22."}]
    callbacks.record_turns.assert_awaited_once_with([("Weather Friday?", "Sunny, 22.")])


def test_build_live_system_prompt_excludes_skills_and_flush_writes_pairs(monkeypatch) -> None:
    import agent as agent_mod
    import live_session

    prompt = live_session.build_live_system_prompt()
    assert "--- Live Voice Mode ---" in prompt
    assert "activate_skill" not in prompt
    # What Jarvis can do comes from the skills, in plain words with no skill names to imitate.
    assert "--- What ask_jarvis can do ---" in prompt
    assert "the family cookbook" in prompt
    assert "google_health" not in prompt
    assert "without asking `ask_jarvis` first" in prompt

    captured: list[tuple[dict, dict, str]] = []

    def _fake_update_state(cfg, values, as_node=None):
        captured.append((cfg, values, as_node))

    monkeypatch.setattr(agent_mod.agent_executor, "update_state", _fake_update_state)
    monkeypatch.setattr(live_session.episodes_record, "turn_input", lambda **kw: None)
    monkeypatch.setattr(live_session.episodes_record, "turn_steps", lambda **kw: None)

    count = live_session.flush_live_turns(
        "owner",
        [("Hey Jarvis", "Hey Roi"), ("", "ignored")],
        channel="jarvis-app",
    )
    assert count == 1
    assert len(captured) == 1
    cfg, values, as_node = captured[0]
    assert cfg == {"configurable": {"thread_id": "owner"}}
    assert as_node == "llm"
    msgs = values["messages"]
    assert len(msgs) == 2
    assert isinstance(msgs[0], HumanMessage)
    assert isinstance(msgs[1], AIMessage)
    assert "Hey Jarvis" in msgs[0].content
    assert msgs[1].content == "Hey Roi"


@pytest.mark.asyncio
async def test_proactive_reminder_mid_sentence_keeps_the_owners_turn() -> None:
    hangup = asyncio.Event()
    hub_ws = _FakeHubWS([], hangup)
    session = _FakeGeminiSession([_content(user="So about the trip")])
    genai_factory, _ = _make_fake_genai(session)
    callbacks = _callbacks()
    bridge = _bridge(_hub_client(), callbacks, _connector(hub_ws), genai_factory)

    assert await bridge.inject_proactive("Meeting in 10 min", event="reminder") is False
    task = asyncio.create_task(bridge.run_session("live_pro"))
    for _ in range(50):
        if session.realtime_inputs or bridge.is_active and not session._responses:
            break
        await asyncio.sleep(0.01)
    await asyncio.sleep(0.05)

    assert await bridge.inject_proactive("Meeting in 10 min", event="reminder") is True
    # The owner's sentence completes after the reminder was spoken into the call.
    session._responses.append(
        _content(assistant="Sure — and your meeting is in 10.", turn_complete=True)
    )
    for _ in range(50):
        if callbacks.record_turns.await_count:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    assert session.client_contents, "reminder reached Gemini"
    callbacks.record_turns.assert_awaited_once_with(
        [("So about the trip", "Sure — and your meeting is in 10.")]
    )


@pytest.mark.asyncio
async def test_channel_proactive_hook_is_error_safe() -> None:
    from gateway.channels.jarvis_app.channel import JarvisAppChannel

    hub_client = _hub_client()

    async def _boom(text: str, event: str | None) -> None:
        raise RuntimeError("ws dropped")

    channel = JarvisAppChannel(hub_client, "owner", on_proactive_send=_boom)
    await channel.send_to_owner("Take out trash", event="reminder")
    await channel.send("owner", "Logged Test Form")
    await asyncio.sleep(0)  # let fire-and-forget tasks run
    assert hub_client.send_message.await_count == 2


def test_build_live_config_sets_vad_resumption_and_serializes_for_mldev():
    from google.genai import _live_converters, types

    from gateway.channels.jarvis_app.live import _build_live_config

    cfg = _build_live_config("You are Jarvis", "Charon", resume_handle="h-7")
    aad = cfg.realtime_input_config.automatic_activity_detection
    assert aad.start_of_speech_sensitivity == types.StartSensitivity.START_SENSITIVITY_LOW
    assert aad.prefix_padding_ms == 300
    assert aad.silence_duration_ms is None
    assert cfg.session_resumption.handle == "h-7"

    # Guard against Vertex-only fields (e.g. AudioTranscriptionConfig.language_codes) that break Gemini Developer API.
    parent: dict = {}
    _live_converters._LiveConnectConfig_to_mldev(None, cfg, parent)
    setup = parent.get("setup", parent)
    assert "realtimeInputConfig" in setup
    assert "inputAudioTranscription" in setup
    assert "sessionResumption" in setup
    assert "contextWindowCompression" in setup


@pytest.mark.asyncio
async def test_rotation_seam_resumes_like_goaway(monkeypatch) -> None:
    monkeypatch.setenv("JARVIS_LIVE_ROTATE_AFTER_S", "5")
    now = [0.0]
    hangup = asyncio.Event()
    first = _FakeGeminiSession([_resumption("h-r")])
    second = _FakeGeminiSession([])
    genai_factory, fake_live = _make_fake_genai(first, second)
    bridge = _bridge(
        _hub_client(),
        _callbacks(),
        _connector(_FakeHubWS([], hangup)),
        genai_factory,
        clock=lambda: now[0],
    )
    task = asyncio.create_task(bridge.run_session("live_rot"))
    await asyncio.sleep(0.05)
    now[0] += 6
    first._responses.append(_content(user="tick"))
    for _ in range(100):
        if len(fake_live.configs) >= 2:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task
    assert fake_live.configs[1].session_resumption.handle == "h-r"


@pytest.mark.asyncio
async def test_ws_image_attachment_rejects_path_traversal() -> None:
    hub_client = _hub_client(download_attachment=AsyncMock(return_value=b"\xff\xd8\xffjpeg"))
    hub_ws = _FakeHubWS(
        [json.dumps({"type": "image_attachment", "attachment_id": "../../other/secret"})]
    )
    session = _FakeGeminiSession([])
    genai_factory, _ = _make_fake_genai(session)

    await _bridge(hub_client, _callbacks(), _connector(hub_ws), genai_factory).run_session(
        "live_tr"
    )
    hub_client.download_attachment.assert_not_awaited()


@pytest.mark.asyncio
async def test_immediate_post_connect_drop_stops_at_max_reconnects(monkeypatch) -> None:
    from gateway.live import gemini as gemini_mod

    monkeypatch.setattr(asyncio, "sleep", AsyncMock())

    class _DroppingSession(_FakeGeminiSession):
        async def receive(self):
            raise RuntimeError("session expired immediately")
            yield  # pragma: no cover

    first = _FakeGeminiSession([_resumption("h-drop")])
    # After first connection gets a handle and raises, 3 immediate post-connect drops must stop.
    s2, s3, s4 = _DroppingSession([]), _DroppingSession([]), _DroppingSession([])
    genai_factory, fake_live = _make_fake_genai(first, s2, s3, s4)

    async def _first_receive_then_drop():
        yield _resumption("h-drop")
        raise RuntimeError("mid-call drop")

    first.receive = _first_receive_then_drop  # type: ignore[method-assign]
    hangup = asyncio.Event()
    await _bridge(
        _hub_client(), _callbacks(), _connector(_FakeHubWS([], hangup)), genai_factory
    ).run_session("live_drop")
    # 1 initial healthy session + 2 immediate failures (total 3 consecutive failures -> stop).
    assert len(fake_live.configs) == 3
    assert gemini_mod._MAX_GEMINI_RECONNECTS == 3


@pytest.mark.asyncio
async def test_concurrent_deliver_undelivered_sends_once_without_error() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
    )

    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=_callbacks(),
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon", undelivered=["Answer A"]),
    )
    call._gemini = session
    await asyncio.gather(call._deliver_undelivered(), call._deliver_undelivered())
    assert len(session.client_contents) == 1
    assert call.memory.undelivered == []


def test_parse_rotate_after_handles_invalid_and_non_positive() -> None:
    from gateway.channels.jarvis_app.live import _parse_rotate_after

    assert _parse_rotate_after("") is None
    assert _parse_rotate_after("not-a-number") is None
    assert _parse_rotate_after("0") is None
    assert _parse_rotate_after("-5") is None
    assert _parse_rotate_after("nan") is None
    assert _parse_rotate_after("inf") is None
    assert _parse_rotate_after("60") == 60.0


@pytest.mark.asyncio
async def test_inject_typed_photo_only_returns_false_when_download_fails() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        make_hub_attachment_fetcher,
    )

    hub_client = _hub_client(download_attachment=AsyncMock(return_value=b"not-an-image"))
    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=_callbacks(),
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon"),
        fetch_attachment=make_hub_attachment_fetcher(hub_client),
    )
    call._gemini = session
    ok = await call.inject_typed("", ["att_01HZX3K5V8Q2M4N6P7R9S0T1VW"], None)
    assert ok is False
    assert session.client_contents == []
    assert call._turn.typed is False


@pytest.mark.asyncio
async def test_unexpected_script_hallucination_is_dropped_from_subtitles_and_memory() -> None:
    from gateway.channels.jarvis_app.live import _has_unexpected_script

    assert _has_unexpected_script("帮我弄一下 Facebook 账号。")
    assert _has_unexpected_script("마법처럼 기발한 곡")
    assert not _has_unexpected_script("היי ג'רוויס, check my Arbox")
    assert not _has_unexpected_script("Hola Jarvis, ¿cómo estás?")

    posted: list[dict] = []
    hub_client = _hub_client(send_message=AsyncMock(side_effect=posted.append))
    callbacks = _callbacks()
    hub_ws = _FakeHubWS([])
    session = _FakeGeminiSession(
        [
            _content(
                user="帮我弄一下 Facebook 账号。",
                assistant="I can help with that.",
                turn_complete=True,
            )
        ]
    )
    genai_factory, _ = _make_fake_genai(session)

    await _bridge(hub_client, callbacks, _connector(hub_ws), genai_factory).run_session("live_cjk")
    assert posted == []
    callbacks.record_turns.assert_not_awaited()
    assert not any(
        isinstance(m, str) and '"role": "user"' in m and "Facebook" in m for m in hub_ws.sent
    )


@pytest.mark.asyncio
async def test_live_photo_saved_once_and_passed_to_same_turn_ask_jarvis() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        make_hub_attachment_fetcher,
        make_hub_timeline_poster,
    )

    att_id = "att_01HZX3K5V8Q2M4N6P7R9S0T1VW"
    raw_jpeg = b"\xff\xd8\xffjpeg-raw-bytes"
    hub_client = _hub_client(download_attachment=AsyncMock(return_value=raw_jpeg))
    save_attachment = AsyncMock(
        return_value=(
            "file:01TESTFILE0000000000000001",
            "[file:01TESTFILE0000000000000001 · image · 18 B]",
        )
    )
    run_turn = AsyncMock(return_value="That is Severance.")
    callbacks = _callbacks(run_turn=run_turn, save_attachment=save_attachment)
    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=callbacks,
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon"),
        on_timeline=make_hub_timeline_poster(hub_client),
        fetch_attachment=make_hub_attachment_fetcher(hub_client),
    )
    call._gemini = session

    await call._on_client_json(json.dumps({"type": "image_attachment", "attachment_id": att_id}))
    save_attachment.assert_awaited_once_with(raw_jpeg, "image/jpeg", att_id)
    assert (
        "file:01TESTFILE0000000000000001" in session.client_contents[0]["turns"][0].parts[-1].text
    )

    call._turn.user = "What show is this?"
    call._on_tool_call(_tool_call("Identify the TV show in this photo").tool_call)
    await asyncio.gather(*list(call._tools))
    await call.recorder.close()

    run_turn.assert_awaited_once_with(
        "Identify the TV show in this photo",
        "What show is this?",
        ["file:01TESTFILE0000000000000001"],
    )


@pytest.mark.asyncio
async def test_silent_live_photo_records_file_marker_before_followup_ask_jarvis() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        make_hub_attachment_fetcher,
        make_hub_timeline_poster,
    )

    att_id = "att_01HZX3K5V8Q2M4N6P7R9S0T1VW"
    marker = "[file:01TESTFILE0000000000000002 · image · 18 B]"
    events: list[str] = []
    posted: list[dict] = []
    hub_client = _hub_client(
        download_attachment=AsyncMock(return_value=b"\xff\xd8\xffjpeg"),
        send_message=AsyncMock(side_effect=posted.append),
    )

    async def _record(turns):
        events.append(f"record:{turns[0][0]}->{turns[0][1]}")
        return 1

    async def _run_turn(request: str, spoken: str, file_ids: list[str]) -> str:
        events.append(f"run:{request}|{file_ids}")
        return "That's Severance."

    callbacks = _callbacks(
        run_turn=_run_turn,
        record_turns=_record,
        save_attachment=AsyncMock(return_value=("file:01TESTFILE0000000000000002", marker)),
    )
    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=callbacks,
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon"),
        on_timeline=make_hub_timeline_poster(hub_client),
        fetch_attachment=make_hub_attachment_fetcher(hub_client),
    )
    call._gemini = session

    # Turn 1: Roi shares a photo silently; Gemini acknowledges it in voice.
    await call._on_client_json(json.dumps({"type": "image_attachment", "attachment_id": att_id}))
    await call._on_server_content(
        _content(assistant="Got it, I see a TV screen.", turn_complete=True).server_content
    )

    # Turn 2: Roi asks a follow-up that triggers ask_jarvis.
    call._turn.user = "What show?"
    call._on_tool_call(_tool_call("What show is in the photo Roi just shared?").tool_call)
    await asyncio.gather(*list(call._tools))
    await call.recorder.close()

    # The photo turn's [file:…] marker was flushed into Jarvis's thread BEFORE ask_jarvis ran.
    assert events == [
        f"record:{marker}->Got it, I see a TV screen.",
        "run:What show is in the photo Roi just shared?|[]",
    ]
    # Hub timeline carries attachment_ids cleanly without raw [file:…] marker text.
    assert posted[0] == {"role": "user", "meta": {"source": "live"}, "attachment_ids": [att_id]}


@pytest.mark.asyncio
async def test_typed_photo_during_live_call_saves_to_file_store_and_records_marker() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        make_hub_attachment_fetcher,
        make_hub_timeline_poster,
    )

    att_id = "att_01HZX3K5V8Q2M4N6P7R9S0T1VW"
    marker = "[file:01TESTFILE0000000000000003 · image · 18 B]"
    hub_client = _hub_client(download_attachment=AsyncMock(return_value=b"\xff\xd8\xffjpeg"))
    save_attachment = AsyncMock(return_value=("file:01TESTFILE0000000000000003", marker))
    callbacks = _callbacks(save_attachment=save_attachment)
    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=callbacks,
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon"),
        on_timeline=make_hub_timeline_poster(hub_client),
        fetch_attachment=make_hub_attachment_fetcher(hub_client),
    )
    call._gemini = session

    assert await call.inject_typed("", [att_id], None) is True
    save_attachment.assert_awaited_once()
    await call._on_server_content(
        _content(assistant="Nice photo!", turn_complete=True).server_content
    )
    await call.recorder.close()

    callbacks.record_turns.assert_awaited_once_with([(marker, "Nice photo!")])
    # Typed photo is already on Hub timeline; only the spoken reply is posted.
    posted = [c.args[0] for c in hub_client.send_message.call_args_list]
    assert posted == [{"role": "assistant", "meta": {"source": "live"}, "text": "Nice photo!"}]


@pytest.mark.asyncio
async def test_main_live_attachment_callbacks_save_idempotently_and_pass_records(
    monkeypatch,
) -> None:
    import main as main_mod
    from files import store as file_store

    fake_record = file_store.FileRecord(
        id="file:01TESTFILE0000000000000009",
        hash="abc",
        kind="image",
        mime_type="image/jpeg",
        size=1024,
        filename=None,
        caption=None,
        source="jarvis-app",
    )
    saved_by_origin: dict[tuple[str, str], file_store.FileRecord] = {}
    kicked = 0

    def _get_by_origin(ch: str, oid: str):
        return saved_by_origin.get((ch, oid))

    def _save_attachments(atts, **_kw):
        saved_by_origin[(atts[0]["source"], atts[0]["origin_id"])] = fake_record
        return [fake_record], []

    def _kick():
        nonlocal kicked
        kicked += 1

    captured_kwargs: dict = {}

    async def _fake_run_owner_turn(user_text, thread_id, **kw):
        captured_kwargs["user_text"] = user_text
        captured_kwargs["files"] = kw.get("files")
        captured_kwargs["source"] = kw.get("source")
        return "Severance."

    monkeypatch.setattr(main_mod.file_store, "get_by_origin", _get_by_origin)
    monkeypatch.setattr(
        main_mod.file_store, "get", lambda fid: fake_record if fid == fake_record.id else None
    )
    monkeypatch.setattr(main_mod.file_attachments, "save_attachments", _save_attachments)
    monkeypatch.setattr(main_mod.file_worker, "kick", _kick)
    monkeypatch.setattr(main_mod, "run_owner_turn", _fake_run_owner_turn)

    first = await main_mod._save_live_attachment(b"\xff\xd8\xffjpeg", "image/jpeg", "att_01X")
    second = await main_mod._save_live_attachment(b"\xff\xd8\xffjpeg", "image/jpeg", "att_01X")
    assert first == (fake_record.id, fake_record.marker())
    assert second == first
    assert kicked == 2

    ans = await main_mod._run_live_owner_turn("What show?", "What show?", [fake_record.id])
    assert ans == "Severance."
    assert captured_kwargs["files"] == [fake_record]
    assert captured_kwargs["source"] == "live"


@pytest.mark.asyncio
async def test_silent_tool_call_without_preamble_still_posts_spoken_answer() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        make_hub_timeline_poster,
    )

    hub_client = _hub_client()
    callbacks = _callbacks(run_turn=AsyncMock(return_value="Full markdown answer."))
    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=callbacks,
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon"),
        on_timeline=make_hub_timeline_poster(hub_client),
    )
    call._gemini = session

    call._turn.user = "Any leaks before?"
    call._on_tool_call(_tool_call("Check past leaks").tool_call)
    await asyncio.gather(*list(call._tools))
    # No preamble turn_complete happened before FunctionResponse arrived.
    await call._on_server_content(
        _content(
            assistant="Nothing earlier — only tonight's photo.", turn_complete=True
        ).server_content
    )
    await call._finish()

    posted = [c.args[0] for c in hub_client.send_message.call_args_list]
    assert posted == [
        {"role": "user", "meta": {"source": "live"}, "text": "Any leaks before?"},
        {
            "role": "assistant",
            "meta": {"source": "live"},
            "text": "Nothing earlier — only tonight's photo.",
        },
    ]
    callbacks.record_turns.assert_not_awaited()


@pytest.mark.asyncio
async def test_idle_proactive_voicing_is_not_reposted_while_tool_answer_is() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        make_hub_timeline_poster,
    )

    hub_client = _hub_client()
    callbacks = _callbacks(run_turn=AsyncMock(return_value="Raw tool output."))
    session = _FakeGeminiSession([])
    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=callbacks,
        genai_client=SimpleNamespace(),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="p", voice="Charon"),
        on_timeline=make_hub_timeline_poster(hub_client),
    )
    call._gemini = session

    # Proactive reminder voiced while idle: already on Hub, must not double-post.
    assert await call.inject_proactive("Meeting in 10 min", event="reminder") is True
    await call._on_server_content(
        _content(
            assistant="Quick heads up, meeting in 10 minutes.", turn_complete=True
        ).server_content
    )
    # Subsequent tool call whose answer is voiced: spoken reply posts once.
    call._turn.user = "Check calendar"
    call._on_tool_call(_tool_call("Check calendar").tool_call)
    await asyncio.gather(*list(call._tools))
    await call._on_server_content(
        _content(assistant="You're free after four.", turn_complete=True).server_content
    )
    await call._finish()

    posted = [c.args[0] for c in hub_client.send_message.call_args_list]
    assert posted == [
        {"role": "user", "meta": {"source": "live"}, "text": "Check calendar"},
        {"role": "assistant", "meta": {"source": "live"}, "text": "You're free after four."},
    ]


@pytest.mark.asyncio
async def test_tool_answer_after_swap_posts_spoken_reply_when_voiced_on_new_connection() -> None:
    hangup = asyncio.Event()
    hub_client = _hub_client()
    hub_ws = _FakeHubWS([], hangup)
    first = _FakeGeminiSession([_resumption("h1"), _tool_call("Weather Friday"), _go_away()])
    second = _FakeGeminiSession([])
    genai_factory, _ = _make_fake_genai(first, second)

    async def _slow_turn(request: str, spoken: str, file_ids: list[str]) -> str:
        await asyncio.sleep(0.1)
        return "Friday: 22C, clear skies, wind 10 km/h."

    bridge = _bridge(hub_client, _callbacks(run_turn=_slow_turn), _connector(hub_ws), genai_factory)
    task = asyncio.create_task(bridge.run_session("live_swap_spoken"))
    for _ in range(100):
        if second.client_contents:
            break
        await asyncio.sleep(0.01)
    assert second.client_contents
    second._responses.append(
        _content(assistant="Friday looks sunny and around twenty-two.", turn_complete=True)
    )
    for _ in range(100):
        if hub_client.send_message.await_count >= 1:
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    posted = [c.args[0] for c in hub_client.send_message.call_args_list]
    assert posted == [
        {
            "role": "assistant",
            "meta": {"source": "live"},
            "text": "Friday looks sunny and around twenty-two.",
        }
    ]


@pytest.mark.asyncio
async def test_mood_reaches_the_phone_before_its_reply_ends() -> None:
    hangup = asyncio.Event()
    hub_ws = _FakeHubWS([], hangup)
    session = _FakeGeminiSession(
        [_content(user="Is my flight on time?", assistant="I'm sorry, it was cancelled.")]
    )
    genai_factory, _ = _make_fake_genai(session)
    answer = SimpleNamespace(choice="concerned", confidence=0.95)
    genai_factory("").aio.decisions = SimpleNamespace(
        create=AsyncMock(return_value=SimpleNamespace(answers={"mood": answer}))
    )
    bridge = _bridge(_hub_client(), _callbacks(), _connector(hub_ws), genai_factory)

    task = asyncio.create_task(bridge.run_session("live_mood"))
    for _ in range(100):
        if "mood" in hub_ws.json_types():
            break
        await asyncio.sleep(0.01)
    session._responses.append(_content(turn_complete=True))
    for _ in range(100):
        if "turn_complete" in hub_ws.json_types():
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    assert json.dumps({"type": "mood", "mood": "concerned"}) in hub_ws.sent
    types_sent = hub_ws.json_types()
    assert types_sent.index("mood") < types_sent.index("turn_complete")


def test_voice_prompt_split_keeps_shared_free_of_ask_jarvis_and_gemini_includes_both() -> None:
    import live_session

    shared = live_session.load_voice_prompt()
    assert "--- Live Voice Mode ---" in shared
    assert "never read markdown" in shared
    assert "English and Hebrew" in shared
    assert "ask_jarvis" not in shared

    full = live_session.build_live_system_prompt()
    assert shared in full
    assert "You have one NON_BLOCKING tool: `ask_jarvis(request)`" in full


@pytest.mark.asyncio
async def test_gemini_live_call_conforms_to_live_engine_protocol() -> None:
    from gateway.channels.jarvis_app.live import (
        CallMemory,
        GeminiLiveCall,
        HubLiveTransport,
        LiveEngine,
    )

    call = GeminiLiveCall(
        transport=HubLiveTransport(_FakeHubWS([])),
        callbacks=_callbacks(),
        genai_client=SimpleNamespace(aio=SimpleNamespace(live=SimpleNamespace())),
        model="gemini-4-live",
        memory=CallMemory(system_prompt="sys", voice="Charon"),
    )
    try:
        assert isinstance(call, LiveEngine)
    finally:
        await call.recorder.close()


@pytest.mark.asyncio
async def test_bridge_dispatches_to_custom_live_engine_and_forwards_injections() -> None:
    from gateway.channels.jarvis_app.live import LiveEngine, LiveEngineContext

    started = asyncio.Event()
    finish = asyncio.Event()
    captured: dict[str, object] = {}

    class _FakeEngine:
        def __init__(self, ctx: LiveEngineContext) -> None:
            self.ctx = ctx
            self.closed = asyncio.Event()
            self.proactive: list[tuple[str, str | None]] = []
            self.typed: list[tuple[str, list[str], str | None]] = []

        async def run(self) -> None:
            started.set()
            await finish.wait()
            self.closed.set()

        async def inject_proactive(self, text: str, *, event: str | None = None) -> bool:
            self.proactive.append((text, event))
            return True

        async def inject_typed(self, text: str, image_ids: list[str], quoted: str | None) -> bool:
            self.typed.append((text, image_ids, quoted))
            return True

    async def _factory(ctx: LiveEngineContext) -> LiveEngine:
        eng = _FakeEngine(ctx)
        captured["engine"] = eng
        return eng

    bridge = JarvisLiveBridge(
        _hub_client(),
        _callbacks(),
        api_key="",  # custom engine does not require GOOGLE_API_KEY
        ws_connector=_connector(_FakeHubWS([])),
        engines={"custom": _factory},
    )
    assert "custom" in bridge.supported_modes

    task = asyncio.create_task(
        bridge.run_session("live_custom", voice="Puck", call_id="call_c1", mode="custom")
    )
    await asyncio.wait_for(started.wait(), timeout=2.0)
    assert bridge.is_active
    assert await bridge.inject_proactive("Timer done", event="reminder") is True
    assert await bridge.inject_typed("Hello", ["att_1"], "Quote") is True

    finish.set()
    await task
    assert not bridge.is_active

    eng = captured["engine"]
    assert isinstance(eng, _FakeEngine)
    assert isinstance(eng, LiveEngine)
    assert eng.ctx.voice == "Puck"
    assert eng.ctx.call_id == "call_c1"
    assert eng.ctx.mode == "custom"
    assert eng.proactive == [("Timer done", "reminder")]
    assert eng.typed == [("Hello", ["att_1"], "Quote")]


@pytest.mark.asyncio
async def test_bridge_unknown_mode_falls_back_to_gemini_live() -> None:
    hangup = asyncio.Event()
    hub_ws = _FakeHubWS([], hangup)
    session = _FakeGeminiSession([])
    genai_factory, fake_live = _make_fake_genai(session)
    bridge = _bridge(_hub_client(), _callbacks(), _connector(hub_ws), genai_factory)

    task = asyncio.create_task(bridge.run_session("live_fb", mode="unknown_future_mode"))
    for _ in range(50):
        if "ready" in hub_ws.json_types():
            break
        await asyncio.sleep(0.01)
    hangup.set()
    await task

    assert len(fake_live.configs) == 1
    assert "ready" in hub_ws.json_types()


@pytest.mark.asyncio
async def test_bridge_aborts_gemini_live_without_api_key_and_resets_call_memory_on_mode_change() -> (
    None
):
    ws_called = False

    @asynccontextmanager
    async def _never_connect(_url, additional_headers=None):
        nonlocal ws_called
        ws_called = True
        yield _FakeHubWS([])

    bridge = JarvisLiveBridge(_hub_client(), _callbacks(), api_key="", ws_connector=_never_connect)
    await bridge.run_session("live_nokey", mode="gemini_live")
    assert ws_called is False

    mem1 = await bridge._memory_for("call_switch", "Charon", mode="gemini_live")
    mem1.resume_handle = "handle_old"
    mem2 = await bridge._memory_for("call_switch", "Charon", mode="custom")
    assert mem2 is not mem1
    assert mem2.mode == "custom"
    assert mem2.resume_handle is None
