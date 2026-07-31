"""The push registration contract: `PushRegisterRequest`, the body of
`POST /v1/push/register`.

`platform` is `Literal["android"]` — the only client that exists — rather
than an open string: widening it to a second platform is a one-line change
(architecture §7c), so there is nothing to gain by accepting a value this
hub cannot yet act on.

`token_or_topic` is the wire name because what it carries differs by the
sender eventually reading it — an FCM registration token or an ntfy topic —
though this contract model itself does not know or care which; it is stored
verbatim as `push_registrations.token`.
"""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, ConfigDict

from ..contract import contract_model


@contract_model
class PushRegisterRequest(BaseModel):
    """`POST /v1/push/register`'s body. The device is never named on the
    wire — it comes from the caller's own bearer token, so a device may only
    register itself."""

    model_config = ConfigDict(extra="forbid")

    platform: Literal["android"]
    token_or_topic: str
