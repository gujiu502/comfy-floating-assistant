from __future__ import annotations

import hmac
import ipaddress
import threading
import time
from collections import defaultdict, deque
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Annotated, Any

from fastapi import (
    APIRouter,
    Depends,
    FastAPI,
    File,
    Header,
    HTTPException,
    Query,
    Request,
    UploadFile,
    status,
)
from fastapi.responses import FileResponse, Response, StreamingResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from fastapi.staticfiles import StaticFiles
from starlette.middleware.trustedhost import TrustedHostMiddleware
from pydantic import BaseModel, ConfigDict, Field

from .config import Settings
from .database import Database
from .file_store import (
    create_folder,
    create_chunked_upload,
    complete_chunked_upload,
    chunked_upload_status,
    delete_entry,
    download_headers,
    iter_file,
    list_folder,
    parse_range,
    relative_name,
    rename_entry,
    resolve_relative,
    save_pdf_upload,
    save_upload_part,
    abort_chunked_upload,
    storage_totals,
)
from .security import (
    InvalidTokenError,
    create_access_token,
    decode_access_token,
    hash_password,
    verify_password_and_update,
)


STATIC_DIR = Path(__file__).resolve().parents[1] / "static"
bearer = HTTPBearer(auto_error=False)


class StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class LoginRequest(StrictModel):
    username: str = Field(min_length=1, max_length=128)
    password: str = Field(min_length=1, max_length=1024)


class FolderRequest(StrictModel):
    path: str = Field(min_length=1, max_length=1024)


class RenameRequest(StrictModel):
    path: str = Field(min_length=1, max_length=1024)
    new_path: str = Field(min_length=1, max_length=1024)


class ChunkUploadRequest(StrictModel):
    path: str = Field(default="", max_length=1024)
    filename: str = Field(min_length=1, max_length=255)
    size: int = Field(gt=0)


class LoginLimiter:
    def __init__(self, attempts: int = 6, window_seconds: int = 300) -> None:
        self.attempts = attempts
        self.window_seconds = window_seconds
        self.entries: dict[str, deque[float]] = defaultdict(deque)
        self.lock = threading.Lock()

    def check(self, key: str) -> None:
        now = time.monotonic()
        with self.lock:
            attempts = self.entries[key]
            while attempts and now - attempts[0] > self.window_seconds:
                attempts.popleft()
            if len(attempts) >= self.attempts:
                raise HTTPException(
                    status.HTTP_429_TOO_MANY_REQUESTS,
                    "登录尝试过多，请稍后重试",
                    headers={"Retry-After": str(self.window_seconds)},
                )

    def failure(self, key: str) -> None:
        with self.lock:
            self.entries[key].append(time.monotonic())

    def success(self, key: str) -> None:
        with self.lock:
            self.entries.pop(key, None)


def request_client_ip(request: Request) -> str:
    for candidate in (
        request.headers.get("CF-Connecting-IP"),
        (request.headers.get("X-Forwarded-For") or "").split(",", 1)[0].strip(),
        request.client.host if request.client else None,
    ):
        if not candidate:
            continue
        try:
            return str(ipaddress.ip_address(candidate))
        except ValueError:
            continue
    return "unknown"


def get_database(request: Request) -> Database:
    return request.app.state.database


def get_settings(request: Request) -> Settings:
    return request.app.state.settings


def authenticate_bearer(
    credentials: HTTPAuthorizationCredentials | None,
    database: Database,
    settings: Settings,
) -> dict[str, Any]:
    unauthorized = HTTPException(
        status.HTTP_401_UNAUTHORIZED,
        "登录已过期，请重新登录",
        headers={"WWW-Authenticate": "Bearer"},
    )
    if credentials is None or credentials.scheme.casefold() != "bearer":
        raise unauthorized
    try:
        payload = decode_access_token(credentials.credentials, settings.jwt_secret)
    except InvalidTokenError as exc:
        raise unauthorized from exc

    username = payload.get("sub")
    if not isinstance(username, str):
        raise unauthorized
    user = database.get_user(username)
    if user is None or not user["is_active"]:
        raise unauthorized
    return user


def current_user(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)],
    database: Annotated[Database, Depends(get_database)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> dict[str, Any]:
    return authenticate_bearer(credentials, database, settings)


def file_reader(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)],
    database: Annotated[Database, Depends(get_database)],
    settings: Annotated[Settings, Depends(get_settings)],
    app_token: Annotated[str | None, Header(alias="X-App-Token")] = None,
) -> dict[str, Any]:
    if (
        app_token is not None
        and settings.app_client_token is not None
        and hmac.compare_digest(app_token, settings.app_client_token)
    ):
        return {
            "id": None,
            "username": "app-client",
            "role": "app",
            "is_active": 1,
        }
    return authenticate_bearer(credentials, database, settings)


def admin_user(
    user: Annotated[dict[str, Any], Depends(current_user)],
) -> dict[str, Any]:
    if user["role"] != "admin":
        raise HTTPException(status.HTTP_403_FORBIDDEN, "需要管理员权限")
    return user


def file_writer(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)],
    database: Annotated[Database, Depends(get_database)],
    settings: Annotated[Settings, Depends(get_settings)],
    upload_token: Annotated[str | None, Header(alias="X-App-Upload-Token")] = None,
) -> dict[str, Any]:
    if (
        upload_token is not None
        and settings.app_upload_token is not None
        and hmac.compare_digest(upload_token, settings.app_upload_token)
    ):
        return {
            "id": None,
            "username": "app-uploader",
            "role": "uploader",
            "is_active": 1,
        }
    return admin_user(authenticate_bearer(credentials, database, settings))


def create_app(settings: Settings | None = None) -> FastAPI:
    resolved_settings = settings or Settings.from_env()
    database = Database(resolved_settings.database_path)
    login_limiter = LoginLimiter()
    dummy_password_hash = hash_password("invalid-login-password")

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        resolved_settings.pdf_root.mkdir(parents=True, exist_ok=True)
        resolved_settings.upload_root.mkdir(parents=True, exist_ok=True)
        database.initialize(
            resolved_settings.admin_username,
            resolved_settings.admin_password,
        )
        yield

    app = FastAPI(
        title="Gujiu PDF API",
        version="1.0.0",
        docs_url="/api/docs" if resolved_settings.app_env != "production" else None,
        redoc_url=None,
        openapi_url="/api/openapi.json" if resolved_settings.app_env != "production" else None,
        lifespan=lifespan,
    )
    app.add_middleware(
        TrustedHostMiddleware,
        allowed_hosts=list(resolved_settings.allowed_hosts),
    )
    app.state.settings = resolved_settings
    app.state.database = database

    api = APIRouter(prefix="/api/v1")

    @app.middleware("http")
    async def security_headers(request: Request, call_next):
        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "no-referrer"
        response.headers["Permissions-Policy"] = "camera=(), microphone=(), geolocation=()"
        response.headers["Cross-Origin-Opener-Policy"] = "same-origin"
        response.headers["Content-Security-Policy"] = (
            "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; "
            "object-src 'none'; form-action 'self'; script-src 'self'; "
            "style-src 'self'; img-src 'self' data:; connect-src 'self'"
        )
        if request.url.path == "/" or request.url.path.startswith("/api/"):
            response.headers["Cache-Control"] = "no-store"
        return response

    @api.post("/auth/login")
    def login(payload: LoginRequest, request: Request) -> dict[str, Any]:
        limiter_key = f"{request_client_ip(request)}:{payload.username.casefold()}"
        login_limiter.check(limiter_key)
        user = database.get_user(payload.username)
        encoded = user["password_hash"] if user else dummy_password_hash
        valid, replacement_hash = verify_password_and_update(payload.password, encoded)
        if user is None or not user["is_active"] or not valid:
            login_limiter.failure(limiter_key)
            raise HTTPException(status.HTTP_401_UNAUTHORIZED, "用户名或密码错误")

        login_limiter.success(limiter_key)
        if replacement_hash:
            database.update_password_hash(int(user["id"]), replacement_hash)

        database.add_activity(user=user, action="login", detail="管理端登录")
        token = create_access_token(
            username=user["username"],
            role=user["role"],
            secret=resolved_settings.jwt_secret,
            expire_minutes=resolved_settings.jwt_expire_minutes,
        )
        return {
            "access_token": token,
            "token_type": "bearer",
            "user": {"username": user["username"], "role": user["role"]},
        }

    @api.get("/files")
    def files(
        user: Annotated[dict[str, Any], Depends(file_reader)],
        path: str = Query("", max_length=1024),
        q: str = Query("", max_length=256),
    ) -> dict[str, object]:
        del user
        return list_folder(resolved_settings.pdf_root, path, q)

    @api.get("/files/download")
    def download(
        user: Annotated[dict[str, Any], Depends(file_reader)],
        path: str = Query(..., min_length=1, max_length=1024),
        range_header: Annotated[str | None, Header(alias="Range")] = None,
    ) -> StreamingResponse:
        target = resolve_relative(resolved_settings.pdf_root, path, allow_root=False)
        if (
            not target.exists()
            or not target.is_file()
            or target.suffix.casefold() != ".pdf"
        ):
            raise HTTPException(status.HTTP_404_NOT_FOUND, "PDF 文件不存在")

        size = target.stat().st_size
        start, end = (0, size - 1)
        response_status = status.HTTP_200_OK
        headers = download_headers(target, size)
        if range_header:
            start, end = parse_range(range_header, size)
            response_status = status.HTTP_206_PARTIAL_CONTENT
            headers["Content-Range"] = f"bytes {start}-{end}/{size}"
            headers["Content-Length"] = str(end - start + 1)

        database.add_activity(
            user=user,
            action="download",
            path=relative_name(resolved_settings.pdf_root, target),
        )
        return StreamingResponse(
            iter_file(target, start, end - start + 1),
            status_code=response_status,
            media_type="application/pdf",
            headers=headers,
        )

    @api.post("/files/upload", status_code=status.HTTP_201_CREATED)
    async def upload(
        user: Annotated[dict[str, Any], Depends(admin_user)],
        file: Annotated[UploadFile, File(...)],
        path: str = Query("", max_length=1024),
    ) -> dict[str, object]:
        saved_path, size = await save_pdf_upload(
            resolved_settings.pdf_root,
            path,
            file,
            resolved_settings.max_upload_bytes,
        )
        database.add_activity(
            user=user, action="upload", path=saved_path, detail=f"{size} bytes"
        )
        return {"path": saved_path, "size": size}

    @api.post("/uploads", status_code=status.HTTP_201_CREATED)
    def start_chunked_upload(
        payload: ChunkUploadRequest,
        user: Annotated[dict[str, Any], Depends(file_writer)],
    ) -> dict[str, object]:
        del user
        return create_chunked_upload(
            pdf_root=resolved_settings.pdf_root,
            upload_root=resolved_settings.upload_root,
            folder_relative=payload.path,
            filename=payload.filename,
            total_size=payload.size,
            max_bytes=resolved_settings.max_upload_bytes,
            chunk_bytes=resolved_settings.upload_chunk_bytes,
        )

    @api.get("/uploads/{upload_id}")
    def get_chunked_upload(
        upload_id: str,
        user: Annotated[dict[str, Any], Depends(file_writer)],
    ) -> dict[str, object]:
        del user
        return chunked_upload_status(resolved_settings.upload_root, upload_id)

    @api.put("/uploads/{upload_id}/parts/{part_index}")
    async def put_upload_part(
        upload_id: str,
        part_index: int,
        request: Request,
        user: Annotated[dict[str, Any], Depends(file_writer)],
        content_length: Annotated[int | None, Header(alias="Content-Length")] = None,
        chunk_sha256: Annotated[str | None, Header(alias="X-Chunk-SHA256")] = None,
    ) -> dict[str, object]:
        del user
        return await save_upload_part(
            upload_root=resolved_settings.upload_root,
            upload_id=upload_id,
            part_index=part_index,
            body=request.stream(),
            content_length=content_length,
            expected_sha256=chunk_sha256,
        )

    @api.post("/uploads/{upload_id}/complete")
    def finish_chunked_upload(
        upload_id: str,
        user: Annotated[dict[str, Any], Depends(file_writer)],
    ) -> dict[str, object]:
        saved_path, size = complete_chunked_upload(
            pdf_root=resolved_settings.pdf_root,
            upload_root=resolved_settings.upload_root,
            upload_id=upload_id,
        )
        database.add_activity(
            user=user,
            action="upload",
            path=saved_path,
            detail=f"{size} bytes (chunked)",
        )
        return {"path": saved_path, "size": size}

    @api.delete(
        "/uploads/{upload_id}",
        status_code=status.HTTP_204_NO_CONTENT,
        response_class=Response,
    )
    def cancel_chunked_upload(
        upload_id: str,
        user: Annotated[dict[str, Any], Depends(file_writer)],
    ) -> Response:
        del user
        abort_chunked_upload(resolved_settings.upload_root, upload_id)
        return Response(status_code=status.HTTP_204_NO_CONTENT)

    @api.post("/folders", status_code=status.HTTP_201_CREATED)
    def folders(
        payload: FolderRequest,
        user: Annotated[dict[str, Any], Depends(admin_user)],
    ) -> dict[str, str]:
        created_path = create_folder(resolved_settings.pdf_root, payload.path)
        database.add_activity(user=user, action="create_folder", path=created_path)
        return {"path": created_path}

    @api.patch("/files")
    def rename(
        payload: RenameRequest,
        user: Annotated[dict[str, Any], Depends(admin_user)],
    ) -> dict[str, str]:
        renamed_path = rename_entry(
            resolved_settings.pdf_root, payload.path, payload.new_path
        )
        database.add_activity(
            user=user,
            action="rename",
            path=renamed_path,
            detail=f"from {payload.path}",
        )
        return {"path": renamed_path}

    @api.delete(
        "/files",
        status_code=status.HTTP_204_NO_CONTENT,
        response_class=Response,
    )
    def delete(
        user: Annotated[dict[str, Any], Depends(admin_user)],
        path: str = Query(..., min_length=1, max_length=1024),
    ) -> Response:
        delete_entry(resolved_settings.pdf_root, path)
        database.add_activity(user=user, action="delete", path=path)
        return Response(status_code=status.HTTP_204_NO_CONTENT)

    @api.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    @api.get("/stats")
    def stats(
        user: Annotated[dict[str, Any], Depends(admin_user)],
    ) -> dict[str, object]:
        del user
        pdf_count, bytes_used = storage_totals(resolved_settings.pdf_root)
        return {
            "pdf_count": pdf_count,
            "bytes_used": bytes_used,
            "users": database.user_count(),
            "recent_activity": database.recent_activity(),
        }

    app.include_router(api)
    app.mount("/static", StaticFiles(directory=STATIC_DIR), name="static")

    @app.get("/", include_in_schema=False)
    def admin_index() -> FileResponse:
        return FileResponse(STATIC_DIR / "index.html")

    return app


app = create_app()
