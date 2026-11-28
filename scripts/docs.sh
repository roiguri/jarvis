#!/usr/bin/env bash
# Launch or build the local Jarvis MkDocs site (auto-bootstraps .venv-docs).
# Usage:
#   ./scripts/docs.sh          # serve with live reload at http://127.0.0.1:8001
#   ./scripts/docs.sh build    # run strict build check (same as CI)
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VENV_DIR="$REPO_ROOT/.venv-docs"
MKDOCS="$VENV_DIR/bin/mkdocs"

if [[ ! -x "$MKDOCS" ]]; then
  echo "Bootstrapping $VENV_DIR from docs/requirements.txt ..."
  python3 -m venv "$VENV_DIR"
  "$VENV_DIR/bin/pip" install -q -r "$REPO_ROOT/docs/requirements.txt"
fi

cd "$REPO_ROOT"
export NO_MKDOCS_2_WARNING=1

case "${1:-serve}" in
  serve)
    shift || true
    exec "$MKDOCS" serve "$@"
    ;;
  build)
    shift || true
    exec "$MKDOCS" build --strict "$@"
    ;;
  *)
    echo "Usage: $0 [serve|build] [mkdocs args...]" >&2
    exit 2
    ;;
esac
