"""End-to-end integration tests: real agent gateway ↔ real hub FastAPI + SQLite.

Every test runs the real `agent/gateway/channels/jarvis_app/` stack (`HubClient`,
`JarvisAppChannel`, `JarvisAppInboundRouter`, `AppConfirmationUI`,
`InMemoryConfirmationStore`, `gateway/commands/`, `gateway/apps/`) against the
real `hub/jarvis_app_backend/` FastAPI application and SQLite database in-process.
Only the LLM call is stubbed.
"""

from __future__ import annotations

import asyncio
import io
import uuid

import pytest
from conftest import running_agent_stack, wait_for_messages
from gateway.blocks import Form, FormRow, NumberField, TextField
from jarvis_app_backend.app import app as hub_app
from jarvis_bot_contract import BOT_CONTRACT_VERSION
from PIL import Image


def _msg_payload(text: str, **extra) -> dict:
    return {
        "client_msg_id": str(uuid.uuid4()),
        "client_ts": "2026-11-28T12:00:00+00:00",
        "text": text,
        **extra,
    }


def _first_assistant(items: list[dict]) -> dict | None:
    return next((m for m in items if m["role"] == "assistant"), None)


def _png_bytes(width: int = 32, height: int = 24) -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (width, height), color=(20, 120, 220)).save(buf, format="PNG")
    return buf.getvalue()


@pytest.mark.asyncio
async def test_boot_declares_commands_and_apps_and_matches_contract(device_client):
    async with running_agent_stack():
        health = (await device_client.get("/v1/health")).json()
        assert health["bot_contract_version"] == BOT_CONTRACT_VERSION

        commands = (await device_client.get("/v1/commands")).json()
        command_names = {c["name"] for c in commands}
        assert "help" in command_names

        apps = (await device_client.get("/v1/apps")).json()
        app_namespaces = {a["ns"] for a in apps}
        assert "memory" in app_namespaces


@pytest.mark.asyncio
async def test_chat_message_roundtrip_delivers_ack_thinking_and_reply(device_client, monkeypatch):
    published: list[dict] = []
    monkeypatch.setattr(hub_app.state.event_hub, "publish", published.append)

    async def slow_llm(inbound):
        await asyncio.sleep(0.15)
        return f"Echo from agent: {inbound.user_text}"

    async with running_agent_stack(llm_stub=slow_llm) as stack:
        sent = (await device_client.post("/v1/messages", json=_msg_payload("hello hub"))).json()

        # Re-poll acks the message (stamps delivered_at -> ✓✓) before/during the turn
        acked = await wait_for_messages(
            device_client,
            lambda items: next(
                (m for m in items if m["id"] == sent["id"] and m["delivered_at"]), None
            ),
        )
        assert acked["delivered_at"] is not None

        reply = await wait_for_messages(device_client, _first_assistant)
        assert reply["text"] == "Echo from agent: hello hub"
        assert len(stack.received_inbounds) == 1
        assert stack.received_inbounds[0].user_text == "hello hub"

    event_types = [e.get("type") for e in published]
    assert "agent_thinking" in event_types
    assert "message_updated" in event_types
    assert "message_created" in event_types


@pytest.mark.asyncio
async def test_reply_quote_reaches_agent_inbound_reply_context(device_client):
    async with running_agent_stack() as stack:
        first_bot_msg = await stack.hub_client.send_message({"text": "Pick option A or B"})

        r = await device_client.post(
            "/v1/messages",
            json=_msg_payload("Option A please", reply_to=first_bot_msg["id"]),
        )
        assert r.status_code == 201, r.text

        await wait_for_messages(
            device_client,
            lambda items: next(
                (m for m in items if m["role"] == "assistant" and m["id"] != first_bot_msg["id"]),
                None,
            ),
        )

        assert len(stack.received_inbounds) == 1
        reply_ctx = stack.received_inbounds[0].reply_to
        assert reply_ctx is not None
        assert reply_ctx.role == "assistant"
        assert reply_ctx.text == "Pick option A or B"


@pytest.mark.asyncio
async def test_slash_help_runs_real_command_router_without_calling_llm(device_client):
    llm_called = False

    async def fail_if_called(inbound):
        nonlocal llm_called
        llm_called = True
        return "should not run"

    async with running_agent_stack(llm_stub=fail_if_called):
        r = await device_client.post("/v1/messages", json=_msg_payload("/help"))
        assert r.status_code == 201

        reply = await wait_for_messages(device_client, _first_assistant)
        assert "/help" in reply["text"]
        assert llm_called is False


@pytest.mark.asyncio
async def test_confirmation_block_confirm_executes_action_and_patches_state(device_client):
    executed = False

    async def do_delete() -> str:
        nonlocal executed
        executed = True
        return "Deleted item 42."

    async with running_agent_stack() as stack:
        status = stack.confirmation_store.request_confirmation_sync(
            description="Delete item 42?",
            action_fn=do_delete,
            result_ok_text="Deleted item 42.",
        )
        assert "Awaiting your approval" in status

        prompt_msg = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["role"] == "assistant"
                    and m.get("blocks")
                    and m["blocks"][0]["kind"] == "confirmation"
                ),
                None,
            ),
        )
        assert prompt_msg["blocks"][0]["state"] is None

        tap = await device_client.post(
            "/v1/actions",
            json={"message_id": prompt_msg["id"], "action_id": "confirm"},
        )
        assert tap.status_code == 202, tap.text

        resolved = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["id"] == prompt_msg["id"] and m["blocks"][0]["state"] == "confirmed"
                ),
                None,
            ),
        )
        assert resolved["blocks"][0]["state"] == "confirmed"
        assert executed is True

        # Outbox also delivered the outcome message to the owner
        outcome_msg = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["role"] == "assistant"
                    and m["id"] != prompt_msg["id"]
                    and "Deleted item 42." in (m.get("text") or "")
                ),
                None,
            ),
        )
        assert outcome_msg is not None


@pytest.mark.asyncio
async def test_confirmation_block_cancel_skips_action_and_patches_cancelled(device_client):
    executed = False

    async def do_delete() -> str:
        nonlocal executed
        executed = True
        return "Should not happen"

    async with running_agent_stack() as stack:
        stack.confirmation_store.request_confirmation_sync(
            description="Wipe cache?",
            action_fn=do_delete,
        )
        prompt_msg = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["role"] == "assistant"
                    and m.get("blocks")
                    and m["blocks"][0]["kind"] == "confirmation"
                ),
                None,
            ),
        )

        tap = await device_client.post(
            "/v1/actions",
            json={"message_id": prompt_msg["id"], "action_id": "cancel"},
        )
        assert tap.status_code == 202

        resolved = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["id"] == prompt_msg["id"] and m["blocks"][0]["state"] == "cancelled"
                ),
                None,
            ),
        )
        assert resolved["blocks"][0]["state"] == "cancelled"
        assert executed is False


@pytest.mark.asyncio
async def test_form_block_submission_runs_turn_and_patches_logged(device_client):
    async with running_agent_stack() as stack:
        form = Form(
            slug="push-day",
            title="Push day",
            summary="Push day workout form",
            submit_label="Log workout",
            rows=(
                FormRow(
                    label="Bench press",
                    fields=(
                        NumberField(field_id="reps", unit="reps", default=8),
                        NumberField(field_id="weight", unit="kg", default=60.0),
                    ),
                ),
                FormRow(
                    label="Notes",
                    fields=(TextField(field_id="notes", default="solid"),),
                ),
            ),
        )
        await stack.channel.send_block("Log your workout:", form)

        form_msg = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["role"] == "assistant"
                    and m.get("blocks")
                    and m["blocks"][0]["kind"] == "form"
                ),
                None,
            ),
        )
        assert form_msg["blocks"][0]["state"] is None

        submit = await device_client.post(
            "/v1/actions",
            json={
                "message_id": form_msg["id"],
                "action_id": "submit",
                "values": {"reps": 10, "weight": 62.5, "notes": "felt strong"},
            },
        )
        assert submit.status_code == 202, submit.text

        resolved = await wait_for_messages(
            device_client,
            lambda items: next(
                (
                    m
                    for m in items
                    if m["id"] == form_msg["id"] and m["blocks"][0]["state"] == "logged"
                ),
                None,
            ),
        )
        assert resolved["blocks"][0]["state"] == "logged"
        assert len(stack.received_inbounds) == 1
        assert form.callback_id in stack.received_inbounds[0].user_text
        assert "62.5" in stack.received_inbounds[0].user_text


@pytest.mark.asyncio
async def test_memory_mini_app_query_relay_and_traversal_refusal(device_client, memory_dir):
    (memory_dir / "notes.md").write_text("# Hello\nIntegration test note.\n", encoding="utf-8")

    async with running_agent_stack():
        listed = await device_client.get("/v1/apps/memory/q/list")
        assert listed.status_code == 200, listed.text
        entries = listed.json()["entries"]
        assert any(e["name"] == "notes.md" and e["kind"] == "file" for e in entries)

        read = await device_client.get("/v1/apps/memory/q/read", params={"path": "notes.md"})
        assert read.status_code == 200, read.text
        assert "Integration test note." in read.json()["content"]

        # Security boundary: traversal reaches agent sandbox and returns 422 invalid_request
        blocked = await device_client.get(
            "/v1/apps/memory/q/read", params={"path": "../../secrets/.env"}
        )
        assert blocked.status_code == 422, blocked.text
        assert blocked.json()["error"]["code"] == "invalid_request"


@pytest.mark.asyncio
async def test_attachment_roundtrip_device_to_agent_and_agent_to_device(device_client):
    inbound_bytes = _png_bytes(16, 16)
    outbound_bytes = _png_bytes(40, 20)

    async with running_agent_stack() as stack:
        # 1. Device uploads image -> sends message -> agent downloads exact bytes
        upload = await device_client.post(
            "/v1/attachments",
            files={"file": ("photo.png", inbound_bytes, "image/png")},
        )
        assert upload.status_code == 201, upload.text
        att_id = upload.json()["id"]

        sent = await device_client.post(
            "/v1/messages",
            json=_msg_payload("check this photo", attachment_ids=[att_id]),
        )
        assert sent.status_code == 201, sent.text

        await wait_for_messages(device_client, _first_assistant)
        assert len(stack.received_inbounds) == 1
        received_atts = stack.received_inbounds[0].attachments
        assert len(received_atts) == 1
        assert received_atts[0]["kind"] == "image"
        assert received_atts[0]["data"] == inbound_bytes

        # 2. Agent sends image via JarvisAppChannel -> device sees dimensions + downloads exact bytes
        bot_att_id = await stack.channel.send_media(
            stack.channel.owner_thread_id,
            "image",
            outbound_bytes,
            caption="Here is your chart",
            filename="chart.png",
            mime_type="image/png",
        )
        assert bot_att_id is not None

        bot_media_msg = await wait_for_messages(
            device_client,
            lambda items: next(
                (m for m in items if m["role"] == "assistant" and m.get("attachments")),
                None,
            ),
        )
        att_meta = bot_media_msg["attachments"][0]
        assert att_meta["id"] == bot_att_id
        assert att_meta["kind"] == "image"
        assert att_meta["width"] == 40
        assert att_meta["height"] == 20
        assert att_meta["blur_preview"]

        downloaded = await device_client.get(f"/v1/attachments/{bot_att_id}")
        assert downloaded.status_code == 200
        assert downloaded.content == outbound_bytes


@pytest.mark.asyncio
async def test_bot_send_retry_after_dropped_response_does_not_duplicate(device_client, monkeypatch):
    """Simulate a transport drop AFTER the hub already persisted the reply:
    HubClient retries with the same client_msg_id and the hub returns the
    stored message without creating a duplicate row."""
    import httpx
    from gateway.channels.jarvis_app import client as client_mod

    monkeypatch.setattr(client_mod, "SEND_RETRY_DELAYS_S", (0.0, 0.0))

    async with running_agent_stack() as stack:
        real_post = stack.hub_client._client.post
        dropped_once = False

        async def flaky_post(url, *args, **kwargs):
            nonlocal dropped_once
            resp = await real_post(url, *args, **kwargs)
            if url == "/bot/v1/messages" and not dropped_once:
                dropped_once = True
                raise httpx.RemoteProtocolError("Server disconnected without sending a response")
            return resp

        monkeypatch.setattr(stack.hub_client._client, "post", flaky_post)

        created = await stack.hub_client.send_message({"text": "exactly once"})
        assert dropped_once is True
        assert created["text"] == "exactly once"

        history = await device_client.get("/v1/messages")
        assert history.status_code == 200
        assistant_msgs = [m for m in history.json()["items"] if m["role"] == "assistant"]
        assert len(assistant_msgs) == 1
        assert assistant_msgs[0]["id"] == created["id"]

