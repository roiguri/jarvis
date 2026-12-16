"""Standalone local HTTP server for the 60fps Jarvis Live Avatar Playground."""

from __future__ import annotations

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import mimetypes
from pathlib import Path


def serve_live_playground(
    *,
    parts_dir: Path,
    demo_media: Path | None = None,
    host: str = "127.0.0.1",
    port: int = 8765,
) -> ThreadingHTTPServer:
    """Create a local HTTP server serving `live.html`, `/parts/*`, and optional `/demo-audio`."""
    html_path = Path(__file__).resolve().parent / "live.html"
    parts_root = parts_dir.resolve()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args) -> None:  # noqa: A002
            pass

        def _send_file(self, path: Path, content_type: str | None = None) -> None:
            if not path.is_file():
                self.send_error(404)
                return
            data = path.read_bytes()
            ctype = content_type or mimetypes.guess_type(str(path))[0] or "application/octet-stream"
            self.send_response(200)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self) -> None:  # noqa: N802
            route = self.path.split("?", 1)[0]
            if route in ("/", "/index.html"):
                self._send_file(html_path, "text/html; charset=utf-8")
                return
            if route.startswith("/parts/"):
                rel = route[len("/parts/") :]
                target = (parts_root / rel).resolve()
                if target.parent == parts_root and target.suffix == ".png":
                    self._send_file(target, "image/png")
                    return
                self.send_error(404)
                return
            if route == "/demo-audio" and demo_media is not None and demo_media.is_file():
                self._send_file(demo_media)
                return
            self.send_error(404)

    return ThreadingHTTPServer((host, port), Handler)
