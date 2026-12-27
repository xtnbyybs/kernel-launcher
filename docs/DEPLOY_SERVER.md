# xtby 独立服务器版后端（Node.js + SQLite + 本地文件存储）

把 Cloudflare Worker 版的同一份 `worker.js` 直接跑在普通服务器上，数据落在本机文件：
- D1 → SQLite（`sql.js`，落盘到 `data/db.sqlite`）
- R2 → 本地文件（`data/r2/`）
- 接口与 Worker 版一致：`/points`、`/admin`、`/api/points/*`、`/api/points/drivers*`、`/api/points/kernels*`

## 一键启动（Node）

要求 Node.js 20+。

```bash
npm install
export POINTS_ADMIN_TOKEN='你的后台管理员令牌'
export ACCESS_PASSWORD='可选的网盘访问密码'   # 留空则不校验（App 用的是 /api/points/*，不依赖它）
export PORT=8787
npm start
```

启动后：
- 后台：`http://服务器IP:8787/admin`
- 用户页：`http://服务器IP:8787/points`
- 后台令牌就是 `POINTS_ADMIN_TOKEN`

数据目录默认 `./data`，可用 `DATA_DIR=/var/lib/xtby` 修改。

## Docker 部署

```bash
cp .env.example .env
# 编辑 .env，至少设置 POINTS_ADMIN_TOKEN
docker compose up -d --build
```

容器数据卷为 `./data:/app/data`。日志：`docker compose logs -f`。

## 生产建议：Nginx + HTTPS

后台登录 Cookie 带 `Secure`，**正式使用请配 HTTPS 域名**（HTTP 下浏览器不会保存后台登录 Cookie）。

```nginx
server {
    listen 80;
    server_name your.domain.com;

    client_max_body_size 60m;

    location / {
        proxy_pass http://127.0.0.1:8787;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

然后用 certbot 配证书：

```bash
sudo certbot --nginx -d your.domain.com
```

如果只在本机反向代理后运行，可把 `HOST=127.0.0.1`，不要对公网暴露 8787。

## systemd 示例

```ini
[Unit]
Description=xtby backend
After=network.target

[Service]
WorkingDirectory=/opt/xtby-server
ExecStart=/usr/bin/node server.mjs
Environment=PORT=8787
Environment=HOST=127.0.0.1
Environment=POINTS_ADMIN_TOKEN=改成你的令牌
Environment=DATA_DIR=/opt/xtby-server/data
Restart=always

[Install]
WantedBy=multi-user.target
```

保存为 `/etc/systemd/system/xtby.service`，然后：

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now xtby
```

## 和 App 对接

当前 APK 里的接口地址写死在：

`app/src/main/java/com/example/myapplication/data/PointsApi.kt` 的 `BASE_URL = "https://wa.915161.xyz"`

两种方式：

1. **保持域名不变（推荐）**：把 `wa.915161.xyz` 的 DNS/反代指向这台服务器，配好 HTTPS；现有 APK 不用重新打包。
2. **换新域名**：把 `PointsApi.BASE_URL` 改成 `https://你的域名`，重新执行 `./gradlew :app:assembleDebug` 生成 APK。

## 数据与备份

- 数据库：`data/db.sqlite`（整库在内存中运行，写操作 200ms 防抖落盘，收到 SIGINT/SIGTERM 会立即落盘）
- 上传文件：`data/r2/`（驱动、内核等文件）
- 备份时同时备份这两个路径即可。
- 只运行一个进程实例（不要把 `data/db.sqlite` 给多个进程共享写）。

## 功能范围

与当前 Cloudflare 版后端一致，包括：
- 用户注册开关、每日签到、积分、积分流水
- 积分兑换卡密（天卡 2 分 / 月卡 25 分，可后台改价新增分类），兑换后库存自动删除、用户保留记录
- 后台用户管理（创建、改分、充值、专属签到分、改密、禁用）
- 后台卡密库存、兑换记录、操作日志
- 远程公告
- 后台驱动管理（上传/改价/上下架/删除），App 驱动页按本机内核版本过滤并免费下载
- 后台内核管理（上传/上下架/删除），App 启动页按本机内核版本过滤并免费下载
- 旧网盘前端页面已移除（`/` 跳 `/points`，`/login` 等 404），旧 API 保持

## 限制

- 上传文件大小仍受 Worker 逻辑里 50MB 的限制。
- Node 服务会把请求体读入内存后再交给 Worker（最大 50MB 上传），内存小的机器请留意。
- 不再使用 Cloudflare D1/R2；如果以后想回 Cloudflare，仍可直接用同一份 `worker.js` 部署。
