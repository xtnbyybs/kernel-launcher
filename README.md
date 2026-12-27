# xtby

Android 内核 / 驱动管理客户端 + 积分签到 / 卡密 / 远程驱动与内核后台。
后端同一份 `worker.js` 支持两种部署方式：

- **Cloudflare Workers**：D1 + R2，适合不想买服务器；
- **普通服务器（VPS）**：Node.js + SQLite + 本地文件存储，接口完全一致。

App 使用 Kotlin + Jetpack Compose 编写，界面为浅色静态玻璃风格。

---

## 〇、版本与更新历史

当前版本：**App 2.7.2（versionCode 11）**，后端与服务器版共用同一份逻辑。

| 版本 | 主要内容 |
| --- | --- |
| v1.x | 最初的内核启动器（存在编译错误与多处运行缺陷） |
| v2.0 | 全部界面重写（Material 3），修复自解压内核判定、`Connection.use` 编译错误、自动输入误触发、驱动版本解析、ELF 刷入状态等 |
| v2.1 | 新增「积分」页：注册/登录、签到、积分兑换下载、卡密 |
| v2.2 | 积分兑换**卡密库存**（天卡/月卡等），兑换后自动删除、用户保留记录；后台 `/admin` 可添加卡密 |
| v3 后端 | 后台改为会话 Cookie 登录、登录限流、审计日志、后台可改签到积分与卡密价格、用户管理与充值 |
| v2.3 | 新用户注册**不送积分** |
| v2.4 | 卡密分类与文件下载解耦（默认天卡 2 分 / 月卡 25 分） |
| v2.5 | 后台注册开关、远程公告、后台驱动管理（上传/下载/刷入） |
| v2.6 | 下载全部免费、驱动按本机内核过滤、终端优化、iOS 26 静态玻璃界面 |
| v2.7 | 移除网盘前端页面（`/` 跳 `/points`），新增后台**内核管理**，启动页从后台取内核 |
| v2.7.1 | 后台内核前缀格式校验（防止误填邮箱等），启动页曾一度严格匹配本机内核 |
| v2.7.2 | **启动页获取内核不再限制版本**，后台有内核文件就全部显示；驱动页仍按本机内核过滤 |
| 服务器版 | 同一份 `worker.js` 跑在 Node.js + SQLite + 本地文件存储上，接口一致 |

完整逐条变更（含问题位置与修复方式）见 [`CHANGELOG.md`](CHANGELOG.md)，细化到每处代码的改动见 [`docs/CHANGELOG_FULL.md`](docs/CHANGELOG_FULL.md)。

---

## 一、功能概览

### Android App

底部四个页面：

| 页面 | 功能 |
| --- | --- |
| 启动 | 远程公告、设备/内核/终端状态、一键启动、获取内核（后台内核列表，**不限版本全部显示**，免费）、运行终端、命令输入、Ctrl+C/清空 |
| 驱动 | 拉取后台发布的驱动列表，**按本机内核主次版本过滤**（如 6.6.111 → 6.6），自由下载单个驱动或 zip 包，逐文件刷入 |
| 积分 | 登录/注册（受后台注册开关控制）、每日签到、积分兑换卡密（分类如天卡 2 分、月卡 25 分）、积分充值卡密、我的卡密记录、积分记录 |
| 设置 | 内核自动输入步骤、设备信息、刷新状态、清理缓存、关于、退出 |

### 后端 / 后台

- 用户注册、登录（PBKDF2 密码哈希，会话 30 天）
- 后台注册开关：关闭后 `/api/points/register` 返回 403，开启后恢复
- 每日签到（北京时间按日，全局默认分值 + 单用户专属分值）
- 积分流水
- 卡密库存：管理员添加卡密，用户用积分兑换，兑换成功自动从库存删除，用户端保留兑换记录
- 卡密分类 / 价格后台可改（默认 天卡 2 积分、月卡 25 积分）
- 积分充值卡密（管理员生成的加积分卡密）
- 后台用户管理：创建用户、改分、充值/扣减、专属签到分、改密、禁用/启用
- 后台驱动管理：上传驱动（脚本 / ELF / zip，≤50MB）、版本、内核前缀、说明、启用/下架、删除
- 后台内核管理：同上，供启动页「获取内核」使用
- 远程公告：后台随意修改，App 启动页顶部显示
- 后台安全：管理员令牌登录后下发 HttpOnly+Secure+SameSite=Strict Cookie（12 小时）；登录限流；操作审计日志；CSP 等响应头
- 下载永远不需要积分：内核、驱动都免费下载；积分只用于签到与兑换卡密
- 原网盘前端页面已移除（`/` 302 到 `/points`，`/login`、`/shared`、`/s/...` 404），相关 API 保留

---

## 二、目录结构

```text
xtby/
├── README.md                  # 本文件：项目介绍与两种部署流程
├── LICENSE                    # MIT
├── CHANGELOG.md               # 变更记录
├── docs/
│   ├── POINTS_SETUP.md        # 后端配置/接口/后台操作详细说明
│   ├── DEPLOY_SERVER.md       # 服务器部署说明（Node/Docker/Nginx/systemd）
│   └── CHANGELOG_FULL.md      # 从最初版本到现在的逐条改动明细
├── cloudflare/                # Cloudflare Workers 部署包
│   ├── worker.js              # 后端全部逻辑（单文件）
│   ├── wrangler.toml.example  # 配置模板
│   ├── deploy.sh              # 环境变量一键部署脚本
│   └── points_schema.sql      # D1 表结构参考
├── server/                    # 普通服务器部署包
│   ├── server.mjs             # Node HTTP + D1→SQLite + R2→本地文件 适配
│   ├── worker.js              # 同一份后端逻辑
│   ├── package.json
│   ├── Dockerfile
│   ├── docker-compose.yml
│   └── .env.example
├── app/                       # Android App 完整源码（Gradle 工程）
└── releases/
    └── xtby-2.7.2-debug.apk   # 已打包的调试版 APK
```

部署速查：

| 方式 | 入口 | 数据 | 文档 |
| --- | --- | --- | --- |
| Cloudflare Worker | `cloudflare/wrangler.toml` → `wrangler deploy` | D1 + R2 | 本文件第四节 |
| 服务器 Node | `server/server.mjs` → `npm start` | `data/db.sqlite` + `data/r2/` | 本文件第五节 / `docs/DEPLOY_SERVER.md` |
| 服务器 Docker | `server/docker-compose.yml` | 数据卷 `./data` | `docs/DEPLOY_SERVER.md` |

---

## 三、快速命令总览

### Cloudflare 部署

```bash
cd cloudflare
npm i -g wrangler
wrangler login
wrangler d1 create xtby-db
wrangler r2 bucket create xtby-files
cp wrangler.toml.example wrangler.toml
# 修改 wrangler.toml：填入 database_id、r2 bucket_name、name
wrangler d1 execute xtby-db --remote --file=points_schema.sql   # 可选，首次调用也会自动建表
wrangler deploy
wrangler secret put POINTS_ADMIN_TOKEN
```

部署后：
- 后台：`https://<你的域名>/admin`
- 用户端：`https://<你的域名>/points`

### 服务器（VPS）部署

```bash
cd server
npm install
export POINTS_ADMIN_TOKEN='你的后台管理员令牌'
export PORT=8787
node server.mjs
```

或 Docker：

```bash
cp .env.example .env   # 修改 POINTS_ADMIN_TOKEN
docker compose up -d --build
```

---

## 四、部署方式一：Cloudflare Workers

### 4.1 准备

1. Cloudflare 账号，已绑定域名（可选，用 `*.workers.dev` 也可）；
2. Node.js 20+ 与 wrangler：`npm i -g wrangler`，然后 `wrangler login`；
3. 或者使用 Cloudflare API Token（Workers Scripts / D1 / R2 权限）。

### 4.2 创建 D1 和 R2

```bash
wrangler d1 create xtby-db
# 输出里会给出 database_id，记下来

wrangler r2 bucket create xtby-files
```

### 4.3 配置 wrangler.toml

把 `cloudflare/wrangler.toml.example` 复制为 `cloudflare/wrangler.toml`，修改：

```toml
name = "xtby-backend"          # 改成你的 Worker 名称
main = "worker.js"
compatibility_date = "2025-01-01"

[[r2_buckets]]
binding = "R2_BUCKET"          # 代码固定使用这个名字
bucket_name = "xtby-files"     # 你的 R2 桶名

[[d1_databases]]
binding = "DB"                 # 代码固定使用这个名字
database_name = "xtby-db"
database_id = "REPLACE_D1_DATABASE_ID"

[vars]
SITE_TITLE = "xtby 云盘"
POINTS_DAILY_REWARD = "5"      # 每日签到默认积分
POINTS_SIGNUP_BONUS = "0"      # 注册不送积分
POINTS_ORDER_TTL_SECONDS = "86400"
POINTS_DOWNLOADS_PER_ORDER = "1"
```

绑定名必须是 `DB` 和 `R2_BUCKET`，代码里写死了这两个名字。

### 4.4 初始化表结构（可选）

Worker 首次调用 `/api/points/*` 时会自动创建所有表。也可以提前执行：

```bash
wrangler d1 execute xtby-db --remote --file=./points_schema.sql
```

### 4.5 部署

```bash
wrangler deploy
wrangler secret put POINTS_ADMIN_TOKEN   # 输入后台管理员令牌
```

没有 wrangler 时，也可以在 Cloudflare 控制台 → Workers & Pages → 创建 Worker，
上传 `worker.js`（或粘贴代码），在 **Settings → Bindings** 里手动添加：

- D1：变量名 `DB`，选择你的数据库；
- R2：变量名 `R2_BUCKET`，选择你的桶；
- Variables and Secrets：添加 `POINTS_ADMIN_TOKEN`（Secret）。

### 4.6 绑定自定义域名（可选）

Workers & Pages → 你的 Worker → Settings → Domains & Routes → Add → Custom Domain，
输入例如 `wa.example.com`，按提示添加 DNS 记录即可。HTTPS 会自动开启。

### 4.7 验证

```bash
curl https://<域名>/api/points/config
curl -o /dev/null -w "%{http_code}\n" https://<域名>/admin
```

`/api/points/config` 返回 JSON（含 `dailyReward`、`signupBonus`、`registrationOpen`、`announcement`、`cardItems`）。  
然后用浏览器打开 `/admin`，输入 `POINTS_ADMIN_TOKEN` 登录后台。

### 4.8 备选：wrangler 之外的 API 部署

也可以直接用 Cloudflare API 上传（适用于脚本）：

```bash
curl -X PUT "https://api.cloudflare.com/client/v4/accounts/$ACCOUNT_ID/workers/scripts/$SCRIPT_NAME" \
  -H "Authorization: Bearer $CF_API_TOKEN" \
  -F 'metadata={"main_module":"worker.js","compatibility_date":"2025-01-01","bindings":[{"type":"d1","name":"DB","id":"D1_ID"},{"type":"r2_bucket","name":"R2_BUCKET","bucket_name":"xtby-files"}]}' \
  -F "worker.js=@worker.js;type=application/javascript+module"
```

绑定加上环境变量后即可访问 `/points` 和 `/admin`。

---

## 五、部署方式二：普通服务器（VPS）

详见 `docs/DEPLOY_SERVER.md`，核心步骤如下。

### 5.1 直接运行

要求 Node.js 20+：

```bash
cd server
npm install
export POINTS_ADMIN_TOKEN='你的后台管理员令牌'
export ACCESS_PASSWORD='可选的网盘旧接口密码'
export PORT=8787
export DATA_DIR=./data
npm start
```

- SQLite 数据库：`data/db.sqlite`
- 上传文件：`data/r2/`
- 访问：`http://服务器IP:8787/points`、`/admin`

### 5.2 Docker

```bash
cd server
cp .env.example .env
# 编辑 .env：至少设置 POINTS_ADMIN_TOKEN
docker compose up -d --build
```

### 5.3 Nginx + HTTPS（正式使用必须）

后台登录 Cookie 带 `Secure`，HTTP 下浏览器不会保存它，所以生产环境请配 HTTPS：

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

```bash
sudo certbot --nginx -d your.domain.com
```

### 5.4 systemd

```ini
[Unit]
Description=xtby backend
After=network.target

[Service]
WorkingDirectory=/opt/xtby/server
ExecStart=/usr/bin/node server.mjs
Environment=PORT=8787
Environment=HOST=127.0.0.1
Environment=POINTS_ADMIN_TOKEN=改成你的令牌
Environment=DATA_DIR=/opt/xtby/server/data
Restart=always

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now xtby
```

### 5.5 数据备份

同时备份 `data/db.sqlite` 和 `data/r2/`。SQLite 数据在内存中运行，写操作 200ms 防抖落盘，
收到 SIGINT/SIGTERM 会立即落盘。只运行一个进程实例。

### 5.6 App 对接

App 的接口地址在：

`app/app/src/main/java/com/example/myapplication/data/PointsApi.kt` 的 `BASE_URL`

- 想让现有 APK 继续用：把你的域名解析/反代到服务器，域名保持与原 APK 一致（当前为 `https://wa.915161.xyz`）；
- 换新域名：修改 `BASE_URL` 后重新打包，见下一节。

---

## 六、构建 Android App

环境：JDK 21，Android SDK Platform 35、Build-Tools 35.0.0；可选 NDK 27（原生 PTY）。

```bash
cd app
# 修改 app/src/main/java/com/example/myapplication/data/PointsApi.kt 里的 BASE_URL
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

- 应用 ID：`com.example.myapplication`，versionCode 11 / versionName 2.7.2；
- 原生 PTY 默认不编译；需要时设置环境变量 `ENABLE_NATIVE_PTY=1` 并确保 NDK/CMake 可用；
- 直接安装现成 APK：`releases/xtby-2.7.2-debug.apk`。

---

## 七、后台使用流程

1. 打开 `https://<域名>/admin`，输入 `POINTS_ADMIN_TOKEN` 登录；
2. **积分设置**：每日签到积分（默认 5）、注册赠送（默认 0）、开放用户注册复选框、远程公告文本 → 保存；
3. **卡密商品与价格**：默认 天卡 2 积分、月卡 25 积分，可改价/改名/启用/下架，也可新增分类；
4. **用户管理**：创建用户；列表里「充值」按数量加减积分、「改分」设置绝对值、「签到分」设置该用户专属每日签到积分、「改密」、「禁用/启用」；
5. **添加卡密**：选择卡密分类，每行粘贴一条卡密，添加；用户兑换时自动从库存删除并写入兑换记录；
6. **驱动管理**：填写名称/版本/内核前缀/说明，选择文件上传（≤50MB），可改价（目前下载不扣积分）、上下架、删除；
7. **内核管理**：同上，内核前缀填如 `6.6`；App 启动页「获取内核」不限制版本，后台发布的内核都会显示；
8. **当前库存 / 兑换记录 / 操作日志**：查看库存、已兑换卡密、管理员操作审计。

用户端流程：
- 注册/登录（后台关闭注册时 App 隐藏注册入口）
- 每日签到获得积分
- 「兑换卡密」用积分兑换天卡/月卡等（与文件下载无关）
- 「启动」页获取内核、「驱动」页下载驱动：都免费，不需要积分

### 版本过滤规则（重要）

| 页面 | 是否按内核版本过滤 | 说明 |
| --- | --- | --- |
| 启动页「获取内核」 | **否** | 后台「内核管理」发布的内核全部显示，不限版本 |
| 一键启动 | **否** | 自动取后台第一个可用内核 |
| 驱动页 | **是** | 只显示 `kernelKey` 与本机主次版本一致的驱动，如手机 6.6.111 → 只看 6.6；驱动 `kernelKey` 留空视为通用 |

---

## 八、主要 API（与 App 对接）

公开：
- `GET /api/points/config`
- `POST /api/points/register`、`POST /api/points/login`、`POST /api/points/logout`
- `GET /api/points/drivers`、`GET /api/points/drivers/download?id=`
- `GET /api/points/kernels`、`GET /api/points/kernels/download?id=`

登录后（`Authorization: Bearer <token>` 或 Cookie）：
- `GET /api/points/me`
- `POST /api/points/sign-in`
- `POST /api/points/redeem`
- `POST /api/points/cards/redeem`、`GET /api/points/cards/history`
- `GET /api/points/logs`
- `POST /api/points/purchase`（保留的旧接口，App 下载已不再使用）

管理接口（后台 Cookie 或 `X-Admin-Token: <POINTS_ADMIN_TOKEN>`）：
- `POST /api/points/admin/login`、`/logout`、`GET /session`
- `GET/PUT /api/points/admin/settings`
- `GET/POST/PUT /api/points/admin/users`
- `GET/POST/PUT /api/points/admin/card-products`
- `GET/POST/DELETE /api/points/admin/cards`
- `GET /api/points/admin/cards/redemptions`
- `GET/POST/PUT/DELETE /api/points/admin/drivers`
- `GET/POST/PUT/DELETE /api/points/admin/kernels`
- `GET /api/points/admin/audit`

更完整的字段说明见 `docs/POINTS_SETUP.md`。

---

## 九、数据表

`points_users`、`points_logs`、`points_codes`、`points_redemptions`、`points_orders`、
`points_sessions`、`points_card_stock`、`points_card_redemptions`、`points_card_products`、
`points_settings`、`points_admin_sessions`、`points_admin_audit`、`points_login_guard`、
`points_drivers`（kind = driver / kernel）。

首次调用 `/api/points/*` 会通过 `ensurePointsSchema` 自动建表并补列（`points_users.disabled`、`daily_reward`，`points_orders.driver_id`，`points_drivers.kind`）。

---

## 十、安全说明

- 后台登录使用 HttpOnly + Secure + SameSite=Strict Cookie，12 小时有效；管理员登录失败限流 8 次/15 分钟；普通用户登录失败限流 10 次/15 分钟；
- 密码使用 PBKDF2-HMAC-SHA256（10000 次迭代 + 随机盐）；
- 所有关键管理操作写入审计日志；
- 后台页面启用 CSP、X-Frame-Options: DENY、nosniff、Referrer-Policy；
- 请务必使用 HTTPS 并在部署后修改默认/示例令牌；
- 旧的分享直链接口仍保留，如果要限制只能由后台发布内容下载，请删除旧分享链接即可。

---

## 十一、开源协议

MIT，见 `LICENSE`。

欢迎提交 Issue / PR。发布到 GitHub 时建议不要提交 `node_modules/`、`data/`、`local.properties`、`app/build/`、`.gradle/`。
