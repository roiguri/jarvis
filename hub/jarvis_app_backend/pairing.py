"""The pairing payload: what the QR code encodes, and what a jarvisapp:// link carries.

One shape, one carrier query key: `base_url`. One agent connects to this hub at
a time, so there is no agent identity to name here — the app never chooses
between agents, and the link cannot carry a choice that doesn't exist.
"""

from __future__ import annotations

from urllib.parse import quote, urlencode

PAIRING_PREFIX = "jarvisapp://connect"


def pairing_url(base_url: str) -> str:
    """Build the pairing URL the app scans or opens.

    `base_url` is the address the PHONE reaches the hub on (the Funnel URL),
    not any address local to the machine the hub runs on.

    Encoded with `quote`, not the form-encoding default, so a space becomes
    `%20` rather than `+`. The consumer is a URI parser on another platform,
    and `%20` is unambiguous in every one of them; `+`-means-space is only a
    form-decoding convention, which a generic URI decoder does not apply. The
    two sides must agree without either knowing what the other chose.
    """
    query = urlencode({"base_url": base_url.rstrip("/")}, quote_via=quote)
    return f"{PAIRING_PREFIX}?{query}"
