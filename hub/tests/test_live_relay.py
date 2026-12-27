"""Tests for Hub Live Mode WebSocket relay, auth, and unified timeline writes."""

from __future__ import annotations

import threading

import pytest
from fastapi.testclient import TestClient
from starlette.testclient import WebSocketDenialResponse
from starlette.websockets import WebSocketDisconnect

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth.passwords import hash_password
from jarvis_app_backend.auth.tokens import hash_token, new_device_token
from jarvis_app_backend.config import load_config
from jarvis_app_backend.live.relay import (
    WS_CLOSE_AGENT_UNAVAILABLE,
    WS_CLOSE_MESSAGE_TOO_BIG,
    WS_CLOSE_REPLACED,
    WS_CLOSE_UNKNOWN_SESSION,
    LiveRelay,
    sanitize_call_id,
    sanitize_mode,
    sanitize_voice,
)
from jarvis_app_backend.push.db import upsert_registration
from jarvis_app_backend.push.sender import PushResult

AGENT_TOKEN = "test-live-agent-token-0123456789abcdef"


def _seed_device(config_path) -> tuple[str, str]:
    """Create a user + active device token in the test DB and return (device_id, token)."""
    cfg = load_config()
    db.init_db(cfg.db_path)
    token = new_device_token()
    conn = db.connect(cfg.db_path)
    try:
        with db.transaction(conn):
            auth_db.create_user(conn, "roi", hash_password("pass12345678"))
            device_id = auth_db.create_device(conn, "roi", hash_token(token), "Pixel")
        return device_id, token
    finally:
        conn.close()


@pytest.fixture
def live_env(tmp_path, monkeypatch):
    cfg_file = tmp_path / "config.yaml"
    cfg_file.write_text(
        f"storage_dir: {tmp_path / 'storage'}\nagent_token: {AGENT_TOKEN}\n",
        encoding="utf-8",
    )
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(cfg_file))
    device_id, device_token = _seed_device(cfg_file)
    yield {"device_id": device_id, "device_token": device_token, "agent_token": AGENT_TOKEN}


class _RecordingPushSender:
    def __init__(self) -> None:
        self.calls: list[tuple[str, dict]] = []

    async def send(self, token: str, data: dict, *, high_priority: bool = True) -> PushResult:
        self.calls.append((token, data))
        return PushResult.OK


def test_sanitize_call_id() -> None:
    assert sanitize_call_id("c_0f9a8b7c6d5e4f30") == "c_0f9a8b7c6d5e4f30"
    assert sanitize_call_id(None) is None
    assert sanitize_call_id("short") is None
    assert sanitize_call_id("x" * 65) is None
    assert sanitize_call_id("call id with spaces") is None


def test_sanitize_voice() -> None:
    assert sanitize_voice("Charon") == "Charon"
    assert sanitize_voice("  Orus_1-a ") == "Orus_1-a"
    assert sanitize_voice("") is None
    assert sanitize_voice(None) is None
    assert sanitize_voice("bad voice!") is None
    assert sanitize_voice("a" * 33) is None


def test_sanitize_mode() -> None:
    assert sanitize_mode("gemini_live") == "gemini_live"
    assert sanitize_mode("  pipeline ") == "pipeline"
    assert sanitize_mode("") is None
    assert sanitize_mode(None) is None
    assert sanitize_mode("bad mode!") is None
    assert sanitize_mode("a" * 33) is None


def test_client_ws_enqueues_sanitized_mode_in_update(live_env) -> None:
    app.state.live_relay = LiveRelay(connect_timeout_s=0.1)
    with TestClient(app) as client:
        with client.websocket_connect(
            "/v1/live?voice=Charon&mode=pipeline",
            headers={"Authorization": f"Bearer {live_env['device_token']}"},
        ) as ws:
            with pytest.raises(WebSocketDisconnect):
                ws.receive_text()

        resp = client.get(
            "/bot/v1/updates",
            params={"offset": 0, "timeout": 0},
            headers={"Authorization": f"Bearer {live_env['agent_token']}"},
        )
        assert resp.status_code == 200
        updates = resp.json()
        assert len(updates) == 1
        assert updates[0]["type"] == "live_session_requested"
        assert updates[0]["voice"] == "Charon"
        assert updates[0]["mode"] == "pipeline"


def test_ws_auth_rejects_unauthorized_client_and_agent(live_env) -> None:
    with TestClient(app) as client:
        with pytest.raises(WebSocketDenialResponse) as exc_client:
            with client.websocket_connect("/v1/live"):
                pass
        assert exc_client.value.status_code == 401

        with pytest.raises(WebSocketDenialResponse) as exc_bad_device:
            with client.websocket_connect(
                "/v1/live", headers={"Authorization": "Bearer wrong-token"}
            ):
                pass
        assert exc_bad_device.value.status_code == 401

        with pytest.raises(WebSocketDenialResponse) as exc_agent:
            with client.websocket_connect(
                "/bot/v1/live/live_01J0000000000000000000000",
                headers={"Authorization": "Bearer wrong-agent"},
            ):
                pass
        assert exc_agent.value.status_code == 401


def test_bot_ws_rejects_unknown_session_id(live_env) -> None:
    with TestClient(app) as client:
        with pytest.raises(WebSocketDisconnect) as exc:
            with client.websocket_connect(
                "/bot/v1/live/live_01J0000000000000000000000",
                headers={"Authorization": f"Bearer {live_env['agent_token']}"},
            ) as ws:
                ws.receive_text()
        assert exc.value.code == WS_CLOSE_UNKNOWN_SESSION


def test_client_ws_times_out_when_agent_unavailable(live_env) -> None:
    app.state.live_relay = LiveRelay(connect_timeout_s=0.1)
    with TestClient(app) as client:
        with client.websocket_connect(
            "/v1/live?voice=Charon",
            headers={"Authorization": f"Bearer {live_env['device_token']}"},
        ) as ws:
            with pytest.raises(WebSocketDisconnect) as exc:
                ws.receive_text()
            assert exc.value.code == WS_CLOSE_AGENT_UNAVAILABLE


def test_full_duplex_relay_binary_and_text(live_env) -> None:
    device_headers = {"Authorization": f"Bearer {live_env['device_token']}"}
    agent_headers = {"Authorization": f"Bearer {live_env['agent_token']}"}

    received_by_agent: list[bytes | str] = []
    received_by_client: list[bytes | str] = []
    errors: list[BaseException] = []

    with TestClient(app) as client:

        def _agent_thread() -> None:
            try:
                resp = client.get(
                    "/bot/v1/updates",
                    params={"offset": 0, "timeout": 5},
                    headers=agent_headers,
                )
                assert resp.status_code == 200
                updates = resp.json()
                live_updates = [u for u in updates if u["type"] == "live_session_requested"]
                assert len(live_updates) == 1
                assert live_updates[0]["voice"] == "Charon"
                assert live_updates[0]["call_id"] == "c_0f9a8b7c6d5e4f30"
                session_id = live_updates[0]["session_id"]

                with client.websocket_connect(
                    f"/bot/v1/live/{session_id}", headers=agent_headers
                ) as agent_ws:
                    agent_ws.send_text('{"type":"ready"}')
                    received_by_agent.append(agent_ws.receive_bytes())
                    agent_ws.send_bytes(b"\x02\xaa\xbb\xcc")
                    received_by_agent.append(agent_ws.receive_text())
            except BaseException as exc:  # pragma: no cover - surfaced below
                errors.append(exc)

        t = threading.Thread(target=_agent_thread, daemon=True)
        t.start()

        with client.websocket_connect(
            "/v1/live?voice=Charon&call_id=c_0f9a8b7c6d5e4f30", headers=device_headers
        ) as c_ws:
            received_by_client.append(c_ws.receive_text())
            c_ws.send_bytes(b"\x01\x11\x22\x33")
            received_by_client.append(c_ws.receive_bytes())
            c_ws.send_text('{"type":"ping"}')

        t.join(timeout=5.0)
        assert not errors, f"agent thread failed: {errors[0]!r}"
        assert received_by_client == ['{"type":"ready"}', b"\x02\xaa\xbb\xcc"]
        assert received_by_agent == [b"\x01\x11\x22\x33", '{"type":"ping"}']


def test_new_client_evicts_prior_session(live_env) -> None:
    device_headers = {"Authorization": f"Bearer {live_env['device_token']}"}
    app.state.live_relay = LiveRelay(connect_timeout_s=5.0)

    with TestClient(app) as client:
        with client.websocket_connect("/v1/live", headers=device_headers) as first_ws:
            evicted = threading.Event()
            evict_code: list[int] = []

            def _wait_eviction() -> None:
                try:
                    first_ws.receive_text()
                except WebSocketDisconnect as exc:
                    evict_code.append(exc.code)
                finally:
                    evicted.set()

            t = threading.Thread(target=_wait_eviction, daemon=True)
            t.start()

            with client.websocket_connect("/v1/live", headers=device_headers):
                assert evicted.wait(timeout=3.0)
                assert evict_code == [WS_CLOSE_REPLACED]
            t.join(timeout=2.0)


def test_frame_size_cap_enforced(live_env) -> None:
    app.state.live_relay = LiveRelay(connect_timeout_s=5.0, max_frame_bytes=16)
    device_headers = {"Authorization": f"Bearer {live_env['device_token']}"}
    agent_headers = {"Authorization": f"Bearer {live_env['agent_token']}"}
    errors: list[BaseException] = []

    with TestClient(app) as client:

        def _agent_thread() -> None:
            try:
                resp = client.get(
                    "/bot/v1/updates",
                    params={"offset": 0, "timeout": 5},
                    headers=agent_headers,
                )
                session_id = resp.json()[0]["session_id"]
                with client.websocket_connect(
                    f"/bot/v1/live/{session_id}", headers=agent_headers
                ) as agent_ws:
                    with pytest.raises(WebSocketDisconnect):
                        agent_ws.receive_bytes()
            except BaseException as exc:  # pragma: no cover
                errors.append(exc)

        t = threading.Thread(target=_agent_thread, daemon=True)
        t.start()

        with client.websocket_connect("/v1/live", headers=device_headers) as c_ws:
            # Wait briefly for agent attach by sending oversized frame once ready
            c_ws.send_bytes(b"\x01" + b"x" * 32)
            with pytest.raises(WebSocketDisconnect) as exc:
                c_ws.receive_bytes()
            assert exc.value.code == WS_CLOSE_MESSAGE_TOO_BIG

        t.join(timeout=5.0)
        assert not errors, f"agent thread failed: {errors[0]!r}"


def test_evicting_active_paired_session_sends_4409_to_both_sides(live_env) -> None:
    app.state.live_relay = LiveRelay(connect_timeout_s=5.0)
    device_headers = {"Authorization": f"Bearer {live_env['device_token']}"}
    agent_headers = {"Authorization": f"Bearer {live_env['agent_token']}"}
    paired = threading.Event()
    agent_code: list[int] = []
    client_code: list[int] = []
    errors: list[BaseException] = []

    with TestClient(app) as client:

        def _agent_thread() -> None:
            try:
                resp = client.get(
                    "/bot/v1/updates",
                    params={"offset": 0, "timeout": 5},
                    headers=agent_headers,
                )
                session_id = resp.json()[0]["session_id"]
                with client.websocket_connect(
                    f"/bot/v1/live/{session_id}", headers=agent_headers
                ) as agent_ws:
                    agent_ws.send_text('{"type":"ready"}')
                    try:
                        agent_ws.receive_text()
                    except WebSocketDisconnect as exc:
                        agent_code.append(exc.code)
            except BaseException as exc:  # pragma: no cover
                errors.append(exc)

        t_agent = threading.Thread(target=_agent_thread, daemon=True)
        t_agent.start()

        with client.websocket_connect("/v1/live", headers=device_headers) as first_ws:
            assert first_ws.receive_text() == '{"type":"ready"}'
            paired.set()

            def _wait_first_client() -> None:
                try:
                    first_ws.receive_text()
                except WebSocketDisconnect as exc:
                    client_code.append(exc.code)

            t_client = threading.Thread(target=_wait_first_client, daemon=True)
            t_client.start()

            with client.websocket_connect("/v1/live", headers=device_headers):
                t_client.join(timeout=3.0)
                t_agent.join(timeout=3.0)

        assert not errors, f"agent thread failed: {errors[0]!r}"
        assert client_code == [WS_CLOSE_REPLACED]
        assert agent_code == [WS_CLOSE_REPLACED]


def test_text_frame_utf8_size_cap_enforced(live_env) -> None:
    app.state.live_relay = LiveRelay(connect_timeout_s=5.0, max_frame_bytes=16)
    device_headers = {"Authorization": f"Bearer {live_env['device_token']}"}
    agent_headers = {"Authorization": f"Bearer {live_env['agent_token']}"}
    errors: list[BaseException] = []

    with TestClient(app) as client:

        def _agent_thread() -> None:
            try:
                resp = client.get(
                    "/bot/v1/updates",
                    params={"offset": 0, "timeout": 5},
                    headers=agent_headers,
                )
                session_id = resp.json()[0]["session_id"]
                with client.websocket_connect(
                    f"/bot/v1/live/{session_id}", headers=agent_headers
                ) as agent_ws:
                    agent_ws.send_text("ok")
                    with pytest.raises(WebSocketDisconnect):
                        agent_ws.receive_text()
            except BaseException as exc:  # pragma: no cover
                errors.append(exc)

        t = threading.Thread(target=_agent_thread, daemon=True)
        t.start()

        with client.websocket_connect("/v1/live", headers=device_headers) as c_ws:
            assert c_ws.receive_text() == "ok"
            # 10 Hebrew chars = 20 UTF-8 bytes (> 16 byte cap even though len(str) <= 16).
            c_ws.send_text("שלוםעולם12")
            with pytest.raises(WebSocketDisconnect) as exc:
                c_ws.receive_text()
            assert exc.value.code == WS_CLOSE_MESSAGE_TOO_BIG

        t.join(timeout=5.0)
        assert not errors, f"agent thread failed: {errors[0]!r}"


def test_live_timeline_messages_attachments_and_push_suppression(live_env) -> None:
    device_headers = {"Authorization": f"Bearer {live_env['device_token']}"}
    agent_headers = {"Authorization": f"Bearer {live_env['agent_token']}"}
    sender = _RecordingPushSender()
    app.state.push_sender = sender

    # Register an FCM token so any un-suppressed push would be recorded.
    conn = db.connect(load_config().db_path)
    try:
        with db.transaction(conn):
            upsert_registration(conn, live_env["device_id"], "android", "fcm-token-test")
    finally:
        conn.close()

    with TestClient(app) as client:
        # 1. Device uploads a photo via POST /v1/attachments (no bot_updates)
        upload = client.post(
            "/v1/attachments",
            headers=device_headers,
            files={"file": ("menu.jpg", b"\xff\xd8\xff\xe0test-jpeg", "image/jpeg")},
        )
        assert upload.status_code == 201
        att_id = upload.json()["id"]

        # 2. Bot posts role="user", meta.source="live" linking device's attachment
        live_user = client.post(
            "/bot/v1/messages",
            headers=agent_headers,
            json={
                "role": "user",
                "text": "What is on this menu?",
                "attachment_ids": [att_id],
                "meta": {"source": "live"},
            },
        )
        assert live_user.status_code == 201
        body = live_user.json()
        assert body["role"] == "user"
        assert body["meta"]["source"] == "live"
        assert body["delivered_at"] is not None  # ✓✓ stamped immediately
        assert [a["id"] for a in body["attachments"]] == [att_id]

        # 3. Bot posts role="assistant", meta.source="live" -> no FCM push
        live_assistant = client.post(
            "/bot/v1/messages",
            headers=agent_headers,
            json={"text": "It lists pasta and salad.", "meta": {"source": "live"}},
        )
        assert live_assistant.status_code == 201
        assert live_assistant.json()["meta"]["source"] == "live"
        assert sender.calls == []

        # 4. Non-live bot message still refuses device-owned attachment
        refused = client.post(
            "/bot/v1/messages",
            headers=agent_headers,
            json={
                "text": "Should fail",
                "attachment_ids": [att_id],
                "meta": {"source": "agent"},
            },
        )
        assert refused.status_code == 422

        # 5. Assistant live message also refuses device-owned attachment
        upload2 = client.post(
            "/v1/attachments",
            headers=device_headers,
            files={"file": ("second.jpg", b"\xff\xd8\xff\xe0second", "image/jpeg")},
        )
        assert upload2.status_code == 201
        att_id_2 = upload2.json()["id"]
        refused_assistant_live = client.post(
            "/bot/v1/messages",
            headers=agent_headers,
            json={
                "role": "assistant",
                "text": "Should also fail",
                "attachment_ids": [att_id_2],
                "meta": {"source": "live"},
            },
        )
        assert refused_assistant_live.status_code == 422

        # 6. Re-linking an already-linked device attachment onto a new Live user message is refused
        refused_relink = client.post(
            "/bot/v1/messages",
            headers=agent_headers,
            json={
                "role": "user",
                "text": "Replay old attachment",
                "attachment_ids": [att_id],
                "meta": {"source": "live"},
            },
        )
        assert refused_relink.status_code == 422
