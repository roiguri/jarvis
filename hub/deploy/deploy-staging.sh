#!/usr/bin/env bash
# deploy-staging.sh — update the staging hub checkout to origin/<branch> and verify it imports.
#
# Run from the staging hub checkout on the hub LXC. Never restarts systemd — that stays
# with the operator. Fails closed at every step so a broken branch or misconfigured unit
# is caught before restart.
#
# Flow:
#   clean-tree check -> fetch origin -> verify origin/<branch> -> checkout -B ->
#   editable pip install (if pyproject.toml moved, path changed, or --reinstall) ->
#   assert absolute storage_dir in config.yaml -> import smoke check ->
#   assert systemd unit declares JARVIS_APP_CONFIG and --no-proxy-headers ->
#   print restart & /v1/health verification hand-off.
#
# Usage: hub/deploy/deploy-staging.sh <branch> [--reinstall]

set -euo pipefail

HUB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(cd "$HUB_DIR/.." && pwd)"
INSTANCE_DIR="${HUB_INSTANCE_DIR:-$(cd "$REPO_DIR/.." && pwd)}"
SERVICE="${HUB_SERVICE:-jarvis-hub-staging.service}"
VENV="$INSTANCE_DIR/.venv"
CONFIG="$INSTANCE_DIR/config.yaml"
PYPROJECT="$HUB_DIR/pyproject.toml"
BOT_CONTRACT_DIR="$REPO_DIR/packages/bot-contract"
BOT_CONTRACT_PYPROJECT="$BOT_CONTRACT_DIR/pyproject.toml"

# Drop from root to the checkout owner so git/pip never create root-owned files.
if [[ "${EUID:-$(id -u)}" -eq 0 ]]; then
    owner="$(stat -c %U "$REPO_DIR")"
    if [[ "$owner" != "root" ]]; then
        echo "hub-deploy-staging: invoked as root — re-exec as checkout owner '$owner'" >&2
        exec su "$owner" -c "exec $(printf '%q ' "$HUB_DIR/deploy/deploy-staging.sh" "$@")"
    fi
fi

BRANCH=""
REINSTALL=0
while [[ $# -gt 0 ]]; do
    case "$1" in
        --reinstall) REINSTALL=1; shift ;;
        --help|-h)   grep '^#' "$0" | grep -v '^#!' | sed 's/^# \?//'; exit 0 ;;
        -*)          echo "hub-deploy-staging: unknown option '$1' (see --help)" >&2; exit 2 ;;
        *)
            if [[ -n "$BRANCH" ]]; then
                echo "hub-deploy-staging: unexpected extra argument '$1'" >&2
                exit 2
            fi
            BRANCH="$1"
            shift
            ;;
    esac
done

if [[ -z "$BRANCH" ]]; then
    echo "hub-deploy-staging: ERROR: branch name required (e.g. hub/deploy/deploy-staging.sh main)" >&2
    exit 2
fi

say() { echo "hub-deploy-staging: $*" >&2; }
die() { echo "hub-deploy-staging: ERROR: $*" >&2; exit 1; }

[[ -x "$VENV/bin/python" ]] || die "venv python not found at $VENV/bin/python"
[[ -f "$CONFIG" ]] || die "config.yaml not found at $CONFIG"

cd "$REPO_DIR"

# 1. Clean working tree.
[[ -z "$(git status --porcelain)" ]] || die "working tree is dirty in $REPO_DIR — commit, stash, or discard first."

# 2. Fetch and verify branch exists on origin.
say "fetching origin"
git fetch --quiet --prune origin
git rev-parse -q --verify "refs/remotes/origin/${BRANCH}" >/dev/null \
    || die "branch 'origin/${BRANCH}' not found — push it first."

req_before="$(sha256sum "$PYPROJECT" "$BOT_CONTRACT_PYPROJECT" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)"

# 3. Point local branch directly at origin/<branch>.
say "checkout -B ${BRANCH} origin/${BRANCH}"
git checkout --quiet -B "$BRANCH" "origin/${BRANCH}"
new_sha="$(git rev-parse --short HEAD)"
say "staging is now at ${new_sha} on ${BRANCH}"

# 4. Editable install if pyproject.toml changed, --reinstall given, or installed paths differ.
req_after="$(sha256sum "$PYPROJECT" "$BOT_CONTRACT_PYPROJECT" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)"
installed_src="$("$VENV/bin/python" -c 'import pathlib, jarvis_app_backend; print(pathlib.Path(jarvis_app_backend.__file__).resolve())' 2>/dev/null || true)"
bc_installed_src="$("$VENV/bin/python" -c 'import pathlib, jarvis_bot_contract; print(pathlib.Path(jarvis_bot_contract.__file__).resolve())' 2>/dev/null || true)"
need_install=0
if [[ "$REINSTALL" -eq 1 || "$req_before" != "$req_after" ]]; then
    need_install=1
elif [[ -z "$installed_src" || "$installed_src" != "$HUB_DIR/"* ]]; then
    say "editable install points to '${installed_src:-<missing>}' (expected under $HUB_DIR) — reinstalling"
    need_install=1
elif [[ -z "$bc_installed_src" || "$bc_installed_src" != "$BOT_CONTRACT_DIR/"* ]]; then
    say "jarvis_bot_contract points to '${bc_installed_src:-<missing>}' (expected under $BOT_CONTRACT_DIR) — reinstalling"
    need_install=1
fi

if [[ "$need_install" -eq 1 ]]; then
    say "pip install -e $BOT_CONTRACT_DIR -e $HUB_DIR"
    "$VENV/bin/pip" install --quiet -e "$BOT_CONTRACT_DIR" -e "$HUB_DIR" || die "pip install -e failed — NOT safe to restart."
else
    say "pyproject.toml unchanged and editable paths current — skipping pip"
fi

# 5. Assert config.yaml declares an absolute storage_dir (never rely on repo-relative fallback).
"$VENV/bin/python" - "$CONFIG" <<'PY' || die "config.yaml storage_dir validation failed — NOT safe to restart."
import pathlib, sys, yaml
cfg_path = pathlib.Path(sys.argv[1])
data = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
storage = data.get("storage_dir")
if not storage or not pathlib.Path(str(storage)).is_absolute():
    print(f"storage_dir in {cfg_path} must be an absolute path (got: {storage!r})", file=sys.stderr)
    raise SystemExit(1)
PY

# 6. Import smoke check under the real config.yaml.
say "smoke check: import jarvis_app_backend.app with JARVIS_APP_CONFIG=$CONFIG"
JARVIS_APP_CONFIG="$CONFIG" "$VENV/bin/python" -c "import jarvis_app_backend.app" \
    || die "smoke check FAILED — jarvis_app_backend.app did not import. NOT restarting."

# 7. Verify systemd unit invariants (JARVIS_APP_CONFIG + --no-proxy-headers).
unit_text="$(systemctl cat "$SERVICE" 2>/dev/null || true)"
if [[ -n "$unit_text" ]]; then
    grep -q "JARVIS_APP_CONFIG=${CONFIG}" <<<"$unit_text" \
        || die "installed $SERVICE does not declare JARVIS_APP_CONFIG=${CONFIG}."
    grep -q -- "--no-proxy-headers" <<<"$unit_text" \
        || die "installed $SERVICE is missing --no-proxy-headers (required security invariant)."
    port="$(grep -oE -- '--port[[:space:]]+[0-9]+' <<<"$unit_text" | awk '{print $2}' | head -n1 || true)"
else
    say "NOTE: could not read systemd unit '$SERVICE' — verify JARVIS_APP_CONFIG and --no-proxy-headers manually."
    port="<port>"
fi
port="${port:-<port>}"

# 8. Hand off restart to operator.
cat >&2 <<EOF

hub-deploy-staging: ready — service NOT restarted (that's yours).
    landed : $new_sha on $BRANCH
    config : $CONFIG
    restart: sudo systemctl restart $SERVICE
    verify : curl -s http://127.0.0.1:${port}/v1/health
EOF
