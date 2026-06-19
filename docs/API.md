# Gujiu PDF API v1

Base path: `/api/v1`

All JSON is UTF-8. Admin routes use `Authorization: Bearer <token>`. Approved Android builds use scoped headers: `X-App-Token` for browsing/downloading and `X-App-Upload-Token` for resumable uploads.

## Authentication

### `POST /auth/login`

Request:

```json
{"username":"admin","password":"change-me"}
```

Response:

```json
{"access_token":"...","token_type":"bearer","user":{"username":"admin","role":"admin"}}
```

## Files

### `GET /files?path=&q=`

Lists one virtual folder. `path` is relative to the configured PDF root and must never escape it.

```json
{
  "path":"manuals",
  "items":[
    {"name":"guide.pdf","path":"manuals/guide.pdf","kind":"file","size":1024,"modified_at":"2026-06-13T07:00:00Z"},
    {"name":"archive","path":"manuals/archive","kind":"directory","size":null,"modified_at":"2026-06-13T07:00:00Z"}
  ]
}
```

### `GET /files/download?path=manuals/guide.pdf`

Streams a PDF and supports HTTP range requests where practical.

### `POST /files/upload?path=manuals`

Multipart field `file`; accepts PDF only. Admin web use.

### Resumable upload

Large web uploads use fixed-size chunks so every request remains below CDN request limits.

1. `POST /uploads` with `{"path":"manuals","filename":"large.pdf","size":123456789}`.
2. `GET /uploads/{upload_id}` to recover `received_parts` after interruption.
3. `PUT /uploads/{upload_id}/parts/{index}` with raw bytes and optional `X-Chunk-SHA256`.
4. `POST /uploads/{upload_id}/complete` atomically merges and validates the PDF.
5. `DELETE /uploads/{upload_id}` aborts and removes temporary parts.

The server currently returns an 8 MiB `chunk_size`. Clients must use the returned value rather than assuming it.

Resumable upload routes accept either an admin JWT or the upload-only app token. The read-only app token cannot create or modify files.

### `POST /folders`

```json
{"path":"manuals/new-folder"}
```

### `PATCH /files`

```json
{"path":"manuals/old.pdf","new_path":"manuals/new.pdf"}
```

### `DELETE /files?path=manuals/old.pdf`

Deletes a file or an empty directory.

## System

### `GET /health`

Unauthenticated liveness endpoint.

```json
{"status":"ok"}
```

### `GET /stats`

Admin totals for PDF count, bytes used, users, and recent activity.

## Client assumptions

- Android downloads PDFs into app-specific external storage under `files/PDF/`.
- Android can select a PDF through the system document picker and upload it with the resumable upload API.
- Download uses a temporary `.part` file and atomic rename on success.
- The app caches only list metadata; PDF pages are rendered on demand with Android `PdfRenderer`.
- Editing includes freehand pen, translucent highlighter, stroke eraser, undo/redo, page clear, rename/delete, and sharing. Annotations are saved as a sidecar JSON file. Destructive PDF content rewriting and OCR are out of scope for v1.
- API URL is configurable; debug and production default to `https://pdf.gujiu502.top/`. Cleartext HTTP is disabled, including for LAN endpoints.
