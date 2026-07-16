"""Backend configuration, loaded from config.yaml."""

from __future__ import annotations

import os
from pathlib import Path

import yaml
from pydantic import BaseModel, ConfigDict, field_validator

DEFAULT_CONFIG_PATH = Path(__file__).resolve().parents[1] / "config.yaml"

# The SQLite file and the attachment blobs live here. Gitignored.
DEFAULT_STORAGE_DIR = Path(__file__).resolve().parents[1] / "storage"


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

    @field_validator("public_base_url")
    @classmethod
    def _strip_public_slash(cls, v: str | None) -> str | None:
        return v.rstrip("/") if v else v

    @property
    def db_path(self) -> Path:
        return self.storage_dir / "jarvis.sqlite"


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
