# 部署指南

目标环境：Debian 主机 `192.168.1.70`，域名 `pdf.gujiu502.top`，宿主机 nginx 已监听 80 端口。应用容器只监听预留端口 `127.0.0.1:18080`，PDF、分片临时文件与数据库保存在宿主机目录中。

## 1. 准备服务器

安装 Docker Engine、Compose 插件、nginx、curl、tar 和 openssl。将完整项目放到 `/opt/adapp`，必须包含 `server/` 与 `deploy/`：

```bash
sudo mkdir -p /opt/adapp
# 使用 rsync/scp/Git 将项目上传到 /opt/adapp
cd /opt/adapp
sudo cp deploy/.env.example deploy/.env
sudo chmod 600 deploy/.env
sudo editor deploy/.env
```

模板中的管理员账号是 `gujiu`。管理员密码只填写在服务器的 `/opt/adapp/deploy/.env` 中，不要通过源码、聊天记录或命令行参数传递。另生成独立的只读客户端令牌、仅上传客户端令牌和 JWT 签名密钥，四类秘密不得复用，也不得提交到版本库：

```bash
openssl rand -base64 24   # ADMIN_PASSWORD
openssl rand -hex 32      # APP_CLIENT_TOKEN
openssl rand -hex 32      # APP_UPLOAD_TOKEN（再次独立生成）
openssl rand -hex 32      # JWT_SECRET（再次独立生成）
```

将结果通过 `sudo editor deploy/.env` 写入对应项，并保持该文件权限为 `0600`。`APP_CLIENT_TOKEN` 仅允许浏览和下载，`APP_UPLOAD_TOKEN` 仅允许分片上传；两者只分发给获准客户端，日志、备份说明和截图中都不应出现其明文。

如服务端 Dockerfile 使用的 UID/GID 不是 `1000:1000`，同步修改 `APP_UID`、`APP_GID`。若修改 `APP_PORT`，也必须同步修改 nginx upstream。

## 2. 安装并启动

```bash
cd /opt/adapp
sudo bash deploy/scripts/install.sh
curl -fsS http://127.0.0.1:18080/api/v1/health
curl -fsS -H 'Host: pdf.gujiu502.top' http://127.0.0.1/api/v1/health
```

安装脚本会校验 nginx 配置、启用站点、构建容器，并安装 `adapp.service` 与每日备份定时器。常用命令：

```bash
sudo systemctl status adapp.service
sudo journalctl -u adapp.service -n 100 --no-pager
sudo docker compose --project-directory /opt/adapp/deploy \
  --env-file /opt/adapp/deploy/.env -f /opt/adapp/deploy/docker-compose.yml logs -f
```

## 3. DNS 与路由

`192.168.1.70` 是 RFC1918 私网地址，公共 DNS 不能让互联网用户直接访问它。按网络条件选择一种方式：

1. **有公网 IPv4**：将 `pdf.gujiu502.top` 的 A 记录指向路由器公网 IP，在路由器把 TCP 80/443 转发到 `192.168.1.70`。建议用 Certbot 为 nginx 配置 HTTPS；动态公网 IP 需要 DDNS。不要把 DNS A 记录写成 `192.168.1.70`。
2. **仅内网访问**：在路由器、本地 DNS 或 Pi-hole 中把域名解析为 `192.168.1.70`。这是分流 DNS，只对该内网有效；HTTPS 仍需可信证书或内部 CA。
3. **CGNAT、无法转发端口或推荐的简化公网方案**：使用 Cloudflare Tunnel。无需开放路由器端口，Cloudflare 提供外部 HTTPS。本服务器已有 Tunnel 和 `*.gujiu502.top` 路由时，优先复用它。

若现有 Tunnel 由本地 `/etc/cloudflared/config.yml` 管理，将下面规则放到兜底规则之前，然后重启服务：

```yaml
- hostname: pdf.gujiu502.top
  service: http://127.0.0.1:80
  originRequest:
    httpHostHeader: pdf.gujiu502.top
```

```bash
sudo cloudflared tunnel ingress validate
sudo systemctl restart cloudflared
```

若 Tunnel 由 Cloudflare 控制台管理，在 **Networks > Tunnels > Public Hostnames** 添加同样的 hostname 与 `http://127.0.0.1:80` 服务即可。只有尚无 Tunnel 时才参考 `deploy/cloudflared/config.yml.example` 新建；把 UUID 和凭据文件名替换为实际值，凭据 JSON 绝不能进入项目。Tunnel 回源到本机 nginx，因此 nginx 仍可统一处理上传、Range 下载和访问日志。

## 4. 更新与备份

代码已同步到 `/opt/adapp` 后执行：

```bash
sudo systemctl start adapp-update.service
# Git 工作区也可直接拉取并更新：
sudo /opt/adapp/deploy/scripts/update.sh --pull-source
```

数据默认位于 `/opt/adapp/deploy/data/pdfs` 和 `/opt/adapp/deploy/data/db`。手动备份：

```bash
sudo systemctl start adapp-backup.service
sudo systemctl list-timers adapp-backup.timer
ls -lh /opt/adapp/deploy/backups
```

为保证 SQLite 与文件快照一致，备份会在归档期间停止应用，完成后自动恢复服务；停服时长取决于 PDF 总量。压缩包附带 SHA-256 校验文件，默认保留 14 天。应再把备份同步到另一台主机或对象存储。恢复时先停止 `adapp.service`，校验压缩包，将其中 `pdfs/` 与 `database/` 的内容分别恢复到对应数据目录，再启动服务。

### 客户端令牌轮换

定期轮换或怀疑泄漏时，在服务器上分别执行 `openssl rand -hex 32`，用编辑器替换 `.env` 中的 `APP_CLIENT_TOKEN` 或 `APP_UPLOAD_TOKEN`，再执行：

```bash
sudo systemctl restart adapp.service
```

重启后对应的旧令牌立即失效，必须通过安全渠道同步更新获准客户端。两个客户端令牌可以独立轮换；先安排客户端更新时间窗口，避免设备因令牌不一致暂时失去浏览或上传能力。不要在命令行中直接拼接令牌，以免进入 shell 历史；JWT 签名密钥应单独轮换，轮换后现有登录令牌也会失效。

## 5. 上线检查

```bash
sudo nginx -t
sudo docker compose --project-directory /opt/adapp/deploy \
  --env-file /opt/adapp/deploy/.env -f /opt/adapp/deploy/docker-compose.yml config --quiet
curl -I -H 'Range: bytes=0-1023' \
  'https://pdf.gujiu502.top/api/v1/files/download?path=test.pdf'
```

Range 请求在文件存在且鉴权正确时应返回 `206 Partial Content`。应用默认接受最大 512 MiB PDF，网页按 8 MiB 分片上传，每片都可重试并校验 SHA-256，因此不会撞上 Cloudflare 的单请求上传上限。调整总文件上限时修改 `.env` 的 `MAX_UPLOAD_BYTES`；调整分片大小时必须同时检查 Cloudflare 与 nginx 的请求体限制。

公网只通过 Cloudflare Tunnel 到 nginx，容器端口继续绑定 `127.0.0.1`。不要在路由器公开 `18080`，也不要将 R2 密钥、Cloudflare API Token 或应用令牌写进仓库。任何在聊天、截图或日志中出现过的密钥都应立即撤销后重建。
