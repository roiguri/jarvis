"""The real argon2id parameters.

test_auth.py swaps in a cheap hasher for speed, so something has to assert that
the shipped configuration is the one that was approved. If someone lowers these
to make tests faster, this fails.
"""

from __future__ import annotations

import pytest

from jarvis_app_backend.auth import passwords


def test_production_parameters_match_rfc9106_second_profile():
    h = passwords._hasher
    assert h.memory_cost == 64 * 1024  # 64 MiB
    assert h.time_cost == 3
    assert h.parallelism == 4
    assert h.hash_len == 32
    assert h.salt_len == 16


def test_hash_is_phc_format_with_salt_and_params():
    stored = passwords.hash_password("a sufficiently long password")
    assert stored.startswith("$argon2id$v=19$m=65536,t=3,p=4$")
    # Salt is embedded, so the same password hashes differently every time.
    assert stored != passwords.hash_password("a sufficiently long password")


def test_verify_accepts_correct_and_rejects_wrong():
    stored = passwords.hash_password("a sufficiently long password")
    assert passwords.verify_password(stored, "a sufficiently long password")
    assert not passwords.verify_password(stored, "not the password")


def test_verify_never_raises_on_a_corrupt_hash():
    """A mangled DB row must fail closed, not 500 the sign-in endpoint."""
    assert not passwords.verify_password("not-a-phc-string", "whatever")
    assert not passwords.verify_password("", "whatever")


def test_short_passwords_rejected_when_set():
    with pytest.raises(passwords.WeakPasswordError):
        passwords.hash_password("short")


def test_policy_applies_only_to_new_passwords():
    """Tightening the policy must not lock out an existing short password."""
    stored = passwords._hasher.hash("short")  # bypasses policy, as an old row would
    assert passwords.verify_password(stored, "short")


def test_needs_rehash_detects_weaker_params():
    from argon2 import PasswordHasher

    weak = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1).hash("x")
    assert passwords.needs_rehash(weak)
    assert not passwords.needs_rehash(passwords.hash_password("a sufficiently long password"))


def test_needs_rehash_on_garbage_is_true():
    assert passwords.needs_rehash("not-a-phc-string")
