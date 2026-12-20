package com.yansheng.watchaistudio.core

import android.content.Context
import android.system.Os
import android.util.Log
import com.yansheng.watchaistudio.data.AppSettings
import com.yansheng.watchaistudio.data.MemoryProfile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AIStudio2API 原生进程管理器（参考 WatchMeta 的 MihomoProcessManager 架构）：
 * - 二进制位置：nativeLibraryDir/libaistudio2api.so
 * - 强制仅绑定 127.0.0.1:<port>（严禁暴露 0.0.0.0）
 * - 注入受控内存上限、SpiderMonkey WAA 后端、自动清理与 Android 系统 CA 目录
 * - 正则脱敏 Cookie / Authorization / PROXY_API_KEY / SID / HSID / SSID / SAPISID / Bearer
 * - 环形日志队列最多保留 200 行
 * - 兼容 Android minSdk 30 的子进程 PID 提取与 /proc/<pid>/status VmRSS 采集
 * - SIGTERM 等待 2s 后强制 destroyForcibly() 防僵尸进程
 */
class AiStudioProcessManager(private val context: Context) {

    @Volatile
    private var process: Process? = null

    @Volatile
    private var currentStopFlag: AtomicBoolean? = null

    @Volatile
    private var currentPid: Int = -1

    private val logBuffer = ArrayDeque<String>(MAX_LOG_LINES)

    fun getCoreBinary(): File {
        return File(context.applicationInfo.nativeLibraryDir, CORE_LIB_NAME)
    }

    fun isRunning(): Boolean {
        return process?.isAlive == true
    }

    fun getPid(): Int {
        return if (isRunning()) currentPid else -1
    }

    /**
     * 读取当前子进程 VmRSS（单位 MB）；采集失败或进程未运行时安全返回 0。
     */
    fun readRssMb(): Int {
        val pid = getPid()
        if (pid <= 0) return 0
        return readVmRssMbFromProc(pid)
    }

    fun getLogs(): List<String> = synchronized(logBuffer) {
        logBuffer.toList()
    }

    fun clearLogs() = synchronized(logBuffer) {
        logBuffer.clear()
    }

    /**
     * 启动本地 AIStudio2API 守护进程。
     */
    @Synchronized
    fun start(
        settings: AppSettings,
        authDir: File,
        settingsRepo: SettingsRepository,
        onLog: (String) -> Unit,
        onUnexpectedExit: (Int) -> Unit
    ): Result<Int> {
        stop()
        val bin = getCoreBinary()
        if (!bin.exists()) {
            return Result.failure(IllegalStateException("未找到内核文件 $CORE_LIB_NAME"))
        }

        val port = settingsRepo.validateListenPort(settings.listenPort).getOrElse {
            return Result.failure(it)
        }
        val validatedProxy = if (settings.proxyEnabled && settings.proxyUrl.isNotBlank()) {
            settingsRepo.validateProxyUrl(settings.proxyUrl).getOrElse {
                return Result.failure(it)
            }
        } else {
            null
        }

        return runCatching {
            if (!authDir.exists()) {
                authDir.mkdirs()
            }
            val stopFlag = AtomicBoolean(false)
            currentStopFlag = stopFlag

            val profile = settings.memoryProfile
            val listenAddr = "127.0.0.1:$port"
            val previewPort = if (port <= 65533) port + 2 else port - 2
            val previewAddr = "127.0.0.1:$previewPort"

            // 若开启本地代理，启动前快速探活并在日志给出明确提醒（不阻断启动）
            if (validatedProxy != null && !isLocalProxyReachable(validatedProxy)) {
                appendSanitizedLog("[WARN] 本地代理未连通 ($validatedProxy)，请先开启代理软件", onLog)
            }

            // 同步写出 0600 权限 .env，确保内核无论读 .env 还是环境变量均严格一致（本机回环免鉴权，Key 随便填）
            writeDotEnvFile(
                envFile = File(context.filesDir, ".env"),
                listenAddr = listenAddr,
                previewAddr = previewAddr,
                authDirPath = authDir.absolutePath,
                proxyUrl = validatedProxy,
                apiKey = "",
                profile = profile
            )

            val args = mutableListOf(
                bin.absolutePath,
                "-listen", listenAddr,
                "-auth", authDir.absolutePath
            )
            if (validatedProxy != null) {
                args.add("-proxy")
                args.add(validatedProxy)
            }
            val pb = ProcessBuilder(args)
            pb.directory(context.filesDir)
            pb.redirectErrorStream(true)

            val env = pb.environment()
            env["LISTEN_ADDR"] = listenAddr
            env["PREVIEW_LISTEN_ADDR"] = previewAddr
            env["AISTUDIO_AUTH_STATES"] = authDir.absolutePath
            env["AUTO_START"] = "true"
            env["LOG_FILE"] = "false"
            env["REQUEST_BODY_LOG"] = "false"

            // SpiderMonkey WAA 轻量后端 + 单并发低内存策略 + 默认仅走 Playground（关闭 Build 通道防风控）
            env["WAA_BACKEND"] = "spidermonkey"
            env["WAA_HEAP_MB"] = profile.waaHeapMb.toString()
            env["UPSTREAM_CHANNELS"] = "playground"
            env["BUILD_CHAT_MODELS"] = "false"
            env["WARM_WORKER_LIMIT"] = "0"
            env["MAX_ACTIVE_WORKERS"] = "1"
            env["PER_ACCOUNT_CONCURRENCY"] = "1"

            // 主动周期性内存回收
            env["CLEANUP_ENABLED"] = "true"
            env["CLEANUP_INTERVAL_SECONDS"] = "30"
            env["CLEANUP_GO_HEAP_MB"] = profile.cleanupGoHeapMb.toString()
            env["CLEANUP_MEMORY_HIGH_MB"] = profile.cleanupHighMb.toString()
            env["CLEANUP_MEMORY_CRITICAL_MB"] = profile.cleanupCriticalMb.toString()
            env["CLEANUP_IDLE_SECONDS"] = "180"
            env["CLEANUP_ACTION_GAP_SECONDS"] = "120"

            // Go 运行时控顶、Android CA 证书路径与 osusergo 用户目录环境变量
            env["HOME"] = context.filesDir.absolutePath
            env["USER"] = "watchaistudio"
            env["XDG_CACHE_HOME"] = context.cacheDir.absolutePath
            env["XDG_CONFIG_HOME"] = context.filesDir.absolutePath
            env["TMPDIR"] = context.cacheDir.absolutePath
            env["GOMEMLIMIT"] = "${profile.goMemLimitMb}MiB"
            env["GOGC"] = "30"
            env["GOMAXPROCS"] = "2"
            env["SSL_CERT_DIR"] = ANDROID_CA_DIRS

            if (validatedProxy != null) {
                env["PROXY"] = validatedProxy
            } else {
                env.remove("PROXY")
            }

            env.remove("PROXY_API_KEY")

            val proc = pb.start()
            process = proc
            val pid = extractPid(proc)
            currentPid = pid

            val bootLine = "启动内核 pid=${if (pid > 0) pid else "?"} listen=$listenAddr profile=${profile.name} goLimit=${profile.goMemLimitMb}MiB waa=${profile.waaHeapMb}MB proxy=${if (validatedProxy != null) "on" else "off"}"
            appendSanitizedLog(bootLine, onLog)
            Log.i(TAG, bootLine)

            Thread({
                try {
                    BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val raw = line.orEmpty().trim()
                            if (raw.isNotEmpty()) {
                                appendSanitizedLog(raw, onLog)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (!stopFlag.get()) {
                        Log.w(TAG, "Process log reader interrupted", e)
                    }
                } finally {
                    val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                    synchronized(this@AiStudioProcessManager) {
                        if (process === proc) {
                            process = null
                            currentPid = -1
                            currentStopFlag = null
                        }
                    }
                    if (!stopFlag.get()) {
                        val msg = "内核进程意外退出 (code=$exitCode)"
                        Log.e(TAG, msg)
                        appendSanitizedLog(msg, onLog)
                        onUnexpectedExit(exitCode)
                    }
                }
            }, "aistudio2api-watchdog").apply {
                isDaemon = true
                start()
            }

            pid
        }
    }

    /**
     * 安全停止子进程：先发 SIGTERM（destroy）等待 2 秒，超时后 destroyForcibly() 防僵尸进程。
     */
    @Synchronized
    fun stop() {
        currentStopFlag?.set(true)
        currentStopFlag = null
        val p = process ?: return
        process = null
        currentPid = -1
        try {
            p.destroy()
            if (!p.waitFor(STOP_GRACE_MS, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                p.waitFor(FORCE_STOP_WAIT_MS, TimeUnit.MILLISECONDS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping aistudio2api", e)
            runCatching { p.destroyForcibly() }
        }
    }

    private fun isLocalProxyReachable(proxyUrl: String): Boolean {
        return runCatching {
            val uri = java.net.URI(proxyUrl)
            val host = uri.host ?: return true
            if (host != "127.0.0.1" && host != "localhost") return true
            val port = if (uri.port > 0) uri.port else 7890
            java.net.Socket().use { s ->
                s.connect(java.net.InetSocketAddress(host, port), 350)
            }
            true
        }.getOrDefault(false)
    }

    private fun writeDotEnvFile(
        envFile: File,
        listenAddr: String,
        previewAddr: String,
        authDirPath: String,
        proxyUrl: String?,
        apiKey: String,
        profile: MemoryProfile
    ) {
        val sb = StringBuilder()
        sb.appendLine("LISTEN_ADDR=$listenAddr")
        sb.appendLine("PREVIEW_LISTEN_ADDR=$previewAddr")
        sb.appendLine("AISTUDIO_AUTH_STATES=$authDirPath")
        sb.appendLine("AUTO_START=true")
        sb.appendLine("LOG_FILE=false")
        sb.appendLine("REQUEST_BODY_LOG=false")
        sb.appendLine("ADMIN_AUTH_ENABLED=false")
        sb.appendLine("WAA_BACKEND=spidermonkey")
        sb.appendLine("WAA_HEAP_MB=${profile.waaHeapMb}")
        sb.appendLine("UPSTREAM_CHANNELS=playground")
        sb.appendLine("BUILD_CHAT_MODELS=false")
        sb.appendLine("WARM_WORKER_LIMIT=0")
        sb.appendLine("MAX_ACTIVE_WORKERS=1")
        sb.appendLine("PER_ACCOUNT_CONCURRENCY=1")
        sb.appendLine("CLEANUP_ENABLED=true")
        sb.appendLine("CLEANUP_INTERVAL_SECONDS=30")
        sb.appendLine("CLEANUP_GO_HEAP_MB=${profile.cleanupGoHeapMb}")
        sb.appendLine("CLEANUP_MEMORY_HIGH_MB=${profile.cleanupHighMb}")
        sb.appendLine("CLEANUP_MEMORY_CRITICAL_MB=${profile.cleanupCriticalMb}")
        sb.appendLine("CLEANUP_IDLE_SECONDS=180")
        sb.appendLine("CLEANUP_ACTION_GAP_SECONDS=120")
        sb.appendLine("PROXY=${proxyUrl.orEmpty()}")
        sb.appendLine("PROXY_API_KEY=$apiKey")
        envFile.writeText(sb.toString(), Charsets.UTF_8)
        runCatching { Os.chmod(envFile.absolutePath, 0b110_000_000) }
    }

    private fun appendSanitizedLog(raw: String, onLog: (String) -> Unit) {
        val sanitized = sanitizeLogLine(raw)
        synchronized(logBuffer) {
            while (logBuffer.size >= MAX_LOG_LINES) {
                logBuffer.removeFirst()
            }
            logBuffer.addLast(sanitized)
        }
        onLog(sanitized)
    }

    companion object {
        private const val TAG = "AiStudioProcessManager"
        const val CORE_LIB_NAME = "libaistudio2api.so"
        const val MAX_LOG_LINES = 200
        private const val STOP_GRACE_MS = 2000L
        private const val FORCE_STOP_WAIT_MS = 1000L
        private const val ANDROID_CA_DIRS =
            "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"

        private val PID_TO_STRING_REGEX = Regex("""\bpid=(\d+)\b""")
        private val VM_RSS_REGEX = Regex("""VmRSS:\s+(\d+)\s+kB""")

        // 脱敏规则：覆盖常见凭据头、环境变量与 Google Cookie 字段
        private val BEARER_REGEX = Regex("""(?i)\bBearer\s+[A-Za-z0-9\-._~+/]+=*""")
        private val SENSITIVE_HEADER_REGEX = Regex(
            """(?i)\b(Cookie|Set-Cookie|Authorization|PROXY_API_KEY|X-Goog-Api-Key|X-Import-Pin)\s*([:=])\s*("[^"]*"|'[^']*'|[^\s,;]+)""",
        )
        private val SENSITIVE_COOKIE_REGEX = Regex(
            """(?i)\b(__Secure-[13]PSID(?:TS|CC)?|SAPISID|HSID|SSID|SIDCC|SID)\s*([:=])\s*("[^"]*"|'[^']*'|[^\s;,"}&]+)""",
        )
        private val SENSITIVE_JSON_FIELD_REGEX = Regex(
            """(?i)"(cookie|authorization|proxy_api_key|api_key|sapisid|hsid|ssid|sid|token|secret)"\s*:\s*"[^"]*"""",
        )

        /**
         * 脱敏单行日志中的敏感认证信息。
         */
        fun sanitizeLogLine(line: String): String {
            var result = line
            result = SENSITIVE_JSON_FIELD_REGEX.replace(result) { m ->
                "\"${m.groupValues[1]}\":\"[REDACTED]\""
            }
            result = SENSITIVE_HEADER_REGEX.replace(result) { m ->
                "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]"
            }
            result = SENSITIVE_COOKIE_REGEX.replace(result) { m ->
                "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]"
            }
            result = BEARER_REGEX.replace(result, "Bearer [REDACTED]")
            return result
        }

        /**
         * 兼容 Android API 30+ 提取子进程 PID：
         * 1. 反射调用 Java 9+ Process.pid()（若运行时提供）；
         * 2. 反射读取 UNIXProcess / ProcessImpl 的整数 pid 字段；
         * 3. 从 process.toString() 中解析 pid=<number>。
         */
        internal fun extractPid(proc: Process): Int {
            // 1) 反射 Process.pid()
            runCatching {
                val method = proc.javaClass.getMethod("pid")
                val value = method.invoke(proc)
                if (value is Long && value > 0L && value <= Int.MAX_VALUE) {
                    return value.toInt()
                }
            }

            // 2) 反射 pid 字段（Android libcore ProcessImpl / UNIXProcess）
            runCatching {
                var cls: Class<*>? = proc.javaClass
                while (cls != null) {
                    val field = runCatching { cls.getDeclaredField("pid") }.getOrNull()
                    if (field != null) {
                        field.isAccessible = true
                        val value = field.getInt(proc)
                        if (value > 0) return value
                        break
                    }
                    cls = cls.superclass
                }
            }

            // 3) 解析 toString() 中的 pid=12345
            runCatching {
                val match = PID_TO_STRING_REGEX.find(proc.toString())
                val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (parsed != null && parsed > 0) return parsed
            }

            return -1
        }

        /**
         * 读取 /proc/<pid>/status 中的 VmRSS 并换算为 MB（失败安全返回 0）。
         */
        internal fun readVmRssMbFromProc(pid: Int): Int {
            if (pid <= 0) return 0
            return runCatching {
                val statusFile = File("/proc/$pid/status")
                if (!statusFile.exists() || !statusFile.canRead()) return 0
                statusFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith("VmRSS:")) {
                            val kb = VM_RSS_REGEX.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
                                ?: return@useLines 0
                            return@useLines ((kb + 512L) / 1024L).toInt().coerceAtLeast(0)
                        }
                    }
                    0
                }
            }.getOrDefault(0)
        }
    }
}
