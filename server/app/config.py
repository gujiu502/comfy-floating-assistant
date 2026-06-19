from __future__ import annotations

import os
import secrets
import warnings
from dataclasses import dataclass
from pathlib import Path


def _positive_int(name: str, default: int) -> int:
    raw = os.getenv(name)
    if raw is None:
        return default
    try:
        value = int(raw)
    except ValueError as exc:
        raise ValueError(f"{name} must be an integer") from exc
    if value <= 0:
        raise ValueError(f"{name} must be greater than zero")
    return value


@dataclass(frozen=True, slots=True)
class Settings:
    pdf_root: Path
    upload_root: Path
    database_path: Path
    jwt_secret: str
    app_client_token: str | None = None
    app_upload_token: str | None = None
    jwt_expire_minutes: int = 480
    max_upload_bytes: int = 512 * 1024 * 1024
    upload_chunk_bytes: int = 8 * 1024 * 1024
    allowed_hosts: tuple[str, ...] = ("testserver", "localhost", "127.0.0.1")
    admin_username: str | None = None
    admin_password: str | None = None
    app_env: str = "development"

    @classmethod
    def from_env(cls) -> "Settings":
        server_root = Path(__file__).resolve().parents[1]
        app_env = os.getenv("APP_ENV", "development").strip().lower()
        jwt_secret = os.getenv("JWT_SECRET", "").strip()

        if not jwt_secret:
            if app_env == "production":
                raise ValueError("JWT_SECRET is required when APP_ENV=production")
            jwt_secret = secrets.token_urlsafe(48)
            warnings.warn(
                "JWT_SECRET is unset; using an ephemeral development secret",
                RuntimeWarning,
                stacklevel=2,
            )
        elif len(jwt_secret) < 32:
            raise ValueError("JWT_SECRET must contain at least 32 characters")

        app_client_token = os.getenv("APP_CLIENT_TOKEN")
        if app_client_token:
            app_client_token = app_client_token.strip()
            if len(app_client_token) < 32:
                raise ValueError("APP_CLIENT_TOKEN must contain at least 32 characters")

        app_upload_token = os.getenv("APP_UPLOAD_TOKEN")
        if app_upload_token:
            app_upload_token = app_upload_token.strip()
            if len(app_upload_token) < 32:
                raise ValueError("APP_UPLOAD_TOKEN must contain at least 32 characters")

        admin_username = os.getenv("ADMIN_USERNAME")
        admin_password = os.getenv("ADMIN_PASSWORD")
        if bool(admin_username) != bool(admin_password):
            raise ValueError("ADMIN_USERNAME and ADMIN_PASSWORD must be set together")
        if admin_password and len(admin_password) < 12:
            raise ValueError("ADMIN_PASSWORD must contain at least 12 characters")

        return cls(
            pdf_root=Path(os.getenv("PDF_ROOT", server_root / "data" / "pdfs"))
            .expanduser()
            .resolve(),
            upload_root=Path(
                os.getenv("UPLOAD_ROOT", server_root / "data" / "uploads")
            )
            .expanduser()
            .resolve(),
            database_path=Path(
                os.getenv("DATABASE_PATH", server_root / "data" / "app.db")
            )
            .expanduser()
            .resolve(),
            jwt_secret=jwt_secret,
            app_client_token=app_client_token or None,
            app_upload_token=app_upload_token or None,
            jwt_expire_minutes=_positive_int("JWT_EXPIRE_MINUTES", 480),
            max_upload_bytes=_positive_int(
                "MAX_UPLOAD_BYTES", 512 * 1024 * 1024
            ),
            upload_chunk_bytes=_positive_int(
                "UPLOAD_CHUNK_BYTES", 8 * 1024 * 1024
            ),
            allowed_hosts=tuple(
                host.strip()
                for host in os.getenv(
                    "ALLOWED_HOSTS",
                    "pdf.gujiu502.top,localhost,127.0.0.1,testserver",
                ).split(",")
                if host.strip()
            ),
            admin_username=admin_username.strip() if admin_username else None,
            admin_password=admin_password,
            app_env=app_env,
        )
