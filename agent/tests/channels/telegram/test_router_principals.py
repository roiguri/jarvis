"""Telegram router principal resolution: group chat_id ceiling and anonymous guard."""

import asyncio
from types import SimpleNamespace

import principals
from gateway.channels.telegram.router import TelegramInboundRouter


def test_telegram_router_group_ceiling_and_anonymous_guard(tmp_path):
    cfg = tmp_path / "principals.yaml"
    cfg.write_text(
        """
principals:
  - id: roi
    tier: owner
    display_name: Roi
    identities:
      - { channel: telegram, sender_id: "508" }
  - id: household_kitchen
    tier: household
    display_name: Household
    room: kitchen
    identities:
      - { channel: telegram, chat_id: "-100999" }
""",
        encoding="utf-8",
    )
    reg = principals.PrincipalRegistry.from_file(str(cfg))
    principals.set_registry(reg)
    try:
        received = []

        class _FakeChan:
            name = "telegram"
            owner_thread_id = "owner"

            def authorize(self, uid):
                return uid == "508"

            async def send(self, chat_id, text, *, reply_to=None):
                pass

            async def send_chat_action(self, chat_id, action):
                pass

        async def _on_msg(inbound):
            received.append(inbound)
            return "ok"

        router = TelegramInboundRouter(_FakeChan(), _on_msg)

        # Group message from owner -> household:kitchen
        upd_group = SimpleNamespace(
            message=SimpleNamespace(from_user=SimpleNamespace(id=508), text="hi kitchen"),
            effective_chat=SimpleNamespace(id=-100999, type="supergroup"),
        )
        asyncio.run(router.handle_text(upd_group, None))
        assert len(received) == 1
        assert received[0].thread_id == "household:kitchen"
        assert received[0].caller.tier == "household"
        assert received[0].reply_target == "-100999"

        # Unmapped / supergroup-migrated group with owner sender -> strictly denied (no owner escalation!)
        upd_unmapped_group = SimpleNamespace(
            message=SimpleNamespace(from_user=SimpleNamespace(id=508), text="leaked?"),
            effective_chat=SimpleNamespace(id=-100888, type="supergroup"),
        )
        asyncio.run(router.handle_text(upd_unmapped_group, None))
        assert len(received) == 1

        # Anonymous admin (from_user is None) -> safely ignored, no AttributeError
        upd_anon = SimpleNamespace(
            message=SimpleNamespace(from_user=None, text="anon"),
            effective_chat=SimpleNamespace(id=-100999, type="supergroup"),
        )
        asyncio.run(router.handle_text(upd_anon, None))
        assert len(received) == 1
    finally:
        principals.set_registry(None)
