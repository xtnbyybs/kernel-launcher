package com.example.myapplication.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.myapplication.core.isElfExecutable
import com.example.myapplication.core.readElfInfo
import com.example.myapplication.core.elfSummary
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * 云端驱动包。
 *
 * url 是分享接口地址，返回的其实是一个 zip 压缩包，所以下载完必须解包才能把里边的驱动加载出来。
 * 两个包的内部结构并不一样：
 *  - RTDEV：16 个脚本，放在 “RT驱动/” 目录下（4.9.186 … 6.6、note12pro）；
 *  - RTHOOK：5 个脚本，直接放在包根目录（5.10、5.15、6.1、6.12、6.6）。
 * 解包逻辑按 zip 条目名递归处理，所以两种结构都能正常加载。
 */
data class DriverPackage(
    val id: String,
    val name: String,
    val caption: String,
    val url: String
)

private const val DriverShareHost = "https://wa.915161.xyz/api/share-download?id="

val DriverPackages = listOf(
    DriverPackage(
        id = "RTDEV",
        name = "RTDEV",
        caption = "RT 驱动 · 16 个内核脚本",
        url = DriverShareHost + "a1ee4f083d6d4166b7f0ceaa3f2dae30"
    ),
    DriverPackage(
        id = "FT",
        name = "FT驱动2.3.0",
        caption = "FT 驱动 · 35 个内核脚本",
        url = DriverShareHost + "f258bbd0d54546b0acafabbfd8313006"
    ),
    DriverPackage(
        id = "RTHOOK",
        name = "RTHOOK",
        caption = "RT Hook 驱动 · 5 个内核脚本",
        url = DriverShareHost + "9dd7ee793259444f8d72523dcb29e0f5"
    )
)

/** 从压缩包里解出来的一个驱动文件。 */
data class DriverFile(
    val name: String,
    val path: String,
    val size: Long,
    val preview: String,
    /** 文件名里解析出的内核版本，如 "4.19.191"；null = 文件名里没有版本号。 */
    val versionLabel: String?,
    /** 匹配用前缀，如 "4.19"；null = 文件名里没有版本号（设备专用脚本）。 */
    val kernelKey: String?
)

/** 用户当前内核。key 是主次版本（"6.6.11" → "6.6"），驱动匹配只看这个前缀。 */
data class KernelInfo(val version: String, val key: String?)

/** 逗号分隔的版本号前缀，例如 "6.6.11-android15-8-gabc" → "6.6.11"。 */
private val KernelVersionPattern = Regex("""[0-9]+(?:\.[0-9]+)*""")

/**
 * 文件名里的内核版本必须是“独立”的：前面不能紧挨字母或数字。
 * 否则 "note12pro.sh" 会被解析成 12，"sm6225.sh" 会被解析成 6225。
 */
private val FileNameVersionPattern = Regex("""(?<![0-9A-Za-z])[0-9]+(?:\.[0-9]+)*""")

/**
 * 解析内核版本。
 * 同时兼容 System.getProperty("os.version") 的 "6.6.11-android15-8-gabc"
 * 和 /proc/version 的 "Linux version 6.6.11-... (build@host)"。
 */
fun parseKernelVersion(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty()) return ""
    val afterMarker = Regex("""Linux version\s+(\S+)""").find(text)?.groupValues?.get(1)
    val source = afterMarker ?: text
    return KernelVersionPattern.find(source)?.value ?: ""
}

/** 取主次版本："6.6.11" → "6.6"。只有一个数字时返回 null。 */
fun parseKernelKey(version: String): String? {
    val match = Regex("""^([0-9]+)\.([0-9]+)""").find(version.trim()) ?: return null
    return "${match.groupValues[1]}.${match.groupValues[2]}"
}

/**
 * 从驱动文件名解析它对应的内核版本。
 * 例："4.19.157一加8t.sh" → "4.19.157"，"5.4c.sh" → "5.4"，"note12pro.sh" → null。
 *
 * 只剥掉已知的脚本后缀，不能一律砍掉最后一个点之后的东西：
 * ELF 驱动常常没有后缀，名字本身就是版本号（"6.6"），按“砍最后一个点”会变成 "6"。
 */
fun driverVersionLabel(fileName: String): String? {
    val lower = fileName.lowercase(Locale.US)
    val base = if (lower.endsWith(".sh") || lower.endsWith(".txt")) {
        fileName.substringBeforeLast('.')
    } else {
        fileName
    }.trim()
    return FileNameVersionPattern.find(base)?.value
}

/** 只比主次版本前缀，后面的补丁号和机型后缀都无所谓。 */
fun driverMatchesKernel(file: DriverFile, userKey: String?): Boolean {
    if (userKey == null) return false
    val key = file.kernelKey ?: return false
    return key.equals(userKey, ignoreCase = true)
}

/** 按内核前缀过滤；userKey 为 null（检测不到内核，或用户要看全部）时不过滤。 */
fun List<DriverFile>.filterByKernel(userKey: String?): List<DriverFile> =
    if (userKey == null) this else filter { driverMatchesKernel(it, userKey) }

/** 检测设备当前内核版本。os.version 与 /proc/version 都不需要 root。 */
suspend fun detectKernelInfo(): KernelInfo = withContext(Dispatchers.IO) {
    val raw = runCatching { System.getProperty("os.version") }.getOrNull().orEmpty()
        .ifBlank { runCatching { File("/proc/version").readText() }.getOrDefault("") }
    val version = parseKernelVersion(raw)
    KernelInfo(
        version = version.ifBlank { "未知" },
        key = parseKernelKey(version)
    )
}

/** 单个驱动文件的刷入状态。 */
class DriverFlashState {
    var flashing by mutableStateOf(false)
    var flashed by mutableStateOf(false)

    /** 刷入时间（来自 /data/han/drivers 下的 .installed 标记），"unknown" = 在盘上但没记录时间。 */
    var installedAt by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
}

/** 下载 + 解包的结果。error 非空表示失败。 */
data class DriverOutcome(
    val files: List<DriverFile> = emptyList(),
    val directory: String? = null,
    val error: String? = null
)

/**
 * 单个驱动自己的加载状态。每个驱动各占一份，互不影响。
 */
class DriverSlot(val driver: DriverPackage) {
    var downloading by mutableStateOf(false)
    var status by mutableStateOf("尚未加载")
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf<String?>(null)
    var directory by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)

    /** 本地已经有了解包好的驱动（下载 / 导入过一次就不再重复）。 */
    var downloaded by mutableStateOf(false)

    /** 这份驱动是怎么来的：“云端下载” / “本地导入 · xxx.zip”。 */
    var sourceLabel by mutableStateOf<String?>(null)

    val files = mutableStateListOf<DriverFile>()
}

/**
 * 驱动加载页的状态：每个驱动一份 DriverSlot。
 * 和内核状态一样挂在 MainScreen 上，所以在云端下载途中切换 Tab 不会中断下载。
 */
class DriverState {
    val slots: List<DriverSlot> = DriverPackages.map { DriverSlot(it) }

    /** 设备当前内核；null = 还没检测。 */
    var kernel by mutableStateOf<KernelInfo?>(null)

    /** 是否连不匹配的驱动也一起显示。默认 false：只显示与内核前缀一致的那几个。 */
    var showAll by mutableStateOf(false)

    var detecting by mutableStateOf(false)

    /** 刷入状态按文件路径存（每个驱动槽里的同名文件各有一份）。 */
    val flashStates = mutableStateMapOf<String, DriverFlashState>()

    val anyDownloading: Boolean
        get() = slots.any { it.downloading }

    val anyFlashing: Boolean
        get() = flashStates.values.any { it.flashing }

    val allFiles: List<DriverFile>
        get() = slots.flatMap { it.files }

    fun flashState(path: String): DriverFlashState =
        flashStates.getOrPut(path) { DriverFlashState() }

    fun slot(id: String): DriverSlot? = slots.firstOrNull { it.driver.id == id }

    /** 过滤时实际使用的内核前缀：显示全部时不做过滤。 */
    val activeKernelKey: String?
        get() = if (showAll) null else kernel?.key
}

/**
 * 从云端下载指定驱动并解包。
 *
 * **修复点**：原实现直接 `connection.use {}`，而 `HttpURLConnection` 并未实现 `Closeable`，
 * `kotlin.io.use` 用不了，靠文件末尾一个私有扩展兜着——而那个扩展在 Driver.kt 里不存在，
 * 于是这个文件编译不过。现在统一用 `try/finally + disconnect()`。
 */
suspend fun downloadDriverPackage(
    context: Context,
    driver: DriverPackage,
    onProgress: (String, Float?) -> Unit,
    urlOverride: String? = null
): DriverOutcome = withContext(Dispatchers.IO) {
    val archive = File(driverArchiveDir(context, driver.id), "${driver.id}.zip")
    val connection = runCatching {
        (URL(urlOverride ?: driver.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
    }.getOrElse {
        return@withContext DriverOutcome(error = "云端连接失败：${it.message ?: it.javaClass.simpleName}")
    }

    try {
        onProgress("正在连接云端…", null)
        val code = runCatching { connection.responseCode }.getOrElse {
            return@withContext DriverOutcome(error = "云端下载失败：${it.message ?: it.javaClass.simpleName}")
        }
        if (code !in 200..299) {
            return@withContext DriverOutcome(error = "云端下载失败：HTTP $code")
        }

        val totalBytes = connection.contentLengthLong.takeIf { it > 0L }
        var downloadedBytes = 0L
        archive.parentFile?.mkdirs()

        connection.inputStream.use { input ->
            FileOutputStream(archive).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloadedBytes += read
                    onProgress(
                        "正在下载 ${driver.name}：${formatDriverSize(downloadedBytes)}",
                        totalBytes?.let { downloadedBytes.toFloat() / it.toFloat() }
                    )
                }
            }
        }

        onProgress("下载完成，正在解包…", 1f)
        val target = driverExtractDir(context, driver.id)
        val staged = File(target.absolutePath + ".new")
        if (staged.exists()) staged.deleteRecursively()
        staged.mkdirs()
        // 先解到临时目录，成功后再替换旧目录：解包失败不会把原来能用的驱动删掉。
        val files = FileInputStream(archive).use { extractDriverArchive(it, staged) }
        if (files.isEmpty()) {
            staged.deleteRecursively()
            return@withContext DriverOutcome(
                directory = target.absolutePath,
                error = "压缩包解开了，但里边没有可用的驱动文件（.sh / .txt / ELF）"
            )
        }

        // 替换成新的内容，并把 DriverFile.path 指向正式目录。
        if (target.exists()) target.deleteRecursively()
        if (!staged.renameTo(target)) {
            staged.copyRecursively(target, overwrite = true)
            staged.deleteRecursively()
        }
        writeSourceMarker(target, driver)
        val finalFiles = files.map { relocateDriverFile(it, staged, target) }
        onProgress("已加载 ${finalFiles.size} 个驱动文件", 1f)
        DriverOutcome(files = finalFiles, directory = target.absolutePath)
    } catch (error: Throwable) {
        DriverOutcome(error = "驱动加载失败：${error.message ?: error.javaClass.simpleName}")
    } finally {
        runCatching { connection.disconnect() }
    }
}

/** 解包时的临时目录 → 正式目录，路径要跟着改。 */
private fun relocateDriverFile(file: DriverFile, from: File, to: File): DriverFile {
    val relative = runCatching { File(file.path).relativeTo(from).path }.getOrNull() ?: return file
    return file.copy(path = File(to, relative).absolutePath)
}

/** 解包 zip，并把驱动（前若干行）读出来展示。 */
private fun extractDriverArchive(archive: File, targetDir: File): List<DriverFile> =
    FileInputStream(archive).use { input -> extractDriverArchive(input, targetDir) }

/**
 * 解包 zip（来源可以是下载的文件，也可以是用户从本地选的 zip）。
 * 按条目名递归处理，所以“有子目录”和“平铺在根目录”两种包结构都能吃。
 * zip-slip 防护：解析后必须仍落在目标目录之内。
 */
private fun extractDriverArchive(input: InputStream, targetDir: File): List<DriverFile> {
    val files = mutableListOf<DriverFile>()
    val rootPath = targetDir.canonicalFile.path

    ZipInputStream(BufferedInputStream(input)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name.replace('\\', '/')
            if (entry.isDirectory || name.isBlank()) {
                zip.closeEntry()
                continue
            }
            val relative = name.trimStart('/')
            val out = File(targetDir, relative)
            if (isSafeArchivePath(relative, out, rootPath)) {
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { output -> zip.copyTo(output) }
                if (isDriverFile(out)) {
                    runCatching { out.setExecutable(true, false) }
                }
                files.add(buildDriverFile(out))
            }
            zip.closeEntry()
        }
    }
    return files
}

/** 压缩包里的路径不允许跑到目标目录之外。 */
private fun isSafeArchivePath(relative: String, out: File, rootPath: String): Boolean {
    if (relative.isBlank()) return false
    if (relative.split('/').any { it == ".." }) return false
    val canonical = runCatching { out.canonicalPath }.getOrNull() ?: return false
    return canonical == rootPath || canonical.startsWith(rootPath + File.separator)
}

/** 由一个落盘的文件构造 DriverFile（解包和读取本地缓存都走这里，保证两者一致）。 */
private fun buildDriverFile(file: File): DriverFile {
    val isDriver = isDriverFile(file)
    val versionLabel = if (isDriver) driverVersionLabel(file.name) else null
    return DriverFile(
        name = file.name,
        path = file.absolutePath,
        size = file.length(),
        preview = when {
            isElfExecutable(file) -> elfSummary(file)
            isDriver -> readDriverPreview(file)
            else -> ""
        },
        versionLabel = versionLabel,
        kernelKey = versionLabel?.let { parseKernelKey(it) }
    )
}

/**
 * 记录这份缓存是从哪来的，换链接（换域名 / 换 id）时用它作废旧缓存。
 * 内容有两种：云端下载直接存 url；本地导入存 `local:<zip 文件名>`。
 */
private const val DriverSourceMarker = ".source"
private const val LocalSourcePrefix = "local:"

/**
 * 扫描本地已经解包好的驱动（不联网）。
 * 驱动下载 / 导入一次就留在内部存储里，重开应用或再进页面都直接读这里。
 * 但如果包的链接变了，旧缓存必须作废，否则会一直显示上一版的内容。
 */
fun cachedDriverFiles(context: Context, driver: DriverPackage): List<DriverFile> {
    val directory = driverExtractDirectory(context, driver)
    if (!directory.isDirectory) return emptyList()
    if (readSourceMarker(directory, driver) == null) return emptyList()
    return runCatching {
        directory.walkTopDown()
            .filter { it.isFile && !it.name.startsWith(".") }
            .map { buildDriverFile(it) }
            .sortedBy { it.name }
            .toList()
    }.getOrDefault(emptyList())
}

/** 读取这份缓存的来源说明，供界面显示。null 表示没有可用缓存。 */
fun cachedDriverSourceLabel(context: Context, driver: DriverPackage): String? =
    readSourceMarker(driverExtractDirectory(context, driver), driver)

private fun readSourceMarker(directory: File, driver: DriverPackage): String? {
    val marker = File(directory, DriverSourceMarker)
    if (!marker.isFile) return null
    val raw = runCatching { marker.readText().trim() }.getOrDefault("")
    if (raw.isEmpty()) return null
    return if (raw.startsWith(LocalSourcePrefix)) {
        val name = raw.removePrefix(LocalSourcePrefix)
        if (name.isBlank()) "本地导入" else "本地导入 · $name"
    } else {
        if (raw == driver.url) "云端下载" else null
    }
}

private fun writeSourceMarker(directory: File, driver: DriverPackage) = writeMarker(directory, driver.url)

private fun writeMarker(directory: File, value: String) {
    runCatching {
        directory.mkdirs()
        File(directory, DriverSourceMarker).writeText(value)
    }
}

/** 从文件的 Uri 里取显示名（例如 "RTHOOK.zip"），取不到返回 null。 */
fun displayNameOf(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
}.getOrNull()

/**
 * 本地选择：直接把用户挑的 zip 解包，不联网。
 * 解包结果和云端下载放在同一套目录里，所以之后的过滤、刷入、缓存复用都完全一致。
 */
suspend fun importLocalDriverPackage(
    context: Context,
    driver: DriverPackage,
    uri: Uri,
    displayName: String?,
    onProgress: (String, Float?) -> Unit
): DriverOutcome = withContext(Dispatchers.IO) {
    try {
        onProgress("正在读取本地压缩包…", null)
        val target = driverExtractDir(context, driver.id)

        // 先把 zip 落到临时文件：解包失败时不会把原本能用的驱动删掉。
        val staging = File(context.cacheDir, "drivers/${driver.id}/import.zip")
        staging.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(staging).use { output -> input.copyTo(output) }
        } ?: return@withContext DriverOutcome(error = "读不到所选文件，请换一个再试")

        onProgress("正在解包本地驱动…", null)
        val staged = File(target.absolutePath + ".new")
        if (staged.exists()) staged.deleteRecursively()
        staged.mkdirs()

        val files = FileInputStream(staging).use { extractDriverArchive(it, staged) }
        if (files.isEmpty()) {
            staged.deleteRecursively()
            return@withContext DriverOutcome(
                directory = target.absolutePath,
                error = "这个压缩包里没有找到可用的驱动文件"
            )
        }

        if (target.exists()) target.deleteRecursively()
        if (!staged.renameTo(target)) {
            staged.copyRecursively(target, overwrite = true)
            staged.deleteRecursively()
        }
        writeMarker(target, LocalSourcePrefix + (displayName ?: "本地文件"))
        val finalFiles = files.map { relocateDriverFile(it, staged, target) }
        runCatching { staging.delete() }
        onProgress("已加载 ${finalFiles.size} 个驱动文件", 1f)
        DriverOutcome(files = finalFiles, directory = target.absolutePath)
    } catch (error: Throwable) {
        DriverOutcome(error = "本地导入失败：${error.message ?: error.javaClass.simpleName}")
    }
}

/**
 * 驱动文件是不是“能刷的东西”。
 * 驱动包里的驱动多半是 .sh，但也可能是 ELF 可执行文件，而且 ELF 经常没有后缀，
 * 所以按名字 + 文件头一起判断。
 */
private fun isDriverFile(file: File): Boolean {
    val lower = file.name.lowercase(Locale.US)
    if (lower.endsWith(".sh") || lower.endsWith(".txt")) return true
    return isElfExecutable(file)
}

/** 读取驱动脚本开头的若干行，让用户能直接看到加载出来的是什么。 */
private fun readDriverPreview(
    file: File,
    maxLines: Int = 14,
    maxCharsPerLine: Int = 160
): String = runCatching {
    BufferedReader(InputStreamReader(FileInputStream(file))).use { reader ->
        val builder = StringBuilder()
        var index = 0
        while (index < maxLines) {
            val line = reader.readLine() ?: break
            if (index > 0) builder.append('\n')
            builder.append(line.take(maxCharsPerLine))
            index++
        }
        builder.toString().trim()
    }
}.getOrDefault("")

/** 「查看内容」一次最多读这么多字节：驱动动辄几百 KB，不能整个塞给界面。 */
const val DriverContentLimitBytes = 400 * 1024

/** 单行超过这么长就基本不是脚本，而是塞进来的压缩/二进制负载。 */
private const val DriverTextLineLimit = 2000

/** 查看驱动文件内容的结果。 */
data class DriverContent(
    val text: String,
    val truncated: Boolean,
    val binary: Boolean
)

/**
 * 读取驱动文件的内容给界面查看。
 *
 * 驱动脚本有两种：整份都是文本；或者“脚本文本 + 夹在中间/追加的二进制负载”。
 * 后者不能一遇到 NUL 就整体截断（第一个 NUL 可能就在几百字节处），改为逐行处理：
 * 正常的行照原样保留，二进制/压缩那种行用一行占位说明代替。
 */
fun readDriverContent(file: File): DriverContent {
    val raw = runCatching {
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DriverContentLimitBytes)
            var offset = 0
            while (offset < buffer.size) {
                val read = input.read(buffer, offset, buffer.size - offset)
                if (read <= 0) break
                offset += read
            }
            buffer.copyOf(offset)
        }
    }.getOrDefault(ByteArray(0))

    val decoded = String(raw, Charsets.UTF_8)
        .replace(Regex("\u001B\\[[0-?]*[ -/]*[@-~]"), "")
        .replace("\u001B", "")

    var binary = false
    val builder = StringBuilder(decoded.length)
    decoded.split('\n').forEach { line ->
        val noisy = line.count { isBinaryChar(it) }
        if (line.length > DriverTextLineLimit || noisy > 40 || (line.isNotEmpty() && noisy * 2 > line.length)) {
            binary = true
            builder.append("[二进制 / 压缩数据 · 约 ").append(line.length).append(" 字符已省略]")
        } else {
            line.forEach { char -> if (!isBinaryChar(char)) builder.append(char) }
        }
        builder.append('\n')
    }

    val truncated = runCatching { file.length() > DriverContentLimitBytes }.getOrDefault(false)
    return DriverContent(text = builder.toString().trim('\n'), truncated = truncated, binary = binary)
}

/** 控制字符（制表/换行除外）和 UTF-8 解不出来的替换字符，都算“乱码”字节。 */
private fun isBinaryChar(char: Char): Boolean = when {
    char == '\n' || char == '\t' -> false
    char.code < 0x20 -> true
    char == '\uFFFD' -> true
    else -> false
}

fun formatDriverSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / 1024f / 1024f)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}

/** 供远程驱动下载使用：解包 zip 驱动包。 */
fun extractDriverFiles(archive: File, targetDir: File): List<DriverFile> =
    FileInputStream(archive).use { extractDriverArchive(it, targetDir) }

/** 供远程驱动下载使用：把单个驱动文件构造成 DriverFile。 */
fun makeDriverFile(file: File): DriverFile = buildDriverFile(file)

/** 下载下来的原始 zip 放缓存目录，可被系统回收。 */
private fun driverArchiveDir(context: Context, id: String): File = File(context.cacheDir, "drivers/$id")

/** 解包出来的驱动放应用内部存储，避免污染 /data/han 之类需要 root 的目录。 */
fun driverExtractDirectory(context: Context, driver: DriverPackage): File =
    driverExtractDir(context, driver.id)

private fun driverExtractDir(context: Context, id: String): File = File(context.filesDir, "drivers/$id")
