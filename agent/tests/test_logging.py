"""Per-request HTTP logs stay out of the journal, whichever client a library uses."""

import logging

import pytest

import main  # noqa: F401  (configures logging on import)


@pytest.mark.parametrize("client", ["httpx", "httpx2"])
def test_http_request_logs_are_suppressed(client):
    # The logger's own level: under pytest the root level already hides INFO.
    assert logging.getLogger(client).level >= logging.WARNING
