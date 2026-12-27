# xtby 积分 / 签到 / 卡密系统接入说明

在原 R2-Cloud-Drive Worker 基础上增加，不改变既有网盘功能。
- 服务端：`worker.js`（在原文件内新增积分子系统，可直接替换部署）
- 表结构：`points_schema.sql`（Worker 首次调用会自动建表，也可提前在 D1 执行）
- 用户端网页：部署后访问 `https://<你的域名>/points`
- App：v2.1.0 起底部新增「积分」Tab

---

## 1. 部署

### 1.1 绑定（沿用原网盘的绑定）

`wrangler.toml` 里已有 R2 与 D1 绑定即可：

```toml
[[r2_buckets]]
binding = "R2_BUCKET"
bucket_name = "你的桶"

[[d1_databases]]
binding = "DB"
database_name = "你的库"
database_id = "你的 database_id"
```

### 1.2 新增环境变量

在 `wrangler.toml` 的 `[vars]` 里设置（或 Cloudflare 控制台 → Workers → 设置 → 变量）：

```toml
[vars]
POINTS_DAILY_REWARD = "5"          # 每日签到奖励
POINTS_SIGNUP_BONUS = "0"         # 注册赠送
POINTS_ORDER_TTL_SECONDS = "86400" # 兑换下载链接有效期（秒）
POINTS_DOWNLOADS_PER_ORDER = "1"   # 每个订单可下载次数
# POINTS_ITEMS = '[...]'           # 可选：覆盖默认下载项与价格（见下）
```

管理令牌必须用 secret 设置：

```bash
wrangler secret put POINTS_ADMIN_TOKEN
```

> 也可以在 `[vars]` 里写 `POINTS_ADMIN_TOKEN`，但建议用 secret，避免进仓库。

### 1.3 发布

```bash
wrangler deploy
```

部署后打开 `https://<你的域名>/points` 验证页面能否加载。

---

## 2. 下载项配置（重要）

默认 4 个兑换项：

| id | 名称 | 默认积分 | 使用的分享 ID |
| --- | --- | --- | --- |
| `kernel` | 内核文件 cnhk.sh | 5 | `7c71a3d0cde94a10ab57c14834babff9` |
| `rtdev` | RTDEV 驱动包 | 10 | `a1ee4f083d6d4166b7f0ceaa3f2dae30` |
| `ft` | FT 驱动包 2.3.0 | 10 | `f258bbd0d54546b0acafabbfd8313006` |
| `rthook` | RTHOOK 驱动包 | 10 | `9dd7ee793259444f8d72523dcb29e0f5` |

要改价格、换文件、换分享 ID，用环境变量 `POINTS_ITEMS` 覆盖（JSON 数组）：

```json
[
  {
    "id": "kernel",
    "name": "内核文件 cnhk.sh",
    "description": "最新自解压内核",
    "shareId": "你的 kernel 分享 ID",
    "cost": 5
  },
  {
    "id": "rtdev",
    "name": "RTDEV 驱动包",
    "description": "RT 驱动",
    "shareId": "你的 RTDEV 分享 ID",
    "cost": 10
  }
]
```

`shareId` 就是网盘里「分享」生成的 `/s/<id>` 的 id。服务端用这个 id 取文件，**不把 shareId 下发给客户端**。

### 安全提醒：旧直链仍可公开访问

原网盘的 `/api/share-download?id=<shareId>` 与 `/s/<shareId>` 仍是公开的。如果希望「只有积分才能下载」：

1. 在网盘里为内核 / 三个驱动包重新生成分享（删除旧分享，新建分享）；
2. 把新的 shareId 填进 `POINTS_ITEMS`（或 `wrangler secret`，带 JSON 的变量建议用 secret 或 vars）；
3. APK 里旧的 `DriverPackages` / `KernelUrl` 直链只作为未登录回退，**建议同时把 App 里直链换成已删除的旧 ID**，或在发版时把 `DriverPackages` 的直链替换为占位值，只保留积分通道。

---

## 3. 用户端网页 `/points`

- 登录 / 注册（用户名 3–24 位，密码 6–64 位，PBKDF2 存哈希）
- 显示积分、连签天数
- 每日签到（北京时间按日，重复签到不会重复加分）
- 输入卡密兑换积分
- 下载项列表：点击「兑换并下载」→ 扣积分 → 返回一次性下载链接并开始下载
- 积分记录（最近 30 条）

网页登录后同时写入 HttpOnly Cookie（30 天）和 localStorage token。

---

## 4. HTTP API

所有接口都在 `/api/points/...`，JSON 请求 / 响应。

除 `config`、`register`、`login`、`download` 外，需要登录态：

```
Authorization: Bearer <token>
```

（网页端也可以用 `points_session` Cookie）

### 4.1 公开接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/points/config` | 签到奖励、注册奖励、下载项列表（不含 shareId） |
| POST | `/api/points/register` | `{username,password}` → `{ok,token,user}` |
| POST | `/api/points/login` | `{username,password}` → `{ok,token,user}` |
| GET | `/api/points/download?token=<orderId>` | 用兑换订单换取文件流（一次性） |

### 4.2 登录后接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/points/me` | 用户信息 + 今日是否签到 + 下载项 + 最近 30 条记录 |
| POST | `/api/points/sign-in` | 每日签到 → `{awarded,points,streak,already,message}` |
| POST | `/api/points/redeem` | `{code}` → 卡密加分 |
| POST | `/api/points/purchase` | `{itemId}` → 扣分并返回 `downloadUrl`、`expiresAt`、`points` |
| GET | `/api/points/logs?limit=50` | 积分流水 |
| POST | `/api/points/logout` | 注销当前 token |

### 4.3 管理接口（请求头 `X-Admin-Token: <POINTS_ADMIN_TOKEN>`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/points/admin/codes` | 生成卡密 `{count,value,maxUses?,expiresAt?,prefix?,note?}` |
| POST | `/api/points/admin/adjust` | 调整积分 `{username,delta,note?}` |
| GET | `/api/points/admin/users?q=&limit=50` | 查询用户 |

#### curl 示例

```bash
BASE=https://<你的域名>
ADMIN=<POINTS_ADMIN_TOKEN>

# 生成 10 张 30 分卡密（一次性使用）
curl -sS -X POST "$BASE/api/points/admin/codes" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"count":10,"value":30,"maxUses":1,"note":"首发活动"}'

# 给用户加 50 分
curl -sS -X POST "$BASE/api/points/admin/adjust" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"username":"alice","delta":50,"note":"活动补发"}'

# 注册并签到
TOKEN=$(curl -sS -X POST "$BASE/api/points/register" \
  -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"secret123"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')

curl -sS -X POST "$BASE/api/points/sign-in" -H "Authorization: Bearer $TOKEN"

# 兑换 rtdev 下载
curl -sS -X POST "$BASE/api/points/purchase" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"itemId":"rtdev"}'
```

---

## 5. App 侧行为（v2.1.0）

- 底部 Tab：启动 / 驱动 / 积分 / 设置。
- 积分页：登录/注册、签到、卡密兑换、下载项兑换（打开浏览器使用一次性链接）、积分记录。
- 登录后：
  - 「获取内核 / 一键启动」下载前先 `purchase("kernel")`，用返回的下载链接下载；
  - 驱动页「云端下载 / 重新下载」下载前先 `purchase(itemId)`，`RTDEV→rtdev`、`FT→ft`、`RTHOOK→rthook`；
  - 积分不足或兑换失败时直接提示，不会继续下载。
- 未登录：继续使用原有直链下载（避免升级后旧用户立刻不可用）。要做严格积分门控，按第 2 节删除旧分享或替换 App 中直链。
- token 保存在本机 `SharedPreferences`（`points_preferences/points_token`）。

---

## 6. 数据与限制

- 表：`points_users` / `points_logs` / `points_codes` / `points_redemptions` / `points_orders` / `points_sessions`。
- 卡密兑换用原子更新 `used_count < max_uses` 防重复；积分扣减用 `points >= cost` 防负数。
- 签到按北京时间自然日；连签天数会记录，但目前奖励固定（未做阶梯奖励）。
- 会话有效期 30 天；密码 PBKDF2-SHA256（10000 次迭代）。
- 兑换订单默认 24 小时有效、1 次下载；下载开始前扣次数，文件流失败也会计次。
- 没有做登录限流、验证码、邮箱验证、找回密码；公网部署建议在 Cloudflare 侧加 Rate Limiting / WAF 规则。
- 旧网盘原有功能未改动；`/api/points/*` 走独立鉴权，不依赖网盘 `ACCESS_PASSWORD`。

---

## 7. 卡密库存：积分兑换卡密（v2.2 新增）

这套卡密与第 4 节的“充值积分卡密”是两套东西：

- **充值积分卡密**（`points_codes`）：管理员给用户加积分用，在用户端「积分充值卡密」输入。
- **卡密库存**（`points_card_stock`）：管理员先往库存里添加卡密，用户用积分兑换，拿到一张卡密。

### 7.1 后台网页 `/admin`

部署后访问 `https://<你的域名>/admin`：

1. 输入 `POINTS_ADMIN_TOKEN`，点「保存并加载」；
2. 「添加卡密」：选择卡密分类（默认天卡 2 积分 / 月卡 25 积分；可在「卡密商品与价格」里增改）、每行粘贴一条卡密、可填备注，点「添加卡密」；
3. 「当前库存」：按商品显示剩余数量，列出每张卡密，可单条删除；
4. 「兑换记录」：查看所有用户的兑换记录（时间、用户、商品、卡密、积分），也就是库存中被自动删除的那些卡密的去向。

令牌只存在当前浏览器标签页的 sessionStorage。

### 7.2 用户端流程

1. App「积分」页面上方点「每日签到」获得积分（网页 `/points` 也可签到、充值）；
2. 在「兑换卡密」分类里选择天卡/月卡等分类，点「兑换卡密」；卡密与文件下载无关；
3. 服务端原子扣积分 → 从 `points_card_stock` 取一张 → **删除该行** → 写入 `points_card_redemptions`；
4. 用户立即看到卡密，可点「复制卡密」；该卡密同时出现在「我的卡密记录」里，随时可查；
5. 后台「当前库存」里这张卡密消失，「兑换记录」里保留完整记录。

库存为空时接口返回 409，已扣的积分会退回，App 提示「该卡密暂时没有库存，积分已退回」。

### 7.3 卡密商品配置

默认卡密商品直接复用下载项（`kernel` / `rtdev` / `ft` / `rthook`，价格相同）。
需要独立的卡密商品（例如“月卡”“授权码”）时设置环境变量 `POINTS_CARD_ITEMS`：

```json
[
  {"id":"day","name":"天卡","description":"按天计费的卡密","cost":2},
  {"id":"month","name":"月卡","description":"按月计费的卡密","cost":25}
]
```

### 7.4 卡密相关 API

用户接口（需要 `Authorization: Bearer <token>`）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/points/cards/redeem` | `{itemId}` → `{ok,code,itemId,itemName,cost,points,message}` |
| GET | `/api/points/cards/history?limit=50` | 自己的卡密兑换记录 |
| GET | `/api/points/me` | 返回 `cardItems`（含 stock）与 `cardHistory`（最近 20 条） |

管理接口（`X-Admin-Token: <POINTS_ADMIN_TOKEN>`）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/points/admin/cards?itemId=&limit=200` | 商品与库存列表 |
| POST | `/api/points/admin/cards` | `{itemId, text:"每行一条"}` 或 `{itemId, codes:[...]}`，可带 `note`；重复自动跳过 |
| DELETE | `/api/points/admin/cards?id=<库存id>`（或 `?code=`） | 删除一张库存卡密 |
| GET | `/api/points/admin/cards/redemptions?limit=100&q=` | 所有用户兑换记录 |

curl 示例：

```bash
BASE=https://<你的域名>

curl -sS -X POST "$BASE/api/points/admin/cards" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"itemId":"rtdev","text":"RTDEV-AAAA-BBBB\nRTDEV-CCCC-DDDD","note":"首批"}'

curl -sS "$BASE/api/points/admin/cards?itemId=rtdev" \
  -H "X-Admin-Token: $ADMIN"

curl -sS -X POST "$BASE/api/points/cards/redeem" \
  -H "Authorization: Bearer $USER_TOKEN" -H 'Content-Type: application/json' \
  -d '{"itemId":"rtdev"}'
```

---

## 8. 一键部署与所需信息

发布包里有：

- `worker.js`：可直接替换原 Worker；
- `wrangler.toml.example`：配置模板；
- `deploy.sh`：读取环境变量生成 `wrangler.toml`，执行 `wrangler deploy` 并写入 `POINTS_ADMIN_TOKEN`；
- `points_schema.sql`：建表参考。

自己部署：

```bash
export CLOUDFLARE_API_TOKEN=...
export CLOUDFLARE_ACCOUNT_ID=...
export WORKER_NAME=你的Worker名
export D1_DATABASE_NAME=你的D1库名
export D1_DATABASE_ID=你的D1库ID
export R2_BUCKET_NAME=你的R2桶名
export POINTS_ADMIN_TOKEN=后台管理令牌
bash deploy.sh
```

如果让我来部署，需要提供以下信息（令牌只用于本次部署，建议部署后立即吊销/更换）：

1. Cloudflare API Token：权限至少包含 Workers Scripts 编辑、D1 编辑、Workers R2 Storage 编辑（读到账号信息更好）；
2. Account ID；
3. Worker 名称（以及自定义域名或路由，如果已有绑定，wrangler 会沿用）；
4. 该 Worker 绑定的 D1 数据库名与 database_id（或名称，我来查 ID）；
5. R2 桶名（`R2_BUCKET` 绑定的桶）；
6. 想设置的管理员令牌 `POINTS_ADMIN_TOKEN`（也可以部署后你自己用 `wrangler secret put` 设置）。

---

## 9. 后台安全与管理增强（v3）

### 9.1 后台登录方式

- 打开 `/admin`，输入 `POINTS_ADMIN_TOKEN` 登录。
- 登录成功后服务端下发 **HttpOnly + Secure + SameSite=Strict** 的会话 Cookie `points_admin_session`，12 小时有效；页面脚本不保存令牌。
- 后台页面同时启用了 CSP、`X-Frame-Options: DENY`、`nosniff`、`Referrer-Policy: no-referrer`。
- 管理员登录失败 8 次 / 15 分钟会按 IP 临时封禁 15 分钟；普通用户登录失败 10 次 / 15 分钟同样限流。
- 脚本/CI 仍可用请求头 `X-Admin-Token: <POINTS_ADMIN_TOKEN>` 调用管理接口；仅支持请求头，不再接受 URL 里的 `admin_token`。
- 所有关键管理操作都会写入 `points_admin_audit`，后台「操作日志」可查看时间、动作、对象、详情、IP。

### 9.2 可配置的积分与卡密价格

后台「积分设置」：

- **每日签到积分（全局默认）**：默认 5，可改；所有未单独设置的用户按它发放。
- **新用户注册赠送积分**：默认 0。

后台「卡密商品与价格」：

- 每个卡密商品可单独设置 **兑换所需积分**、**启用/下架**、名称。
- 用户端「积分兑换卡密」显示的价格与库存会同步变化；已下架商品不再展示。
- 可新增自定义卡密商品（ID、名称、价格）。

后台「用户管理」：

- 创建用户：用户名、密码、初始积分、专属签到积分（留空用全局）。
- 对已有用户：「充值」按输入的数量增减积分（负数即扣减）、「改分」直接设置积分、改专属签到积分（留空恢复全局）、重置密码、禁用/启用。
- 禁用后该用户现有登录态立即失效，登录返回 403。
- 用户登录后的 `me` 返回的 `dailyReward` 是**该用户实际生效**的签到积分。

### 9.3 新增管理接口（需后台会话 Cookie 或 `X-Admin-Token`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/points/admin/login` | `{token}` → 建立后台会话 Cookie |
| POST | `/api/points/admin/logout` | 退出后台会话 |
| GET | `/api/points/admin/session` | 查询是否已登录 |
| GET | `/api/points/admin/settings` | 读取签到/注册设置与卡密商品 |
| PUT | `/api/points/admin/settings` | `{dailyReward?, signupBonus?}` |
| POST | `/api/points/admin/users` | `{username,password,points?,dailyReward?}` 创建用户 |
| PUT | `/api/points/admin/users` | `{username|id, points?, delta?, dailyReward?, password?, disabled?}` |
| POST | `/api/points/admin/card-products` | `{id,name,cost,description?}` 新增卡密商品 |
| PUT | `/api/points/admin/card-products` | `{id, cost?, name?, description?, enabled?}` |
| GET | `/api/points/admin/audit?limit=100` | 后台操作日志 |

示例：

```bash
# 读取设置
curl -sS "$BASE/api/points/admin/settings" -H "X-Admin-Token: $ADMIN"

# 每日签到改成 8 分、注册送 20 分
curl -sS -X PUT "$BASE/api/points/admin/settings" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"dailyReward":8,"signupBonus":20}'

# rtdev 卡密改成 15 分一张
curl -sS -X PUT "$BASE/api/points/admin/card-products" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"id":"rtdev","cost":15}'

# 建用户，并给它单独设置每次签到 +9 分
curl -sS -X POST "$BASE/api/points/admin/users" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"username":"vip1","password":"secret123","points":50,"dailyReward":9}'

# 改该用户签到分为全局默认（NULL），并禁用
curl -sS -X PUT "$BASE/api/points/admin/users" \
  -H "X-Admin-Token: $ADMIN" -H 'Content-Type: application/json' \
  -d '{"username":"vip1","dailyReward":null,"disabled":true}'
```

> 部署后 `POINTS_ADMIN_TOKEN` 已设置；如果怀疑泄露，可在 Cloudflare 控制台或 `wrangler secret put POINTS_ADMIN_TOKEN` 更换。更换后旧后台会话仍有最长 12 小时有效期，可在后台点退出或在 D1 执行 `DELETE FROM points_admin_sessions;` 全部踢下线。

---

## 10. 注册开关、远程公告与后台驱动（v2.5）

### 10.1 注册开关

后台「积分设置」里有 **开放用户注册** 复选框：

- 勾选：注册接口正常创建用户；
- 取消勾选：`POST /api/points/register` 返回 403 `当前未开放注册`，App 注册页显示“当前未开放注册”并隐藏注册入口。
- 保存后立即生效（存 `points_settings.registration_open`，值为 `1`/`0`）。

### 10.2 远程公告

后台「积分设置」里可编辑公告文本（最多 2000 字），保存后：

- `GET /api/points/config` 返回 `announcement`；
- App 启动页（标签「启动」）在顶部显示公告卡片；
- App 启动时、刷新驱动页时都会重新拉取公告，管理员改动后下次进入/刷新即可看到。
- 公告留空则不显示。

### 10.3 后台驱动管理

后台新增「驱动管理」区块：

1. 填写名称、说明、版本、内核前缀、下载所需积分，选择文件（脚本 / ELF / zip，≤50MB），点「上传并创建驱动」；
2. 文件保存到 R2（`drivers/<id>/<文件名>`），元数据写入 D1 表 `points_drivers`；
3. 列表中可改价、启用/下架、删除（同时删除 R2 文件）。

用户端：

- 「驱动」页从 `GET /api/points/drivers` 拉取启用的驱动列表，不再使用内置写死的三个驱动包；
- 用户点「兑换并下载」→ 走积分兑换（`purchase` 的 `driver:<id>`）→ 下载文件：
  - 单文件（.sh / ELF）直接显示「刷入」；
  - zip 包会自动解压到应用目录并列出其中驱动文件，逐个「刷入」；
- 下载与刷入需要登录积分账号；积分为 0 的驱动也会走一遍兑换（不扣分）。

相关管理接口：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/points/admin/drivers` | 所有驱动列表 |
| POST | `/api/points/admin/drivers` | multipart：`name,description,version,kernelKey,cost,file` |
| PUT | `/api/points/admin/drivers` | `{id,name?,description?,version?,kernelKey?,cost?,enabled?}` |
| DELETE | `/api/points/admin/drivers?id=` | 删除驱动与 R2 文件 |
| GET | `/api/points/drivers` | 公开的用户端启用驱动列表 |

新增表 `points_drivers`；`points_orders` 新增 `driver_id` 列用于区分驱动订单与分享下载订单。


---

## 11. 网盘界面移除与内核管理（v2.7）

- 原网盘前端页面已移除：访问 `/` 会 302 跳转到 `/points`；`/login`、`/shared`、`/s/*` 返回 404。原有 `/api/*` 接口保留（内核分享下载、积分、后台管理不受影响）。
- 后台新增「内核管理」区块：上传内核文件（脚本 / ELF / zip，≤ 50MB），填写名称、版本、内核前缀（如 6.6，可留空作为通用内核）、说明；列表可启用/下架/删除。
- 公开接口：
  - `GET /api/points/kernels` 返回已启用内核列表；
  - `GET /api/points/kernels/download?id=<id>` 免费下载内核文件。
- 管理接口：
  - `GET /api/points/admin/kernels`
  - `POST /api/points/admin/kernels`（multipart：name, version, kernelKey, description, file）
  - `PUT /api/points/admin/kernels`（id, name?, version?, kernelKey?, description?, enabled?）
  - `DELETE /api/points/admin/kernels?id=`
- App 启动页「获取内核」改为后台内核选择器：只显示匹配本机内核前缀或未填前缀的通用内核，点击即免费下载并使用；「一键启动」也按同样规则选内核。
