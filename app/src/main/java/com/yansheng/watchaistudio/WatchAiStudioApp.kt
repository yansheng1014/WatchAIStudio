package com.yansheng.watchaistudio

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.yansheng.watchaistudio.core.SettingsRepository
import com.yansheng.watchaistudio.core.WatchAiStudioStateHolder

/**
 * WatchAIStudio Application 入口：初始化仓库、通知渠道并同步初始状态。
 */
class WatchAiStudioApp : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        settingsRepository.cleanupTempFiles()
        createNotificationChannel()

        val settings = settingsRepository.getSettings()
        WatchAiStudioStateHolder.setStopped(
            accountCount = settingsRepository.getAccountCount(),
            listenAddr = "127.0.0.1:${settings.listenPort}"
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_SERVICE_STATUS,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_SERVICE_STATUS = "watchaistudio_service_status"
    }
}
