"""Unit tests for HubClient transport reliability (keepalive, retries, idempotency)."""

from __future__ import annotations

import json
import uuid

import httpx
import pytest

from gateway.channels.jarvis_app import client as client_mod
from gateway.channels.jarvis_app.client import (
    KEEPALIVE_EXPIRY_S,
    HubClient,
    HubUnavailable,
)


def _client_with_handler(handler) -> HubClient:
    c = HubClient("http://hub.test", "secret-token")
    c._client = httpx.AsyncClient(
        base_url="http://hub.test",
        headers={"Authorization": "Bearer secret-token"},
        transport=httpx.MockTransport(handler),
    )
    return c


def test_hub_client_sets_keepalive_expiry_above_default() -> None:
    c = HubClient("http://hub.test", "secret-token")
    pool = c._client._transport._pool
    assert pool._keepalive_expiry == KEEPALIVE_EXPIRY_S
    assert pool._keepalive_expiry >= 60.0


@pytest.mark.asyncio
async def test_send_message_retries_transport_and_5xx_with_same_client_msg_id(
    monkeypatch,
) -> None:
    monkeypatch.setattr(client_mod, "SEND_RETRY_DELAYS_S", (0.0, 0.0, 0.0))

    seen_ids: list[str] = []
    attempts = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal attempts
        attempts += 1
        body = json.loads(request.content.decode("utf-8"))
        seen_ids.append(body["client_msg_id"])
        if attempts == 1:
            raise httpx.ConnectTimeout("timed out")
        if attempts == 2:
            return httpx.Response(502, json={"error": {"code": "bad_gateway", "message": "flap"}})
        return httpx.Response(
            201,
            json={
                "id": 42,
                "role": "assistant",
                "text": body["text"],
                "client_msg_id": body["client_msg_id"],
            },
        )

    c = _client_with_handler(handler)
    try:
        res = await c.send_message({"text": "hello after flap"})
    finally:
        await c.aclose()

    assert attempts == 3
    assert res["id"] == 42
    assert len(set(seen_ids)) == 1
    # Minted key is a valid UUID string.
    uuid.UUID(seen_ids[0])


@pytest.mark.asyncio
async def test_send_message_raises_hub_unavailable_after_exhausting_retries(
    monkeypatch,
) -> None:
    monkeypatch.setattr(client_mod, "SEND_RETRY_DELAYS_S", (0.0, 0.0))

    attempts = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal attempts
        attempts += 1
        raise httpx.ConnectTimeout("still down")

    c = _client_with_handler(handler)
    try:
        with pytest.raises(HubUnavailable, match="still down"):
            await c.send_message({"text": "doomed"})
    finally:
        await c.aclose()

    assert attempts == 3


@pytest.mark.asyncio
async def test_send_message_does_not_retry_4xx(monkeypatch) -> None:
    monkeypatch.setattr(client_mod, "SEND_RETRY_DELAYS_S", (0.0, 0.0))

    attempts = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal attempts
        attempts += 1
        return httpx.Response(422, json={"error": {"code": "validation_error", "message": "bad"}})

    c = _client_with_handler(handler)
    try:
        with pytest.raises(httpx.HTTPStatusError):
            await c.send_message({"text": "rejected"})
    finally:
        await c.aclose()

    assert attempts == 1


@pytest.mark.asyncio
async def test_send_message_preserves_caller_client_msg_id() -> None:
    fixed_id = "12345678-1234-4123-8123-123456789abc"
    captured: dict = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured.update(json.loads(request.content.decode("utf-8")))
        return httpx.Response(201, json={"id": 7, "client_msg_id": captured["client_msg_id"]})

    c = _client_with_handler(handler)
    try:
        await c.send_message({"text": "pinned", "client_msg_id": fixed_id})
    finally:
        await c.aclose()

    assert captured["client_msg_id"] == fixed_id
