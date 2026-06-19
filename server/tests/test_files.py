from fastapi.testclient import TestClient
import hashlib


PDF_BYTES = b"%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF\n"


def test_pdf_lifecycle_and_range_download(
    client: TestClient,
    auth_headers: dict[str, str],
    app_headers: dict[str, str],
) -> None:
    created = client.post(
        "/api/v1/folders", headers=auth_headers, json={"path": "manuals"}
    )
    assert created.status_code == 201
    assert created.json() == {"path": "manuals"}

    uploaded = client.post(
        "/api/v1/files/upload",
        params={"path": "manuals"},
        headers=auth_headers,
        files={"file": ("guide.pdf", PDF_BYTES, "application/pdf")},
    )
    assert uploaded.status_code == 201
    assert uploaded.json() == {"path": "manuals/guide.pdf", "size": len(PDF_BYTES)}

    listed = client.get(
        "/api/v1/files", params={"path": "manuals"}, headers=app_headers
    )
    assert listed.status_code == 200
    assert listed.json()["items"][0]["name"] == "guide.pdf"

    ranged = client.get(
        "/api/v1/files/download",
        params={"path": "manuals/guide.pdf"},
        headers={**app_headers, "Range": "bytes=0-7"},
    )
    assert ranged.status_code == 206
    assert ranged.content == PDF_BYTES[:8]
    assert ranged.headers["content-range"] == f"bytes 0-7/{len(PDF_BYTES)}"
    assert ranged.headers["accept-ranges"] == "bytes"

    renamed = client.patch(
        "/api/v1/files",
        headers=auth_headers,
        json={"path": "manuals/guide.pdf", "new_path": "manuals/renamed.pdf"},
    )
    assert renamed.status_code == 200
    assert renamed.json() == {"path": "manuals/renamed.pdf"}

    deleted_file = client.delete(
        "/api/v1/files",
        params={"path": "manuals/renamed.pdf"},
        headers=auth_headers,
    )
    assert deleted_file.status_code == 204

    deleted_folder = client.delete(
        "/api/v1/files", params={"path": "manuals"}, headers=auth_headers
    )
    assert deleted_folder.status_code == 204


def test_rejects_traversal_non_pdf_and_non_empty_folder_delete(
    client: TestClient, auth_headers: dict[str, str]
) -> None:
    traversal = client.get(
        "/api/v1/files", params={"path": "../outside"}, headers=auth_headers
    )
    assert traversal.status_code == 400

    invalid_upload = client.post(
        "/api/v1/files/upload",
        headers=auth_headers,
        files={"file": ("notes.pdf", b"not a pdf", "application/pdf")},
    )
    assert invalid_upload.status_code == 400

    client.post("/api/v1/folders", headers=auth_headers, json={"path": "kept"})
    client.post(
        "/api/v1/files/upload",
        params={"path": "kept"},
        headers=auth_headers,
        files={"file": ("inside.pdf", PDF_BYTES, "application/pdf")},
    )
    non_empty = client.delete(
        "/api/v1/files", params={"path": "kept"}, headers=auth_headers
    )
    assert non_empty.status_code == 409


def test_stats_include_storage_users_and_activity(
    client: TestClient, auth_headers: dict[str, str]
) -> None:
    client.post(
        "/api/v1/files/upload",
        headers=auth_headers,
        files={"file": ("one.pdf", PDF_BYTES, "application/pdf")},
    )
    stats = client.get("/api/v1/stats", headers=auth_headers)
    assert stats.status_code == 200
    body = stats.json()
    assert body["pdf_count"] == 1
    assert body["bytes_used"] == len(PDF_BYTES)
    assert body["users"] == 1
    assert {item["action"] for item in body["recent_activity"]} >= {"login", "upload"}


def test_invalid_range_returns_416(
    client: TestClient, auth_headers: dict[str, str], app_headers: dict[str, str]
) -> None:
    client.post(
        "/api/v1/files/upload",
        headers=auth_headers,
        files={"file": ("range.pdf", PDF_BYTES, "application/pdf")},
    )
    response = client.get(
        "/api/v1/files/download",
        params={"path": "range.pdf"},
        headers={**app_headers, "Range": "bytes=9999-10000"},
    )
    assert response.status_code == 416
    assert response.headers["content-range"] == f"bytes */{len(PDF_BYTES)}"


def test_chunked_upload_resume_complete_and_abort(
    client: TestClient, auth_headers: dict[str, str]
) -> None:
    content = PDF_BYTES + (b"x" * 35)
    started = client.post(
        "/api/v1/uploads",
        headers=auth_headers,
        json={"path": "", "filename": "large.pdf", "size": len(content)},
    )
    assert started.status_code == 201
    upload = started.json()
    assert upload["chunk_size"] == 16
    upload_id = upload["upload_id"]

    parts = [content[index : index + 16] for index in range(0, len(content), 16)]
    for index, part in enumerate(parts):
        uploaded = client.put(
            f"/api/v1/uploads/{upload_id}/parts/{index}",
            headers={
                **auth_headers,
                "Content-Type": "application/octet-stream",
                "X-Chunk-SHA256": hashlib.sha256(part).hexdigest(),
            },
            content=part,
        )
        assert uploaded.status_code == 200

    resumed = client.get(f"/api/v1/uploads/{upload_id}", headers=auth_headers)
    assert resumed.status_code == 200
    assert resumed.json()["received_parts"] == list(range(len(parts)))

    completed = client.post(
        f"/api/v1/uploads/{upload_id}/complete", headers=auth_headers
    )
    assert completed.status_code == 200
    assert completed.json() == {"path": "large.pdf", "size": len(content)}

    downloaded = client.get(
        "/api/v1/files/download",
        params={"path": "large.pdf"},
        headers=auth_headers,
    )
    assert downloaded.content == content

    second = client.post(
        "/api/v1/uploads",
        headers=auth_headers,
        json={"path": "", "filename": "cancel.pdf", "size": len(PDF_BYTES)},
    )
    cancelled = client.delete(
        f"/api/v1/uploads/{second.json()['upload_id']}", headers=auth_headers
    )
    assert cancelled.status_code == 204


def test_app_upload_token_can_upload_but_read_token_cannot(
    client: TestClient,
    app_headers: dict[str, str],
    upload_headers: dict[str, str],
) -> None:
    rejected = client.post(
        "/api/v1/uploads",
        headers=app_headers,
        json={"path": "", "filename": "tablet.pdf", "size": len(PDF_BYTES)},
    )
    assert rejected.status_code == 401

    started = client.post(
        "/api/v1/uploads",
        headers=upload_headers,
        json={"path": "", "filename": "tablet.pdf", "size": len(PDF_BYTES)},
    )
    assert started.status_code == 201
    upload_id = started.json()["upload_id"]

    for index, offset in enumerate(range(0, len(PDF_BYTES), 16)):
        part = PDF_BYTES[offset : offset + 16]
        response = client.put(
            f"/api/v1/uploads/{upload_id}/parts/{index}",
            headers={
                **upload_headers,
                "Content-Type": "application/octet-stream",
                "X-Chunk-SHA256": hashlib.sha256(part).hexdigest(),
            },
            content=part,
        )
        assert response.status_code == 200

    completed = client.post(
        f"/api/v1/uploads/{upload_id}/complete", headers=upload_headers
    )
    assert completed.status_code == 200

    downloaded = client.get(
        "/api/v1/files/download",
        params={"path": "tablet.pdf"},
        headers=app_headers,
    )
    assert downloaded.status_code == 200
    assert downloaded.content == PDF_BYTES
