package com.yansheng.watchaistudio.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import androidx.wear.tiles.TileService
import com.yansheng.watchaistudio.R
import com.yansheng.watchaistudio.WatchAiStudioApp
import com.yansheng.watchaistudio.core.AiStudioApiClient
import com.yansheng.watchaistudio.core.AiStudioProcessManager
import com.yansheng.watchaistudio.core.SettingsRepository
import com.yansheng.watchaistudio.core.WatchAiStudioStateHolder
import com.yansheng.watchaistudio.tile.AiStudioTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * WatchAIStudio 前台守护服务（参考 WatchMeta ProxyForegroundService）：
 * 1. 拉起 libaistudio2api.so，强制监听 127.0.0.1:<port>
 * 2. 常驻通知栏 + Wear OS 表盘底部 OngoingActivity + 快捷「停止服务」按钮
 * 3. 每 4 秒轮询健康状态（/health）、模型数（/v1/models）与子进程 VmRSS
 * 4. 连续 3 次超过当前内存档位硬熔断水位（hardFuseMb）时自动安全重启并记日志
 * 5. 支持按设置开启异常退出自动重启（带退避与最大重试保护，避免无限崩溃循环）
 */
class AiStudioForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var processManager: AiStudioProcessManager

    private var wakeLock: PowerManager.WakeLock? = null
    private var lifecycleJob: Job? = null
    private var monitorJob: Job? = null
    private var startElapsedMs: Long = 0L
    private val consecutiveOverFuse = AtomicInteger(0)
    private val crashRestartCount = AtomicInteger(0)

    @Volatile
    private var lastCrashRestartAtMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        settingsRepo = (application as WatchAiStudioApp).settingsRepository
        processManager = AiStudioProcessManager(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                crashRestartCount.set(0)
                startForeground(NOTIFICATION_ID, buildNotification("正在启动内核...", isRunning = false))
                startCoreInternal(reason = "用户启动")
            }
            ACTION_RESTART -> {
                crashRestartCount.set(0)
                startForeground(NOTIFICATION_ID, buildNotification("正在重启内核...", isRunning = false))
                startCoreInternal(reason = "手动重启")
            }
            ACTION_STOP -> {
                stopCoreInternal(stopSelfAfter = true, errorMessage = null)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCoreInternal(reason: String) {
        lifecycleJob?.cancel()
        monitorJob?.cancel()
        consecutiveOverFuse.set(0)

        lifecycleJob = scope.launch {
            val settings = settingsRepo.getSettings()
            val listenAddr = "127.0.0.1:${settings.listenPort}"
            val accountCount = settingsRepo.getAccountCount()

            WatchAiStudioStateHolder.setStarting(listenAddr, accountCount)
            WatchAiStudioStateHolder.appendLog("[$reason] 准备启动服务 ($listenAddr, ${settings.memoryProfile.displayName}档)")
            requestTileRefresh()

            processManager.stop()

            val startRes = processManager.start(
                settings = settings,
                authDir = settingsRepo.authDir,
                settingsRepo = settingsRepo,
                onLog = { line -> WatchAiStudioStateHolder.appendLog(line) },
                onUnexpectedExit = { exitCode -> handleUnexpectedExit(exitCode) }
            )

            if (startRes.isFailure) {
                val msg = startRes.exceptionOrNull()?.message ?: "内核启动失败"
                Log.e(TAG, "Start failed: $msg")
                WatchAiStudioStateHolder.appendLog("启动失败: $msg")
                releaseWakeLock()
                WatchAiStudioStateHolder.setStopped(
                    accountCount = settingsRepo.getAccountCount(),
                    listenAddr = listenAddr,
                    errorMessage = msg
                )
                updateNotification("启动失败: $msg", isRunning = false)
                requestTileRefresh()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }

            val pid = startRes.getOrDefault(-1)
            startElapsedMs = SystemClock.elapsedRealtime()
            acquireWakeLock()
            WatchAiStudioStateHolder.setRunning(
                pid = pid,
                listenAddr = listenAddr,
                accountCount = accountCount
            )
            updateNotification("运行中 · $listenAddr", isRunning = true)
            requestTileRefresh()

            startMonitorLoop(settings.listenPort, settings.apiKey, settings.memoryProfile.hardFuseMb)
        }
    }

    private fun startMonitorLoop(port: Int, apiKey: String, hardFuseMb: Int) {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            var lastAutoWakeMs = 0L
            while (isActive && processManager.isRunning()) {
                val pid = processManager.getPid()
                val rssMb = processManager.readRssMb()
                val probe = AiStudioApiClient.probe(port, apiKey)
                val accountCount = settingsRepo.getAccountCount()
                val uptimeSec = ((SystemClock.elapsedRealtime() - startElapsedMs) / 1000L).coerceAtLeast(0L)

                // 如果内核 HTTP 管理口已就绪但生成服务仍为 STOPPED 且本地有账户，自动触发 /api/control/start
                val nowMs = SystemClock.elapsedRealtime()
                if (probe.generationState == "STOPPED" && accountCount > 0 && nowMs - lastAutoWakeMs >= AUTO_WAKE_COOLDOWN_MS) {
                    lastAutoWakeMs = nowMs
                    WatchAiStudioStateHolder.appendLog("检测到生成服务未激活，正在自动唤醒...")
                    val wakeOk = AiStudioApiClient.triggerControlStart(port).getOrDefault(false)
                    if (!wakeOk) {
                        WatchAiStudioStateHolder.appendLog("[WARN] 自动唤醒失败，请检查代理或账户状态")
                    }
                }

                WatchAiStudioStateHolder.updatePoll(
                    pid = pid,
                    rssMb = rssMb,
                    healthy = probe.healthy,
                    generationState = probe.generationState,
                    models = probe.models,
                    accountCount = accountCount,
                    uptimeSec = uptimeSec,
                    errorMessage = probe.errorMessage
                )

                val statusPrefix = when {
                    probe.healthy -> "就绪"
                    probe.generationState == "STARTING" -> "拉取模型中"
                    accountCount == 0 -> "待导入账户"
                    else -> "启动中"
                }
                val memText = if (rssMb > 0) "${rssMb}MB" else "--"
                val notifText = "$statusPrefix · 内存 $memText · 模型 ${probe.modelCount}"
                updateNotification(notifText, isRunning = true)
                requestTileRefresh()

                if (rssMb > hardFuseMb) {
                    val streak = consecutiveOverFuse.incrementAndGet()
                    WatchAiStudioStateHolder.appendLog(
                        "⚠ 内存预警: RSS ${rssMb}MB > 熔断阈值 ${hardFuseMb}MB ($streak/$FUSE_CONSECUTIVE_LIMIT)"
                    )
                    if (streak >= FUSE_CONSECUTIVE_LIMIT) {
                        Log.w(TAG, "Memory hard fuse triggered: rss=${rssMb}MB > ${hardFuseMb}MB")
                        WatchAiStudioStateHolder.appendLog(
                            "🛑 连续 $FUSE_CONSECUTIVE_LIMIT 次超过硬熔断水位 (${hardFuseMb}MB)，正在自动安全重启服务"
                        )
                        consecutiveOverFuse.set(0)
                        updateNotification("触发内存熔断，正在重启...", isRunning = false)
                        startCoreInternal(reason = "内存熔断自愈")
                        return@launch
                    }
                } else {
                    consecutiveOverFuse.set(0)
                }

                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun handleUnexpectedExit(exitCode: Int) {
        monitorJob?.cancel()
        monitorJob = null
        consecutiveOverFuse.set(0)

        val settings = settingsRepo.getSettings()
        val listenAddr = "127.0.0.1:${settings.listenPort}"
        val now = SystemClock.elapsedRealtime()

        // 稳定运行超过 2 分钟则重置崩溃计数
        if (now - lastCrashRestartAtMs > CRASH_WINDOW_RESET_MS) {
            crashRestartCount.set(0)
        }

        if (settings.autoRestartOnCrash && crashRestartCount.get() < MAX_AUTO_CRASH_RESTARTS) {
            val attempt = crashRestartCount.incrementAndGet()
            lastCrashRestartAtMs = now
            val msg = "内核意外退出 ($exitCode)，2秒后自动重启 ($attempt/$MAX_AUTO_CRASH_RESTARTS)"
            Log.w(TAG, msg)
            WatchAiStudioStateHolder.appendLog(msg)
            WatchAiStudioStateHolder.setStarting(listenAddr, settingsRepo.getAccountCount())
            updateNotification("异常退出，正在重连...", isRunning = false)
            requestTileRefresh()
            scope.launch {
                delay(CRASH_RESTART_DELAY_MS)
                startCoreInternal(reason = "崩溃自动重启 #$attempt")
            }
            return
        }

        val errMsg = "内核意外退出 (code=$exitCode)"
        releaseWakeLock()
        WatchAiStudioStateHolder.setStopped(
            accountCount = settingsRepo.getAccountCount(),
            listenAddr = listenAddr,
            errorMessage = errMsg
        )
        updateNotification(errMsg, isRunning = false)
        requestTileRefresh()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopCoreInternal(stopSelfAfter: Boolean, errorMessage: String?) {
        lifecycleJob?.cancel()
        lifecycleJob = null
        monitorJob?.cancel()
        monitorJob = null
        consecutiveOverFuse.set(0)

        processManager.stop()
        releaseWakeLock()

        val settings = settingsRepo.getSettings()
        WatchAiStudioStateHolder.appendLog("服务已安全停止")
        WatchAiStudioStateHolder.setStopped(
            accountCount = settingsRepo.getAccountCount(),
            listenAddr = "127.0.0.1:${settings.listenPort}",
            errorMessage = errorMessage
        )
        requestTileRefresh()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (stopSelfAfter) {
            stopSelf()
        }
    }

    private fun buildNotification(contentText: String, isRunning: Boolean): Notification {
        val openIntent = Intent().apply {
            setClassName(packageName, "$packageName.MainActivity")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TileActionReceiver::class.java).apply {
            action = TileActionReceiver.ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getBroadcast(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isRunning) "WatchAIStudio 运行中" else "WatchAIStudio"
        val builder = NotificationCompat.Builder(this, WatchAiStudioApp.CHANNEL_SERVICE_STATUS)
            .setSmallIcon(R.drawable.ic_watchaistudio_tile)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPendingIntent)
            .addAction(0, "停止服务", stopPendingIntent)

        if (isRunning) {
            val snap = WatchAiStudioStateHolder.runtime.value
            val memPart = if (snap.rssMb > 0) "${snap.rssMb}MB" else "--"
            val ongoingStatus = Status.Builder()
                .addTemplate("AIStudio · #mem#")
                .addPart("mem", Status.TextPart(memPart))
                .build()
            val ongoingActivity = OngoingActivity.Builder(applicationContext, NOTIFICATION_ID, builder)
                .setStaticIcon(R.drawable.ic_watchaistudio_tile)
                .setTouchIntent(openPendingIntent)
                .setStatus(ongoingStatus)
                .build()
            ongoingActivity.apply(applicationContext)
        }

        return builder.build()
    }

    private fun updateNotification(contentText: String, isRunning: Boolean) {
        val notif = buildNotification(contentText, isRunning)
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, notif)
        }
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.getUpdater(this).requestUpdate(AiStudioTileService::class.java)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchAIStudio::DaemonKeepAlive").apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        lifecycleJob?.cancel()
        processManager.stop()
        releaseWakeLock()
        val settings = settingsRepo.getSettings()
        WatchAiStudioStateHolder.setStopped(
            accountCount = settingsRepo.getAccountCount(),
            listenAddr = "127.0.0.1:${settings.listenPort}"
        )
        requestTileRefresh()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "AiStudioFgService"
        const val NOTIFICATION_ID = 2048
        const val POLL_INTERVAL_MS = 4000L
        const val FUSE_CONSECUTIVE_LIMIT = 3
        private const val MAX_AUTO_CRASH_RESTARTS = 3
        private const val CRASH_RESTART_DELAY_MS = 2000L
        private const val CRASH_WINDOW_RESET_MS = 2 * 60 * 1000L
        private const val AUTO_WAKE_COOLDOWN_MS = 15_000L

        const val ACTION_START = "com.yansheng.watchaistudio.service.START"
        const val ACTION_STOP = "com.yansheng.watchaistudio.service.STOP"
        const val ACTION_RESTART = "com.yansheng.watchaistudio.service.RESTART"

        fun startService(context: Context) {
            val intent = Intent(context, AiStudioForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, AiStudioForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, AiStudioForegroundService::class.java)) }
            }
        }

        fun restartService(context: Context) {
            val intent = Intent(context, AiStudioForegroundService::class.java).apply {
                action = ACTION_RESTART
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
