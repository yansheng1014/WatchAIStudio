package com.yansheng.watchaistudio.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.yansheng.watchaistudio.core.SettingsRepository
import com.yansheng.watchaistudio.core.WatchAiStudioStateHolder

/**
 * 开机/关机状态自检与临时文件清理接收器（仅响应系统白名单广播）。
 */
class BootCleanupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_SHUTDOWN
        ) {
            return
        }
        Log.i("BootCleanupReceiver", "Received $action, cleaning temporary auth files...")
        runCatching {
            val repo = SettingsRepository(context)
            repo.cleanupTempFiles()
            val settings = repo.getSettings()
            WatchAiStudioStateHolder.setStopped(
                accountCount = repo.getAccountCount(),
                listenAddr = "127.0.0.1:${settings.listenPort}"
            )
        }.onFailure {
            Log.w("BootCleanupReceiver", "Cleanup skipped: ${it.message}")
        }
    }
}
