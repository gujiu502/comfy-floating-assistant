from __future__ import annotations

import os
from collections.abc import Iterator

import pytest
from fastapi.testclient import TestClient

os.environ.setdefault(
    "JWT_SECRET", "pytest-bootstrap-secret-0123456789-abcdefghijklmnop"
)

from app.config import Settings
from app.main import create_app


TEST_ADMIN = "test-admin"
TEST_PASSWORD = "test-password-strong"
TEST_APP_TOKEN = "test-app-token-0123456789-abcdefghijklm"
TEST_UPLOAD_TOKEN = "test-upload-token-0123456789-abcdefghij"


@pytest.fixture
def settings(tmp_path) -> Settings:
    return Settings(
        pdf_root=tmp_path / "pdfs",
        upload_root=tmp_path / "uploads",
        database_path=tmp_path / "app.db",
        jwt_secret="test-jwt-secret-0123456789-abcdefghijklmnop",
        app_client_token=TEST_APP_TOKEN,
        app_upload_token=TEST_UPLOAD_TOKEN,
        admin_username=TEST_ADMIN,
        admin_password=TEST_PASSWORD,
        app_env="test",
        max_upload_bytes=1024 * 1024,
        upload_chunk_bytes=16,
    )


@pytest.fixture
def client(settings: Settings) -> Iterator[TestClient]:
    with TestClient(create_app(settings)) as test_client:
        yield test_client


@pytest.fixture
def auth_headers(client: TestClient) -> dict[str, str]:
    response = client.post(
        "/api/v1/auth/login",
        json={"username": TEST_ADMIN, "password": TEST_PASSWORD},
    )
    assert response.status_code == 200
    return {"Authorization": f"Bearer {response.json()['access_token']}"}


@pytest.fixture
def app_headers() -> dict[str, str]:
    return {"X-App-Token": TEST_APP_TOKEN}


@pytest.fixture
def upload_headers() -> dict[str, str]:
    return {"X-App-Upload-Token": TEST_UPLOAD_TOKEN}
