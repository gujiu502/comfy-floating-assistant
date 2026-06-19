from fastapi.testclient import TestClient

from conftest import TEST_ADMIN, TEST_PASSWORD


def test_health_and_admin_page_are_public(client: TestClient) -> None:
    health = client.get("/api/v1/health")
    assert health.status_code == 200
    assert health.json() == {"status": "ok"}

    page = client.get("/")
    assert page.status_code == 200
    assert "故旧 PDF 管理台" in page.text


def test_login_returns_jwt_and_rejects_bad_password(client: TestClient) -> None:
    rejected = client.post(
        "/api/v1/auth/login",
        json={"username": TEST_ADMIN, "password": "incorrect-password"},
    )
    assert rejected.status_code == 401

    accepted = client.post(
        "/api/v1/auth/login",
        json={"username": TEST_ADMIN, "password": TEST_PASSWORD},
    )
    assert accepted.status_code == 200
    body = accepted.json()
    assert body["token_type"] == "bearer"
    assert body["access_token"]
    assert body["user"] == {"username": TEST_ADMIN, "role": "admin"}
    assert accepted.headers["content-security-policy"].startswith("default-src 'self'")
    assert accepted.headers["x-content-type-options"] == "nosniff"


def test_login_is_rate_limited(client: TestClient) -> None:
    for _ in range(6):
        response = client.post(
            "/api/v1/auth/login",
            json={"username": "rate-limited", "password": "incorrect-password"},
        )
        assert response.status_code == 401
    blocked = client.post(
        "/api/v1/auth/login",
        json={"username": "rate-limited", "password": "incorrect-password"},
    )
    assert blocked.status_code == 429


def test_read_routes_accept_app_token_but_mutations_do_not(
    client: TestClient, app_headers: dict[str, str]
) -> None:
    unauthenticated = client.get("/api/v1/files")
    assert unauthenticated.status_code == 401

    listed = client.get("/api/v1/files", headers=app_headers)
    assert listed.status_code == 200
    assert listed.json() == {"path": "", "items": []}

    invalid = client.get("/api/v1/files", headers={"X-App-Token": "wrong"})
    assert invalid.status_code == 401

    forbidden = client.post(
        "/api/v1/folders",
        headers=app_headers,
        json={"path": "android-folder"},
    )
    assert forbidden.status_code == 401
