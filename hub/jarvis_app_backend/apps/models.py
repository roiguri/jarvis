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

from typing import Annotated, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field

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
