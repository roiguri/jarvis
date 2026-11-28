"""Uniform non-2xx API error envelope shared across hub routes."""

from __future__ import annotations

from pydantic import BaseModel


class ApiErrorBody(BaseModel):
    """Structured error object nested under `{"error": ...}`."""

    code: str
    message: str
    detail: dict | None = None
    retry_after_s: int | None = None


class ApiError(BaseModel):
    """Uniform envelope returned for non-2xx responses."""

    error: ApiErrorBody
