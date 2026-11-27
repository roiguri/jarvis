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

import segno

from . import db
from .auth import db as auth_db
from .auth.passwords import WeakPasswordError, hash_password
from .auth.tokens import new_agent_token
from .config import DEFAULT_STORAGE_DIR, load_config
from .pairing import pairing_url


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


def cmd_reset_password(args: argparse.Namespace) -> int:
    password = _resolve_password(args)
    path = _db_path(args)
    # init_db is idempotent and never wipes, so this only guarantees the schema
    # exists — a reset for a username that was never created then fails the
    # get_user check below with a clear error, not a "no such table" traceback.
    db.init_db(path)
    conn = db.connect(path)
    try:
        if auth_db.get_user(conn, args.username) is None:
            sys.exit(f"error: no user {args.username!r}")
        auth_db.set_password_hash(conn, args.username, hash_password(password))
    except WeakPasswordError as exc:
        sys.exit(f"error: {exc}")
    finally:
        conn.close()
    print(f"reset password for {args.username}")
    return 0


def cmd_list_devices(args: argparse.Namespace) -> int:
    conn = db.connect(_db_path(args))
    try:
        rows = auth_db.list_devices(conn, args.username)
    finally:
        conn.close()
    if not rows:
        print("(no devices)")
        return 0
    for r in rows:
        state = "revoked" if r["revoked_at"] else "active"
        last = r["last_seen_at"] or "never"
        print(
            f"{r['device_id']:<30} {r['device_name'] or '':<20} "
            f"{state:<9} created={r['created_at']} last_seen={last}"
        )
    return 0


def cmd_revoke_device(args: argparse.Namespace) -> int:
    conn = db.connect(_db_path(args))
    try:
        if not auth_db.revoke_device(conn, args.device_id):
            sys.exit(f"error: no active device {args.device_id!r}")
    finally:
        conn.close()
    print(f"revoked {args.device_id}")
    return 0


def cmd_print_qr(args: argparse.Namespace) -> int:
    try:
        cfg = load_config()
    except FileNotFoundError as exc:
        sys.exit(f"error: {exc}")

    base_url = args.base_url or cfg.public_base_url
    if not base_url:
        sys.exit(
            "error: this hub does not know its own public address.\n"
            "  Set `public_base_url` in config.yaml to the URL the phone reaches\n"
            "  it on, or pass --base-url."
        )

    url = pairing_url(base_url)

    # ANSI block art, so it is scannable straight out of an ssh session. The
    # URL is printed too: a terminal that mangles the blocks still leaves you
    # something you can type in by hand.
    segno.make(url, error="m").terminal(compact=True)
    print()
    print(url)
    return 0


def cmd_generate_agent_token(args: argparse.Namespace) -> int:
    token = new_agent_token()
    # The one-time reveal, like a device token: printed on an explicit command,
    # never written to a log. This mints only — it does not touch config.yaml,
    # so a prior token stays live until the operator overwrites it there.
    print("AGENT_TOKEN (shown once — store it now, it is never recoverable):")
    print()
    print(f"  {token}")
    print()
    print("Place it in config.yaml as `agent_token: <value>`,")
    print("and in the agent's own config, verbatim.")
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

    p = sub.add_parser("reset-password")
    p.add_argument("username")
    p.add_argument("--password", help="INSECURE: for scripts only; prompts otherwise")
    p.set_defaults(func=cmd_reset_password)

    p = sub.add_parser("list-devices")
    p.add_argument("username")
    p.set_defaults(func=cmd_list_devices)

    p = sub.add_parser("revoke-device")
    p.add_argument("device_id")
    p.set_defaults(func=cmd_revoke_device)

    p = sub.add_parser("print-qr")
    p.add_argument("--base-url", help="override config's public_base_url")
    p.set_defaults(func=cmd_print_qr)

    # Mints the bot API credential. Touches neither the database nor config.yaml
    # — it only reveals a fresh token for the operator to place (§7, print-once).
    p = sub.add_parser("generate-agent-token")
    p.set_defaults(func=cmd_generate_agent_token)

    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
