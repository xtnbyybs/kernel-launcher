package com.example.myapplication

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.myapplication.core.KernelAutoInput
import com.example.myapplication.core.KernelBinaryKind
import com.example.myapplication.core.detectKernelBinaryKind
import com.example.myapplication.core.KernelInputStep
import com.example.myapplication.data.DriverFile
import com.example.myapplication.data.DriverState
import com.example.myapplication.data.KernelInfo
import com.example.myapplication.data.KernelPaths
import com.example.myapplication.data.PointsAction
import com.example.myapplication.data.PointsCardItem
import com.example.myapplication.data.PointsCardRecord
import com.example.myapplication.data.PointsCardRedeem
import com.example.myapplication.data.PointsApi
import com.example.myapplication.data.PointsItem
import com.example.myapplication.data.PointsLog
import com.example.myapplication.data.PointsMe
import com.example.myapplication.data.PointsPurchase
import com.example.myapplication.data.PointsUser
import com.example.myapplication.data.RemoteDriver
import com.example.myapplication.data.extractDriverFiles
import com.example.myapplication.data.makeDriverFile
import com.example.myapplication.data.PtyTerminal
import com.example.myapplication.data.ShellResult
import com.example.myapplication.data.cachedDriverFiles
import com.example.myapplication.data.cachedDriverSourceLabel
import com.example.myapplication.data.checkFlashedDrivers
import com.example.myapplication.data.detectKernelInfo
import com.example.myapplication.data.displayNameOf
import com.example.myapplication.data.downloadDriverPackage
import com.example.myapplication.data.driverExtractDirectory
import com.example.myapplication.data.flashDriverFile
import com.example.myapplication.data.hidePrivateLinks
import com.example.myapplication.data.importLocalDriverPackage
import com.example.myapplication.data.kernelImportStagingDir
import com.example.myapplication.data.kernelPickFragment
import com.example.myapplication.data.kernelRunFragment
import com.example.myapplication.data.prepareKernelFile
import com.example.myapplication.data.resolveKernelFile
import com.example.myapplication.data.runBlockingShellCommand
import com.example.myapplication.data.shellQuote
import com.example.myapplication.data.stripAnsi
import com.example.myapplication.data.temporaryKernelFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 内核下载链接（分享接口，直接返回内核文件本身）。 */
private const val KernelUrl =
    "https://wa.915161.xyz/api/share-download?id=7c71a3d0cde94a10ab57c14834babff9"

private const val AppPreferences = "tang_preferences"
private const val PreferenceKernelSteps = "kernel_steps"
private const val PointsPreferences = "points_preferences"
private const val PreferencePointsToken = "points_token"
private const val LegacyKernelOption1 = "kernel_option"
private const val LegacyKernelOption2 = "kernel_option2"
private const val LegacyKernelOption3 = "kernel_option3"

private const val MaxKernelSteps = 12
private const val MaxKernelStepValueLength = 40

private const val ShellPath =
    "/sbin:/system/bin:/system/xbin:/vendor/bin:/product/bin:/apex/com.android.runtime/bin"

/** 以 root 执行一条命令。 */
private fun rootRunner(command: String): ShellResult =
    runBlockingShellCommand("su", "-c", command)

private fun rootRunner(command: String, timeoutSeconds: Long): ShellResult =
    runBlockingShellCommand("su", "-c", command, timeoutSeconds = timeoutSeconds)

/**
 * 整个应用的运行状态与操作入口。
 *
 * 界面（ui/ 下各屏）只负责画和回调；下载、执行、刷入、持久化都在这里，
 * 这样切 Tab / 重组不会打断正在进行的下载，逻辑也好单独看。
 */
class LauncherState(
    val context: Context,
    private val scope: CoroutineScope
) {
    // ————— 界面导航 —————
    var agreed by mutableStateOf(false)
    var tab by mutableStateOf(AppTab.Launch)
    var kernelSourceOpen by mutableStateOf(false)
    var aboutOpen by mutableStateOf(false)

    // ————— 内核与 root 状态 —————
    var rootStatus by mutableStateOf("尚未检测")
    var rootGranted by mutableStateOf<Boolean?>(null)
    var kernelReady by mutableStateOf(false)
    var isDownloading by mutableStateOf(false)
    var downloadStatus by mutableStateOf("准备下载…")
    var downloadProgress by mutableStateOf<Float?>(null)
    var isExecutingKernel by mutableStateOf(false)

    // ————— 终端 —————
    val ptyTerminal = PtyTerminal()
    val terminalLines = mutableStateListOf(
        "本地交互式终端已就绪。",
        "输入 getprop、uname -a 或其他本机命令后按回车执行。"
    )
    var command by mutableStateOf("")

    // ————— 设备与设置 —————
    var deviceInfo by mutableStateOf("")
    var kernelSteps by mutableStateOf(loadKernelSteps(context))

    // ————— 驱动 —————
    val driverState = DriverState()

    // ————— 积分 / 签到 / 卡密 —————
    var pointsToken by mutableStateOf(loadPointsToken(context))
    var pointsUser by mutableStateOf<PointsUser?>(null)
    var pointsTodaySigned by mutableStateOf(false)
    var pointsItems by mutableStateOf<List<PointsItem>>(emptyList())
    var pointsLogs by mutableStateOf<List<PointsLog>>(emptyList())
    var pointsReward by mutableStateOf(0)
    var pointsBusy by mutableStateOf(false)
    var pointsMessage by mutableStateOf("")
    var pointsCardItems by mutableStateOf<List<PointsCardItem>>(emptyList())
    var pointsCardHistory by mutableStateOf<List<PointsCardRecord>>(emptyList())
    var pointsLastCardCode by mutableStateOf<String?>(null)

    val pointsLoggedIn: Boolean
        get() = pointsUser != null

    // ————— 远程公告 / 注册开关 / 后台驱动 —————
    var announcement by mutableStateOf("")
    var registrationOpen by mutableStateOf(true)
    var remoteDrivers by mutableStateOf<List<RemoteDriver>>(emptyList())
    var remoteDriversBusy by mutableStateOf(false)
    var deviceKernelKey by mutableStateOf<String?>(null)
    var deviceKernelVersion by mutableStateOf("未知")
    var remoteKernels by mutableStateOf<List<RemoteDriver>>(emptyList())
    var remoteKernelsBusy by mutableStateOf(false)
    val remoteDriverBusy = mutableStateMapOf<String, Boolean>()
    val remoteDriverProgress = mutableStateMapOf<String, String>()
    val remoteDriverFiles = mutableStateMapOf<String, List<DriverFile>>()

    // ————— 日志 —————
    fun appendLine(text: String) {
        terminalLines.add(hidePrivateLinks(text))
        while (terminalLines.size > 1500) {
            terminalLines.removeAt(0)
        }
    }

    fun refreshDeviceInfo() {
        deviceInfo = buildDeviceInfo()
    }

    // ————— 积分 / 签到 / 卡密 —————
    private fun applyPointsMe(me: PointsMe) {
        if (!me.ok) {
            if (me.error?.contains("请先登录") == true) {
                clearPointsSession()
            }
            pointsMessage = me.error ?: "获取积分信息失败"
            return
        }
        pointsUser = me.user
        pointsTodaySigned = me.todaySigned
        pointsItems = me.items
        pointsLogs = me.logs
        pointsReward = me.dailyReward
        pointsCardItems = me.cardItems
        pointsCardHistory = me.cardHistory
    }

    private fun clearPointsSession() {
        pointsToken = ""
        pointsUser = null
        pointsTodaySigned = false
        pointsLogs = emptyList()
        pointsCardItems = emptyList()
        pointsCardHistory = emptyList()
        pointsLastCardCode = null
        savePointsToken(context, "")
    }

    /** 进入积分页时调用：有 token 就刷新余额/记录。 */
    fun pointsRefresh() {
        if (pointsToken.isBlank() || pointsBusy) return
        scope.launch {
            pointsBusy = true
            val me = runCatching { PointsApi.me(pointsToken) }.getOrElse {
                PointsMe(false, "网络错误：${it.message ?: it.javaClass.simpleName}")
            }
            pointsBusy = false
            applyPointsMe(me)
        }
    }

    /** 登录或注册；成功后保存 token 并拉取用户信息。 */
    fun pointsAuth(username: String, password: String, register: Boolean) {
        if (pointsBusy) return
        if (username.isBlank() || password.isBlank()) {
            pointsMessage = "请输入用户名和密码"
            return
        }
        pointsBusy = true
        pointsMessage = ""
        scope.launch {
            val result = runCatching {
                if (register) PointsApi.register(username.trim(), password)
                else PointsApi.login(username.trim(), password)
            }.getOrElse { com.example.myapplication.data.PointsAuthResult(false, "网络错误：${it.message ?: it.javaClass.simpleName}") }
            pointsBusy = false
            if (!result.ok) {
                pointsMessage = result.error ?: "操作失败"
                return@launch
            }
            pointsToken = result.token.orEmpty()
            savePointsToken(context, pointsToken)
            pointsMessage = if (register) "注册成功" else "登录成功"
            pointsRefresh()
        }
    }

    fun pointsLogout() {
        val token = pointsToken
        clearPointsSession()
        pointsMessage = "已退出登录"
        if (token.isNotBlank()) {
            scope.launch { runCatching { PointsApi.logout(token) } }
        }
    }

    fun pointsSignIn() {
        if (pointsBusy || pointsTodaySigned) return
        if (pointsToken.isBlank()) {
            pointsMessage = "请先登录"
            return
        }
        pointsBusy = true
        scope.launch {
            val result = runCatching { PointsApi.signIn(pointsToken) }.getOrElse {
                PointsAction(false, error = "网络错误：${it.message ?: it.javaClass.simpleName}")
            }
            pointsBusy = false
            if (!result.ok) {
                pointsMessage = result.error ?: "签到失败"
                return@launch
            }
            pointsMessage = result.message ?: "签到成功"
            pointsTodaySigned = true
            pointsUser = pointsUser?.copy(points = result.points, streak = result.streak)
            pointsRefresh()
        }
    }

    fun pointsRedeem(code: String) {
        if (pointsBusy) return
        if (code.isBlank()) {
            pointsMessage = "请输入卡密"
            return
        }
        if (pointsToken.isBlank()) {
            pointsMessage = "请先登录"
            return
        }
        pointsBusy = true
        scope.launch {
            val result = runCatching { PointsApi.redeem(pointsToken, code.trim()) }.getOrElse {
                PointsAction(false, error = "网络错误：${it.message ?: it.javaClass.simpleName}")
            }
            pointsBusy = false
            if (!result.ok) {
                pointsMessage = result.error ?: "兑换失败"
                return@launch
            }
            pointsMessage = result.message ?: "兑换成功"
            pointsUser = pointsUser?.copy(points = result.points)
            pointsRefresh()
        }
    }

    /**
     * 用积分兑换一个下载项，返回服务端短时下载链接。
     * 调用方在协程里调用；未登录时返回 ok=false。
     */
    fun pointsClearLastCard() {
        pointsLastCardCode = null
    }

    /** 用积分兑换一张卡密；成功后服务端会从库存中删除，记录保留在「我的卡密」。 */
    fun pointsRedeemCard(itemId: String) {
        if (pointsBusy) return
        if (pointsToken.isBlank()) {
            pointsMessage = "请先登录"
            return
        }
        pointsBusy = true
        scope.launch {
            val result = runCatching { PointsApi.redeemCard(pointsToken, itemId) }.getOrElse {
                PointsCardRedeem(false, error = "网络错误：${it.message ?: it.javaClass.simpleName}")
            }
            pointsBusy = false
            if (!result.ok) {
                pointsMessage = result.error ?: "兑换失败"
                return@launch
            }
            pointsMessage = result.message ?: "兑换成功"
            pointsLastCardCode = result.code
            pointsUser = pointsUser?.copy(points = result.points)
            pointsRefresh()
        }
    }

    suspend fun pointsPurchase(itemId: String): PointsPurchase {
        val token = pointsToken
        if (token.isBlank()) {
            return PointsPurchase(false, error = "请先在「积分」页登录")
        }
        val result = runCatching { PointsApi.purchase(token, itemId) }.getOrElse {
            PointsPurchase(false, error = "网络错误：${it.message ?: it.javaClass.simpleName}")
        }
        if (result.ok) {
            pointsUser = pointsUser?.copy(points = result.points)
            pointsMessage = result.message ?: ""
        } else {
            pointsMessage = result.error ?: "兑换失败"
        }
        return result
    }

    private fun purchasesItemError(result: PointsPurchase): Boolean =
        result.error?.contains("不存在") == true

    /** 首次进入主界面：刷新设备信息、内核就绪状态与 root 状态。 */
    suspend fun bootstrap() {
        refreshDeviceInfo()
        refreshKernelState()
        refreshRoot()
        refreshConfig()
        refreshRemoteDriversInternal()
        refreshRemoteKernelsInternal()
    }

    /** 拉取公开配置：公告、注册开关。 */
    suspend fun refreshConfig() {
        val cfg = runCatching { PointsApi.config() }.getOrNull() ?: return
        if (!cfg.ok) return
        announcement = cfg.announcement
        registrationOpen = cfg.registrationOpen
    }

    suspend fun refreshRemoteKernelsInternal() {
        val info = runCatching { detectKernelInfo() }.getOrNull()
        if (info != null) {
            deviceKernelKey = info.key
            deviceKernelVersion = info.version
        }
        remoteKernels = runCatching { PointsApi.kernels() }.getOrDefault(emptyList())
    }

    fun refreshRemoteKernels() {
        if (remoteKernelsBusy) return
        scope.launch {
            remoteKernelsBusy = true
            refreshRemoteKernelsInternal()
            remoteKernelsBusy = false
        }
    }

    /** 启动页「获取内核」列表里点击某个内核后调用。 */
    fun downloadRemoteKernelFromPicker(kernel: RemoteDriver) {
        if (isDownloading) return
        scope.launch {
            isDownloading = true
            appendLine("> 下载管理员发布的内核 ${kernel.name}")
            val ok = downloadKernelFile(kernel)
            isDownloading = false
            downloadStatus = if (ok) "处理完成" else "处理失败"
            downloadProgress = if (ok) 1f else null
        }
    }

    private suspend fun downloadKernelFile(kernel: RemoteDriver): Boolean {
        downloadStatus = "正在下载内核 ${kernel.name}…"
        downloadProgress = null
        val dir = File(context.cacheDir, "remote-kernels/${kernel.id}")
        dir.mkdirs()
        val file = File(dir, kernel.fileName.ifBlank { "kernel.bin" })
        val url = PointsApi.BASE_URL + "/api/points/kernels/download?id=" + kernel.id
        val downloaded = withContext(Dispatchers.IO) {
            downloadRemoteFile(url, file) { bytes ->
                scope.launch {
                    downloadStatus = "正在下载内核：${bytes / 1024} KB"
                }
            }
        }
        if (!downloaded) {
            appendLine("内核下载失败：${kernel.name}")
            return false
        }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val resolved = resolveKernelFile(file)
                val prepared = prepareKernelFile(resolved) { command -> rootRunner(command) }
                prepared.message
            }.getOrElse { "内核准备失败：${it.message ?: it.javaClass.simpleName}" }
        }
        appendLine(result)
        val ok = result.contains(KernelPaths.ABSOLUTE) && !result.contains("准备失败")
        if (ok) kernelReady = true else refreshKernelState()
        return ok
    }

    suspend fun refreshRemoteDriversInternal() {
        val info = runCatching { detectKernelInfo() }.getOrNull()
        if (info != null) {
            deviceKernelKey = info.key
            deviceKernelVersion = info.version
        }
        val list = runCatching { PointsApi.drivers() }.getOrDefault(emptyList())
        remoteDrivers = list
    }

    fun refreshRemoteDrivers() {
        if (remoteDriversBusy) return
        scope.launch {
            remoteDriversBusy = true
            refreshRemoteDriversInternal()
            refreshConfig()
            remoteDriversBusy = false
        }
    }

    /** 下载管理员在后台创建的驱动：先积分兑换下载链接，再下载/解包，供后续刷入。 */
    fun downloadRemoteDriver(driver: RemoteDriver) {
        if (remoteDriverBusy[driver.id] == true) return
        remoteDriverBusy[driver.id] = true
        remoteDriverProgress[driver.id] = "正在兑换…"
        scope.launch {
            try {
                remoteDriverProgress[driver.id] = "正在下载…"
                val dir = File(context.filesDir, "drivers/remote/${driver.id}")
                dir.mkdirs()
                val file = File(dir, driver.fileName.ifBlank { "driver.bin" })
                val url = PointsApi.BASE_URL + "/api/points/drivers/download?id=" + driver.id
                val ok = withContext(Dispatchers.IO) {
                    downloadRemoteFile(url, file) { bytes ->
                        scope.launch { remoteDriverProgress[driver.id] = "已下载 ${bytes / 1024} KB" }
                    }
                }
                if (!ok) {
                    remoteDriverProgress[driver.id] = "下载失败"
                    return@launch
                }
                val files = withContext(Dispatchers.IO) {
                    if (detectKernelBinaryKind(file) == KernelBinaryKind.Zip) {
                        val outDir = File(dir, "files")
                        if (outDir.exists()) outDir.deleteRecursively()
                        outDir.mkdirs()
                        extractDriverFiles(file, outDir)
                    } else {
                        listOf(makeDriverFile(file))
                    }
                }
                remoteDriverFiles[driver.id] = files
                remoteDriverProgress[driver.id] = if (files.isEmpty()) "下载完成，但没有可刷文件" else "已下载，可刷入 ${files.size} 个文件"
                appendLine("[驱动] ${driver.name} 已下载到 ${dir.absolutePath}")
            } catch (e: Throwable) {
                remoteDriverProgress[driver.id] = "失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                remoteDriverBusy[driver.id] = false
            }
        }
    }

    private fun downloadRemoteFile(url: String, target: File, onProgress: (Long) -> Unit): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
            }
            if (connection.responseCode !in 200..299) {
                false
            } else {
                target.parentFile?.mkdirs()
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        var lastReport = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            total += read
                            if (total - lastReport >= 256 * 1024) {
                                lastReport = total
                                onProgress(total)
                            }
                        }
                    }
                }
                true
            }
        } catch (e: Throwable) {
            false
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    // ————— root / 内核就绪 —————
    suspend fun refreshRoot(): Boolean {
        val result = withContext(Dispatchers.IO) {
            runCatching { checkRootPermission() }
                .getOrElse { "Root 权限检测失败：${it.message ?: it.javaClass.simpleName}" }
        }
        val granted = result.contains("uid=0")
        rootGranted = granted
        rootStatus = if (granted) "已授权" else "未授权"
        appendLine(result)
        return granted
    }

    suspend fun refreshKernelState() {
        kernelReady = withContext(Dispatchers.IO) {
            runCatching {
                runBlockingShellCommand("su", "-c", kernelPickFragment()).exitCode == 0
            }.getOrDefault(false)
        }
    }

    // ————— 获取内核 —————
    fun launchCloudDownload() {
        if (isDownloading) return
        scope.launch {
            appendLine("> 下载内核（云端）")
            downloadKernel()
        }
    }

    suspend fun downloadKernel(): Boolean {
        if (isDownloading) return false
        isDownloading = true
        downloadStatus = "正在获取内核列表…"
        downloadProgress = null

        val info = runCatching { detectKernelInfo() }.getOrNull()
        if (info != null) {
            deviceKernelKey = info.key
            deviceKernelVersion = info.version
        }
        val list = runCatching { PointsApi.kernels() }.getOrDefault(remoteKernels)
        remoteKernels = list
        // 内核不限制版本：后台第一个可用的内核文件即可。
        val chosen = list.firstOrNull()
        if (chosen == null) {
            appendLine("管理员还没有在后台「内核管理」发布内核文件，可在「获取内核」里查看")
            isDownloading = false
            downloadStatus = "没有可用内核"
            return false
        }
        appendLine("> 使用后台内核：${chosen.name}")
        val ok = downloadKernelFile(chosen)
        isDownloading = false
        downloadStatus = if (ok) "处理完成" else "处理失败"
        downloadProgress = if (ok) 1f else null
        return ok
    }

    private fun downloadKernelBlocking(
        urlOverride: String? = null,
        onProgress: (Long, Long?) -> Unit
    ): String {
        val connection = try {
            (URL(urlOverride ?: KernelUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                requestMethod = "GET"
            }
        } catch (error: Throwable) {
            return "下载失败：${error.message ?: error.javaClass.simpleName}"
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) return "下载失败：HTTP $code"
            val target = temporaryKernelFile(context)
            if (target.exists()) target.delete()
            val totalBytes = connection.contentLengthLong.takeIf { it > 0L }
            var downloadedBytes = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        onProgress(downloadedBytes, totalBytes)
                    }
                }
            }
            val file = resolveKernelFile(target)
            if (!file.isFile || file.length() == 0L) return "下载失败：服务器返回的文件是空的"
            val prepared = prepareKernelFile(file) { command -> rootRunner(command) }
            return "下载完成：${file.name}（${file.length()} 字节）\n" +
                "目标路径：${KernelPaths.ABSOLUTE}\n${prepared.message}"
        } catch (error: Throwable) {
            return "下载失败：${error.message ?: error.javaClass.simpleName}"
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    fun importLocalKernel(uri: Uri) {
        if (isDownloading) return
        isDownloading = true
        downloadStatus = "正在读取本地内核…"
        downloadProgress = null
        appendLine("> 本地选择内核")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { importLocalKernelBlocking(uri) }
                    .getOrElse { "本地内核导入失败：${it.message ?: it.javaClass.simpleName}" }
            }
            appendLine(result)
            val success = result.contains(KernelPaths.ABSOLUTE) &&
                !result.contains("准备失败") &&
                !result.contains("导入失败")
            isDownloading = false
            downloadStatus = if (success) "处理完成" else "处理失败"
            downloadProgress = if (success) 1f else null
            if (success) kernelReady = true else refreshKernelState()
        }
    }

    private fun importLocalKernelBlocking(uri: Uri): String {
        val stagingDir = kernelImportStagingDir(context)
        stagingDir.mkdirs()
        val picked = File(stagingDir, "picked")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                picked.outputStream().use { output -> input.copyTo(output) }
            } ?: return "本地内核导入失败：读不到所选文件，请换一个再试"
            val script = resolveKernelFile(picked)
            if (!script.isFile || script.length() == 0L) return "本地内核导入失败：文件是空的"
            val prepared = prepareKernelFile(script) { command -> rootRunner(command) }
            return "本地内核导入完成：${script.name}（${script.length()} 字节）\n" +
                "目标路径：${KernelPaths.ABSOLUTE}\n${prepared.message}"
        } catch (error: Throwable) {
            return "本地内核导入失败：${error.message ?: error.javaClass.simpleName}"
        } finally {
            runCatching { picked.delete() }
        }
    }

    // ————— 内核输入步骤 —————
    fun applyKernelSteps(steps: List<KernelInputStep>) {
        val sanitized = steps.take(MaxKernelSteps).map {
            it.copy(value = sanitizeStepValue(it.value))
        }
        kernelSteps = sanitized
        saveKernelSteps(context, sanitized)
    }

    fun updateKernelStep(index: Int, step: KernelInputStep?) {
        if (index !in kernelSteps.indices) return
        val updated = kernelSteps.toMutableList()
        if (step == null) updated.removeAt(index) else updated[index] = step
        applyKernelSteps(updated)
    }

    fun addKernelStep() {
        if (kernelSteps.size >= MaxKernelSteps) return
        applyKernelSteps(kernelSteps + KernelInputStep())
    }

    // ————— 执行内核 / 终端 —————
    fun executeKernel() {
        if (ptyTerminal.isRunning) {
            appendLine("[内核已在运行]")
            return
        }
        appendLine("> 执行内核 ${KernelPaths.ROOT_DIR}（优先 ${KernelPaths.FILE_NAME}）")
        isExecutingKernel = true

        val steps = kernelSteps.takeWhile { it.enabled }
        val autoInput = steps.takeIf { it.isNotEmpty() }?.let { KernelAutoInput(it) }
        if (autoInput == null) {
            appendLine("[未设置内核输入：内核要求输入时不会自动输入，可在「设置」里配置]")
        } else {
            appendLine("[内核输入：按顺序自动输入 ${steps.size} 步]")
        }

        val rootScript = "export PATH=$ShellPath:\$PATH; " + kernelRunFragment()
        scope.launch {
            try {
                ptyTerminal.start(
                    scope = scope,
                    command = "su -c ${shellQuote(rootScript)}",
                    onOutput = { output ->
                        val clean = stripAnsi(output)
                        val step = autoInput?.onOutput(clean)
                        scope.launch {
                            clean.split('\n', '\r')
                                .map { it.trimEnd() }
                                .filter { it.isNotEmpty() }
                                .forEach(::appendLine)
                            if (step != null) {
                                appendLine("[自动输入] 第 ${autoInput.answeredCount} 步 → ${step.value}")
                                ptyTerminal.write("${step.value}\r")
                            }
                        }
                    },
                    onExit = {
                        scope.launch {
                            appendLine("[PTY 已结束]")
                            isExecutingKernel = false
                        }
                    }
                )
            } catch (error: Throwable) {
                appendLine("终端启动失败：${error.message ?: error.javaClass.simpleName}")
                isExecutingKernel = false
            }
            if (ptyTerminal.isRunning) {
                val backend = if (ptyTerminal.isNativePty) "PTY" else "管道 shell（无 tty，菜单可能不响应）"
                appendLine("[$backend 已启动，输入内容后回车也会发送到内核程序]")
            } else {
                isExecutingKernel = false
            }
        }
    }

    fun stopKernel() {
        ptyTerminal.close()
        isExecutingKernel = false
        appendLine("[已停止内核]")
    }

    fun submitCommand() {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        appendLine("> $cmd")
        command = ""
        if (ptyTerminal.isRunning) {
            ptyTerminal.write("$cmd\r")
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                if (cmd == KernelPaths.ABSOLUTE || cmd == KernelPaths.FILE_NAME) {
                    runKernelRoot()
                } else {
                    runShellCommandSync(cmd)
                }
            }
            result.lines().filter { it.isNotBlank() }.take(120).forEach(::appendLine)
            if (result.isBlank()) appendLine("(无输出)")
            refreshDeviceInfo()
        }
    }

    private fun runKernelRoot(): String {
        val rootCommand = "export PATH=$ShellPath:\$PATH; " + kernelRunFragment()
        val result = runBlockingShellCommand("su", "-c", rootCommand)
        return if (result.exitCode == 0) {
            result.output.trim()
        } else {
            "${result.output.trim()}\n退出码: ${result.exitCode}".trim()
        }
    }

    private fun runShellCommandSync(cmd: String): String {
        val result = runBlockingShellCommand("sh", "-c", cmd)
        return if (result.exitCode == 0) {
            result.output.trim()
        } else {
            "${result.output.trim()}\n退出码: ${result.exitCode}".trim()
        }
    }

    // ————— 驱动 —————
    suspend fun refreshDriverStatus() {
        driverState.detecting = true
        driverState.kernel = detectKernelInfo()
        val files = driverState.allFiles
        if (files.isNotEmpty()) {
            val flashed = withContext(Dispatchers.IO) {
                runCatching { checkFlashedDrivers { command -> rootRunner(command) } }
                    .getOrDefault(emptyMap())
            }
            files.forEach { file ->
                val state = driverState.flashState(file.path)
                val stamp = flashed[file.name]
                state.flashed = stamp != null
                state.installedAt = stamp
            }
        }
        driverState.detecting = false
    }

    suspend fun restoreDriverFromCache(slot: com.example.myapplication.data.DriverSlot): Int {
        val cached = withContext(Dispatchers.IO) {
            runCatching { cachedDriverFiles(context, slot.driver) }.getOrDefault(emptyList())
        }
        if (cached.isEmpty()) return 0
        val source = withContext(Dispatchers.IO) {
            runCatching { cachedDriverSourceLabel(context, slot.driver) }.getOrNull()
        }
        slot.files.clear()
        slot.files.addAll(cached)
        slot.directory = driverExtractDirectory(context, slot.driver).absolutePath
        slot.sourceLabel = source
        slot.loaded = true
        slot.downloaded = true
        slot.progress = 1f
        slot.status = "已就绪（${cached.size} 个驱动，无需重复下载）"
        return cached.size
    }

    fun restoreDrivers() {
        scope.launch {
            driverState.slots.forEach { slot ->
                if (!slot.downloaded && slot.files.isEmpty()) {
                    runCatching { restoreDriverFromCache(slot) }
                }
            }
            refreshDriverStatus()
        }
    }

    fun loadDriver(driverId: String, force: Boolean = false) {
        val slot = driverState.slot(driverId) ?: return
        if (slot.downloading) return
        if (!force && slot.downloaded) {
            slot.error = null
            slot.status = "已就绪（${slot.files.size} 个驱动，无需重复加载）"
            slot.progress = 1f
            appendLine("[${slot.driver.name}] 本地已有驱动，跳过下载。")
            return
        }
        val driver = slot.driver
        slot.downloading = true
        slot.error = null
        slot.progress = null
        slot.status = if (force && slot.downloaded) "正在重新下载 ${driver.name}…" else "准备下载 ${driver.name}…"
        appendLine("> 云端下载驱动 ${driver.name}")
        scope.launch {
            var urlOverride: String? = null
            if (pointsToken.isNotBlank()) {
                slot.status = "正在用积分兑换 ${driver.name}…"
                val purchase = pointsPurchase(driver.id.lowercase())
                if (purchase.ok) {
                    urlOverride = purchase.downloadUrl
                } else if (!purchasesItemError(purchase)) {
                    slot.downloading = false
                    slot.error = "积分兑换失败：${purchase.error}"
                    slot.status = "积分兑换失败"
                    slot.progress = null
                    appendLine("驱动 ${driver.name} 积分兑换失败：${purchase.error}")
                    return@launch
                }
            }
            val outcome = downloadDriverPackage(context, driver, { status, progress ->
                slot.status = status
                slot.progress = progress
            }, urlOverride)
            slot.downloading = false
            if (outcome.error != null) {
                if (slot.files.isEmpty()) runCatching { restoreDriverFromCache(slot) }
                slot.error = hidePrivateLinks(outcome.error)
                slot.status = if (slot.downloaded) "重新下载失败，仍使用本地驱动" else "加载失败"
                if (!slot.downloaded) slot.progress = null
                appendLine("驱动 ${driver.name} 加载失败：${outcome.error}")
            } else {
                slot.files.clear()
                slot.files.addAll(outcome.files)
                slot.directory = outcome.directory
                slot.sourceLabel = "云端下载"
                slot.loaded = true
                slot.downloaded = true
                slot.status = "已从云端加载 ${outcome.files.size} 个驱动文件"
                slot.progress = 1f
                appendLine("驱动 ${driver.name} 已解包到 ${outcome.directory}")
                refreshDriverStatus()
            }
        }
    }

    fun importLocalDriver(driverId: String, uri: Uri) {
        val slot = driverState.slot(driverId) ?: return
        if (slot.downloading) return
        val driver = slot.driver
        slot.downloading = true
        slot.error = null
        slot.progress = null
        slot.status = "正在读取本地压缩包…"
        appendLine("> 本地选择驱动 ${driver.name}")
        scope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching { displayNameOf(context, uri) }.getOrNull()
            }
            val outcome = importLocalDriverPackage(context, driver, uri, name) { status, progress ->
                slot.status = status
                slot.progress = progress
            }
            slot.downloading = false
            if (outcome.error != null) {
                if (slot.files.isEmpty()) runCatching { restoreDriverFromCache(slot) }
                slot.error = hidePrivateLinks(outcome.error)
                slot.status = if (slot.downloaded) "导入失败，仍使用原有驱动" else "导入失败"
                if (!slot.downloaded) slot.progress = null
                appendLine("驱动 ${driver.name} 本地导入失败：${outcome.error}")
            } else {
                slot.files.clear()
                slot.files.addAll(outcome.files)
                slot.directory = outcome.directory
                slot.sourceLabel = name?.let { "本地导入 · $it" } ?: "本地导入"
                slot.loaded = true
                slot.downloaded = true
                slot.status = "已从本地导入 ${outcome.files.size} 个驱动文件"
                slot.progress = 1f
                appendLine("驱动 ${driver.name} 已从本地导入到 ${outcome.directory}")
                refreshDriverStatus()
            }
        }
    }

    fun refreshDriverStatusAsync() {
        scope.launch { refreshDriverStatus() }
    }

    fun flashDriver(file: DriverFile) {
        val state = driverState.flashState(file.path)
        if (state.flashing) return
        state.flashing = true
        state.error = null
        state.status = "正在刷入 ${file.name}…"
        appendLine("> 刷入驱动 ${file.name}")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { flashDriverFile(File(file.path)) { cmd, timeout -> rootRunner(cmd, timeout) } }
                    .getOrElse { ShellResult(1, "执行失败：${it.message ?: it.javaClass.simpleName}") }
            }
            state.flashing = false
            val output = stripAnsi(result.output)
            if (result.exitCode == 0) {
                state.status = "刷入完成"
                appendLine("驱动 ${file.name} 刷入完成")
                output.lineSequence().filter { it.isNotBlank() }.forEach(::appendLine)
                refreshDriverStatus()
            } else {
                val tail = output.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
                state.status = "刷入失败"
                state.error = "刷入失败（退出码 ${result.exitCode}）" +
                    if (tail.isBlank()) "" else "：$tail"
                appendLine("驱动 ${file.name} 刷入失败：\n$output")
            }
        }
    }

    fun clearTempCache() {
        val target = temporaryKernelFile(context)
        val removed = runCatching {
            if (target.exists()) target.delete() else false
        }.getOrDefault(false)
        appendLine(
            if (removed) "已清理临时内核文件：${target.absolutePath}"
            else "没有需要清理的临时文件。"
        )
    }
}

/** 底部三个 Tab。 */
enum class AppTab(val label: String) {
    Launch("启动"),
    Driver("驱动"),
    Points("积分"),
    Settings("设置")
}

// ————— 与状态无关的纯函数（内核输入步骤持久化、设备信息） —————

private fun defaultKernelSteps(): List<KernelInputStep> = listOf(
    KernelInputStep(value = "", maxOption = 5),
    KernelInputStep(value = "", maxOption = 2),
    KernelInputStep(value = "", maxOption = 2)
)

private fun sanitizeStepValue(raw: String): String =
    raw.replace('\t', ' ')
        .replace('\n', ' ')
        .replace('\r', ' ')
        .take(MaxKernelStepValueLength)

private fun encodeKernelSteps(steps: List<KernelInputStep>): String =
    steps.joinToString("\n") { "${it.maxOption}\t${sanitizeStepValue(it.value)}" }

private fun decodeKernelSteps(raw: String): List<KernelInputStep> =
    raw.lineSequence()
        .filter { it.isNotEmpty() }
        .map { line ->
            val separator = line.indexOf('\t')
            if (separator < 0) {
                KernelInputStep(value = sanitizeStepValue(line), maxOption = 0)
            } else {
                KernelInputStep(
                    value = sanitizeStepValue(line.substring(separator + 1)),
                    maxOption = line.substring(0, separator).toIntOrNull() ?: 0
                )
            }
        }
        .take(MaxKernelSteps)
        .toList()

private fun loadKernelSteps(context: Context): List<KernelInputStep> {
    val prefs = context.getSharedPreferences(AppPreferences, Context.MODE_PRIVATE)
    runCatching { prefs.getString(PreferenceKernelSteps, null) }.getOrNull()?.let { raw ->
        return decodeKernelSteps(raw)
    }
    val legacy = runCatching {
        listOf(
            prefs.getInt(LegacyKernelOption1, 0),
            prefs.getInt(LegacyKernelOption2, 0),
            prefs.getInt(LegacyKernelOption3, 0)
        )
    }.getOrNull()
    if (legacy != null && legacy.any { it > 0 }) {
        val ranges = listOf(5, 2, 2)
        return legacy.mapIndexed { index, number ->
            KernelInputStep(
                value = if (number > 0) number.toString() else "",
                maxOption = ranges[index]
            )
        }
    }
    return defaultKernelSteps()
}

private fun saveKernelSteps(context: Context, steps: List<KernelInputStep>) {
    context.getSharedPreferences(AppPreferences, Context.MODE_PRIVATE)
        .edit()
        .putString(PreferenceKernelSteps, encodeKernelSteps(steps))
        .apply()
}

private suspend fun checkRootPermission(): String = withContext(Dispatchers.IO) {
    runCatching {
        val result = runBlockingShellCommand("su", "-c", "id")
        if (result.exitCode == 0 && result.output.contains("uid=0")) {
            "Root 权限已获取：${result.output}"
        } else {
            "Root 权限获取失败或未授权。\n${result.output}\n退出码: ${result.exitCode}".trim()
        }
    }.getOrElse { error ->
        "Root 权限检测失败：${error.message ?: error.javaClass.simpleName}"
    }
}

private fun buildDeviceInfo(): String {
    val kernel = System.getProperty("os.version") ?: "unknown"
    return listOf(
        "品牌: ${Build.BRAND}",
        "厂商: ${Build.MANUFACTURER}",
        "型号: ${Build.MODEL}",
        "设备: ${Build.DEVICE}",
        "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
        "内核: $kernel"
    ).joinToString("\n")
}

private fun loadPointsToken(context: Context): String =
    runCatching {
        context.getSharedPreferences(PointsPreferences, Context.MODE_PRIVATE)
            .getString(PreferencePointsToken, "")
    }.getOrDefault("").orEmpty()

private fun savePointsToken(context: Context, token: String) {
    runCatching {
        context.getSharedPreferences(PointsPreferences, Context.MODE_PRIVATE)
            .edit()
            .putString(PreferencePointsToken, token)
            .apply()
    }
}

private fun parseKernelKeyCompat(raw: String): String? {
    val m = Regex("""^([0-9]+)\.([0-9]+)""").find(raw.trim()) ?: return null
    return "${m.groupValues[1]}.${m.groupValues[2]}"
}
