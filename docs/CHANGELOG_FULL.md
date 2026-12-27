# xtby 全程改动明细（从最初版本到 v2.7.2）

本文按「问题 → 修复」逐条列出本轮全部改动，便于审查与回溯。
完整功能时间线见根目录的 `CHANGELOG.md`。

---

## 一、内核启动器原始代码审查（v1.x）

审查对象：`MainActivity.kt`(2806 行)、`Driver.kt`(584)、`KernelBinary.kt`(330)、
`KernelAutoInput.kt`(97)、`PtyTerminal.kt`(192)、`LiquidGlass.kt`(487)、`cpp/pty_terminal.cpp`(158)。

### 1.1 编译阻断

**问题**：`Driver.kt` 里 `(URL(...).openConnection() as HttpURLConnection).use { ... }`。
`HttpURLConnection` 继承自 `URLConnection`，并未实现 `Closeable`，`kotlin.io.use` 不适用；
原工程只在 `MainActivity.kt` 末尾定义了一个私有扩展，`Driver.kt` 无法使用。

**修复**：两处统一改为 `try / finally { connection.disconnect() }`。

**问题**：`app/build.gradle.kts` 未配置 `externalNativeBuild`，`cpp/` 下的 CMake 不会参与构建，
`libptyterminal.so` 永远不存在；同时缺 `applicationId`，实际镜像了 namespace。

**修复**：补 `applicationId`、Java/Kotlin 11；原生构建改为显式开关 `ENABLE_NATIVE_PTY=1`
（没有可用 NDK/CMake 交叉工具链时不阻塞构建）。

### 1.2 自解压内核负载判定（核心路径）

**问题**：`findGzipPayloadOffset` 扫描 `1F 8B 08` 魔数，用 `GZIPInputStream` 读 16 字节即判定为真负载，
取**第一个**命中的候选。脚本正文里任何一段合法 gzip（注释示例、第二个包）都会抢先命中。

**实测复现**：构造含合法诱饵 gzip 的文件，复刻同逻辑，得到
`hits: [(51, b'DECOY-BYTES-1234'), (110, b'REAL-ELF-PAYLOAD')]`，原逻辑选择 offset 51（诱饵）。

**修复**：
1. 优先解析脚本自述偏移：`tail -n +N`、`sed 1,Nd`，从其指向的位置向后找第一个有效 gzip；
2. 否则扫描全部候选，取**最后一个**能完整解压到 EOF 的候选（负载总在文件尾部）；
3. 单候选至少解出 64 字节才算；
4. 解压写临时文件再 rename，失败清理；加 1GB 压缩炸弹护栏。

### 1.3 自动输入误触发

**问题**：`KernelAutoInput` 判定「窗口内出现 ≥2 行行首编号」即触发，内核脚本开头的
`1. 处理器: xxx` `2. 内存: xxx` 会直接命中，第一步答案在内核还没提问时就被写入。

**修复**：要求出现询问关键词且光标停住，或编号从 1 起连续且不超过本步上限；
移除过宽的运行标记（`Starting`/`Running` 等），仅保留 `已选择`/`正在执行` 等强信号。

### 1.4 其它运行缺陷

| 问题 | 修复 |
| --- | --- |
| `needsShellInterpreter` 只在 PlainScript 为 true，带 shebang 的脚本走 `./name`，shebang 指向缺失解释器会 ENOEXEC | ELF 直接执行，其余一律 `sh` |
| `chmod 777` | 收紧为 `755`，驱动脚本 `644` |
| `checkFlashedDrivers` 只遍历 `*.sh`，ELF 驱动永远「未刷入」 | 遍历全部文件，跳过隐藏项与 `.installed` |
| 下载/导入先删旧目录再解包，失败会清空可用驱动 | 先解到 `.new` 暂存目录，成功后再替换，路径同步重定位 |
| ZIP 路径检查用 `contains("..")`，`a..b` 误杀 | 按路径段判断 `..`，canonical 前缀带分隔符 |
| `driverVersionLabel("note12pro.sh")` → `12` | 版本号必须是独立数字段（前置不能紧邻字母数字），返回 null |
| `PtyTerminal` 管道 shell 启动失败不回调 onExit；close 可重入 | `exitNotified` 保证 onExit 仅一次，失败也回调 |
| `setKernelSteps` 与属性 setter JVM 签名冲突 | 改名 `applyKernelSteps` |
| mipmap 中 png 与 webp 同名 | 删除重复 png，保留 webp |
| `network_security_config.xml` 残留旧 IP 明文白名单；`allowBackup=true` | 默认禁止明文；关闭备份 |

---

## 二、v2.0 界面重写

- 移除 `LiquidGlass.kt`（487 行）与液态玻璃背景/组件；
- 引入统一组件库 `ui/components/Common.kt`：卡片、状态胶囊、主/次按钮、键值行、进度条、空状态、开关行；
- 三页重写：启动（状态卡 / 一键启动 / 下载进度 / 终端与命令输入）、驱动（卡片+文件列表+内容弹窗）、设置（步骤编辑器 / 设备信息 / 维护 / 关于）；
- 首次说明页画在页面内，不用 AlertDialog，避免 `onDismissRequest` 误触发退出；
- 底部导航改为 `NavigationBar`，图标用 `Canvas` 绘制，不引入图标库；
- 状态与界面分离：新增 `LauncherState`，下载/执行/刷入/持久化都在其中。

---

## 三、v2.1 积分 / 签到 / 卡密

**后端（Cloudflare Worker 内嵌子系统）**：

- 表：`points_users`、`points_logs`、`points_codes`、`points_redemptions`、`points_orders`、`points_sessions`；
- 注册/登录：PBKDF2-HMAC-SHA256（10000 次 + 随机盐），会话 30 天，支持 Bearer 与 Cookie；
- 每日签到：按北京时间自然日，连签计数，重复签到不重复加分（`UPDATE ... WHERE last_sign_in_date != today` 保证原子）；
- 卡密兑换：`used_count < max_uses` 原子更新防重复；
- 积分下载：原子扣分后生成一次性短时订单，`downloads_left` 控制次数；
- 页面：`/points`（用户端）。

**App**：新增「积分」Tab，`data/PointsApi.kt` 对接接口，token 存 SharedPreferences。

---

## 四、v2.2 卡密库存（兑换后自动删除）

- 新增表 `points_card_stock`（库存）与 `points_card_redemptions`（记录）；
- 用户兑换：扣积分 → 取一张 → 删除该行 → 写记录；库存为空时退回积分并返回 409；
- 后台页 `/admin`：添加卡密（支持批量粘贴）、查看库存、单条删除、查看全部兑换记录；
- App「兑换卡密」展示刚获得的卡密并可复制，「我的卡密记录」长期保留。

---

## 五、后端 v3：后台安全与管理

| 项 | 说明 |
| --- | --- |
| 后台登录 | `POST /api/points/admin/login` 校验 `POINTS_ADMIN_TOKEN`，下发 HttpOnly + Secure + SameSite=Strict Cookie，12 小时 |
| 脚本调用 | 保留 `X-Admin-Token` 请求头；移除 URL 查询参数方式 |
| 限流 | 管理员 8 次/15 分钟、用户 10 次/15 分钟，按 IP 临时封禁 |
| 审计 | `points_admin_audit` 记录动作、对象、详情、IP |
| 响应头 | CSP、X-Frame-Options: DENY、nosniff、Referrer-Policy |
| 可配置 | 全局签到积分、注册赠送、每个卡密商品价格/启用/名称、新增分类 |
| 用户管理 | 创建、改分、充值（delta）、专属签到分、改密、禁用（立即失效现有 token） |

新增表：`points_card_products`、`points_settings`、`points_admin_sessions`、`points_admin_audit`、`points_login_guard`；
`points_users` 增加 `disabled`、`daily_reward`；`points_orders` 增加 `driver_id`。

---

## 六、v2.3 – v2.4

- v2.3：默认注册赠送积分改为 0，线上 `points_settings.signup_bonus=0`，App 文案同步；
- v2.4：卡密分类与文件下载项**解耦**，默认「天卡 2 积分」「月卡 25 积分」，App 移除「积分下载」区块。

---

## 七、v2.5 注册开关 / 远程公告 / 后台驱动

- `points_settings.registration_open`：关闭后注册返回 403，App 隐藏注册入口；
- `points_settings.announcement`：后台可改，App 启动页顶部展示，启动与刷新驱动页时重拉；
- 新增表 `points_drivers`（kind=driver/kernel）；后台「驱动管理」上传到 R2 并写元数据；
- App 驱动页改为远程列表，zip 自动解包后逐文件刷入。

---

## 八、v2.6 下载免费 / 驱动过滤 / 静态玻璃

- 内核恢复固定直链；新增 `GET /api/points/drivers/download?id=` 免费下载；**下载不再消耗积分**；
- 驱动页按本机内核主次版本过滤（6.6.111 → 6.6）；
- 终端：深色高对比、分类着色、清空、Ctrl+C、输入提示明确、缓存 1500 行；
- 界面改为 iOS 26 风格**静态玻璃**：浅色柔和渐变 + 半透明白卡片 + iOS 蓝，无动态追踪。

---

## 九、v2.7 网盘界面移除 / 内核后台管理

- `/` 302 → `/points`；`/login`、`/shared`、`/s/*` 返回 404；原有 API 保留；
- 后台新增「内核管理」，公开 `GET /api/points/kernels`、`GET /api/points/kernels/download?id=`；
- App 启动页「获取内核」改为后台列表，一键启动同样从列表选取。

## 十、v2.7.1 → v2.7.2 内核版本规则调整

- v2.7.1：后台内核/驱动前缀增加格式校验（只允许 `6.6` 这类数字点），修复线上误填邮箱导致无法匹配；
  启动页一度严格按本机主次版本过滤；
- **v2.7.2：启动页获取内核取消版本过滤**，后台发布的内核全部显示，一键启动取第一个可用内核；
  驱动页仍然按本机内核过滤。

线上对应修复：将测试内核 `kernelKey` 从 `2111803140@qq.com` 更正为 `6.6`。

---

## 十一、服务器版后端

- `server/server.mjs`：Node 原生 `http` 服务，把请求转换成标准 `Request` 后交给同一份 `worker.fetch`；
- D1 → SQLite（`sql.js`），写操作 200ms 防抖落盘，SIGINT/SIGTERM 立即落盘；
- R2 → 本地文件 `data/r2/`，附 `.meta.json` 保存 content-type/etag，实现 `put/head/get/delete/list`；
- 支持 multipart 上传、多个 `Set-Cookie`、302 跳转；
- 附带 Dockerfile / docker-compose / .env.example / systemd / Nginx 说明；
- 已在本机验证：注册、登录、后台会话、驱动与内核上传下载、重启后数据持久化。
