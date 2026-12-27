package com.example.myapplication.data

import android.content.Context
import com.example.myapplication.core.KernelBinaryKind
import com.example.myapplication.core.detectKernelBinaryKind
import com.example.myapplication.core.describeKernelBinary
import com.example.myapplication.core.elfSummary
import com.example.myapplication.core.extractGzipPayload
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** `/data/han` 下的固定路径常量，集中在一处，方便换目录。 */
object KernelPaths {
    const val ROOT_DIR = "/data/han"
    const val FILE_NAME = "cnhk.sh"
    const val ABSOLUTE = "$ROOT_DIR/$FILE_NAME"
    const val TEMPORARY = "$ROOT_DIR/$FILE_NAME.tmp"
    const val PAYLOAD_NAME = "$FILE_NAME.payload"
    const val PAYLOAD_ABSOLUTE = "$ROOT_DIR/$PAYLOAD_NAME"
    const val DRIVER_DIR = "$ROOT_DIR/drivers"
}

/** 用户私有域名不外泄到界面：终端和状态文字都是给客户看的。 */
private val PrivateDownloadHosts = listOf("915161.xyz")
private val PrivateLinkPattern = Regex("""https?://[^\s"'“”（）()<>]*""")
private val PrivateHostPattern = Regex(
    PrivateDownloadHosts.joinToString("|") { "[A-Za-z0-9.-]*" + Regex.escape(it) },
    RegexOption.IGNORE_CASE
)
private const val HiddenLinkText = "（下载地址已隐藏）"

/** 把异常信息里带出的自家下载链接抹掉。 */
fun hidePrivateLinks(text: String): String {
    if (text.isBlank()) return text
    val withoutLinks = PrivateLinkPattern.replace(text) { match ->
        if (PrivateDownloadHosts.any { match.value.contains(it, ignoreCase = true) }) {
            HiddenLinkText
        } else {
            match.value
        }
    }
    return PrivateHostPattern.replace(withoutLinks) { match ->
        if (PrivateDownloadHosts.any { match.value.endsWith(it, ignoreCase = true) }) {
            HiddenLinkText
        } else {
            match.value
        }
    }
}

/** 去掉终端里常见的 ANSI 转义序列。 */
fun stripAnsi(text: String): String =
    text.replace(Regex("\u001B\\[[0-?]*[ -/]*[@-~]"), "").replace("\u001B", "")

/** 单引号安全的 shell 引用。 */
fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

/**
 * 所选文件是 zip 就取出里边的内核文件，否则原样返回。
 *
 * 用文件头 “PK” 判断而不是看扩展名——网盘下来的包经常没有后缀。
 * 内核可能是 ELF 也可是 .sh，ELF 常常没有后缀，所以按内容挑：先 ELF，再 .sh，最后任何脚本。
 * **修复点**：解出的文件统一压平到一个目录，并对同名文件去重；同时拒绝落到目录外。
 */
fun resolveKernelFile(file: File): File {
    if (detectKernelBinaryKind(file) != KernelBinaryKind.Zip) return file

    val targetDir = File(file.parentFile, "kernel-extracted")
    if (targetDir.exists()) targetDir.deleteRecursively()
    targetDir.mkdirs()

    val extracted = mutableListOf<File>()
    runCatching {
        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                val baseName = name.substringAfterLast('/')
                val usable = !entry.isDirectory && baseName.isNotBlank() &&
                    !baseName.startsWith(".") && !name.contains("__MACOSX")
                if (usable) {
                    var out = File(targetDir, baseName)
                    var index = 1
                    while (out.exists()) {
                        out = File(targetDir, "${index++}-$baseName")
                    }
                    FileOutputStream(out).use { output -> zip.copyTo(output) }
                    extracted += out
                }
                zip.closeEntry()
            }
        }
    }

    extracted.firstOrNull { detectKernelBinaryKind(it) == KernelBinaryKind.Elf }?.let { return it }
    extracted.firstOrNull { it.name.lowercase().endsWith(".sh") }?.let { return it }
    extracted.firstOrNull {
        val kind = detectKernelBinaryKind(it)
        kind == KernelBinaryKind.ShellScript || kind == KernelBinaryKind.PlainScript
    }?.let { return it }

    return file
}

/**
 * 内核落地 + 自解压处理的结果说明。
 */
data class KernelPrepareResult(
    val ok: Boolean,
    val message: String
)

/**
 * 把内核写到 /data/han，并顺手处理**自解压内核**。
 *
 * 用户的内核常见是这种壳：脚本只做 `tail -n +44 | gzip -cd` 把内嵌负载解出来再执行。
 * 设备缺 gzip / mktemp 或 TMPDIR 不可写时会静默 exit 256，看起来就是“内核怎么都跑不起来”。
 * 所以这里用应用自己的 gunzip 把负载解出来，和脚本一起写进 /data/han，运行时优先直接跑负载。
 * 每次都会删掉旧的 .payload，换内核不会还跑着上一个。
 *
 * @param runRoot 执行 `su -c` 的函数，UI 层注入，便于统一超时与日志。
 */
fun prepareKernelFile(
    target: File,
    runRoot: (String) -> ShellResult
): KernelPrepareResult {
    val payload = File(target.parentFile ?: target, KernelPaths.PAYLOAD_NAME)
    val payloadSize = extractGzipPayload(target, payload)
    val payloadSummary = if (payloadSize > 0L) elfSummary(payload) else ""

    val source = shellQuote(target.absolutePath)
    val directory = shellQuote(KernelPaths.ROOT_DIR)
    val destination = shellQuote(KernelPaths.ABSOLUTE)
    val temporary = shellQuote(KernelPaths.TEMPORARY)
    val payloadDestination = shellQuote(KernelPaths.PAYLOAD_ABSOLUTE)
    val payloadCopy = if (payloadSize > 0L) {
        " && cp -f ${shellQuote(payload.absolutePath)} $payloadDestination" +
            " && chmod 755 $payloadDestination"
    } else {
        ""
    }

    val rootCommand = "mkdir -p $directory && rm -f $temporary && cp $source $temporary && " +
        "chmod 755 $temporary && mv -f $temporary $destination && chmod 755 $destination && " +
        "rm -f $payloadDestination$payloadCopy && ls -l $destination"
    val result = runRoot(rootCommand)

    val description = describeKernelBinary(target)
    val payloadNote = when {
        payloadSize <= 0L -> ""
        result.exitCode != 0 ->
            "自解压负载已解开（$payloadSize 字节），但没能写进 ${KernelPaths.PAYLOAD_ABSOLUTE}；" +
                "仍按脚本原样运行，脚本自己解不开就会没有输出。"
        else -> buildString {
            append("自解压内核：内嵌负载已解开并写入 ${KernelPaths.PAYLOAD_ABSOLUTE}（$payloadSize 字节），运行时直接执行它。")
            if (payloadSummary.isNotEmpty()) append('\n').append(payloadSummary)
        }
    }

    val text = if (result.exitCode == 0) {
        listOf(description, payloadNote, "已写入并设置权限：${KernelPaths.ABSOLUTE}", result.output)
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .trim()
    } else {
        listOf(
            description,
            "准备失败：需要可用的 root/su 授权，或 ${KernelPaths.ROOT_DIR} 无法创建。\n" +
                "命令：su -c \"$rootCommand\"\n${result.output}\n退出码: ${result.exitCode}"
        ).joinToString("\n").trim()
    }
    return KernelPrepareResult(ok = result.exitCode == 0, message = text)
}

/**
 * 刷入驱动：拷到 /data/han/drivers，赋权后以 root 执行。
 * 成功后写 `<名字>.installed` 标记（内容是刷入时间），之后检测就靠它。
 *
 * **修复点**：原实现用 `needsShellInterpreter` 决定是否 `sh`，而它只在 PlainScript 时为 true，
 * 带 shebang 的脚本会走 `./name`；若 shebang 指向不存在的解释器会 ENOEXEC。
 * 现在改为：ELF 直接执行，其余一律交给 `sh`。
 * 同时把 `chmod 777` 收成 `chmod 755`（不给 others 写权限）。
 */
fun flashDriverFile(file: File, runRoot: (String, Long) -> ShellResult): ShellResult {
    val directory = shellQuote(KernelPaths.DRIVER_DIR)
    val source = shellQuote(file.absolutePath)
    val destination = shellQuote("${KernelPaths.DRIVER_DIR}/${file.name}")
    val marker = shellQuote("${KernelPaths.DRIVER_DIR}/${file.name}.installed")
    val name = shellQuote(file.name)
    val path = "export PATH=/sbin:/system/bin:/system/xbin:/vendor/bin:/product/bin:" +
        "/apex/com.android.runtime/bin:\$PATH"
    val run = if (detectKernelBinaryKind(file) == KernelBinaryKind.Elf) {
        "chmod 755 ./$name && ./$name"
    } else {
        "chmod 644 ./$name && sh ./$name"
    }
    val command = "mkdir -p $directory && cp -f $source $destination && " +
        "chmod 755 $destination && $path; cd $directory && $run && date > $marker"

    return runRoot(command, 180L)
}

/**
 * 检测哪些驱动已经刷入过。返回 文件名 → 刷入时间；
 * "unknown" 表示脚本已躺在 /data/han/drivers 里但没有 .installed 标记。
 *
 * **修复点**：原实现只遍历 `*.sh`，ELF 驱动（没有后缀）永远显示“未刷入”。
 * 现在遍历所有文件，只跳过隐藏文件和 .installed 标记。
 */
fun checkFlashedDrivers(runRoot: (String) -> ShellResult): Map<String, String> {
    val script = "d=${KernelPaths.DRIVER_DIR}; [ -d \"\$d\" ] || exit 0; cd \"\$d\" || exit 0; " +
        "for f in *; do " +
        "[ -f \"\$f\" ] || continue; " +
        "case \"\$f\" in .*|*.installed|*.tmp|*.part) continue;; esac; " +
        "if [ -f \"\$f.installed\" ]; then echo \"\$f|\$(cat \"\$f.installed\" 2>/dev/null)\"; " +
        "else echo \"\$f|\"; fi; done"
    val result = runRoot(script)
    if (result.exitCode != 0) return emptyMap()

    val flashed = mutableMapOf<String, String>()
    result.output.lineSequence().forEach { line ->
        val trimmed = line.trim()
        val separator = trimmed.indexOf('|')
        if (separator > 0) {
            val fileName = trimmed.substring(0, separator)
            val stamp = trimmed.substring(separator + 1).trim()
            flashed[fileName] = stamp.ifBlank { "unknown" }
        }
    }
    return flashed
}

/** 从 /data/han 的 zip 导入的临时目录名。 */
fun kernelImportStagingDir(context: Context): File = File(context.cacheDir, "kernel-import")

/** 内核下载的临时文件。 */
fun temporaryKernelFile(context: Context): File = File(context.cacheDir, KernelPaths.FILE_NAME)

/** 这个文件是不是真的 ELF（供 UI 直接判断，避免各处重复写 head 逻辑）。 */
fun looksLikeElf(path: String): Boolean = runCatching {
    detectKernelBinaryKind(File(path)) == KernelBinaryKind.Elf
}.getOrDefault(false)
