from __future__ import annotations

import hashlib
import json
import math
import os
import re
import secrets
import shutil
import time
from datetime import UTC, datetime
from pathlib import Path
from typing import AsyncIterator, Iterator
from urllib.parse import quote

from fastapi import HTTPException, UploadFile, status


CHUNK_SIZE = 1024 * 1024
UPLOAD_ID_PATTERN = re.compile(r"^[A-Za-z0-9_-]{24,64}$")
UPLOAD_TTL_SECONDS = 24 * 60 * 60
MAX_ACTIVE_UPLOADS = 20


def validate_pdf_filename(filename: str) -> str:
    normalized = filename.strip()
    if (
        not normalized
        or "/" in normalized
        or "\\" in normalized
        or Path(normalized).suffix.casefold() != ".pdf"
    ):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "只允许 PDF 文件")
    return normalized


def resolve_relative(root: Path, relative: str, *, allow_root: bool = True) -> Path:
    root = root.resolve()
    raw = relative.strip()
    if not raw:
        if allow_root:
            return root
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "根目录不允许执行此操作")
    if "\x00" in raw or "\\" in raw or raw.startswith("/"):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "路径无效")

    parts = raw.split("/")
    if any(part in {"", ".", ".."} for part in parts):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "路径无效")

    current = root
    for part in parts:
        current = current / part
        if current.is_symlink():
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "不允许访问符号链接")

    candidate = current.resolve(strict=False)
    try:
        candidate.relative_to(root)
    except ValueError as exc:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "路径超出文件根目录") from exc
    return candidate


def relative_name(root: Path, path: Path) -> str:
    return path.relative_to(root.resolve()).as_posix()


def iso_modified(path: Path) -> str:
    return (
        datetime.fromtimestamp(path.stat().st_mtime, UTC)
        .isoformat()
        .replace("+00:00", "Z")
    )


def list_folder(root: Path, relative: str, query: str) -> dict[str, object]:
    folder = resolve_relative(root, relative)
    if not folder.exists() or not folder.is_dir():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "文件夹不存在")

    needle = query.strip().casefold()
    items: list[dict[str, object]] = []
    try:
        entries = list(os.scandir(folder))
    except OSError as exc:
        raise HTTPException(status.HTTP_500_INTERNAL_SERVER_ERROR, "无法读取文件夹") from exc

    for entry in entries:
        if entry.is_symlink() or (needle and needle not in entry.name.casefold()):
            continue
        path = Path(entry.path)
        if entry.is_dir(follow_symlinks=False):
            kind = "directory"
            size: int | None = None
        elif entry.is_file(follow_symlinks=False) and path.suffix.casefold() == ".pdf":
            kind = "file"
            size = entry.stat(follow_symlinks=False).st_size
        else:
            continue
        items.append(
            {
                "name": entry.name,
                "path": relative_name(root, path),
                "kind": kind,
                "size": size,
                "modified_at": iso_modified(path),
            }
        )

    items.sort(key=lambda item: (item["kind"] != "directory", str(item["name"]).casefold()))
    normalized = "" if folder == root.resolve() else relative_name(root, folder)
    return {"path": normalized, "items": items}


async def save_pdf_upload(
    root: Path,
    folder_relative: str,
    upload: UploadFile,
    max_bytes: int,
) -> tuple[str, int]:
    folder = resolve_relative(root, folder_relative)
    if not folder.exists() or not folder.is_dir():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "目标文件夹不存在")

    filename = validate_pdf_filename(upload.filename or "")

    destination = resolve_relative(
        root,
        "/".join(filter(None, [folder_relative.strip(), filename])),
        allow_root=False,
    )
    if destination.exists():
        raise HTTPException(status.HTTP_409_CONFLICT, "同名文件已存在")

    temporary = folder / f".{filename}.{secrets.token_hex(8)}.upload"
    total = 0
    header = b""
    try:
        with temporary.open("xb") as output:
            while chunk := await upload.read(CHUNK_SIZE):
                total += len(chunk)
                if total > max_bytes:
                    raise HTTPException(
                        status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                        "文件超过上传大小限制",
                    )
                if len(header) < 1024:
                    header += chunk[: 1024 - len(header)]
                output.write(chunk)
            output.flush()
            os.fsync(output.fileno())

        if total == 0 or not header.lstrip().startswith(b"%PDF-"):
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "文件内容不是有效的 PDF")
        os.replace(temporary, destination)
    finally:
        await upload.close()
        if temporary.exists():
            temporary.unlink()

    return relative_name(root, destination), total


def _session_dir(upload_root: Path, upload_id: str) -> Path:
    if not UPLOAD_ID_PATTERN.fullmatch(upload_id):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "上传会话不存在")
    return upload_root.resolve() / upload_id


def _metadata_path(session_dir: Path) -> Path:
    return session_dir / "metadata.json"


def _write_json_atomic(path: Path, value: dict[str, object]) -> None:
    temporary = path.with_suffix(".tmp")
    temporary.write_text(
        json.dumps(value, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )
    os.replace(temporary, path)


def _load_upload(upload_root: Path, upload_id: str) -> tuple[Path, dict[str, object]]:
    session_dir = _session_dir(upload_root, upload_id)
    metadata_path = _metadata_path(session_dir)
    try:
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
    except (OSError, ValueError, TypeError) as exc:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "上传会话不存在") from exc
    if not isinstance(metadata, dict):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "上传会话不存在")
    return session_dir, metadata


def prune_upload_sessions(upload_root: Path) -> None:
    upload_root.mkdir(parents=True, exist_ok=True)
    cutoff = time.time() - UPLOAD_TTL_SECONDS
    for entry in upload_root.iterdir():
        try:
            if entry.is_dir() and entry.stat().st_mtime < cutoff:
                shutil.rmtree(entry)
        except OSError:
            continue


def create_chunked_upload(
    *,
    pdf_root: Path,
    upload_root: Path,
    folder_relative: str,
    filename: str,
    total_size: int,
    max_bytes: int,
    chunk_bytes: int,
) -> dict[str, object]:
    if total_size <= 0 or total_size > max_bytes:
        raise HTTPException(status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, "文件超过上传大小限制")
    filename = validate_pdf_filename(filename)
    folder = resolve_relative(pdf_root, folder_relative)
    if not folder.exists() or not folder.is_dir():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "目标文件夹不存在")
    destination = resolve_relative(
        pdf_root,
        "/".join(filter(None, [folder_relative.strip(), filename])),
        allow_root=False,
    )
    if destination.exists():
        raise HTTPException(status.HTTP_409_CONFLICT, "同名文件已存在")

    prune_upload_sessions(upload_root)
    active = sum(1 for entry in upload_root.iterdir() if entry.is_dir())
    if active >= MAX_ACTIVE_UPLOADS:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, "活动上传过多，请稍后重试")

    upload_id = secrets.token_urlsafe(24)
    session_dir = _session_dir(upload_root, upload_id)
    session_dir.mkdir(mode=0o700, parents=True)
    total_parts = math.ceil(total_size / chunk_bytes)
    metadata: dict[str, object] = {
        "upload_id": upload_id,
        "path": folder_relative.strip(),
        "filename": filename,
        "total_size": total_size,
        "chunk_size": chunk_bytes,
        "total_parts": total_parts,
        "created_at": datetime.now(UTC).isoformat().replace("+00:00", "Z"),
    }
    _write_json_atomic(_metadata_path(session_dir), metadata)
    return metadata | {"received_parts": []}


def chunked_upload_status(upload_root: Path, upload_id: str) -> dict[str, object]:
    session_dir, metadata = _load_upload(upload_root, upload_id)
    total_parts = int(metadata["total_parts"])
    received = [
        index
        for index in range(total_parts)
        if (session_dir / f"{index:06d}.part").is_file()
    ]
    return metadata | {"received_parts": received}


async def save_upload_part(
    *,
    upload_root: Path,
    upload_id: str,
    part_index: int,
    body: AsyncIterator[bytes],
    content_length: int | None,
    expected_sha256: str | None,
) -> dict[str, object]:
    session_dir, metadata = _load_upload(upload_root, upload_id)
    total_parts = int(metadata["total_parts"])
    total_size = int(metadata["total_size"])
    chunk_size = int(metadata["chunk_size"])
    if part_index < 0 or part_index >= total_parts:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "分片编号无效")
    expected_size = (
        chunk_size
        if part_index < total_parts - 1
        else total_size - chunk_size * (total_parts - 1)
    )
    if content_length is not None and content_length != expected_size:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "分片大小不正确")
    if expected_sha256 and not re.fullmatch(r"[0-9a-fA-F]{64}", expected_sha256):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "分片校验值无效")

    part_path = session_dir / f"{part_index:06d}.part"
    temporary = session_dir / f"{part_index:06d}.{secrets.token_hex(4)}.tmp"
    digest = hashlib.sha256()
    written = 0
    try:
        with temporary.open("xb") as output:
            async for chunk in body:
                written += len(chunk)
                if written > expected_size:
                    raise HTTPException(status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, "分片过大")
                digest.update(chunk)
                output.write(chunk)
            output.flush()
            os.fsync(output.fileno())
        if written != expected_size:
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "分片不完整")
        actual_sha256 = digest.hexdigest()
        if expected_sha256 and not secrets.compare_digest(
            actual_sha256, expected_sha256.casefold()
        ):
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "分片校验失败")
        os.replace(temporary, part_path)
        os.utime(session_dir, None)
        return {"part": part_index, "size": written, "sha256": actual_sha256}
    finally:
        if temporary.exists():
            temporary.unlink()


def complete_chunked_upload(
    *, pdf_root: Path, upload_root: Path, upload_id: str
) -> tuple[str, int]:
    session_dir, metadata = _load_upload(upload_root, upload_id)
    folder_relative = str(metadata["path"])
    filename = validate_pdf_filename(str(metadata["filename"]))
    total_size = int(metadata["total_size"])
    total_parts = int(metadata["total_parts"])
    chunk_size = int(metadata["chunk_size"])
    destination = resolve_relative(
        pdf_root,
        "/".join(filter(None, [folder_relative, filename])),
        allow_root=False,
    )
    if destination.exists():
        raise HTTPException(status.HTTP_409_CONFLICT, "同名文件已存在")
    if not destination.parent.exists() or not destination.parent.is_dir():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "目标文件夹不存在")

    parts: list[Path] = []
    for index in range(total_parts):
        part = session_dir / f"{index:06d}.part"
        expected_size = (
            chunk_size
            if index < total_parts - 1
            else total_size - chunk_size * (total_parts - 1)
        )
        if not part.is_file() or part.stat().st_size != expected_size:
            raise HTTPException(status.HTTP_409_CONFLICT, f"缺少分片 {index}")
        parts.append(part)

    temporary = destination.parent / f".{filename}.{secrets.token_hex(8)}.upload"
    written = 0
    header = b""
    try:
        with temporary.open("xb") as output:
            for part in parts:
                with part.open("rb") as source:
                    while chunk := source.read(CHUNK_SIZE):
                        if len(header) < 1024:
                            header += chunk[: 1024 - len(header)]
                        written += len(chunk)
                        output.write(chunk)
            output.flush()
            os.fsync(output.fileno())
        if written != total_size or not header.lstrip().startswith(b"%PDF-"):
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "合并结果不是有效 PDF")
        os.replace(temporary, destination)
        shutil.rmtree(session_dir)
        return relative_name(pdf_root, destination), written
    finally:
        if temporary.exists():
            temporary.unlink()


def abort_chunked_upload(upload_root: Path, upload_id: str) -> None:
    session_dir, _ = _load_upload(upload_root, upload_id)
    shutil.rmtree(session_dir)


def create_folder(root: Path, relative: str) -> str:
    folder = resolve_relative(root, relative, allow_root=False)
    if folder.exists():
        raise HTTPException(status.HTTP_409_CONFLICT, "目标已存在")
    if not folder.parent.exists() or not folder.parent.is_dir():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "上级文件夹不存在")
    folder.mkdir()
    return relative_name(root, folder)


def rename_entry(root: Path, source_relative: str, target_relative: str) -> str:
    source = resolve_relative(root, source_relative, allow_root=False)
    target = resolve_relative(root, target_relative, allow_root=False)
    if not source.exists():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "源文件不存在")
    if source.is_symlink():
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "不允许操作符号链接")
    if target.exists():
        raise HTTPException(status.HTTP_409_CONFLICT, "目标已存在")
    if not target.parent.exists() or not target.parent.is_dir():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "目标文件夹不存在")
    if source.is_file() and target.suffix.casefold() != ".pdf":
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "PDF 文件必须保留 .pdf 扩展名")
    source.rename(target)
    return relative_name(root, target)


def delete_entry(root: Path, relative: str) -> None:
    target = resolve_relative(root, relative, allow_root=False)
    if not target.exists():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "目标不存在")
    if target.is_symlink():
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "不允许操作符号链接")
    if target.is_dir():
        try:
            target.rmdir()
        except OSError as exc:
            raise HTTPException(status.HTTP_409_CONFLICT, "只能删除空文件夹") from exc
    elif target.is_file() and target.suffix.casefold() == ".pdf":
        target.unlink()
    else:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "只允许删除 PDF 或空文件夹")


def parse_range(range_header: str, size: int) -> tuple[int, int]:
    if not range_header.startswith("bytes=") or "," in range_header:
        raise HTTPException(
            status.HTTP_416_REQUESTED_RANGE_NOT_SATISFIABLE,
            "仅支持单个字节范围",
            headers={"Content-Range": f"bytes */{size}"},
        )
    spec = range_header[6:].strip()
    try:
        start_text, end_text = spec.split("-", 1)
        if not start_text:
            suffix = int(end_text)
            if suffix <= 0:
                raise ValueError
            start = max(size - suffix, 0)
            end = size - 1
        else:
            start = int(start_text)
            end = int(end_text) if end_text else size - 1
            if start < 0 or end < start:
                raise ValueError
            end = min(end, size - 1)
        if start >= size:
            raise ValueError
    except (ValueError, TypeError) as exc:
        raise HTTPException(
            status.HTTP_416_REQUESTED_RANGE_NOT_SATISFIABLE,
            "字节范围无效",
            headers={"Content-Range": f"bytes */{size}"},
        ) from exc
    return start, end


def iter_file(path: Path, start: int, length: int) -> Iterator[bytes]:
    with path.open("rb") as file:
        file.seek(start)
        remaining = length
        while remaining > 0:
            chunk = file.read(min(CHUNK_SIZE, remaining))
            if not chunk:
                break
            remaining -= len(chunk)
            yield chunk


def download_headers(path: Path, size: int) -> dict[str, str]:
    fallback = "document.pdf"
    encoded = quote(path.name)
    return {
        "Accept-Ranges": "bytes",
        "Content-Disposition": f"attachment; filename=\"{fallback}\"; filename*=UTF-8''{encoded}",
        "Content-Length": str(size),
    }


def storage_totals(root: Path) -> tuple[int, int]:
    pdf_count = 0
    bytes_used = 0
    pending = [root.resolve()]
    while pending:
        folder = pending.pop()
        try:
            entries = os.scandir(folder)
        except OSError:
            continue
        with entries:
            for entry in entries:
                if entry.is_symlink():
                    continue
                if entry.is_dir(follow_symlinks=False):
                    pending.append(Path(entry.path))
                elif (
                    entry.is_file(follow_symlinks=False)
                    and Path(entry.name).suffix.casefold() == ".pdf"
                ):
                    pdf_count += 1
                    bytes_used += entry.stat(follow_symlinks=False).st_size
    return pdf_count, bytes_used
