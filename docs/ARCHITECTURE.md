# 系统架构

## 目标

Gujiu PDF 是一套面向电脑管理端和 7 寸安卓平板的私有 PDF 资料库。安卓设备按 2GB RAM 设计，优先保证浏览、下载、阅读和基础批注稳定，不追求在手机端重写 PDF 内部文字排版。

## 组成

```text
Android tablet
  -> HTTPS https://pdf.gujiu502.top
  -> Cloudflare Tunnel
  -> nginx virtual host
  -> FastAPI container on 127.0.0.1:18080
  -> SQLite + mounted PDF storage

Desktop browser follows the same path and uses the static admin UI served by FastAPI.
```

## Ownership

- `server/`: FastAPI API, authentication, SQLite, filesystem service, desktop admin UI.
- `android/`: Kotlin/Views tablet client and local PDF library.
- `deploy/`: Docker Compose, nginx, Cloudflare notes, backup/update scripts.
- `docs/API.md`: frozen v1 client/server contract.
- `DESIGN.md`: persistent visual tokens derived from the Notion document-management direction.

## Security boundaries

- SSH credentials and initial admin password never enter source control or the APK.
- The Android app stores its bearer token in private preferences and keeps PDFs in app-specific external storage.
- Server file paths are virtual relative paths resolved under one configured PDF root. Traversal and symlink escape must be rejected.
- Public traffic terminates at Cloudflare. The application container binds only to loopback on the Debian host.
- Uploads accept PDF files only and have an explicit nginx/application size limit.

## Low-memory client budget

- Use Android `PdfRenderer`; never rasterize a whole document.
- Render the visible page plus at most a small neighbor window.
- Recycle bitmaps as rows leave the viewport and cap render dimensions.
- Downloads stream to disk through a `.part` file; do not buffer a PDF in memory.
- Keep animation and large image assets out of the primary UI.
- Store freehand annotation coordinates normalized to the PDF page in a small JSON sidecar.

## PDF editing scope

Version 1 includes pen, highlighter, eraser, undo/redo, page clear, rename, delete, and share. It does not edit existing PDF text, run OCR, rearrange pages, or permanently burn annotations into PDF bytes. Those operations require a separate PDF engine and are intentionally deferred to avoid unstable behavior and high memory use on 2GB devices.

## Large uploads

Cloudflare-proxied requests have plan-dependent body limits. The admin UI splits PDFs into 8 MiB chunks, hashes every chunk, retries transient failures, persists an upload ID locally, and asks the server which chunks already exist after interruption. The server stores temporary parts outside the visible PDF tree and uses an atomic rename only after the complete PDF size and header are validated.

R2 remains an optional future storage backend. R2 credentials must never be embedded in the browser or APK; if enabled, the server should issue narrowly scoped presigned operations using newly generated credentials.

## Server facts (2026-06-14)

- Debian 13 at `192.168.1.70`, x86_64, about 11 GiB RAM and 853 GiB free disk.
- Docker and Docker Compose are installed; the login user needs `sudo` for Docker.
- Existing nginx listens on port 80 and proxies the default site to `127.0.0.1:18765`.
- Existing Cloudflare Tunnel routes `*.gujiu502.top` to local nginx.
- `pdf.gujiu502.top` resolves through Cloudflare.
- Port `18080` is reserved for this application to avoid existing services.
