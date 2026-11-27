"""Uniform error responses.

Every non-2xx response is `{"error": {"code", "message", "retry_after_s"?, "detail"?}}`
(architecture §5, Conventions) — the body nested under a single `error` key,
`retry_after_s` inline rather than a header. Validation failures stay 422s:
an agent-side typo in a field the hub can validate must raise loudly, not
degrade into something that merely looks accepted.
"""

from __future__ import annotations

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from starlette.exceptions import HTTPException as StarletteHTTPException

from .contract import contract_model

# HTTP status -> stable machine-readable code the client can branch on.
_STATUS_CODES: dict[int, str] = {
    400: "bad_request",
    401: "unauthorized",
    403: "forbidden",
    404: "not_found",
    413: "payload_too_large",
    422: "validation_error",
    429: "rate_limited",
    500: "internal_error",
}


class ApiErrorBody(BaseModel):
    """The object nested under `"error"` — the part of the envelope a client
    actually branches on."""

    code: str
    message: str
    # Free-form, `code`-specific payload — validation's `{"errors": [...]}`
    # today, a block's resolved `{"state": ...}` on `already_resolved`. A
    # client branches on `code` first; `detail`'s shape follows from that.
    detail: dict | None = None
    retry_after_s: int | None = None


@contract_model
class ApiError(BaseModel):
    """The uniform envelope every non-2xx response uses (architecture §5,
    Conventions). Documented here, next to `_error_response`, which is what
    actually builds this shape by hand below — so `CONTRACT.md` describes the
    real runtime body rather than a second, hand-maintained copy of it."""

    error: ApiErrorBody


class ApiException(Exception):
    """Raised when the handler knows a more specific `code` than the status implies.

    401 alone can't tell a client whether to re-prompt for a password
    (`invalid_credentials`) or drop the token and return to the connect screen
    (`device_revoked`).
    """

    def __init__(
        self,
        status_code: int,
        code: str,
        message: str,
        detail: dict | None = None,
        retry_after_s: int | None = None,
    ) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message
        self.detail = detail
        self.retry_after_s = retry_after_s


def _error_response(
    status_code: int,
    message: str,
    detail: dict | None = None,
    code: str | None = None,
    retry_after_s: int | None = None,
) -> JSONResponse:
    body: dict = {"code": code or _STATUS_CODES.get(status_code, "error"), "message": message}
    if detail is not None:
        body["detail"] = detail
    if retry_after_s is not None:
        body["retry_after_s"] = retry_after_s
    return JSONResponse(status_code=status_code, content={"error": body})


async def _api_handler(_: Request, exc: ApiException) -> JSONResponse:
    return _error_response(exc.status_code, exc.message, exc.detail, exc.code, exc.retry_after_s)


# Pydantic's error dicts carry `input` (and sometimes `ctx`), which echo the
# *submitted value* back — for a "missing field" error that is the ENTIRE request
# body, password included. Return only what a client needs to fix its request:
# where the error is, what kind, and the message. Never reflect the input.
_SAFE_ERROR_KEYS = ("type", "loc", "msg")


async def _validation_handler(_: Request, exc: RequestValidationError) -> JSONResponse:
    errors = [{k: e[k] for k in _SAFE_ERROR_KEYS if k in e} for e in exc.errors()]
    # The plain code, not a named constant: starlette renamed its 422 constant
    # across versions (`_ENTITY` to `_CONTENT`), so either name is a bet on
    # which version is installed. The number itself has not moved.
    return _error_response(
        422,
        "Request body failed validation.",
        {"errors": errors},
    )


async def _http_handler(_: Request, exc: StarletteHTTPException) -> JSONResponse:
    return _error_response(exc.status_code, str(exc.detail))


def install_error_handlers(app: FastAPI) -> None:
    app.add_exception_handler(ApiException, _api_handler)
    app.add_exception_handler(RequestValidationError, _validation_handler)
    app.add_exception_handler(StarletteHTTPException, _http_handler)
