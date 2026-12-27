"""Unit tests for the pure-Pydantic jarvis-bot-contract package."""

from __future__ import annotations

import re
from datetime import UTC, datetime
from pathlib import Path

import pytest
from pydantic import BaseModel, Field, TypeAdapter, ValidationError

from jarvis_bot_contract import (
    BOT_CONTRACT_MODELS,
    BOT_CONTRACT_VERSION,
    BOT_ENDPOINTS,
    AppEntry,
    AppManifest,
    AppManifests,
    AppQueryError,
    AppQueryResult,
    BotEvent,
    BotSendRequest,
    BotUpdate,
    CardPayload,
    Command,
    DeviceSignal,
    DeviceSignalsResponse,
    DeviceSignalUpdate,
    FormRow,
    MessageMeta,
    NextAlarmPayload,
    NumberField,
    TextField,
    compute_bot_contract_version,
    render_bot_contract_markdown,
    strip_schema_docs,
)

REPO_ROOT = Path(__file__).resolve().parents[3]


def test_bot_contract_version_is_stable_hex() -> None:
    assert re.fullmatch(r"[0-9a-f]{16}", BOT_CONTRACT_VERSION)
    assert compute_bot_contract_version() == BOT_CONTRACT_VERSION


def test_docstring_and_description_edits_do_not_change_hash() -> None:
    class ModelA(BaseModel):
        """Original docstring."""

        name: str = Field(description="Original description", title="Original Title")

    class ModelB(BaseModel):
        """Completely rewritten docstring with extra prose."""

        name: str = Field(
            description="Totally different description",
            title="Another Title",
            examples=["example-1", "example-2"],
        )

    v1 = compute_bot_contract_version(models={"Sample": ModelA}, endpoints=[("GET", "/bot/v1/x")])
    v2 = compute_bot_contract_version(models={"Sample": ModelB}, endpoints=[("GET", "/bot/v1/x")])
    assert v1 == v2


def test_wire_fields_named_title_or_description_are_preserved() -> None:
    """Real properties literally named `title` or `description` MUST affect the structural hash."""
    cmd_schema = strip_schema_docs(Command.model_json_schema())
    assert "description" in cmd_schema["properties"]
    assert "description" not in cmd_schema

    card_schema = strip_schema_docs(CardPayload.model_json_schema())
    assert "title" in card_schema["properties"]
    assert "title" not in card_schema


def test_structural_field_or_route_change_changes_hash() -> None:
    class Base(BaseModel):
        x: int

    class AddedField(BaseModel):
        x: int
        y: str | None = None

    class ChangedType(BaseModel):
        x: str

    v_base = compute_bot_contract_version(models={"M": Base}, endpoints=[("POST", "/bot/v1/a")])
    v_add = compute_bot_contract_version(
        models={"M": AddedField}, endpoints=[("POST", "/bot/v1/a")]
    )
    v_type = compute_bot_contract_version(
        models={"M": ChangedType}, endpoints=[("POST", "/bot/v1/a")]
    )
    v_route = compute_bot_contract_version(
        models={"M": Base}, endpoints=[("POST", "/bot/v1/a"), ("GET", "/bot/v1/b")]
    )

    assert len({v_base, v_add, v_type, v_route}) == 4


def test_bot_send_request_validation() -> None:
    with pytest.raises(ValidationError):
        BotSendRequest()

    req = BotSendRequest(text="hello")
    assert req.meta.source == "agent"
    assert req.client_msg_id is None

    valid_id = "11111111-2222-4333-8444-555555555555"
    assert BotSendRequest(text="hello", client_msg_id=valid_id).client_msg_id == valid_id

    with pytest.raises(ValidationError):
        BotSendRequest(text="hello", client_msg_id="not-a-uuid")

    with pytest.raises(ValidationError):
        BotSendRequest(text="hello", unknown_field="nope")  # type: ignore[call-arg]


def test_app_query_result_requires_exactly_one_of_data_or_error() -> None:
    assert AppQueryResult(data=None).data is None
    assert AppQueryResult(data=[]).data == []
    assert AppQueryResult(error=AppQueryError(code="not_found", message="missing")).error

    with pytest.raises(ValidationError):
        AppQueryResult()
    with pytest.raises(ValidationError):
        AppQueryResult(data={}, error=AppQueryError(code="bad", message="both"))


def test_app_manifests_reject_duplicate_namespaces_and_entries() -> None:
    adapter = TypeAdapter(AppManifests)
    m1 = AppManifest(ns="fitness", name="Fitness", entries=[AppEntry(id="dash", method="GET")])
    m2 = AppManifest(ns="fitness", name="Fitness 2", entries=[AppEntry(id="dash", method="GET")])
    with pytest.raises(ValidationError):
        adapter.validate_python([m1, m2])

    with pytest.raises(ValidationError):
        AppManifest(
            ns="dup",
            name="Dup",
            entries=[
                AppEntry(id="same", method="GET"),
                AppEntry(id="same", method="POST"),
            ],
        )


def test_message_meta_omits_absent_reply_to() -> None:
    assert MessageMeta(source="agent").model_dump() == {"source": "agent"}


def test_form_row_requires_unit_on_multi_field_rows() -> None:
    FormRow(label="Single", fields=[TextField(field_id="a")])
    FormRow(
        label="Pair",
        fields=[NumberField(field_id="reps", unit="reps"), NumberField(field_id="wt", unit="kg")],
    )
    with pytest.raises(ValidationError):
        FormRow(
            label="Missing unit",
            fields=[NumberField(field_id="reps", unit="reps"), NumberField(field_id="wt")],
        )


def test_bot_event_rejects_unknown_type() -> None:
    assert BotEvent(type="agent_thinking", data={"ttl_ms": 5000}).type == "agent_thinking"
    with pytest.raises(ValidationError):
        BotEvent(type="made_up", data={})  # type: ignore[arg-type]


def test_device_signal_models_validate_timestamps_and_union() -> None:
    now = datetime(2026, 11, 30, 5, 0, tzinfo=UTC)
    payload = NextAlarmPayload(next_alarm_at=now, timezone="Asia/Jerusalem")
    sig = DeviceSignal(
        device_id="dev_1",
        kind="next_alarm",
        payload=payload,
        observed_at=now,
        updated_at=now,
    )
    resp = DeviceSignalsResponse(signals=[sig])
    assert len(resp.signals) == 1

    adapter = TypeAdapter(BotUpdate)
    upd = adapter.validate_python(
        {
            "update_id": 7,
            "type": "device_signal",
            "device_id": "dev_1",
            "kind": "next_alarm",
            "signal": sig.model_dump(mode="json"),
        }
    )
    assert isinstance(upd, DeviceSignalUpdate)
    assert upd.signal is not None

    cleared = adapter.validate_python(
        {
            "update_id": 8,
            "type": "device_signal",
            "device_id": "dev_1",
            "kind": "next_alarm",
            "signal": None,
        }
    )
    assert isinstance(cleared, DeviceSignalUpdate)
    assert cleared.signal is None

    # Naive timestamps and empty timezone must be rejected.
    with pytest.raises(ValidationError):
        NextAlarmPayload(next_alarm_at=datetime(2026, 11, 30, 7, 0), timezone="Asia/Jerusalem")
    with pytest.raises(ValidationError):
        NextAlarmPayload(next_alarm_at=None, timezone="")
    with pytest.raises(ValidationError):
        DeviceSignal(
            device_id="dev_1",
            kind="next_alarm",
            payload=payload,
            observed_at=datetime(2026, 11, 30, 5, 0),
            updated_at=now,
        )


def test_exported_bot_contract_doc_is_current() -> None:
    doc = REPO_ROOT / "docs" / "contracts" / "BOT_CONTRACT.md"
    assert doc.is_file(), "Run python packages/bot-contract/scripts/export_bot_contract.py"
    assert doc.read_text(encoding="utf-8") == render_bot_contract_markdown()
    assert len(BOT_ENDPOINTS) == 11
    assert len(BOT_CONTRACT_MODELS) >= 25


def test_live_session_requested_update_and_live_bot_send() -> None:
    from jarvis_bot_contract import (
        BotMessageMeta,
        BotSendRequest,
        CardBlock,
        CardPayload,
        LiveSessionRequestedUpdate,
    )

    update = LiveSessionRequestedUpdate(
        update_id=42,
        type="live_session_requested",
        session_id="live_01J0000000000000000000000",
        voice="Charon",
    )
    assert update.voice == "Charon"
    assert update.mode is None

    pipeline_update = LiveSessionRequestedUpdate(
        update_id=43,
        type="live_session_requested",
        session_id="live_01J0000000000000000000001",
        voice="Charon",
        mode="pipeline",
    )
    assert pipeline_update.mode == "pipeline"

    # Bot can record a live user transcript (no blocks)
    live_user = BotSendRequest(
        role="user",
        text="Check Sonarr",
        meta=BotMessageMeta(source="live"),
    )
    assert live_user.role == "user"
    assert live_user.meta.source == "live"

    # role="user" is refused for non-live sources
    with pytest.raises(ValidationError):
        BotSendRequest(role="user", text="Spoofed", meta=BotMessageMeta(source="agent"))

    # role="user" is refused with interactive blocks
    with pytest.raises(ValidationError):
        BotSendRequest(
            role="user",
            text="Bad",
            blocks=[CardBlock(summary="s", payload=CardPayload(title="t"))],
            meta=BotMessageMeta(source="live"),
        )
