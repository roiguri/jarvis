"""Backend configuration, loaded from config.yaml."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Literal

import yaml
from pydantic import BaseModel, ConfigDict, field_validator

DEFAULT_CONFIG_PATH = Path(__file__).resolve().parents[1] / "config.yaml"

# The SQLite file and the attachment blobs live here. Gitignored.
DEFAULT_STORAGE_DIR = Path(__file__).resolve().parents[1] / "storage"

# A product decision (what the one user on his own hardware may send), not a
# safety limit — distinct from `middleware.MAX_REQUEST_BYTES`, which is the
# safety valve sized just above it. Configurable so raising it is a line in
# `config.yaml`, not a code change.
DEFAULT_ATTACHMENT_MAX_BYTES = 50 * 1024 * 1024

# The mime allowlist family locked in architecture §4 (images, OGG/Opus
# audio, video, PDF) — audio narrows to OGG/Opus because that is the only
# audio this app ever produces (a recorded voice note), not the wider set a
# generic media library would accept.
DEFAULT_ATTACHMENT_MIME_ALLOWLIST = (
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/gif",
    "audio/ogg",
    "video/mp4",
    "video/webm",
    "application/pdf",
)

# A per-message limit, not a per-upload one — enforced where a message and its
# id list actually exist (send), not at upload, when no message exists yet to
# count against. Corroborated independently by the composer's own "up to 10"
# design rather than copied from either.
DEFAULT_ATTACHMENT_COUNT_CAP = 10


class Config(BaseModel):
    model_config = ConfigDict(extra="forbid")

    storage_dir: Path = DEFAULT_STORAGE_DIR

    # The address the PHONE reaches this hub on: the Tailscale Funnel URL.
    # Nothing at runtime needs it except `print-qr`, to build a pairing payload
    # the app can actually connect to. It lives in config.yaml (gitignored)
    # rather than being detected, so a host identifier never lands in the repo.
    public_base_url: str | None = None

    # The bot API's single static credential (architecture §7): a 32-byte
    # secret the CLI mints (`generate-agent-token`) and the operator places
    # here, guarding every `/bot/v1/*` route. It lives in config.yaml
    # (gitignored) rather than the database because the agent on the other
    # machine needs the same value verbatim. Unset ⇒ the bot surface is closed,
    # not open. Never on the wire, so — like the rest of `Config` — not a
    # contract model.
    agent_token: str | None = None

    # Attachments (architecture §4's contract-hygiene defaults): the hub
    # enforces its own size cap and mime allowlist rather than trusting
    # whatever the client claims.
    attachment_max_bytes: int = DEFAULT_ATTACHMENT_MAX_BYTES
    attachment_mime_allowlist: tuple[str, ...] = DEFAULT_ATTACHMENT_MIME_ALLOWLIST
    attachment_count_cap: int = DEFAULT_ATTACHMENT_COUNT_CAP

    # Which `PushSender` backend `build_push_sender` selects at startup.
    # Only the two network-free backends exist yet — widening this to the
    # real senders is a one-line change (architecture §7c) once they do.
    push_backend: Literal["noop", "recording"] = "noop"

    @field_validator("public_base_url")
    @classmethod
    def _strip_public_slash(cls, v: str | None) -> str | None:
        return v.rstrip("/") if v else v

    @property
    def db_path(self) -> Path:
        return self.storage_dir / "jarvis.sqlite"

    @property
    def attachments_dir(self) -> Path:
        return self.storage_dir / "attachments"


def load_config(path: str | Path | None = None) -> Config:
    """Load config.yaml. Env var JARVIS_APP_CONFIG overrides the default path."""
    if path is None:
        path = os.environ.get("JARVIS_APP_CONFIG", DEFAULT_CONFIG_PATH)
    path = Path(path)
    if not path.exists():
        raise FileNotFoundError(
            f"config not found at {path}. Create it with at least a `storage_dir`, "
            f"or set JARVIS_APP_CONFIG to point at one."
        )
    raw = yaml.safe_load(path.read_text()) or {}
    return Config.model_validate(raw)
