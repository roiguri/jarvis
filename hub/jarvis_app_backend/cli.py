"""Admin CLI — `jarvis-app <subcommand>`.

Operates directly on the hub's database; no network round-trip, no running
server.

Passwords are prompted, never taken from `argv`: a password on the command
line lands in shell history and, while the process runs, in `ps` output for
every other user on the box. `--password` survives as an explicit opt-in for
scripting, and says so.
"""

from __future__ import annotations

import argparse
import getpass
import sys
from pathlib import Path

from . import db
from .auth import db as auth_db
from .auth.passwords import WeakPasswordError, hash_password
from .config import DEFAULT_STORAGE_DIR, load_config


def _db_path(args: argparse.Namespace) -> Path:
    if args.storage_dir:
        return Path(args.storage_dir) / "jarvis.sqlite"
    try:
        return load_config().db_path
    except FileNotFoundError:
        # Must work before config.yaml exists.
        return DEFAULT_STORAGE_DIR / "jarvis.sqlite"


def _prompt_password() -> str:
    try:
        first = getpass.getpass("Password: ")
        second = getpass.getpass("Confirm password: ")
    except (EOFError, KeyboardInterrupt):
        # Piped/closed stdin, or Ctrl-C. Exit like every other error in this
        # file rather than spewing a traceback.
        sys.exit("\nerror: aborted")
    if first != second:
        sys.exit("error: passwords do not match")
    return first


def _resolve_password(args: argparse.Namespace) -> str:
    if args.password:
        print(
            "warning: --password puts the password in your shell history and in `ps`.",
            file=sys.stderr,
        )
        return args.password
    return _prompt_password()


def cmd_create_user(args: argparse.Namespace) -> int:
    password = _resolve_password(args)
    path = _db_path(args)
    db.init_db(path)
    conn = db.connect(path)
    try:
        auth_db.create_user(conn, args.username, hash_password(password), args.display_name)
    except (auth_db.UserExistsError, auth_db.InvalidUserIdError, WeakPasswordError) as exc:
        sys.exit(f"error: {exc}")
    finally:
        conn.close()
    print(f"created user {args.username}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="jarvis-app")
    parser.add_argument("--storage-dir", help="override the storage directory")
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("create-user")
    p.add_argument("username")
    p.add_argument("--display-name")
    p.add_argument("--password", help="INSECURE: for scripts only; prompts otherwise")
    p.set_defaults(func=cmd_create_user)

    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
