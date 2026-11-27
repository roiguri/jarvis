"""Password hashing (argon2id).

Deliberately slow and memory-hard: a stolen database should be worthless.
Parameters are RFC 9106's second recommended profile (64 MiB / t=3 / p=4),
which measures ~75ms on the dev box — negligible once per sign-in, ruinous for
an offline cracker who must pay it (and 64 MiB) per guess.

The stored value is the full PHC string (`$argon2id$v=19$m=...$salt$tag`), not
a bare digest: it carries the salt and the parameters, so `needs_rehash` can
transparently upgrade an old hash at the next successful sign-in.
"""

from __future__ import annotations

from functools import lru_cache

from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError

# Enforced when a password is *set*, never when it is verified — tightening the
# policy must not lock out an existing account.
MIN_PASSWORD_LENGTH = 12

_hasher = PasswordHasher(
    time_cost=3,
    memory_cost=64 * 1024,  # KiB → 64 MiB
    parallelism=4,
    hash_len=32,
    salt_len=16,
)


class WeakPasswordError(ValueError):
    """Raised when a *new* password fails policy."""


def hash_password(password: str, *, enforce_policy: bool = True) -> str:
    """Hash a password, enforcing policy unless this is a re-hash.

    `enforce_policy=False` is for the transparent upgrade path in sign-in: that
    password already exists and was just proven correct. Applying today's policy
    to it would lock out the very account it belongs to — which is precisely
    what MIN_PASSWORD_LENGTH's contract promises not to do.
    """
    if enforce_policy and len(password) < MIN_PASSWORD_LENGTH:
        raise WeakPasswordError(f"password must be at least {MIN_PASSWORD_LENGTH} characters")
    return _hasher.hash(password)


def verify_password(stored_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(stored_hash, password)
    except (VerifyMismatchError, VerificationError, InvalidHashError):
        return False


def needs_rehash(stored_hash: str) -> bool:
    """True when `stored_hash` was made with weaker parameters than we now use."""
    try:
        return _hasher.check_needs_rehash(stored_hash)
    except InvalidHashError:
        return True


@lru_cache(maxsize=1)
def _dummy_hash() -> str:
    # Built once, lazily — computing it at import would cost ~75ms on every
    # `import jarvis_app_backend`, including in the CLI and in tests.
    return _hasher.hash("a password that is never anyone's password")


def verify_dummy() -> None:
    """Burn one argon2 verification against a throwaway hash.

    Called when the username does not exist. Without it, a missing user returns
    in ~0ms while a wrong password takes ~75ms, and that difference tells an
    attacker which usernames are real — so they can spend all their guesses on
    an account that exists.
    """
    verify_password(_dummy_hash(), "wrong")
