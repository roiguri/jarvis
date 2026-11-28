"""App manifest and query-result wire shapes (`POST /bot/v1/apps*`)."""

from __future__ import annotations

from typing import Annotated, Any, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, model_validator

_IDENTIFIER = r"^[a-z][a-z0-9_]{0,31}$"

Identifier = Annotated[str, Field(pattern=_IDENTIFIER)]


class AppEntry(BaseModel):
    """One callable entry point on a published app."""

    model_config = ConfigDict(extra="forbid")

    id: Identifier
    method: Literal["GET", "POST"]
    params: list[Identifier] = Field(default_factory=list)


def _unique_entry_ids(entries: list[AppEntry]) -> list[AppEntry]:
    ids = [e.id for e in entries]
    duplicates = sorted({i for i in ids if ids.count(i) > 1})
    if duplicates:
        raise ValueError(f"duplicate entry ids: {', '.join(duplicates)}")
    return entries


class AppManifest(BaseModel):
    """One mini-app as published by an agent."""

    model_config = ConfigDict(extra="forbid")

    ns: Identifier
    name: str = Field(min_length=1, max_length=64)
    entries: Annotated[
        list[AppEntry],
        Field(min_length=1),
        AfterValidator(_unique_entry_ids),
    ]


def _unique_namespaces(manifests: list[AppManifest]) -> list[AppManifest]:
    namespaces = [m.ns for m in manifests]
    duplicates = sorted({n for n in namespaces if namespaces.count(n) > 1})
    if duplicates:
        raise ValueError(f"duplicate namespaces: {', '.join(duplicates)}")
    return manifests


AppManifests = Annotated[list[AppManifest], AfterValidator(_unique_namespaces)]


class AppQueryError(BaseModel):
    """An app-level failure reported by the agent for a parked query."""

    model_config = ConfigDict(extra="forbid")

    code: str
    message: str


class AppQueryResult(BaseModel):
    """Answer posted to `POST /bot/v1/apps/{query_id}/results`: exactly one of `data` or `error`."""

    model_config = ConfigDict(extra="forbid")

    data: Any | None = None
    error: AppQueryError | None = None

    @model_validator(mode="after")
    def _exactly_one(self) -> AppQueryResult:
        has_data = "data" in self.model_fields_set
        has_error = self.error is not None
        if has_data == has_error:
            raise ValueError("A result carries exactly one of `data` or `error`.")
        return self
