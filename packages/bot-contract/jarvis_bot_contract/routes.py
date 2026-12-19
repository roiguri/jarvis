"""Canonical `/bot/v1/*` HTTP route constants shared by hub and agent."""

from __future__ import annotations

BOT_PREFIX = "/bot/v1"

BOT_UPDATES_PATH = f"{BOT_PREFIX}/updates"
BOT_MESSAGES_PATH = f"{BOT_PREFIX}/messages"
BOT_MESSAGE_PATCH_PATH = f"{BOT_PREFIX}/messages/{{message_id}}"
BOT_ATTACHMENTS_PATH = f"{BOT_PREFIX}/attachments"
BOT_ATTACHMENT_DOWNLOAD_PATH = f"{BOT_PREFIX}/attachments/{{attachment_id}}"
BOT_EVENTS_PATH = f"{BOT_PREFIX}/events"
BOT_COMMANDS_PATH = f"{BOT_PREFIX}/commands"
BOT_APPS_PATH = f"{BOT_PREFIX}/apps"
BOT_APP_QUERY_RESULTS_PATH = f"{BOT_PREFIX}/apps/{{query_id}}/results"
BOT_SIGNALS_PATH = f"{BOT_PREFIX}/signals"
BOT_LIVE_SESSION_PATH = f"{BOT_PREFIX}/live/{{session_id}}"

BOT_ENDPOINTS: tuple[tuple[str, str], ...] = tuple(
    sorted(
        [
            ("GET", BOT_UPDATES_PATH),
            ("POST", BOT_MESSAGES_PATH),
            ("PATCH", BOT_MESSAGE_PATCH_PATH),
            ("POST", BOT_ATTACHMENTS_PATH),
            ("GET", BOT_ATTACHMENT_DOWNLOAD_PATH),
            ("POST", BOT_EVENTS_PATH),
            ("POST", BOT_COMMANDS_PATH),
            ("POST", BOT_APPS_PATH),
            ("POST", BOT_APP_QUERY_RESULTS_PATH),
            ("GET", BOT_SIGNALS_PATH),
            ("WS", BOT_LIVE_SESSION_PATH),
        ]
    )
)
