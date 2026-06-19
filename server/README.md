# Gujiu PDF Server

Lightweight FastAPI service with SQLite metadata, JWT web authentication, optional app-client authentication, safe PDF storage, and a build-free Chinese admin UI.

## Local development

```powershell
cd server
python -m pip install -r requirements-dev.txt
$env:JWT_SECRET = python -c "import secrets; print(secrets.token_urlsafe(48))"
$env:ADMIN_USERNAME = "local-admin"
$env:ADMIN_PASSWORD = "set-a-local-password"
uvicorn app.main:app --reload
```

Open `http://127.0.0.1:8000/`. In production, set every secret through the deployment environment. `ADMIN_USERNAME` and `ADMIN_PASSWORD` create the first admin only when that username does not already exist; they do not overwrite an existing password.

Android or another trusted app client may send `X-App-Token: <APP_CLIENT_TOKEN>` to `GET /api/v1/files` and `GET /api/v1/files/download`. The app token cannot upload, create folders, rename, delete, or access stats. Leave `APP_CLIENT_TOKEN` unset to disable this authentication method.

The admin UI uploads through `/api/v1/uploads` in resumable 8 MiB chunks. Temporary parts live under `UPLOAD_ROOT`, outside the visible PDF tree, and are atomically promoted only after size and PDF-header validation.

## Test

```powershell
python -m pytest
```
