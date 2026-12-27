package com.example.myapplication.core

import android.os.Build
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.io.BufferedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * 内核文件的实际类型。
 *
 * 内核不一定是一个 .sh 脚本：它也可能是 ELF 可执行文件。
 * 扩展名完全不可信——网盘下来的包经常没有后缀，ELF 也可能被命名成 cnhk.sh。
 * 所以类型一律按**文件头**判断，不看名字。
 */
enum class KernelBinaryKind(val label: String) {
    Elf("ELF 可执行文件"),
    ShellScript("Shell 脚本"),
    PlainScript("文本脚本（无 shebang）"),
    Zip("ZIP 压缩包"),
    Unknown("未知类型");

    /** 是否应当交给 `sh` 解释执行；ELF 必须直接 exec。 */
    val needsShellInterpreter: Boolean
        get() = this != Elf
}

private const val ElfMagicByte = 0x7F

/** 读文件头判断真实类型（只读开头十几个字节）。 */
fun detectKernelBinaryKind(file: File): KernelBinaryKind {
    if (!file.isFile) return KernelBinaryKind.Unknown
    val header = ByteArray(16)
    val read = runCatching {
        RandomAccessFile(file, "r").use { it.read(header) }
    }.getOrDefault(-1)
    if (read <= 0) return KernelBinaryKind.Unknown
    return classifyHeader(header, read)
}

/** 按开头若干字节判类型；本地文件和 gzip 负载解出来的头都走这里。 */
private fun classifyHeader(header: ByteArray, read: Int): KernelBinaryKind {
    if (read >= 4 &&
        (header[0].toInt() and 0xFF) == ElfMagicByte &&
        header[1] == 'E'.code.toByte() &&
        header[2] == 'L'.code.toByte() &&
        header[3] == 'F'.code.toByte()
    ) {
        return KernelBinaryKind.Elf
    }
    if (read >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
        return KernelBinaryKind.Zip
    }
    if (read >= 2 && header[0] == '#'.code.toByte() && header[1] == '!'.code.toByte()) {
        return KernelBinaryKind.ShellScript
    }
    return if (looksLikeText(header, read)) KernelBinaryKind.PlainScript else KernelBinaryKind.Unknown
}

fun isElfExecutable(file: File): Boolean = detectKernelBinaryKind(file) == KernelBinaryKind.Elf

/** 没有 NUL 也没有控制字符，基本就是文本（没 shebang 的纯脚本就是这种）。 */
private fun looksLikeText(bytes: ByteArray, length: Int): Boolean {
    for (index in 0 until length) {
        if (!isTextByte(bytes[index].toInt() and 0xFF)) return false
    }
    return true
}

/** 制表/换行/回车、可打印 ASCII、以及 UTF-8 多字节（中文注释）都算文本。 */
private fun isTextByte(value: Int): Boolean = when {
    value == 0 -> false
    value == 9 || value == 10 || value == 13 -> true
    value in 0x20..0x7E -> true
    value >= 0x80 -> true
    else -> false
}

private const val GzipMagicFirst = 0x1F
private const val GzipMagicSecond = 0x8B
private const val GzipMagicMethod = 0x08

/** 自解压包最大扫到这么大；内核壳一般只有几 MB。 */
private const val GzipPayloadScanLimit = 32L * 1024 * 1024

/** 最多试几个候选起点，避免在某些畸形文件上反复解压。 */
private const val MaxGzipCandidates = 64

/**
 * 判定一个 gzip 候选是否为**真正的负载**：必须能完整解到 EOF 且解出足够多的字节。
 * 原来的实现"能读出 16 字节就算真"，脚本正文里任何一段恰好合法的 gzip（注释示例、
 * 第二个包、base64 拼出来的头）都会抢先命中，把诱饵当成内核执行。
 */
private const val MinPayloadBytes = 64

private fun isGzipMagic(bytes: ByteArray, index: Int): Boolean =
    index + 2 < bytes.size &&
        (bytes[index].toInt() and 0xFF) == GzipMagicFirst &&
        (bytes[index + 1].toInt() and 0xFF) == GzipMagicSecond &&
        (bytes[index + 2].toInt() and 0xFF) == GzipMagicMethod

/**
 * 自解压脚本里内嵌的 gzip 负载起点，没有就返回 null。
 *
 * 用户的内核是这种壳：脚本自己只做 `tail -n +44 | gzip -cd` 把后面的负载解出来再执行。
 *
 * **判定策略（已修复）**：
 *  1. 优先按脚本自述切：解析 `tail -n +N` / `sed 1,Nd`，取第 N 行之后的位置，
 *     并从那里向后找**第一个**有效 gzip —— 这是最贴近脚本真实行为的方式；
 *  2. 脚本没写偏移时，扫描全部候选，取**最后一个**能完整解压到 EOF 的候选
 *     （自解压壳的负载总在文件尾部，诱饵在中间）；
 *  3. 单候选至少要解出 [MinPayloadBytes] 字节，否则不算。
 */
fun findGzipPayloadOffset(file: File): Long? {
    if (!file.isFile) return null
    val length = file.length()
    if (length < 8L || length > GzipPayloadScanLimit) return null
    if (detectKernelBinaryKind(file) != KernelBinaryKind.ShellScript) return null

    val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null

    // ① 脚本自述的偏移优先。
    declaredTailLineNumber(bytes)?.let { startLine ->
        val from = offsetOfLine(bytes, startLine)
        findFirstValidGzip(file, bytes, from, length)?.let { return it }
    }

    // ② 兜底：取最后一个能完整解压的候选。
    return findLastValidGzip(file, bytes, length)
}

/** 从 from 字节起找第一个能完整解压的 gzip；找不到返回 null。 */
private fun findFirstValidGzip(file: File, bytes: ByteArray, from: Int, length: Long): Long? {
    var index = from.coerceIn(0, bytes.size)
    var tried = 0
    while (index <= bytes.size - 3) {
        if (isGzipMagic(bytes, index)) {
            if (intactGzipSize(file, index.toLong(), length)) return index.toLong()
            tried++
            if (tried >= MaxGzipCandidates) return null
        }
        index++
    }
    return null
}

/** 取最后一个能完整解压的 gzip 候选；找不到返回 null。 */
private fun findLastValidGzip(file: File, bytes: ByteArray, length: Long): Long? {
    var found: Long? = null
    var index = 0
    var tried = 0
    while (index <= bytes.size - 3) {
        if (isGzipMagic(bytes, index)) {
            if (intactGzipSize(file, index.toLong(), length)) {
                found = index.toLong()
                tried++
                if (tried >= MaxGzipCandidates) break
            }
        }
        index++
    }
    return found
}

/**
 * 从 offset 起把整个 gzip 流读到底：能完整读完且够长才算真负载。
 * 只读开头就被截断 / CRC 不对 / 中途异常，都判为假。
 */
private fun intactGzipSize(file: File, offset: Long, length: Long): Boolean = runCatching {
    FileInputStream(file).use { input ->
        input.channel.position(offset)
        GZIPInputStream(BufferedInputStream(input), 64 * 1024).use { gzip ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = gzip.read(buffer)
                if (read < 0) break
                total += read
                // 解出来的东西远超原文件时说明是压缩炸弹，直接放弃这个候选。
                if (total > length * 64 + MinPayloadBytes) return@use false
            }
            total >= MinPayloadBytes
        }
    }
}.getOrDefault(false)

/**
 * 解析自解压壳自述的行号偏移。
 * 支持 `tail -n +44`、`tail -c +N`（字节偏移单独处理）与 `sed 1,44d` 三种常见写法。
 */
private fun declaredTailLineNumber(bytes: ByteArray): Int? {
    // 只在脚本头部（前 8KB）里找，避免把负载里的二进制当脚本解析。
    val head = String(bytes, 0, minOf(bytes.size, 8192), Charsets.ISO_8859_1)

    Regex("""tail\s+-n\s*\+(\d+)""").find(head)?.let { return it.groupValues[1].toIntOrNull() }
    Regex("""sed\s+1,(\d+)d""").find(head)?.let { return (it.groupValues[1].toIntOrNull() ?: 0) + 1 }
    return null
}

/** 第 lineNumber 行（1 起）的首字节偏移。 */
private fun offsetOfLine(bytes: ByteArray, lineNumber: Int): Int {
    if (lineNumber <= 1) return 0
    var line = 1
    var index = 0
    while (index < bytes.size) {
        if (bytes[index] == '\n'.code.toByte()) {
            line++
            if (line == lineNumber) return index + 1
        }
        index++
    }
    return bytes.size
}

/**
 * 把内嵌的 gzip 负载解到 target，返回写出的字节数。
 * 失败时返回 0 并且不留半个文件。写入走临时文件 + rename，避免中途失败留下损坏的 payload。
 */
fun extractGzipPayload(file: File, target: File): Long {
    val offset = findGzipPayloadOffset(file) ?: return 0L
    val temporary = File(target.absolutePath + ".part")
    runCatching { temporary.delete() }
    runCatching { target.delete() }

    return runCatching {
        FileInputStream(file).use { input ->
            input.channel.position(offset)
            GZIPInputStream(BufferedInputStream(input), 64 * 1024).use { gzip ->
                BufferedOutputStream(temporary.outputStream(), 64 * 1024).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = gzip.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                        // 压缩炸弹护栏：解出 1GB 就停手。
                        if (total > 1L shl 30) error("负载解压后超过 1GB，已放弃")
                    }
                }
            }
        }
        if (!temporary.renameTo(target)) {
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
        target.length()
    }.getOrElse {
        runCatching { temporary.delete() }
        runCatching { target.delete() }
        0L
    }
}

/** 内嵌 gzip 负载解出来是什么类型（只解开头十几个字节）。 */
fun gzipPayloadKind(file: File): KernelBinaryKind {
    val offset = findGzipPayloadOffset(file) ?: return KernelBinaryKind.Unknown
    val header = ByteArray(16)
    val read = runCatching {
        FileInputStream(file).use { input ->
            input.channel.position(offset)
            GZIPInputStream(BufferedInputStream(input)).use { gzip -> gzip.read(header) }
        }
    }.getOrDefault(-1)
    if (read <= 0) return KernelBinaryKind.Unknown
    return classifyHeader(header, read)
}

/**
 * ELF 头里对“能不能在本机跑”有影响的几个字段。
 * e_type：2 = ET_EXEC（非 PIE），3 = ET_DYN（PIE）。
 */
data class ElfInfo(
    val is64Bit: Boolean,
    val littleEndian: Boolean,
    val machine: Int,
    val type: Int,
    val interpreter: String?
) {
    /** Android 5.0 以上只让加载 PIE 的可执行文件。 */
    val isPie: Boolean get() = type == 3

    /** 没有 PT_INTERP = 静态链接，不依赖链接器。 */
    val isStatic: Boolean get() = interpreter.isNullOrBlank()

    val machineLabel: String
        get() = when (machine) {
            0x28 -> "ARM（32 位）"
            0xB7 -> "AArch64（64 位）"
            0x03 -> "x86（32 位）"
            0x3E -> "x86-64（64 位）"
            0x08 -> "MIPS"
            0xF3 -> "RISC-V"
            else -> String.format(Locale.US, "未知架构 0x%X", machine)
        }

    /** 对应的 Android ABI 名，用来和 Build.SUPPORTED_ABIS 对。 */
    val abi: String?
        get() = when (machine) {
            0x28 -> "armeabi-v7a"
            0xB7 -> "arm64-v8a"
            0x03 -> "x86"
            0x3E -> "x86_64"
            else -> null
        }
}

/**
 * 解析 ELF 头；不是 ELF 或文件不完整时返回 null。
 * 所有读取都做边界检查，畸形文件不会抛异常穿透到界面。
 */
fun readElfInfo(file: File): ElfInfo? = runCatching {
    RandomAccessFile(file, "r").use { raf ->
        val fileLength = raf.length()
        if (fileLength < 52) return null

        val ident = ByteArray(16)
        raf.readFully(ident)
        if ((ident[0].toInt() and 0xFF) != ElfMagicByte) return null
        if (ident[1] != 'E'.code.toByte() || ident[2] != 'L'.code.toByte() || ident[3] != 'F'.code.toByte()) return null

        val is64Bit = ident[4].toInt() == 2
        val littleEndian = ident[5].toInt() != 2
        val order = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN

        val headerSize = if (is64Bit) 64 else 52
        if (fileLength < headerSize) return null
        val header = ByteArray(headerSize)
        raf.seek(0)
        raf.readFully(header)
        val buffer = ByteBuffer.wrap(header).order(order)

        val type = buffer.getShort(16).toInt() and 0xFFFF
        val machine = buffer.getShort(18).toInt() and 0xFFFF
        val programHeaderOffset =
            if (is64Bit) buffer.getLong(32) else buffer.getInt(28).toLong() and 0xFFFFFFFFL
        val programHeaderSize = buffer.getShort(if (is64Bit) 54 else 42).toInt() and 0xFFFF
        val programHeaderCount = buffer.getShort(if (is64Bit) 56 else 44).toInt() and 0xFFFF

        var interpreter: String? = null
        val tableEnd = programHeaderOffset + programHeaderSize.toLong() * programHeaderCount
        if (programHeaderOffset > 0 &&
            programHeaderSize in 32..1024 &&
            programHeaderCount in 1..256 &&
            tableEnd <= fileLength
        ) {
            val entry = ByteArray(programHeaderSize)
            for (index in 0 until programHeaderCount) {
                raf.seek(programHeaderOffset + index.toLong() * programHeaderSize)
                raf.readFully(entry)
                val entryBuffer = ByteBuffer.wrap(entry).order(order)
                if (entryBuffer.getInt(0) != 3) continue // PT_INTERP
                val offset =
                    if (is64Bit) entryBuffer.getLong(8) else entryBuffer.getInt(4).toLong() and 0xFFFFFFFFL
                val size =
                    if (is64Bit) entryBuffer.getLong(32) else entryBuffer.getInt(16).toLong() and 0xFFFFFFFFL
                if (size <= 0L || size > 4096L) break
                if (offset + size > fileLength) break
                val text = ByteArray(size.toInt())
                raf.seek(offset)
                raf.readFully(text)
                interpreter = String(text, Charsets.UTF_8).trimEnd('\u0000').trim()
                break
            }
        }
        ElfInfo(is64Bit, littleEndian, machine, type, interpreter)
    }
}.getOrNull()

/**
 * 用本机 ABI / PIE / 解释器三条判断这个 ELF 在当前设备上能不能跑起来。
 * 返回的都是给人看的说明，空列表 = 没发现明显问题。
 */
fun elfWarnings(info: ElfInfo): List<String> {
    val warnings = mutableListOf<String>()

    val abis = runCatching { Build.SUPPORTED_ABIS.toList() }.getOrDefault(emptyList())
    val abi = info.abi
    if (abi != null && abis.isNotEmpty() && abis.none { it.equals(abi, ignoreCase = true) }) {
        warnings += "架构不匹配：这个 ELF 是 $abi，本机支持 ${abis.joinToString()}，直接执行会报 “Exec format error”。"
    }

    if (!info.isPie && !info.isStatic) {
        warnings += "不是 PIE（ET_EXEC）：Android 5.0 以上只加载 PIE 可执行文件，链接器会拒绝，这里多半跑不起来。"
    }

    val interpreter = info.interpreter
    if (!interpreter.isNullOrBlank()) {
        val androidLinker = interpreter.startsWith("/system/bin/linker") ||
            interpreter.startsWith("/apex/com.android.runtime")
        if (!androidLinker) {
            warnings += "解释器 $interpreter 不是 Android 的链接器（/system/bin/linker64）；" +
                "这个文件很可能是给 Linux/glibc 编的，在 Android 上加载不了。"
        }
    }
    return warnings
}

/** ELF 的架构 / 链接方式一行说明；不是 ELF 时返回空串。 */
fun elfSummary(file: File): String {
    if (!isElfExecutable(file)) return ""
    val info = readElfInfo(file)
        ?: return "ELF 头解析失败：文件可能不完整。"

    val line = buildString {
        append("架构：").append(info.machineLabel)
        append(" · ").append(if (info.isPie) "PIE" else "非 PIE")
        append(" · ").append(if (info.isStatic) "静态链接" else "动态链接")
        info.interpreter?.let { append("（解释器 $it）") }
    }
    return (listOf(line) + elfWarnings(info)).joinToString("\n")
}

/** 一句话说明这个内核文件是什么（可多行），用于终端日志和界面。 */
fun describeKernelBinary(file: File): String {
    val kind = detectKernelBinaryKind(file)
    if (kind == KernelBinaryKind.ShellScript && findGzipPayloadOffset(file) != null) {
        val payload = gzipPayloadKind(file)
        val head = "内核类型：自解压 Shell 脚本（内嵌 gzip 负载）"
        val line = if (payload == KernelBinaryKind.Unknown) {
            "内嵌负载：类型未知或解不开"
        } else {
            "内嵌负载：${payload.label}"
        }
        return "$head\n$line"
    }

    val header = "内核类型：${kind.label}"
    if (kind != KernelBinaryKind.Elf) return header
    val summary = elfSummary(file)
    return if (summary.isEmpty()) header else "$header\n$summary"
}
