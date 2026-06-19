const API = "/api/v1";
const state = {
  token: "",
  user: null,
  path: "",
  query: "",
  stats: null,
  dialogAction: null,
  deletePath: null,
  activeUpload: null,
};
const PENDING_UPLOAD_KEY = "gujiu_pending_upload";

const $ = (selector) => document.querySelector(selector);
const loginView = $("#loginView");
const appView = $("#appView");
const fileRows = $("#fileRows");
const emptyState = $("#emptyState");
const formDialog = $("#formDialog");
const confirmDialog = $("#confirmDialog");

async function api(path, options = {}) {
  const headers = new Headers(options.headers || {});
  if (state.token) headers.set("Authorization", `Bearer ${state.token}`);
  if (typeof options.body === "string" && !headers.has("Content-Type")) headers.set("Content-Type", "application/json");
  const response = await fetch(`${API}${path}`, { ...options, headers });
  if (response.status === 401) {
    clearSession();
    throw new Error("登录已过期，请重新登录");
  }
  if (!response.ok) {
    let message = "请求失败";
    try { message = (await response.json()).detail || message; } catch (_) { /* no JSON body */ }
    throw new Error(message);
  }
  if (response.status === 204) return null;
  return response.json();
}

function setSession(data) {
  state.token = data.access_token;
  state.user = data.user;
}

function clearSession() {
  state.token = "";
  state.user = null;
  appView.classList.add("is-hidden");
  loginView.classList.remove("is-hidden");
}

function showToast(message, type = "success") {
  const toast = $("#toast");
  toast.textContent = message;
  toast.className = `toast show ${type === "error" ? "error" : ""}`;
  clearTimeout(showToast.timer);
  showToast.timer = setTimeout(() => { toast.className = "toast"; }, 2600);
}

function formatBytes(bytes) {
  if (!Number.isFinite(bytes) || bytes < 0) return "--";
  if (bytes === 0) return "0 B";
  const units = ["B", "KB", "MB", "GB", "TB"];
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
  return `${(bytes / (1024 ** index)).toFixed(index ? 1 : 0)} ${units[index]}`;
}

function formatDate(value) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "--" : new Intl.DateTimeFormat("zh-CN", {
    year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit",
  }).format(date);
}

function joinPath(base, name) { return [base, name].filter(Boolean).join("/"); }
function parentPath(path) { return path.split("/").slice(0, -1).join("/"); }
function baseName(path) { return path.split("/").pop() || ""; }

async function loadFiles() {
  const params = new URLSearchParams({ path: state.path, q: state.query });
  const data = await api(`/files?${params}`);
  state.path = data.path;
  renderBreadcrumbs();
  renderFiles(data.items);
}

async function loadStats() {
  state.stats = await api("/stats");
  $("#pdfCount").textContent = state.stats.pdf_count.toLocaleString("zh-CN");
  $("#bytesUsed").textContent = formatBytes(state.stats.bytes_used);
  $("#userCount").textContent = state.stats.users.toLocaleString("zh-CN");
  renderActivity(state.stats.recent_activity);
}

function renderBreadcrumbs() {
  const breadcrumbs = $("#breadcrumbs");
  breadcrumbs.replaceChildren();
  const segments = state.path ? state.path.split("/") : [];
  const entries = [{ label: "全部文件", path: "" }];
  segments.forEach((segment, index) => entries.push({ label: segment, path: segments.slice(0, index + 1).join("/") }));
  entries.forEach((entry, index) => {
    if (index) {
      const separator = document.createElement("span");
      separator.className = "crumb-separator";
      separator.textContent = "/";
      breadcrumbs.append(separator);
    }
    const button = document.createElement("button");
    button.className = `breadcrumb ${index === entries.length - 1 ? "current" : ""}`;
    button.textContent = entry.label;
    if (index !== entries.length - 1) button.addEventListener("click", () => navigate(entry.path));
    breadcrumbs.append(button);
  });
}

function actionButton(label, className, handler) {
  const button = document.createElement("button");
  button.className = `icon-button ${className || ""}`;
  button.textContent = label;
  button.addEventListener("click", handler);
  return button;
}

function renderFiles(items) {
  fileRows.replaceChildren();
  emptyState.classList.toggle("is-hidden", items.length > 0);
  items.forEach((item) => {
    const row = document.createElement("tr");
    const nameCell = document.createElement("td");
    const nameWrap = document.createElement("div");
    nameWrap.className = "file-name";
    const icon = document.createElement("span");
    icon.className = `file-icon ${item.kind === "directory" ? "folder-icon" : ""}`;
    icon.textContent = item.kind === "directory" ? "□" : "PDF";
    const nameButton = document.createElement("button");
    nameButton.className = "file-link";
    nameButton.textContent = item.name;
    nameButton.addEventListener("click", () => item.kind === "directory" ? navigate(item.path) : downloadFile(item.path));
    nameWrap.append(icon, nameButton);
    nameCell.append(nameWrap);

    const typeCell = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = "type-badge";
    badge.textContent = item.kind === "directory" ? "文件夹" : "PDF";
    typeCell.append(badge);

    const sizeCell = document.createElement("td");
    sizeCell.textContent = item.kind === "directory" ? "--" : formatBytes(item.size);
    const dateCell = document.createElement("td");
    dateCell.textContent = formatDate(item.modified_at);
    const actionsCell = document.createElement("td");
    const actions = document.createElement("div");
    actions.className = "row-actions";
    if (item.kind === "file") actions.append(actionButton("下载", "", () => downloadFile(item.path)));
    actions.append(actionButton("重命名", "", () => openRename(item)));
    actions.append(actionButton("删除", "danger", () => openDelete(item)));
    actionsCell.append(actions);
    row.append(nameCell, typeCell, sizeCell, dateCell, actionsCell);
    fileRows.append(row);
  });
}

function renderActivity(items) {
  const container = $("#activityList");
  container.replaceChildren();
  const labels = { login: "登录", upload: "上传", download: "下载", create_folder: "新建文件夹", rename: "重命名", delete: "删除" };
  if (!items.length) {
    const empty = document.createElement("div");
    empty.className = "empty-state";
    const title = document.createElement("h2");
    title.textContent = "暂无活动";
    const copy = document.createElement("p");
    copy.textContent = "文件操作会显示在这里。";
    empty.append(title, copy);
    container.append(empty);
    return;
  }
  items.forEach((item) => {
    const row = document.createElement("article");
    row.className = "activity-item";
    const mark = document.createElement("span");
    mark.className = "activity-mark";
    mark.textContent = (labels[item.action] || item.action).slice(0, 1);
    const detail = document.createElement("div");
    const title = document.createElement("strong");
    title.textContent = `${item.username} · ${labels[item.action] || item.action}`;
    const path = document.createElement("span");
    path.textContent = item.path || item.detail || "系统操作";
    detail.append(title, path);
    const time = document.createElement("time");
    time.textContent = formatDate(item.created_at);
    row.append(mark, detail, time);
    container.append(row);
  });
}

async function navigate(path) {
  state.path = path;
  state.query = "";
  $("#searchInput").value = "";
  try { await loadFiles(); } catch (error) { showToast(error.message, "error"); }
}

async function downloadFile(path) {
  try {
    const response = await fetch(`${API}/files/download?${new URLSearchParams({ path })}`, { headers: { Authorization: `Bearer ${state.token}` } });
    if (!response.ok) {
      let message = "下载失败";
      try { message = (await response.json()).detail || message; } catch (_) { /* no JSON body */ }
      throw new Error(message);
    }
    const blob = await response.blob();
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = baseName(path);
    anchor.click();
    URL.revokeObjectURL(url);
    loadStats().catch(() => {});
  } catch (error) { showToast(error.message, "error"); }
}

function openFormDialog({ title, label, value = "", hint = "", action }) {
  $("#dialogTitle").textContent = title;
  $("#dialogLabel").textContent = label;
  $("#dialogInput").value = value;
  $("#dialogHint").textContent = hint;
  state.dialogAction = action;
  formDialog.showModal();
  setTimeout(() => $("#dialogInput").focus(), 0);
}

function openRename(item) {
  openFormDialog({
    title: "重命名",
    label: "新名称",
    value: item.name,
    hint: item.kind === "file" ? "PDF 文件需要保留 .pdf 扩展名。" : "",
    action: async (value) => {
      await api("/files", { method: "PATCH", body: JSON.stringify({ path: item.path, new_path: joinPath(parentPath(item.path), value) }) });
      showToast("重命名成功");
    },
  });
}

function openDelete(item) {
  state.deletePath = item.path;
  $("#confirmMessage").textContent = `确定删除“${item.name}”吗？文件夹必须为空，删除后无法恢复。`;
  confirmDialog.showModal();
}

$("#loginForm").addEventListener("submit", async (event) => {
  event.preventDefault();
  $("#loginError").textContent = "";
  try {
    const data = await api("/auth/login", { method: "POST", body: JSON.stringify({ username: $("#username").value.trim(), password: $("#password").value }) });
    setSession(data);
    await startApp();
  } catch (error) { $("#loginError").textContent = error.message; }
});

$("#logoutButton").addEventListener("click", clearSession);
$("#mobileMenu").addEventListener("click", () => $(".sidebar").classList.toggle("open"));
$("#newFolderButton").addEventListener("click", () => openFormDialog({
  title: "新建文件夹", label: "文件夹名称", action: async (value) => {
    await api("/folders", { method: "POST", body: JSON.stringify({ path: joinPath(state.path, value) }) });
    showToast("文件夹已创建");
  },
}));

$("#fileInput").addEventListener("change", async (event) => {
  const file = event.target.files[0];
  if (!file) return;
  try {
    await uploadPdf(file);
    showToast("PDF 上传成功");
    await Promise.all([loadFiles(), loadStats()]);
  } catch (error) { showToast(error.message, "error"); }
  event.target.value = "";
});

function pendingUploadSignature(file) {
  return `${state.path}|${file.name}|${file.size}|${file.lastModified}`;
}

function readPendingUpload() {
  try { return JSON.parse(localStorage.getItem(PENDING_UPLOAD_KEY) || "null"); }
  catch (_) { return null; }
}

function setUploadProgress(file, uploadedBytes, totalBytes, detail) {
  const percent = Math.min(100, Math.round((uploadedBytes / totalBytes) * 100));
  $("#uploadProgress").classList.remove("is-hidden");
  $("#uploadFileName").textContent = file.name;
  $("#uploadDetail").textContent = `${detail} · ${formatBytes(uploadedBytes)} / ${formatBytes(totalBytes)}`;
  $("#uploadMeter").value = percent;
}

async function sha256Hex(blob) {
  const digest = await crypto.subtle.digest("SHA-256", await blob.arrayBuffer());
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

async function withRetry(action, attempts = 4) {
  let lastError;
  for (let attempt = 0; attempt < attempts; attempt += 1) {
    try { return await action(); }
    catch (error) {
      lastError = error;
      if (attempt + 1 < attempts) await new Promise((resolve) => setTimeout(resolve, 700 * (2 ** attempt)));
    }
  }
  throw lastError;
}

async function uploadPdf(file) {
  const signature = pendingUploadSignature(file);
  let session;
  const pending = readPendingUpload();
  if (pending?.signature === signature) {
    try { session = await api(`/uploads/${encodeURIComponent(pending.uploadId)}`); }
    catch (_) { localStorage.removeItem(PENDING_UPLOAD_KEY); }
  }
  if (!session) {
    session = await api("/uploads", {
      method: "POST",
      body: JSON.stringify({ path: state.path, filename: file.name, size: file.size }),
    });
  }

  localStorage.setItem(PENDING_UPLOAD_KEY, JSON.stringify({ signature, uploadId: session.upload_id }));
  state.activeUpload = { uploadId: session.upload_id, cancelled: false };
  const received = new Set(session.received_parts || []);
  let uploadedBytes = 0;
  for (let index = 0; index < session.total_parts; index += 1) {
    const start = index * session.chunk_size;
    const end = Math.min(file.size, start + session.chunk_size);
    if (received.has(index)) {
      uploadedBytes += end - start;
      continue;
    }
    if (state.activeUpload.cancelled) throw new Error("上传已取消");
    const chunk = file.slice(start, end);
    setUploadProgress(file, uploadedBytes, file.size, `上传分片 ${index + 1}/${session.total_parts}`);
    const checksum = await sha256Hex(chunk);
    await withRetry(() => api(`/uploads/${encodeURIComponent(session.upload_id)}/parts/${index}`, {
      method: "PUT",
      headers: { "Content-Type": "application/octet-stream", "X-Chunk-SHA256": checksum },
      body: chunk,
    }));
    uploadedBytes += chunk.size;
    setUploadProgress(file, uploadedBytes, file.size, `已完成 ${index + 1}/${session.total_parts}`);
  }

  await api(`/uploads/${encodeURIComponent(session.upload_id)}/complete`, { method: "POST" });
  localStorage.removeItem(PENDING_UPLOAD_KEY);
  state.activeUpload = null;
  $("#uploadProgress").classList.add("is-hidden");
}

$("#cancelUpload").addEventListener("click", async () => {
  const active = state.activeUpload;
  if (!active) return;
  active.cancelled = true;
  try { await api(`/uploads/${encodeURIComponent(active.uploadId)}`, { method: "DELETE" }); }
  catch (_) { /* session may already be gone */ }
  localStorage.removeItem(PENDING_UPLOAD_KEY);
  state.activeUpload = null;
  $("#uploadProgress").classList.add("is-hidden");
  showToast("上传已取消");
});

$("#dialogForm").addEventListener("submit", async (event) => {
  if (event.submitter?.value === "cancel") return;
  event.preventDefault();
  const value = $("#dialogInput").value.trim();
  if (!value || value.includes("/") || value.includes("\\")) {
    $("#dialogHint").textContent = "名称不能为空，也不能包含斜杠。";
    return;
  }
  try {
    await state.dialogAction(value);
    formDialog.close();
    await Promise.all([loadFiles(), loadStats()]);
  } catch (error) { $("#dialogHint").textContent = error.message; }
});

$("#confirmDelete").addEventListener("click", async (event) => {
  event.preventDefault();
  try {
    await api(`/files?${new URLSearchParams({ path: state.deletePath })}`, { method: "DELETE" });
    confirmDialog.close();
    showToast("已删除");
    await Promise.all([loadFiles(), loadStats()]);
  } catch (error) { confirmDialog.close(); showToast(error.message, "error"); }
});

let searchTimer;
$("#searchInput").addEventListener("input", (event) => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(async () => {
    state.query = event.target.value.trim();
    try { await loadFiles(); } catch (error) { showToast(error.message, "error"); }
  }, 220);
});

$("#refreshButton").addEventListener("click", () => loadStats().catch((error) => showToast(error.message, "error")));
document.querySelectorAll(".nav-item").forEach((button) => button.addEventListener("click", () => {
  document.querySelectorAll(".nav-item").forEach((item) => item.classList.remove("active"));
  button.classList.add("active");
  const filesActive = button.dataset.section === "files";
  $("#filesSection").classList.toggle("is-hidden", !filesActive);
  $("#overviewSection").classList.toggle("is-hidden", filesActive);
  $("#pageTitle").textContent = filesActive ? "文件管理" : "系统概览";
  $(".sidebar").classList.remove("open");
}));

async function startApp() {
  loginView.classList.add("is-hidden");
  appView.classList.remove("is-hidden");
  $("#currentUser").textContent = state.user?.username || "管理员";
  $("#userAvatar").textContent = (state.user?.username || "管").slice(0, 1).toUpperCase();
  try { await Promise.all([loadFiles(), loadStats()]); }
  catch (error) { showToast(error.message, "error"); }
}

