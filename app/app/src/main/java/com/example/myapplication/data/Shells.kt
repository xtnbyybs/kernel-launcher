package com.example.myapplication.data

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 一次 shell 命令的执行结果。 */
data class ShellResult(val exitCode: Int, val output: String)

/**
 * 同步执行一条 shell 命令，并读取全部输出（含 stderr）。
 *
 * - 输出在单独线程里读，避免子进程写满管道把父进程卡住；
 * - 超时先 destroy，再 destroyForcibly，最后返回 124；
 * - 读线程里发生异常不会逃逸到应用进程。
 */
fun runBlockingShellCommand(
    vararg command: String,
    timeoutSeconds: Long = 60L
): ShellResult {
    val process = try {
        ProcessBuilder(*command)
            .redirectErrorStream(true)
            .start()
    } catch (error: Throwable) {
        val name = command.firstOrNull().orEmpty()
        val message = if (name.isBlank()) {
            "命令启动失败：${error.message ?: error.javaClass.simpleName}"
        } else {
            "命令不可用或无法启动：$name\n${error.message ?: error.javaClass.simpleName}"
        }
        return ShellResult(127, message)
    }

    val outputBuffer = StringBuilder()
    val readerThread = thread(start = true) {
        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    outputBuffer.appendLine(line)
                }
            }
        } catch (_: Throwable) {
            // 进程结束或管道被关闭时忽略，已读到的输出仍然会返回给调用方。
        }
    }

    val finished = runCatching { process.waitFor(timeoutSeconds, TimeUnit.SECONDS) }
        .getOrDefault(false)
    if (!finished) {
        runCatching { process.destroy() }
        if (!runCatching { process.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
            runCatching { process.destroyForcibly() }
        }
        runCatching { readerThread.join(1000) }
        return ShellResult(124, "${outputBuffer.toString().trim()}\n执行超时：$timeoutSeconds 秒，已停止等待。".trim())
    }
    runCatching { readerThread.join(1000) }
    return ShellResult(process.exitValue(), outputBuffer.toString().trim())
}
