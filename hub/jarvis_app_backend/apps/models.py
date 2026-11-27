"""What an agent declares when it publishes an app.

A manifest names a namespace, a label, and the entry points the agent will
answer. It carries no data and no layout: the client owns the screen, the agent
owns the data, and the hub owns only the routing between them.

`ns`, an entry `id`, and a param name are all **identifiers**, and the charset
below is deliberately narrow because they are about to appear in a URL path and
in a query string. Anything permitting `.`, `/`, `%` or uppercase would put path
traversal, percent-decoding and case-folding between the client's request and
the entry it names — three classes of ambiguity for no expressive gain, since
these are keys chosen by whoever writes the agent, not prose.
"""

from __future__ import annotations

from typing import Annotated, Any, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, model_validator

from ..contract import contract_model

#: Lowercase, digits and underscore, opening on a letter. See the module
#: docstring for why this is not negotiable per-field.
_IDENTIFIER = r"^[a-z][a-z0-9_]{0,31}$"

Identifier = Annotated[str, Field(pattern=_IDENTIFIER)]


@contract_model
class AppEntry(BaseModel):
    """One callable entry point on an app.

    `id` is a name the **agent** routes on — never a path the hub dials. The hub
    holds no agent URL and no way to acquire one (architecture §6), so an entry
    that read as a path would be describing a call nobody can make.

    `method` is per entry rather than per app so a read and a write can live
    side by side under one namespace. It is the hub's only way to know that a
    request is safe, which is what lets a write be refused here rather than a
    round-trip later.
    """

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


@contract_model
class AppManifest(BaseModel):
    """One app, as the agent publishes it.

    An app with no entries is refused: nothing about it could ever be called, so
    it would draw an icon that cannot lead anywhere — the dead affordance the
    client is built to avoid rather than render.
    """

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


#: The declare body. The uniqueness check rides the type rather than the route
#: so that a malformed set is refused by the same validation pass as a malformed
#: manifest — one 422, one shape of error, nothing for a handler to remember.
AppManifests = Annotated[list[AppManifest], AfterValidator(_unique_namespaces)]


@contract_model
class AppQueryError(BaseModel):
    """An app-level failure, as the agent reports it.

    `code` is a **closed** vocabulary the hub maps to a status. It is closed
    rather than passed through because passing it through would hand the agent
    control of the hub's own status codes — including the ones a client
    branches on, like `401`. An unrecognised code still produces an answer, but
    a `502`: the agent replied with something the hub cannot honour.
    """

    model_config = ConfigDict(extra="forbid")

    code: str
    message: str


@contract_model
class AppQueryResult(BaseModel):
    """What the agent posts back for a parked query: a payload, or a failure.

    Exactly one of `data`/`error`, and the discriminator has to be in the body
    because this leg has no status code of its own to carry it — the agent is
    POSTing an answer, so the HTTP result describes whether the *hub accepted
    the answer*, not whether the query succeeded. The client's leg needs no such
    wrapper: there a status code exists, so `data` is returned raw.

    `data` is `Any`, and deliberately un-modelled. The hub relays an app's
    payload without interpreting it; a model here would mean the hub knowing
    what each app's data looks like, which is the coupling this whole path
    exists to avoid.
    """

    model_config = ConfigDict(extra="forbid")

    data: Any | None = None
    error: AppQueryError | None = None

    @model_validator(mode="after")
    def _exactly_one(self) -> AppQueryResult:
        # `data` is Any, so "absent" cannot be inferred from falsiness — an app
        # legitimately answers with null, 0, [] or {}. Only the field's presence
        # in the payload distinguishes them.
        has_data = "data" in self.model_fields_set
        has_error = self.error is not None
        if has_data == has_error:
            raise ValueError("A result carries exactly one of `data` or `error`.")
        return self
