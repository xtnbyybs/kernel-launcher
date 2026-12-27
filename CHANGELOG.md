# xtby 变更记录

> 本文档按时间顺序记录从最初的内核启动器到当前版本的**全部改动**：界面重写、核心逻辑修复、
> 积分/卡密系统、后台管理、两种部署方式。每条都标注了改动位置与效果，便于回溯。

## 目录

- [v1.x 原始版本（修复前）](#v1x-原始版本修复前)
- [v2.0 界面重写 + 核心逻辑修复](#v20-界面重写--核心逻辑修复)
- [v2.1 积分 / 签到 / 卡密 / 下载兑换](#v21-积分--签到--卡密--下载兑换)
- [v2.2 积分兑换卡密 / 后台库存 / 兑换后自动删除](#v22-积分兑换卡密--后台库存--兑换后自动删除)
- [后端 v3 后台安全与管理增强](#后端-v3-后台安全与管理增强)
- [v2.3 注册不送积分](#v23-注册不送积分)
- [v2.4 卡密分类独立（天卡/月卡）](#v24-卡密分类独立天卡月卡)
- [v2.5 注册开关 / 远程公告 / 后台驱动](#v25-注册开关--远程公告--后台驱动)
- [v2.6 下载免费 / 驱动内核过滤 / 静态玻璃界面](#v26-下载免费--驱动内核过滤--静态玻璃界面)
- [v2.7 网盘界面移除 / 内核后台管理](#v27-网盘界面移除--内核后台管理)
- [v2.7.1 内核严格匹配本机版本](#v271-内核严格匹配本机版本)
- [v2.7.2 内核取消版本过滤](#v272-内核取消版本过滤)
- [服务器版后端](#服务器版后端)
- [部署方式汇总](#部署方式汇总)

---

# v1.x 原始版本（修复前）

来自最初的「内核启动器」代码包，包含 `MainActivity.kt`（2806 行）、`Driver.kt`、`KernelBinary.kt`、
`KernelAutoInput.kt`、`PtyTerminal.kt`、`LiquidGlass.kt` 与 `cpp/pty_terminal.cpp`。
审查后确认存在下列问题，均在 v2.0 修复：

| 位置 | 问题 |
| --- | --- |
| `Driver.kt` | `connection.use {}` 依赖 `MainActivity.kt` 末尾的私有扩展，`HttpURLConnection` 并未实现 `Closeable`，Driver.kt 内编译不过 |
| `KernelBinary.kt` | `findGzipPayloadOffset` 取「第一个能读出 16 字节的 gzip 候选」，脚本正文里的合法 gzip（诱饵）会被当成内核负载 |
| `KernelBinary.kt` | `extractGzipPayload` 直接写目标文件，失败会留半个文件；无压缩炸弹保护 |
| `KernelBinary.kt` | ELF 头解析不校验 program header 表范围与解释器字符串边界 |
| `KernelAutoInput.kt` | 设备信息里的 `1. 处理器` `2. 内存` 会被当成菜单，第一步答案提前打入 |
| `KernelBinary.kt` / 刷入逻辑 | `needsShellInterpreter` 只在 PlainScript 为 true，带 shebang 的脚本走 `./name`；shebang 指向不存在的解释器会 ENOEXEC |
| `checkFlashedDrivers` | 只遍历 `*.sh`，无后缀的 ELF 驱动永远显示「未刷入」 |
| 驱动解包 | 先删旧目录再解包，解包失败会把原本能用的驱动清空 |
| ZIP 路径检查 | 用 `contains("..")` 判断，`a..b` 这种合法名会被误杀 |
| `driverVersionLabel` | `note12pro.sh` 被解析成内核版本 `12`，导致错误匹配 |
| `PtyTerminal` | 管道 shell 启动失败不回调 onExit；close 可重入导致 onExit 重复回调 |
| 构建 | 缺 `applicationId`、缺 `externalNativeBuild`、Java 目标与文档不一致 |
| 资源 | mipmap 里 png 与 webp 同名导致 `mergeDebugResources` 失败；`network_security_config.xml` 残留旧 IP 明文白名单；`allowBackup=true` |

---

# v2.0 界面重写 + 核心逻辑修复


## 界面（全部重写）

- 移除旧版 `LiquidGlass.kt` 与「液态玻璃」背景/组件，改用 **Material 3 深色主题**：
  近黑分层背景（`#0B0E13` → `#141820` → `#1C212B`）、单一青绿强调色（`#4ADE9B`）、
  语义色（成功/警告/危险/信息）与统一圆角尺度。
- 三个页面全部重写：
  - **启动**：设备状态卡（Root / 内核 / 终端）、一键启动主按钮、获取内核/执行内核/停止、
    下载进度卡、终端（等宽字体、自动滚动、按日志类型着色）与命令输入。
  - **驱动**：内核版本卡 + 「显示全部」开关、每个驱动包独立卡片（状态胶囊、进度、
    云端下载/重新下载/本地导入、文件列表），驱动文件卡（已刷入胶囊、刷入、查看内容弹窗）。
  - **设置**：内核自动输入步骤编辑器（可增删、自定义内容与提示上限）、设备信息卡、
    维护入口、关于页（邮箱复制/发信）。
- 首次进入的说明页重画，仍直接绘制在当前界面内，不再用 AlertDialog，避免误触发退出。
- 底部导航改为 Material 3 `NavigationBar`，Tab 图标用 `Canvas` 绘制，不引入图标库。
- 统一组件库：`ui/components/Common.kt`（卡片、胶囊、按钮、键值行、进度条、空状态等）。

## 核心逻辑修复

| 文件 | 问题 | 修复 |
| --- | --- | --- |
| `data/Driver.kt` | `connection.use {}` 依赖文件末尾私有扩展，Driver.kt 内编译不过 | 改为 `try / finally { disconnect() }` |
| `core/KernelBinary.kt` | 自解压负载取「第一个能读出 16 字节的 gzip 候选」，脚本正文里的合法 gzip 诱饵会被当成内核 | 优先解析 `tail -n +N` / `sed 1,Nd` 自述偏移；兜底取最后一个能完整解压到 EOF 的候选；至少解出 64 字节 |
| `core/KernelBinary.kt` | `extractGzipPayload` 直接写目标文件，失败可能留下半个文件 | 写临时文件再 rename，失败清理；加 1GB 压缩炸弹护栏 |
| `core/KernelBinary.kt` | ELF 头解析不校验 program header 表与解释器范围 | 加文件长度、表尾、字符串范围检查 |
| `core/KernelAutoInput.kt` | 设备信息里的 `1. 处理器` `2. 内存` 会被当成菜单，提前打入答案 | 要求询问关键词，编号必须从 1 起连续且在本步上限内；去掉过宽的运行标记 |
| `data/KernelPaths.kt` | `needsShellInterpreter` 只在 PlainScript 为 true，带 shebang 的脚本走了 `./name` | ELF 直接执行，其余一律 `sh`；权限由 777 收紧为 755 |
| `data/KernelPaths.kt` | `checkFlashedDrivers` 只遍历 `*.sh`，ELF 驱动永远显示未刷入 | 遍历全部文件，跳过隐藏字典与 `.installed` |
| `data/KernelPaths.kt` | 解包后同名文件覆盖；`resolveKernelScript` 与驱动解包路径处理不一致 | 统一为安全的相对路径判断与同名去重 |
| `data/Driver.kt` | 下载/导入先删旧目录再解包，失败会把原驱动清掉 | 先解到 `.new` 暂存目录，成功后再替换；路径同步重定位 |
| `data/Driver.kt` | ZIP 路径检查用 `contains("..")`，会误杀 `a..b` | 按路径段判断 `..`，canonical 前缀带分隔符 |
| `data/Driver.kt` | `driverVersionLabel("note12pro.sh")` 返回 `12` | 版本号必须是独立数字段，前面不能紧邻字母/数字 |
| `data/PtyTerminal.kt` | 管道 shell 启动失败不回调 onExit；close 重入可能重复回调 | 失败也回调；`exitNotified` 保证 onExit 只触发一次 |
| `LauncherState.kt` | `setKernelSteps` 与属性 setter JVM 签名冲突 | 改名为 `applyKernelSteps` |
| 构建 | 缺 `applicationId`、缺 `externalNativeBuild`、Java 目标与文档不一致 | 补齐 `applicationId`、按 NDK 是否存在自动启用 native、统一 Java/Kotlin 11 |
| 资源 | mipmap 里 png 与 webp 同名导致 `mergeDebugResources` 失败 | 删除重复 png，保留 webp |
| 资源 | `network_security_config.xml` 残留旧 IP 明文白名单、`allowBackup=true` | 默认禁止明文；关闭备份 |

## 构建与验证

- 构建环境：JDK 21、Gradle 8.11.1、AGP 8.9.2、Kotlin 2.0.21、Compose BOM 2024.09.03、
  compileSdk/targetSdk 35、minSdk 24。
- 单元测试 `CoreLogicTest` 4 项通过，另有模板自带的 `ExampleUnitTest` 1 项通过：
  - 自解压脚本按 `tail -n +N` 取负载；
  - 无声明偏移时取最后一个完整可解压候选（诱饵在前的场景）；
  - 自动输入忽略设备信息列表、在真正提示处触发；
  - 内核版本与驱动文件名版本解析（含 `note12pro.sh → null`）。
- `:app:assembleDebug` 成功，产物 `app-debug.apk`（约 9.9 MB，debug 签名）。

## 已知限制

- 本次构建环境没有 Android NDK，因此 APK 内未包含 `libptyterminal.so`，终端运行时自动
  退化为管道 shell（无 tty）；在装有 NDK 的机器上重新构建会自动编出原生库并启用真实 PTY。
- 仅构建了 debug APK；release 未配置签名，需要自行添加 `signingConfig`。


---

# v2.1.0 变更（积分 / 签到 / 卡密 / 下载兑换）

- 底部新增「积分」Tab（AppTab.Points），页面 `PointsScreen`：
  登录/注册、积分余额、连签天数、每日签到、卡密兑换、下载项兑换（扣分后打开一次性下载链接）、积分流水。
- 新增 `data/PointsApi.kt`：对接 Worker 的 `/api/points/*` 接口，Bearer token 存 SharedPreferences。
- 下载接入积分：
  - 「获取内核 / 一键启动」先兑换 `kernel` 再下载；
  - 驱动「云端下载 / 重新下载」先兑换 `rtdev` / `ft` / `rthook` 再下载；
  - 未登录时保留原直链回退；积分不足或兑换失败时直接提示并停止下载。
- 修复 v2.0 重写时写错的 RTHOOK 分享 ID（恢复为 `9dd7ee793259444f8d72523dcb29e0f5`）。
- 原生 PTY 改为显式开关 `ENABLE_NATIVE_PTY=1`（默认关闭），避免缺少可用交叉工具链时阻塞构建。
- 配套 Worker（`worker.js`）：
  - 新增 `/points` 用户端网页与 `/api/points/*` 接口；
  - D1 表：users / logs / codes / redemptions / orders / sessions（首次调用自动创建）；
  - 注册登录（PBKDF2）、每日签到、卡密兑换（原子防重）、积分兑换下载（原子扣分，一次性短时链接）；
  - 管理接口：批量生成卡密、调整积分、查询用户（X-Admin-Token）。


---

# v2.2.0 变更（积分兑换卡密 / 后台库存 / 兑换后自动删除）

- App「积分」页新增：
  - 「积分兑换卡密」：按商品显示所需积分与库存，点「兑换卡密」后展示刚获得的卡密，可一键复制；
  - 「我的卡密记录」：列出历史兑换到的卡密、商品、花费积分与时间，可随时复制查询；
  - 原「兑换卡密」改名为「积分充值卡密」，与库存卡密区分。
- 状态层新增 `pointsCardItems` / `pointsCardHistory` / `pointsLastCardCode`，新增 `pointsRedeemCard()`。
- `PointsApi` 新增 `redeemCard()`、`cardHistory()`，并在 `me` 中解析 `cardItems` 与 `cardHistory`。
- Worker 新增：
  - 表 `points_card_stock`（库存，兑换即删除）与 `points_card_redemptions`（兑换记录，长期保留）；
  - 用户接口 `POST /api/points/cards/redeem`、`GET /api/points/cards/history`；
  - 管理接口 `/api/points/admin/cards`（查库存 / 批量添加 / 删除）、`/api/points/admin/cards/redemptions`；
  - 后台网页 `/admin`：输入管理员令牌后添加卡密、查看库存、删除卡密、查看全部兑换记录；
  - 卡密商品默认复用下载项（kernel/rtdev/ft/rthook），可用 `POINTS_CARD_ITEMS` 覆盖；
  - 库存为空时自动退回已扣积分并返回 409。
- 配套发布包新增 `wrangler.toml.example`、`deploy.sh`，更新 `POINTS_SETUP.md` 与 `points_schema.sql`。


---

# 后端 v3（后台安全与管理增强，App 仍为 v2.2.0）

- 后台登录改为会话：`/api/points/admin/login` 验证 `POINTS_ADMIN_TOKEN` 后下发 HttpOnly + Secure + SameSite=Strict Cookie（12 小时）；管理接口仍支持 `X-Admin-Token` 请求头，移除了 URL 查询参数方式。
- 新增后台安全项：登录失败限流（管理员 8 次/15 分钟，用户 10 次/15 分钟）、CSP/X-Frame-Options/nosniff 等安全响应头、操作审计日志。
- 后台可配置：全局每日签到积分、注册赠送积分；每个卡密商品的价格/启用状态/名称；可新增卡密商品。
- 后台可管理用户：创建用户、设置积分、重置密码、禁用/启用、为单个用户单独设置每次签到积分（留空使用全局）。
- 新增表：`points_card_products`、`points_settings`、`points_admin_sessions`、`points_admin_audit`、`points_login_guard`；`points_users` 增加 `disabled`、`daily_reward` 列（旧库自动 ALTER 补列）。
- 用户被禁用后现有 token 立即失效；签到按用户实际生效的签到积分发放。


---

# App v2.3.0 / 后端调整：用户注册不送积分

- 默认注册赠送积分改为 0（`POINTS_SIGNUP_BONUS` 默认 0），线上 `points_settings.signup_bonus` 也设置为 0。
- App 注册页文案更新：「注册不赠送积分，可通过每日签到、卡密兑换获得积分。」
- App versionCode 5 / versionName 2.3.0。
- 后台页面所有管理请求补充 `X-R2Drive-CSRF: same-origin` 头，确保 Cookie 会话下修改设置、用户、卡密、价格不受 CSRF 校验影响。
- 后台仍可手动把注册赠送调高；当前线上为 0。


---

# App v2.4.0：卡密分类独立（与下载项解耦）

- 卡密分类不再复用下载项。默认分类改为：**天卡 2 积分**、**月卡 25 积分**；后台可改名、改价、启用/下架、新增分类。
- App 积分页删除「积分下载」区块，只保留：积分账户/签到、兑换卡密、积分充值卡密、我的卡密记录、积分记录。
- 文件下载（启动页内核、驱动页三个驱动包）仍按原方式走积分兑换下载链接，与卡密分类相互独立。
- 线上 D1 已清理旧的 kernel/rtdev/ft/rthook 卡密分类，写入 day（天卡 2 分）与 month（月卡 25 分）。
- App versionCode 6 / versionName 2.4.0。


---

# 后台小更新：用户列表手动充值

- `/admin` 用户列表每行新增「充值」按钮：输入正数增加积分，输入负数扣减积分，调用 `PUT /api/points/admin/users {username, delta}`。
- 原「改分」保留，用于直接设置绝对积分。


---

# App v2.5.0 / 后端：注册开关 · 远程公告 · 后台驱动

- 后端新增注册开关（后台积分设置勾选），关闭后注册接口返回 403，App 注册入口同步隐藏。
- 后端新增远程公告（后台积分设置文本域），App 启动页顶部展示，启动及刷新驱动页时重拉。
- 后台新增「驱动管理」：上传驱动（脚本/ELF/zip）到 R2，设置版本/内核/所需积分，可改价、上下架、删除。
- App「驱动」页改为远程驱动列表：积分兑换下载，单文件直接刷入，zip 自动解包后逐文件刷入。
- 后端新增 `points_drivers` 表与订单 `driver_id` 列；驱动购买使用 `purchase {itemId:"driver:<id>"}`。
- App versionCode 7 / versionName 2.5.0。


---

# App v2.6.0 / 后端：下载免费 · 驱动内核过滤 · 静态玻璃界面

- 所有下载不再扣积分：内核恢复固定直链；后台驱动新增公开下载接口 `GET /api/points/drivers/download?id=`，App 驱动页直接免费下载。
- 驱动页读取本机内核主次版本（如 6.6.111 → 6.6），只展示 `kernelKey` 匹配的驱动；未填写内核前缀的驱动按通用驱动显示。
- 终端优化：深色终端、按类型着色、清空按钮、Ctrl+C 中断按钮；运行内核时的输入框提示更清晰，输入内容直接发送给终端。
- 界面改为 iOS 26 风格静态玻璃：浅色柔和渐变背景 + 半透明白玻璃卡片 + iOS 蓝强调色；无动态追踪。
- App versionCode 8 / versionName 2.6.0。


---

# App v2.7.0 / 后端：网盘界面移除 · 内核后台管理

- 网盘前端页面移除：`/` 302 跳转到 `/points`，`/login`、`/shared`、`/s/...` 返回 404；原有 API（分享下载、积分、后台）保留。
- 后台新增「内核管理」：上传内核（脚本/ELF/zip）并设置版本、内核前缀、说明；可启用/下架/删除。
- App 启动页「获取内核」弹窗改为后台内核列表：按本机内核前缀过滤（未填前缀为通用），下载免费；「一键启动」的内核下载也改为从后台列表选取。
- App versionCode 9 / versionName 2.7.0。


---

# App v2.7.1：启动页内核严格匹配本机版本

- 修复启动页「获取内核」未按手机内核版本过滤的问题：
  - 进入弹窗时重新检测本机内核并显示完整版本（如 6.6.111）与匹配前缀（6.6）；
  - 只显示 kernelKey 主次版本与本机一致的内核（不再展示未填前缀或填错的内核）；
  - 未检测到版本或没有匹配内核时给出明确提示。
- 一键启动选择内核同样改为严格匹配本机主次版本。
- 后台内核/驱动的「内核前缀」字段加入格式校验（只允许 6.6 这类数字点格式），避免误填邮箱等文字；后台输入框关闭浏览器自动填充。
- 线上测试内核 kernelKey 已从误填的邮箱更正为 6.6。
- App versionCode 10 / versionName 2.7.1。


---

# App v2.7.2：启动页获取内核不限制版本

- 启动页「获取内核」弹窗显示后台发布的全部内核文件，不再按手机内核版本过滤；
- 一键启动自动选内核也改为直接取后台第一个可用内核；
- 驱动页仍按本机内核主次版本过滤（例如 6.6.111 → 6.6）；
- App versionCode 11 / versionName 2.7.2。

---

# 服务器版后端

把 Cloudflare Worker 的 `worker.js` 原样跑在 Node.js 上，接口完全一致：

| Cloudflare | 服务器版 |
| --- | --- |
| D1 数据库 | SQLite（`sql.js`，落盘 `data/db.sqlite`，写操作 200ms 防抖 + 退出立即落盘） |
| R2 存储桶 | 本地文件 `data/r2/`（附 `.meta.json` 保存 content-type / etag） |
| `env.DB` / `env.R2_BUCKET` | `server.mjs` 里实现的同名兼容对象 |

- 新增 `server.mjs`：Node `http` 服务器 → 把请求转成标准 `Request` → 调用同一份 `worker.fetch`；
- 支持 `multipart/form-data`（驱动/内核上传）、`Set-Cookie` 多值、`302` 跳转；
- 附带 `Dockerfile`、`docker-compose.yml`、`.env.example`、systemd 与 Nginx 示例；
- 已验证：注册、登录、后台会话、驱动/内核上传与下载、重启后数据持久化。

---

# 部署方式汇总

| 方式 | 目录 | 入口 | 数据 |
| --- | --- | --- | --- |
| Cloudflare Workers | `cloudflare/` | `wrangler deploy` 或控制台上传 `worker.js` | D1 + R2 |
| 服务器 Node | `server/` | `npm start`（`node server.mjs`） | `data/db.sqlite` + `data/r2/` |
| 服务器 Docker | `server/` | `docker compose up -d --build` | 数据卷 `./data` |

两种方式共用同一份后端逻辑与后台页面：

- 后台：`/admin`（`POINTS_ADMIN_TOKEN` 登录）
- 用户端：`/points`
- App 接口地址在 `app/app/src/main/java/com/example/myapplication/data/PointsApi.kt` 的 `BASE_URL`，
  改域名后重新 `./gradlew :app:assembleDebug` 即可。

详细步骤见 `README.md`、`docs/POINTS_SETUP.md`、`docs/DEPLOY_SERVER.md`。
