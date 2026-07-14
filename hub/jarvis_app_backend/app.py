"""The FastAPI application factory: the error envelope, the request-size
valve, and the mounted routes. Nothing else lands here — no lifespan, no
store, no agent wiring; those arrive with the slices that need them.
"""

from __future__ import annotations

from fastapi import FastAPI

from .errors import install_error_handlers
from .middleware import MAX_REQUEST_BYTES, MaxRequestSizeMiddleware
from .routes import health


def create_app() -> FastAPI:
    # FastAPI's own interactive docs are a second, framework-generated
    # rendering of the contract `docs/CONTRACT.md` already is — leaving them
    # on would put their routes in the endpoint list this file exports, and
    # a second contract surface on a publicly reachable hub (architecture §4)
    # that nothing here asks for.
    app = FastAPI(title="jarvis-app hub", docs_url=None, redoc_url=None, openapi_url=None)
    install_error_handlers(app)
    app.add_middleware(MaxRequestSizeMiddleware, max_bytes=MAX_REQUEST_BYTES)
    app.include_router(health.router, prefix="/v1", tags=["health"])
    return app


# A module-level instance: what `uvicorn jarvis_app_backend.app:app` serves,
# and what `contract.py` reads the mounted route list off.
app = create_app()
