"""Instance configuration: the single declared fact (JARVIS_ROOT) and every state
path derived from it.

Imports nothing from the project, so it can be the FIRST project import in every
entrypoint — several modules resolve a state path or read the environment at import
time, and all of them must see a validated root first.

JARVIS_ROOT arrives from the process environment (the service unit, or the shell for
a one-off run), never from a file: ENV_FILE itself is ROOT/secrets/.env, so the root
cannot be read from the file it points at. An undeclared root is a hard error — an
unconfigured checkout must refuse to start rather than guess a root and silently
share another instance's memory, database, and bot token.
"""

import os


def derive(root: str) -> dict:
    """Pure derivation of an instance's paths from a root directory. No side
    effects and no environment reads, so it can be asserted on directly."""
    root = os.path.normpath(root)  # /app/ -> /app, so basename() is never ""
    return {
        "ROOT": root,
        "MEMORY_DIR": os.path.join(root, "jarvis_memory"),
        "DATA_DIR": os.path.join(root, "jarvis_data"),
        # Stored file bytes: outside both state trees, so deploy snapshots never copy
        # them; derived here only (never .env, which is copied between instances).
        "FILES_DIR": os.path.join(root, "jarvis_files"),
        "ENV_FILE": os.path.join(root, "secrets", ".env"),
        "PRINCIPALS_FILE": os.path.join(root, "secrets", "principals.yaml"),
        "INSTANCE": os.path.basename(root),  # log label only: "app", "jarvis_staging"
    }


def _load() -> dict:
    root = os.environ.get("JARVIS_ROOT")
    if not root:
        raise RuntimeError(
            "JARVIS_ROOT is not set. Every state path derives from it, so an "
            "unconfigured process refuses to start rather than guess a root and "
            "risk sharing another instance's memory, database, and token. Set it "
            "in the service unit (deploy/jarvis.service) or export it for a one-off run."
        )
    paths = derive(root)
    if not os.path.isdir(paths["ROOT"]):
        raise RuntimeError(
            f"JARVIS_ROOT={paths['ROOT']!r} does not exist. A mistyped root must "
            "fail loudly, not silently self-initialize an empty instance."
        )
    # Materialize the state subtrees (ROOT itself must pre-exist — see above).
    # DATA_DIR/logs explicitly: the activity-log writers open their files without a
    # lazy mkdir, so a fresh instance would fail on its first append without it.
    for path in (paths["MEMORY_DIR"], paths["DATA_DIR"], os.path.join(paths["DATA_DIR"], "logs")):
        os.makedirs(path, exist_ok=True)
    return paths


_paths = _load()
ROOT = _paths["ROOT"]
MEMORY_DIR = _paths["MEMORY_DIR"]
DATA_DIR = _paths["DATA_DIR"]
FILES_DIR = _paths["FILES_DIR"]
ENV_FILE = _paths["ENV_FILE"]
PRINCIPALS_FILE = _paths["PRINCIPALS_FILE"]
INSTANCE = _paths["INSTANCE"]

# Primary conversational model (user & dream profiles) and background model
# (heartbeat, daily_log, compaction, media). Every LLM call goes through llm.py.
MODEL = "gemini-helium"
BACKGROUND_MODEL = "gemini-3-flash-preview"


# ---------------------------------------------------------------------------
# Behavior toggles — read from the process environment (the service unit).
# Default OFF everywhere: a missing or misapplied config yields an inert instance
# that never messages the owner, rather than a second one that does. Prod's unit
# opts in; staging's omits them. They live in the unit, never in .env — .env is
# copied between instances and would carry "be proactive" to staging silently.
# ---------------------------------------------------------------------------


def _env_bool(name: str, default: bool) -> bool:
    """Parse a boolean env var, rejecting anything unrecognized loudly — an
    ambiguous value must not silently read as True (which would be a staging
    heartbeat messaging the owner)."""
    raw = os.environ.get(name)
    if raw is None:
        return default
    value = raw.strip().lower()
    if value in ("1", "true", "yes", "on"):
        return True
    if value in ("0", "false", "no", "off"):
        return False
    raise RuntimeError(
        f"{name}={raw!r} is not a boolean — use one of true/false/yes/no/on/off/1/0."
    )


WEBHOOK_ENABLED = _env_bool("JARVIS_WEBHOOK_ENABLED", False)
LIVE_WS_ENABLED = _env_bool("JARVIS_LIVE_WS_ENABLED", False)
HEARTBEAT_ENABLED = _env_bool("JARVIS_HEARTBEAT_ENABLED", False)
REMINDERS_ENABLED = _env_bool("JARVIS_REMINDERS_ENABLED", False)

# Shared HTTP/WS server port (used when WEBHOOK_ENABLED or LIVE_WS_ENABLED is true).
# `JARVIS_HTTP_PORT` takes precedence; `JARVIS_WEBHOOK_PORT` remains supported as a
# backwards-compatible fallback so existing prod env needs no changes.
_raw_port_name = "JARVIS_HTTP_PORT" if "JARVIS_HTTP_PORT" in os.environ else "JARVIS_WEBHOOK_PORT"
_raw_port = os.environ.get(_raw_port_name, "8000")
try:
    HTTP_PORT = int(_raw_port)
except ValueError as err:
    raise RuntimeError(f"{_raw_port_name}={_raw_port!r} is not an integer.") from err
WEBHOOK_PORT = HTTP_PORT
