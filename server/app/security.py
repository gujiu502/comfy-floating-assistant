from __future__ import annotations

import base64
import hashlib
import hmac
import secrets
from datetime import UTC, datetime, timedelta
from typing import Any

import jwt
from jwt import InvalidTokenError
from pwdlib import PasswordHash


PASSWORD_ITERATIONS = 310_000
PASSWORD_HASH = PasswordHash.recommended()


def hash_password(password: str) -> str:
    return PASSWORD_HASH.hash(password)


def verify_password(password: str, encoded: str) -> bool:
    valid, _ = verify_password_and_update(password, encoded)
    return valid


def verify_password_and_update(password: str, encoded: str) -> tuple[bool, str | None]:
    if not encoded.startswith("pbkdf2_sha256$"):
        try:
            return PASSWORD_HASH.verify_and_update(password, encoded)
        except (ValueError, TypeError):
            return False, None

    try:
        algorithm, iterations, salt_b64, digest_b64 = encoded.split("$", 3)
        if algorithm != "pbkdf2_sha256":
            return False, None
        salt = base64.urlsafe_b64decode(salt_b64.encode("ascii"))
        expected = base64.urlsafe_b64decode(digest_b64.encode("ascii"))
        actual = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), salt, int(iterations)
        )
    except (ValueError, TypeError):
        return False, None
    valid = hmac.compare_digest(actual, expected)
    return valid, hash_password(password) if valid else None


def create_access_token(
    *, username: str, role: str, secret: str, expire_minutes: int
) -> str:
    now = datetime.now(UTC)
    payload = {
        "sub": username,
        "role": role,
        "iat": now,
        "exp": now + timedelta(minutes=expire_minutes),
        "iss": "gujiu-pdf",
    }
    return jwt.encode(payload, secret, algorithm="HS256")


def decode_access_token(token: str, secret: str) -> dict[str, Any]:
    return jwt.decode(
        token,
        secret,
        algorithms=["HS256"],
        issuer="gujiu-pdf",
        options={"require": ["sub", "exp", "iat", "iss"]},
    )


__all__ = [
    "InvalidTokenError",
    "create_access_token",
    "decode_access_token",
    "hash_password",
    "verify_password",
    "verify_password_and_update",
]
