"""The pairing payload is a contract with the Android app.

`ConnectPayload.parse` on the phone reads exactly one query key: base_url.
There is no agent identity anywhere in this link — one agent connects to the
hub at a time, and the app never chooses between agents (`ARCH §4`). These
tests pin that shape: if a query key is ever added, every phone silently
starts pairing against a link the client wasn't built to read.
"""

from __future__ import annotations

from urllib.parse import parse_qs, unquote, urlparse

from jarvis_app_backend.pairing import PAIRING_PREFIX, pairing_url


def _query(url: str) -> dict[str, str]:
    return {k: v[0] for k, v in parse_qs(urlparse(url).query).items()}


def _base_url_generic_decode(url: str) -> str:
    # A generic URI decoder — %-decoding only, NOT the form-decoding `+`→space
    # that `parse_qs` applies. This is what a URI parser on another platform
    # does, so it is the honest test of whether the two sides agree.
    raw = urlparse(url).query.split("base_url=", 1)[1]
    return unquote(raw)


def test_payload_carries_base_url_and_nothing_else():
    url = pairing_url("https://box.example.ts.net")

    assert url.startswith(PAIRING_PREFIX + "?")
    assert _query(url) == {"base_url": "https://box.example.ts.net"}


def test_no_agent_identity_on_the_link():
    url = pairing_url("https://box.example.ts.net")
    assert "agent_id" not in url
    assert "agent_name" not in url


def test_base_url_survives_percent_encoding_intact():
    # urlencode escapes the scheme's :// . The app URL-decodes, so it must come
    # back byte-identical; a base_url that arrives mangled points the phone at
    # nothing.
    url = pairing_url("https://box.example.ts.net")

    assert "base_url=https%3A%2F%2Fbox.example.ts.net" in url
    assert _query(url)["base_url"] == "https://box.example.ts.net"


def test_a_space_encodes_as_percent_20_not_plus():
    # The consumer is a URI parser on another platform, which %-decodes but
    # does NOT read `+` as space (that is form-decoding). Encoding a space as
    # `+` would round-trip in this suite's `parse_qs` yet arrive as a literal
    # `+` on the phone. So the encoder must emit `%20`, and a generic decoder
    # must recover the space.
    url = pairing_url("https://box.example.ts.net/a b")
    assert "%20" in url
    assert "+" not in urlparse(url).query
    assert _base_url_generic_decode(url) == "https://box.example.ts.net/a b"


def test_special_characters_round_trip():
    # A Funnel URL can carry a port and reserved characters; encode/decode
    # must be exact or the phone connects to the wrong address (or none).
    # Decoded generically (not form-decoded), as the phone will.
    weird = "https://box.example.ts.net:8443/a b?c=d&e"
    assert _base_url_generic_decode(pairing_url(weird)) == weird


def test_unicode_base_url_round_trips():
    # An IDN or a unicode path must survive as UTF-8 percent-encoding both ways.
    weird = "https://box.exämple.ts.net/café"
    assert _base_url_generic_decode(pairing_url(weird)) == weird


def test_a_trailing_slash_is_dropped():
    # The app appends "/v1/health"; a kept slash would produce a "//v1/health".
    assert _query(pairing_url("https://box.example.ts.net/"))["base_url"] == (
        "https://box.example.ts.net"
    )


def test_http_is_expressible_for_the_dev_loop():
    # The app can no longer TYPE an http address, so the adb-reverse dev loop
    # depends on being able to carry one in a pairing link.
    assert _query(pairing_url("http://localhost:8001"))["base_url"] == ("http://localhost:8001")
