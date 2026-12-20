package com.yansheng.watchaistudio.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.yansheng.watchaistudio.core.WatchAiStudioStateHolder

/**
 * 磁贴与常驻通知快捷按钮广播接收器。
 */
class TileActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_TOGGLE_SERVICE -> {
                val state = WatchAiStudioStateHolder.runtime.value
                if (state.isRunning || state.isStarting) {
                    AiStudioForegroundService.stopService(context)
                } else {
                    AiStudioForegroundService.startService(context)
                }
            }
            ACTION_STOP_SERVICE -> {
                AiStudioForegroundService.stopService(context)
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE_SERVICE = "com.yansheng.watchaistudio.action.TOGGLE_SERVICE"
        const val ACTION_STOP_SERVICE = "com.yansheng.watchaistudio.action.STOP_SERVICE"
    }
}
