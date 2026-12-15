#!/usr/bin/env python3
"""Tracked CLI for local Hub + fake_agent + headless Android emulator verification.

Runtime state (SQLite DB, generated config.yaml, PIDs, logs) stays inside the
gitignored ``hub/.dev-hub/`` directory (overridable via ``--state-dir``).

Subcommands:
    up       Start local Hub (:8000), optional seed, fake_agent, and optional emulator
    seed     Seed a deterministic multi-day thread into the local Hub SQLite DB
    nav      Jump the debug APK directly to a screen via EXTRA_DEBUG_ROUTE
    capture  Capture screenshot.png, uiautomator.xml, and StrictMode logcat bundle
    status   Report Hub, fake_agent, emulator, and adb reverse status
    down     Stop fake_agent, Hub, and optionally the emulator
"""
from __future__ import annotations

import argparse
import json
import os
import re
import signal
import sqlite3
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

REPO_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_STATE_DIR = REPO_ROOT / "hub" / ".dev-hub"
DEFAULT_PORT = 8000
DEFAULT_AVD = "jarvis-pixel-36"
DEBUG_PACKAGE = "com.jarvis.app.debug"
DEBUG_ACTIVITY = f"{DEBUG_PACKAGE}/com.jarvis.app.MainActivity"
EXTRA_DEBUG_ROUTE = "com.jarvis.app.extra.DEBUG_ROUTE"
DEV_USER = "demo"
DEV_PASS = "demo-pass-4207"
DEV_AGENT_TOKEN = "dev-agent-token-local"

# Must stay in 1:1 sync with android/.../ui/navigation/DebugRoute.kt (verified by CI).
DEBUG_ROUTES: tuple[str, ...] = (
    "chat",
    "collections",
    "fitness",
    "memory",
    "search",
    "settings",
    "travel",
)

STRICTMODE_RE = re.compile(r"StrictMode policy violation", re.IGNORECASE)


def find_sdk_root() -> Path:
    for env_var in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        val = os.environ.get(env_var)
        if val and Path(val).is_dir():
            return Path(val)
    for candidate in (Path.home() / "Android" / "Sdk", Path.home() / "android-sdk"):
        if candidate.is_dir():
            return candidate
    return Path.home() / "Android" / "Sdk"


def find_adb() -> str:
    sdk_adb = find_sdk_root() / "platform-tools" / "adb"
    if sdk_adb.is_file():
        return str(sdk_adb)
    return "adb"


def hub_python(repo_root: Path = REPO_ROOT) -> Path:
    venv_py = repo_root / "hub" / ".venv" / "bin" / "python"
    return venv_py if venv_py.is_file() else Path(sys.executable)


def build_config_yaml(
    state_dir: Path,
    port: int = DEFAULT_PORT,
    agent_token: str = DEV_AGENT_TOKEN,
    fcm_project_id: str | None = None,
    fcm_creds_path: Path | None = None,
) -> str:
    storage_dir = state_dir / "storage"
    lines = [
        f"storage_dir: {storage_dir}",
        f"public_base_url: http://localhost:{port}",
        f"agent_token: {agent_token}",
    ]
    if fcm_project_id and fcm_creds_path and fcm_creds_path.is_file():
        lines.extend(
            [
                "push_backend: fcm",
                f"fcm_project_id: {fcm_project_id}",
                f"fcm_credentials_path: {fcm_creds_path}",
            ]
        )
    return "\n".join(lines) + "\n"


def write_dev_config(
    state_dir: Path,
    port: int = DEFAULT_PORT,
    repo_root: Path = REPO_ROOT,
) -> Path:
    storage_dir = state_dir / "storage"
    storage_dir.mkdir(parents=True, exist_ok=True)

    fcm_creds = Path.home() / ".config" / "jarvis-hub" / "fcm-service-account.json"
    gs_path = repo_root / "android" / "app" / "google-services.json"
    fcm_project: str | None = None
    if gs_path.is_file():
        try:
            fcm_project = json.loads(gs_path.read_text(encoding="utf-8"))["project_info"]["project_id"]
        except (KeyError, ValueError, OSError):
            fcm_project = None

    cfg_path = state_dir / "config.yaml"
    cfg_path.write_text(
        build_config_yaml(
            state_dir=state_dir,
            port=port,
            fcm_project_id=fcm_project,
            fcm_creds_path=fcm_creds,
        ),
        encoding="utf-8",
    )
    return cfg_path


def seed_thread(db_path: Path, days: int = 10, zone: str = "Asia/Jerusalem") -> int:
    """Seed a deterministic multi-day chat thread into a Hub SQLite DB.

    Returns the number of inserted message rows.
    """
    tz = ZoneInfo(zone)
    utc = ZoneInfo("UTC")

    def to_utc(local_dt: datetime) -> str:
        return local_dt.replace(tzinfo=tz).astimezone(utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    con = sqlite3.connect(str(db_path))
    try:
        con.executescript(
            "DELETE FROM messages; DELETE FROM bot_updates; "
            "DELETE FROM sqlite_sequence WHERE name IN ('messages','bot_updates');"
        )
        today = datetime.now(tz).date()
        plan: list[tuple[int | None, int, int, str, str]] = [
            (None, 0, 0, "assistant", "Way back — this one carries a full year label."),
        ]
        for d in range(days, 0, -1):
            plan.append((d, 9, 15, "user", f"Morning note from {d} day(s) ago"))
            plan.append(
                (
                    d,
                    9,
                    16,
                    "assistant",
                    f"Got it — reply from {d} day(s) ago. Multi-line test bubble for scroll checks.",
                )
            )
            plan.append((d, 14, 30, "user", f"Afternoon follow-up, {d}d ago"))
            plan.append((d, 14, 31, "assistant", f"Acknowledged, {d}d ago."))
        plan.append(
            (
                1,
                1,
                30,
                "assistant",
                "Late-night one at 01:30 local — tests day bucketing across UTC midnight.",
            )
        )
        plan.append((0, 9, 0, "user", "Today's opener"))
        plan.append((0, 9, 1, "assistant", "Morning! Reply for today."))

        rows = []
        for days_ago, hh, mm, role, text in plan:
            if days_ago is None:
                local = datetime(2025, 11, 4, hh, mm)
            else:
                day = today - timedelta(days=days_ago)
                local = datetime(day.year, day.month, day.day, hh, mm)
            ts = to_utc(local)
            if role == "user":
                rows.append((str(uuid.uuid4()), role, text, None, '{"source":"user"}', ts, ts, ts, ts))
            else:
                rows.append((None, role, text, None, '{"source":"agent"}', None, None, ts, ts))

        con.executemany(
            "INSERT INTO messages "
            "(client_msg_id, role, text, blocks, meta, client_ts, delivered_at, created_at, updated_at) "
            "VALUES (?,?,?,?,?,?,?,?,?)",
            rows,
        )
        con.commit()
        count: int = con.execute("SELECT COUNT(*) FROM messages").fetchone()[0]
        return count
    finally:
        con.close()


def hub_health(port: int = DEFAULT_PORT) -> dict | None:
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/v1/health", timeout=2) as resp:
            if resp.status == 200:
                return json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, ValueError, OSError):
        return None
    return None


def emulator_serial(adb: str | None = None) -> str | None:
    adb_bin = adb or find_adb()
    try:
        out = subprocess.check_output([adb_bin, "devices"], text=True, stderr=subprocess.DEVNULL)
    except (subprocess.CalledProcessError, FileNotFoundError):
        return None
    for line in out.splitlines():
        m = re.match(r"^(emulator-\d+)\s+device\b", line)
        if m:
            return m.group(1)
    return None


def resolve_serial(explicit: str | None, adb: str | None = None) -> str:
    if explicit:
        return explicit
    serial = emulator_serial(adb)
    if not serial:
        raise SystemExit(
            "No running emulator-* found on adb. Start one with `scripts/app_verify.py up --emulator` "
            "or pass `--serial <id>` explicitly."
        )
    return serial


def build_nav_command(serial: str, route: str, adb: str = "adb") -> list[str]:
    if route not in DEBUG_ROUTES:
        raise ValueError(f"Unknown route {route!r}; expected one of: {', '.join(DEBUG_ROUTES)}")
    return [
        adb,
        "-s",
        serial,
        "shell",
        "am",
        "start",
        "-n",
        DEBUG_ACTIVITY,
        "--es",
        EXTRA_DEBUG_ROUTE,
        route,
    ]


def check_strictmode_log(log_text: str) -> list[str]:
    return [line for line in log_text.splitlines() if STRICTMODE_RE.search(line)]


def _stop_pidfile(pidfile: Path, label: str) -> None:
    if not pidfile.is_file():
        print(f"{label}: not running (no pidfile)")
        return
    try:
        pid = int(pidfile.read_text(encoding="utf-8").strip())
        os.kill(pid, signal.SIGTERM)
        print(f"{label}: stopped (pid {pid})")
    except (ValueError, ProcessLookupError, PermissionError):
        print(f"{label}: stale pidfile removed")
    finally:
        pidfile.unlink(missing_ok=True)


def _start_emulator(state_dir: Path, avd: str, adb_bin: str) -> str:
    existing = emulator_serial(adb_bin)
    if existing:
        return existing
    sdk = find_sdk_root()
    emu_bin = sdk / "emulator" / "emulator"
    log_path = state_dir / "emulator.log"
    cmd = (
        f"ANDROID_SDK_ROOT='{sdk}' nohup '{emu_bin}' -avd '{avd}' -no-window -no-audio "
        f"-no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 2048 "
        f"-netdelay none -netspeed full -no-metrics >'{log_path}' 2>&1 &"
    )
    subprocess.run(["sg", "kvm", "-c", cmd], check=True)
    serial = None
    for _ in range(120):
        serial = emulator_serial(adb_bin)
        if serial:
            break
        time.sleep(2)
    if not serial:
        raise SystemExit(f"Emulator never appeared on adb; see {log_path}")
    for _ in range(180):
        res = subprocess.run(
            [adb_bin, "-s", serial, "shell", "getprop", "sys.boot_completed"],
            capture_output=True,
            text=True,
        )
        if res.stdout.strip() == "1":
            return serial
        time.sleep(2)
    raise SystemExit(f"Emulator {serial} did not finish booting; see {log_path}")


def cmd_up(args: argparse.Namespace) -> int:
    state_dir = Path(args.state_dir).resolve()
    cfg_path = write_dev_config(state_dir, port=args.port)
    py = hub_python()

    # Idempotent demo user creation (initializes DB schema on first run).
    subprocess.run(
        [
            str(py),
            "-m",
            "jarvis_app_backend.cli",
            "--storage-dir",
            str(state_dir / "storage"),
            "create-user",
            DEV_USER,
            "--password",
            DEV_PASS,
        ],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )

    if args.seed == "thread":
        db_path = state_dir / "storage" / "jarvis.sqlite"
        n = seed_thread(db_path, days=args.days)
        print(f"seeded {n} messages into {db_path}")

    if hub_health(args.port) is None:
        hub_log = (state_dir / "hub.log").open("wb")
        env = {**os.environ, "JARVIS_APP_CONFIG": str(cfg_path)}
        proc = subprocess.Popen(
            [
                str(py),
                "-m",
                "uvicorn",
                "jarvis_app_backend.app:app",
                "--host",
                "127.0.0.1",
                "--port",
                str(args.port),
            ],
            cwd=str(REPO_ROOT),
            env=env,
            stdout=hub_log,
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        (state_dir / "hub.pid").write_text(f"{proc.pid}\n", encoding="utf-8")
        for _ in range(30):
            if hub_health(args.port) is not None:
                break
            time.sleep(0.3)
        if hub_health(args.port) is None:
            raise SystemExit(f"Hub failed to start on :{args.port}; see {state_dir / 'hub.log'}")
        print(f"hub started on http://127.0.0.1:{args.port} (pid {proc.pid})")
    else:
        print(f"hub already up on http://127.0.0.1:{args.port}")

    if not args.no_fake_agent:
        fa_pidfile = state_dir / "fake_agent.pid"
        _stop_pidfile(fa_pidfile, "fake_agent")
        fa_log = (state_dir / "fake_agent.log").open("wb")
        proc = subprocess.Popen(
            [
                str(py),
                str(REPO_ROOT / "hub" / "scripts" / "fake_agent.py"),
                "--base-url",
                f"http://127.0.0.1:{args.port}",
                "--token",
                DEV_AGENT_TOKEN,
            ],
            cwd=str(REPO_ROOT / "hub"),
            stdout=fa_log,
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        fa_pidfile.write_text(f"{proc.pid}\n", encoding="utf-8")
        print(f"fake_agent started (pid {proc.pid})")

    adb_bin = find_adb()
    serial = args.serial
    if args.emulator:
        serial = _start_emulator(state_dir, args.avd, adb_bin)
    elif serial is None:
        serial = emulator_serial(adb_bin)

    if serial:
        subprocess.run(
            [adb_bin, "-s", serial, "reverse", f"tcp:{args.port}", f"tcp:{args.port}"],
            check=True,
        )
        print(f"adb reverse ready on {serial} (tcp:{args.port})")
        if args.onboard:
            subprocess.run(
                [
                    adb_bin,
                    "-s",
                    serial,
                    "shell",
                    "am",
                    "start",
                    "-a",
                    "android.intent.action.VIEW",
                    "-d",
                    f"jarvisapp://connect?base_url=http://localhost:{args.port}",
                    DEBUG_PACKAGE,
                ],
                check=True,
            )
            print(f"launched onboarding deep link on {serial}")
    else:
        print("adb: no running emulator detected (pass --emulator or --serial <id> to wire tunnel)")
    return 0


def cmd_seed(args: argparse.Namespace) -> int:
    db_path = Path(args.state_dir).resolve() / "storage" / "jarvis.sqlite"
    if not db_path.is_file():
        raise SystemExit(f"DB not found at {db_path}; run `scripts/app_verify.py up` first.")
    n = seed_thread(db_path, days=args.days, zone=args.zone)
    print(f"seeded {n} messages into {db_path}")
    return 0


def cmd_nav(args: argparse.Namespace) -> int:
    adb_bin = find_adb()
    serial = resolve_serial(args.serial, adb_bin)
    cmd = build_nav_command(serial, args.route, adb=adb_bin)
    subprocess.run(cmd, check=True)
    print(f"navigated {serial} -> {args.route}")
    return 0


def cmd_capture(args: argparse.Namespace) -> int:
    adb_bin = find_adb()
    serial = resolve_serial(args.serial, adb_bin)
    out_dir = Path(args.out).resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    shot_path = out_dir / f"{args.name}.png"
    xml_path = out_dir / f"{args.name}_ui.xml"
    log_path = out_dir / f"{args.name}_strictmode.txt"
    health_path = out_dir / f"{args.name}_hub_health.json"

    subprocess.run([adb_bin, "-s", serial, "shell", "screencap", "-p", "/sdcard/_verify.png"], check=True)
    subprocess.run([adb_bin, "-s", serial, "pull", "/sdcard/_verify.png", str(shot_path)], check=True)
    subprocess.run([adb_bin, "-s", serial, "shell", "rm", "-f", "/sdcard/_verify.png"], check=False)

    subprocess.run([adb_bin, "-s", serial, "shell", "uiautomator", "dump", "/sdcard/_verify_ui.xml"], check=True)
    subprocess.run([adb_bin, "-s", serial, "pull", "/sdcard/_verify_ui.xml", str(xml_path)], check=True)
    subprocess.run([adb_bin, "-s", serial, "shell", "rm", "-f", "/sdcard/_verify_ui.xml"], check=False)

    log_res = subprocess.run(
        [adb_bin, "-s", serial, "logcat", "-d", "-s", "StrictMode:W", "AndroidRuntime:E"],
        capture_output=True,
        text=True,
        check=False,
    )
    log_path.write_text(log_res.stdout, encoding="utf-8")

    health = hub_health(args.port)
    health_path.write_text(json.dumps(health or {"status": "unreachable"}, indent=2) + "\n", encoding="utf-8")

    violations = check_strictmode_log(log_res.stdout)
    print(f"captured bundle in {out_dir}: {shot_path.name}, {xml_path.name}, {log_path.name}")
    if violations:
        print(f"FAIL: {len(violations)} StrictMode violation(s) detected:", file=sys.stderr)
        for line in violations[:10]:
            print(f"  {line}", file=sys.stderr)
        return 1
    return 0


def cmd_status(args: argparse.Namespace) -> int:
    health = hub_health(args.port)
    print(f"hub (:{args.port}): {'UP' if health else 'DOWN'}")
    adb_bin = find_adb()
    serial = args.serial or emulator_serial(adb_bin)
    if serial:
        print(f"emulator: {serial}")
        subprocess.run([adb_bin, "-s", serial, "reverse", "--list"], check=False)
    else:
        print("emulator: stopped")
    return 0


def cmd_down(args: argparse.Namespace) -> int:
    state_dir = Path(args.state_dir).resolve()
    _stop_pidfile(state_dir / "fake_agent.pid", "fake_agent")
    _stop_pidfile(state_dir / "hub.pid", "hub")
    if args.emulator:
        adb_bin = find_adb()
        serial = args.serial or emulator_serial(adb_bin)
        if serial:
            subprocess.run([adb_bin, "-s", serial, "emu", "kill"], check=False)
            print(f"emulator: killed {serial}")
        else:
            print("emulator: not running")
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(description="Local Hub + Android debug verification CLI.")
    p.add_argument("--state-dir", default=str(DEFAULT_STATE_DIR), help="Gitignored runtime state dir.")
    p.add_argument("--port", type=int, default=DEFAULT_PORT, help="Local Hub port (default 8000).")
    sub = p.add_subparsers(dest="command", required=True)

    up = sub.add_parser("up", help="Start local Hub, fake_agent, and optional emulator.")
    up.add_argument("--seed", choices=("none", "thread"), default="none")
    up.add_argument("--days", type=int, default=10)
    up.add_argument("--emulator", action="store_true", help="Boot headless AVD if not already running.")
    up.add_argument("--avd", default=DEFAULT_AVD)
    up.add_argument("--no-fake-agent", action="store_true")
    up.add_argument("--onboard", action="store_true", help="Launch debug deep-link onboarding.")
    up.add_argument("--serial", default=None, help="Pin explicit adb serial (default: emulator-*).")
    up.set_defaults(func=cmd_up)

    seed = sub.add_parser("seed", help="Seed deterministic multi-day thread into local Hub DB.")
    seed.add_argument("--days", type=int, default=10)
    seed.add_argument("--zone", default="Asia/Jerusalem")
    seed.set_defaults(func=cmd_seed)

    nav = sub.add_parser("nav", help="Jump debug app directly to a destination.")
    nav.add_argument("route", choices=DEBUG_ROUTES)
    nav.add_argument("--serial", default=None)
    nav.set_defaults(func=cmd_nav)

    cap = sub.add_parser("capture", help="Capture screenshot, UI XML, and StrictMode log bundle.")
    cap.add_argument("name", help="Scenario prefix for output files.")
    cap.add_argument("--out", required=True, help="Output directory for evidence bundle.")
    cap.add_argument("--serial", default=None)
    cap.set_defaults(func=cmd_capture)

    st = sub.add_parser("status", help="Show Hub and emulator status.")
    st.add_argument("--serial", default=None)
    st.set_defaults(func=cmd_status)

    dn = sub.add_parser("down", help="Stop fake_agent, Hub, and optionally the emulator.")
    dn.add_argument("--emulator", action="store_true")
    dn.add_argument("--serial", default=None)
    dn.set_defaults(func=cmd_down)
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
