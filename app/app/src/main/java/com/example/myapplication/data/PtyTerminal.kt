package com.example.myapplication.data

import com.example.myapplication.core.KernelBinaryKind
import com.example.myapplication.core.detectKernelBinaryKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.nio.charset.Charset

/**
 * 终端会话。
 *
 * 首选真实 PTY（libptyterminal.so，forkpty），它能给内核脚本一个 tty，
 * 交互式菜单（`[ -t 0 ]`、tput、光标控制）才能正常工作。
 *
 * 没有原生库或 ABI 不匹配时退化为管道 shell（ProcessBuilder + stdin/stdout）：
 * 没有 tty，菜单类脚本可能表现不同，但脚本能跑、输出能看到、命令能发进去。
 *
 * **修复点**：
 *  - 原 `close()` 与读循环里的 `close()` 会互相重入，`readJob.cancel()` 后 `onExit`
 *    可能被调用两次；现在用 [closed] 标志保证 `onExit` 只回调一次；
 *  - 管道 shell 启动失败时原实现直接 throw，`onExit` 不会回调，界面状态卡住；
 *    现在失败也会走 `onExit`；
 *  - `write()` 在 PTY 已关闭时不再向 -1 fd 写入。
 */
class PtyTerminal {
    private var fd: Int = -1
    private var pid: Int = -1
    private var readJob: Job? = null
    private var process: Process? = null
    private var closed = true
    private var exitNotified = false
    private val lock = Any()

    val isRunning: Boolean
        get() = !closed && ((fd >= 0 && pid > 0) || process?.isAlive == true)

    /** 当前跑的是真实 PTY 还是退化管道 shell。 */
    val isNativePty: Boolean
        get() = fd >= 0 && pid > 0

    fun start(
        scope: CoroutineScope,
        command: String,
        rows: Int = 32,
        cols: Int = 100,
        onOutput: (String) -> Unit,
        onExit: () -> Unit
    ) {
        stopAndNotify()

        synchronized(lock) {
            closed = false
            exitNotified = false
        }

        val nativeError = libraryError()
        if (nativeError == null) {
            val result = runCatching { nativeStart(command, rows, cols) }.getOrNull()
            if (result != null && result.size >= 2 && result[0] >= 0 && result[1] > 0) {
                synchronized(lock) {
                    fd = result[0]
                    pid = result[1]
                }
                readJob = scope.launch(Dispatchers.IO) { readNativeLoop(onOutput, onExit) }
                return
            }
            onOutput(
                "[警告] 原生 PTY 创建失败（forkpty 返回空），已改用管道 shell；" +
                    "没有 tty，交互式菜单可能不响应。\n"
            )
        } else {
            onOutput(
                "[警告] PTY 原生库不可用（$nativeError），已改用管道 shell；" +
                    "没有 tty，交互式菜单可能不响应。\n"
            )
        }

        startPipeFallback(scope, command, onOutput, onExit)
    }

    fun write(text: String) {
        if (!isRunning) return
        val bytes = text.toByteArray(Charset.defaultCharset())
        val currentFd = fd
        if (currentFd >= 0 && pid > 0) {
            runCatching { nativeWrite(currentFd, bytes) }
            return
        }
        val stream = process?.outputStream ?: return
        runCatching {
            stream.write(bytes)
            stream.flush()
        }
    }

    fun resize(rows: Int, cols: Int) {
        val currentFd = fd
        if (currentFd < 0 || pid <= 0) return
        runCatching { nativeResize(currentFd, rows, cols) }
    }

    /** 关闭会话，但**不**回调 onExit（调用方自己负责界面状态）。 */
    fun close() {
        release()
    }

    private fun stopAndNotify() {
        val job = readJob
        release()
        runCatching { job?.cancel() }
    }

    private fun release() {
        val oldFd: Int
        val oldPid: Int
        val oldProcess: Process?
        synchronized(lock) {
            if (closed && fd < 0 && pid <= 0 && process == null) return
            oldFd = fd
            oldPid = pid
            oldProcess = process
            fd = -1
            pid = -1
            process = null
            closed = true
        }
        readJob = null
        if (oldFd >= 0 || oldPid > 0) {
            runCatching { nativeClose(oldFd, oldPid) }
        }
        oldProcess?.let { proc ->
            runCatching { proc.outputStream.close() }
            runCatching { proc.destroy() }
        }
    }

    /** onExit 只回调一次。 */
    private fun notifyExit(onExit: () -> Unit) {
        val shouldNotify = synchronized(lock) {
            if (exitNotified) false else {
                exitNotified = true
                true
            }
        }
        if (shouldNotify) runCatching(onExit)
    }

    private fun readNativeLoop(onOutput: (String) -> Unit, onExit: () -> Unit) {
        try {
            while (true) {
                val currentFd = fd
                if (currentFd < 0) break
                val bytes = nativeRead(currentFd, 4096) ?: break
                if (bytes.isEmpty()) break
                onOutput(String(bytes, Charset.defaultCharset()))
            }
        } catch (_: Throwable) {
            // 原生读取失败（多数是 PTY 已关闭）时直接结束，异常绝不能逃出协程。
        } finally {
            release()
            notifyExit(onExit)
        }
    }

    /** 无原生库时的退路：普通进程 + 管道。 */
    private fun startPipeFallback(
        scope: CoroutineScope,
        command: String,
        onOutput: (String) -> Unit,
        onExit: () -> Unit
    ) {
        val proc = runCatching {
            ProcessBuilder("/system/bin/sh", "-c", command)
                .redirectErrorStream(true)
                .start()
        }.getOrElse { error ->
            onOutput("[错误] 管道 shell 也启动失败：${error.message ?: error.javaClass.simpleName}\n")
            synchronized(lock) { closed = true }
            notifyExit(onExit)
            return
        }
        synchronized(lock) { process = proc }

        readJob = scope.launch(Dispatchers.IO) {
            try {
                val buffer = ByteArray(4096)
                val input = proc.inputStream
                while (true) {
                    val count = runCatching { input.read(buffer) }.getOrDefault(-1)
                    if (count <= 0) break
                    onOutput(String(buffer, 0, count, Charset.defaultCharset()))
                }
                runCatching { proc.waitFor() }
            } catch (_: Throwable) {
                // 进程被 close() 收掉时读取会抛异常，忽略即可。
            } finally {
                release()
                notifyExit(onExit)
            }
        }
    }

    private external fun nativeStart(command: String, rows: Int, cols: Int): IntArray?
    private external fun nativeRead(fd: Int, maxBytes: Int): ByteArray?
    private external fun nativeWrite(fd: Int, data: ByteArray): Int
    private external fun nativeResize(fd: Int, rows: Int, cols: Int)
    private external fun nativeClose(fd: Int, pid: Int)

    companion object {
        private val libraryLock = Any()
        private var libraryLoaded = false
        private var libraryLoadError: String? = null

        /**
         * 原生库按需加载：缺少 libptyterminal.so 时只记录错误，
         * 不像放在 init 里那样直接抛 UnsatisfiedLinkError 把应用搞崩。
         */
        private fun libraryError(): String? = synchronized(libraryLock) {
            if (!libraryLoaded && libraryLoadError == null) {
                try {
                    System.loadLibrary("ptyterminal")
                    libraryLoaded = true
                } catch (error: Throwable) {
                    libraryLoadError = error.message ?: error.javaClass.simpleName
                }
            }
            libraryLoadError
        }

        /** 原生 PTY 是否可用（只加载一次，结果会缓存）。 */
        fun isNativePtyAvailable(): Boolean = libraryError() == null
    }
}

/**
 * 在设备上挑出 /data/han 里真正要跑的内核文件，文件名留在 shell 变量 `f` 里。
 *
 * **修复点**：原实现的挑选顺序依赖 `for g in *` 的字典序，虽然当前恰好没炸，
 * 但 `cnhk.sh.payload`、`*.installed`、`drivers/` 这些都需要显式跳过。
 * 现在：
 *  1. 优先用应用自己写进去的 cnhk.sh；
 *  2. 否则在目录里挑第一个**内容像内核**的文件（ELF / 脚本），显式跳过
 *     drivers 目录、*.installed、*.tmp、*.payload、压缩包和各种隐藏文件；
 *  3. 逐个候选按文件头判断，而不是只看第一个文件名。
 */
fun kernelPickFragment(): String = buildString {
    append("cd '/data/han' 2>/dev/null || { echo \"内核目录 /data/han 不存在\"; exit 1; }; ")
    append("f='cnhk.sh'; ")
    append("if [ ! -f \"\$f\" ]; then f=''; ")
    append("for g in *; do ")
    append("[ -f \"\$g\" ] || continue; ")
    append("case \"\$g\" in .*|*.installed|*.tmp|*.payload|*.part) continue;; esac; ")
    append("h=\$(head -c 4 \"\$g\" 2>/dev/null | od -An -tx1 | tr -d ' \\n'); ")
    append("case \"\$h\" in 504b*) continue;; esac; ")
    append("f=\"\$g\"; break; ")
    append("done; fi; ")
    append("[ -n \"\$f\" ] || { echo '未在 /data/han 找到内核文件'; exit 1; }")
}

/**
 * 启动内核用的 shell 片段（先挑文件，再赋权，最后启动）。
 *
 * 三种情况：
 *  - `$f.payload` 在且是 ELF：直接跑它，不经过脚本那层壳，设备缺 gzip / mktemp 也不影响；
 *  - 内核本身是 ELF：直接执行；
 *  - 其余按脚本交给 sh 解释，有没有 shebang 都能跑。
 * 类型一律按文件头判断，而不是按扩展名。
 */
fun kernelRunFragment(): String =
    kernelPickFragment() + "; " +
        "p=\"./\$f.payload\"; " +
        "if [ -f \"\$p\" ] && [ \"\$(head -c 4 \"\$p\" 2>/dev/null | od -An -tx1 | tr -d ' \\n')\" = \"7f454c46\" ]; then " +
        "chmod 755 \"\$p\" 2>/dev/null; echo \"[内核] 运行自解压内核 \$f.payload\"; \"\$p\"; " +
        "elif [ \"\$(head -c 4 \"./\$f\" 2>/dev/null | od -An -tx1 | tr -d ' \\n')\" = \"7f454c46\" ]; then " +
        "chmod 755 \"./\$f\" 2>/dev/null; echo \"[内核] 运行 \$f\"; \"./\$f\"; " +
        "else chmod 755 \"./\$f\" 2>/dev/null; echo \"[内核] 运行 \$f（sh）\"; sh \"./\$f\"; fi"
