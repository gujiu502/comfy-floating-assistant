"""Exercise the legacy PDF console in Edge with a synthetic, in-memory API."""
import json
from pathlib import Path
import sys

from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[2] / "server" / "static"
OUT = Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
ORIGIN = "https://pdf-console.test"
files = {"sample.pdf": "file", "Examples": "directory"}
reject_next = False
upload_pending = False
cancel_during_creation = False


def fixture(route):
    global reject_next, upload_pending
    from urllib.parse import parse_qs, urlsplit

    request = route.request
    url = urlsplit(request.url)
    if url.hostname != "pdf-console.test":
        route.abort()
        return
    path = url.path
    query = parse_qs(url.query)
    method = request.method
    if path == "/" or path.startswith("/static/"):
        name = "index.html" if path == "/" else path.split("/")[-1]
        content_type = {"html": "text/html; charset=utf-8", "css": "text/css", "js": "application/javascript"}
        route.fulfill(path=STATIC / name, content_type=content_type[name.split(".")[-1]])
        return
    api_path = path.removeprefix("/api/v1")
    body = json.loads(request.post_data) if request.post_data and method in ("POST", "PATCH") else {}
    code = 200
    if api_path == "/auth/login":
        data = {"access_token": "fixture", "user": {"username": "Fixture"}}
        if body["password"] != "synthetic":
            code, data = 401, {"detail": "用户名或密码错误"}
    elif api_path == "/stats":
        data = {"pdf_count": 1, "bytes_used": 492, "users": 1, "recent_activity": []}
    elif api_path == "/folders":
        files[body["path"]] = "directory"
        data = {}
    elif api_path == "/files/download":
        route.fulfill(body=b"%PDF-1.4\n%%EOF", content_type="application/pdf")
        return
    elif api_path == "/files" and method == "PATCH":
        files[body["new_path"]] = files.pop(body["path"])
        data = {}
    elif api_path == "/files" and method == "DELETE":
        files.pop(query["path"][0])
        data = {}
    elif api_path == "/files" and reject_next:
        reject_next = False
        code, data = 500, {"detail": "暂时无法读取文件"}
    elif api_path == "/files":
        current = query.get("path", [""])[0]
        term = query.get("q", [""])[0]
        items = [
            {"name": key, "kind": kind, "path": key, "size": 492, "modified_at": "2026-01-01T00:00:00Z"}
            for key, kind in files.items() if not current and term in key
        ]
        data = {"path": current, "items": items}
    elif api_path == "/uploads" and method == "POST":
        upload_pending = True
        if cancel_during_creation:
            page.locator("#cancelUpload").evaluate("(button) => button.click()")
        data = {"upload_id": "fixture-session", "chunk_size": 1024, "total_parts": 1, "received_parts": []}
    elif api_path == "/uploads/fixture-session" and method == "DELETE":
        upload_pending = False
        data = {}
    elif api_path.endswith("/complete"):
        files["synthetic-upload.pdf"] = "file"
        upload_pending = False
        data = {}
    elif "/parts/" in api_path:
        assert request.headers.get("x-chunk-sha256"), "Missing chunk checksum"
        data = {}
    else:
        raise AssertionError(f"Unhandled fixture route {method} {path}")
    route.fulfill(status=code, json=data)


with sync_playwright() as playwright:
    browser = playwright.chromium.launch(channel="msedge")
    page = browser.new_page(viewport={"width": 1360, "height": 840})
    failures = []
    page.on("pageerror", lambda error: failures.append(str(error)))
    page.route("**/*", fixture)
    page.goto(ORIGIN)
    page.locator("#username").fill("Fixture")
    page.locator("#password").fill("incorrect")
    page.locator("#password").press("Enter")
    expect(page.locator("#loginError")).to_contain_text("用户名或密码错误")
    page.screenshot(path=OUT / "01-login-error.png")
    page.locator("#password").fill("synthetic")
    page.locator("#password").press("Enter")
    expect(page.get_by_role("button", name="sample.pdf")).to_be_visible()
    page.screenshot(path=OUT / "02-files.png")
    page.get_by_role("button", name="Examples").click()
    expect(page.locator("#emptyState")).to_be_visible()
    page.screenshot(path=OUT / "03-empty.png")
    page.get_by_role("button", name="全部文件").click()
    page.locator("#searchInput").fill("missing")
    expect(page.locator("#emptyState")).to_contain_text("没有匹配")
    page.screenshot(path=OUT / "04-no-results.png")
    page.locator("#searchInput").fill("")
    expect(page.get_by_role("button", name="sample.pdf")).to_be_visible()
    page.locator("#newFolderButton").click()
    expect(page.locator("#dialogInput")).to_be_focused()
    page.locator("#dialogInput").fill("bad/name")
    page.locator("#dialogConfirm").click()
    expect(page.locator("#dialogHint")).to_contain_text("斜杠")
    page.screenshot(path=OUT / "05-invalid-dialog.png")
    page.locator("#dialogInput").fill("New")
    page.locator("#dialogConfirm").click()
    expect(page.get_by_role("button", name="New", exact=True)).to_be_visible()
    row = page.get_by_role("row").filter(has_text="sample.pdf")
    row.get_by_role("button", name="重命名").click()
    page.locator("#dialogInput").fill("test.pdf")
    page.locator("#dialogConfirm").click()
    row = page.get_by_role("row").filter(has_text="test.pdf")
    with page.expect_download() as download:
        row.get_by_role("button", name="下载").click()
    assert download.value.suggested_filename == "test.pdf"
    row.get_by_role("button", name="删除").click()
    expect(page.locator("#confirmDialog").get_by_role("button", name="取消")).to_be_focused()
    page.screenshot(path=OUT / "06-delete-dialog.png")
    page.keyboard.press("Escape")
    expect(row).to_be_visible()
    row.get_by_role("button", name="删除").click()
    page.locator("#confirmDelete").click()
    expect(row).to_have_count(0)
    page.locator("#uploadButton").focus()
    with page.expect_file_chooser() as chooser:
        page.keyboard.press("Enter")
    chooser.value.set_files({"name": "synthetic-upload.pdf", "mimeType": "application/pdf", "buffer": b"%PDF-1.4\n%%EOF"})
    expect(page.get_by_role("button", name="synthetic-upload.pdf")).to_be_visible()
    assert not upload_pending
    cancel_during_creation = True
    page.locator("#fileInput").set_input_files({"name": "cancelled.pdf", "mimeType": "application/pdf", "buffer": b"%PDF-1.4\n%%EOF"})
    expect(page.locator("#toast")).to_have_text("上传已取消")
    expect(page.locator("#uploadProgress")).to_be_hidden()
    assert not upload_pending
    reject_next = True
    page.locator("#searchInput").fill("error")
    expect(page.locator("#fileStatus")).to_contain_text("暂时无法读取文件")
    page.screenshot(path=OUT / "07-load-error.png")
    page.locator("#retryFiles").click()
    expect(page.locator("#emptyState")).to_be_visible()
    page.get_by_role("button", name="系统概览").click()
    expect(page.get_by_text("暂无活动")).to_be_visible()
    page.screenshot(path=OUT / "08-overview.png")
    page.set_viewport_size({"width": 390, "height": 844})
    page.locator("#mobileMenu").click()
    expect(page.locator("#mobileMenu")).to_have_attribute("aria-expanded", "true")
    page.screenshot(path=OUT / "09-mobile-menu.png")
    page.get_by_role("button", name="文件管理").click()
    expect(page.locator("#mobileMenu")).to_have_attribute("aria-expanded", "false")
    page.screenshot(path=OUT / "10-mobile-files.png")
    page.locator("#mobileMenu").click()
    page.locator("#logoutButton").click()
    expect(page.locator("#loginForm")).to_be_visible()
    assert not failures, failures
    browser.close()
print("PASS login, files, search, dialogs, download, keyboard upload, cancellation, retry, overview, mobile navigation, logout")
