package com.yansheng.watchaistudio.data

import kotlinx.serialization.Serializable

/**
 * 面向手表 ~300MB 内存预算的三档运行策略。
 *
 * @property displayName 中文展示名称
 * @property summary 简短说明
 * @property goMemLimitMb Go 运行时软内存上限（注入 GOMEMLIMIT，单位 MiB）
 * @property waaHeapMb SpiderMonkey WAA 堆上限（注入 WAA_HEAP_MB，单位 MB）
 * @property cleanupGoHeapMb 触发内存清理的 Go 堆阈值（注入 CLEANUP_GO_HEAP_MB，单位 MB）
 * @property cleanupHighMb 触发空闲回收的高水位（注入 CLEANUP_MEMORY_HIGH_MB，单位 MB）
 * @property cleanupCriticalMb 触发强回收的危急水位（注入 CLEANUP_MEMORY_CRITICAL_MB，单位 MB）
 * @property hardFuseMb 前台守护服务硬熔断水位（连续 3 次超标则自动安全重启，单位 MB）
 */
@Serializable
enum class MemoryProfile(
    val displayName: String,
    val summary: String,
    val goMemLimitMb: Int,
    val waaHeapMb: Int,
    val cleanupGoHeapMb: Int,
    val cleanupHighMb: Int,
    val cleanupCriticalMb: Int,
    val hardFuseMb: Int
) {
    ECO(
        displayName = "省电",
        summary = "Go 64M · WAA 64M · 熔断 240M",
        goMemLimitMb = 64,
        waaHeapMb = 64,
        cleanupGoHeapMb = 48,
        cleanupHighMb = 160,
        cleanupCriticalMb = 200,
        hardFuseMb = 240
    ),
    BALANCED(
        displayName = "均衡",
        summary = "Go 80M · WAA 96M · 熔断 280M",
        goMemLimitMb = 80,
        waaHeapMb = 96,
        cleanupGoHeapMb = 64,
        cleanupHighMb = 200,
        cleanupCriticalMb = 250,
        hardFuseMb = 280
    ),
    PERFORMANCE(
        displayName = "宽松",
        summary = "Go 96M · WAA 128M · 熔断 295M",
        goMemLimitMb = 96,
        waaHeapMb = 128,
        cleanupGoHeapMb = 80,
        cleanupHighMb = 240,
        cleanupCriticalMb = 275,
        hardFuseMb = 295
    )
}

/**
 * 持久化应用配置。
 */
@Serializable
data class AppSettings(
    val disclaimerAccepted: Boolean = false,
    val listenPort: Int = DEFAULT_LISTEN_PORT,
    val proxyEnabled: Boolean = true,
    val proxyUrl: String = DEFAULT_PROXY_URL,
    val apiKey: String = "",
    val memoryProfile: MemoryProfile = MemoryProfile.BALANCED,
    val autoRestartOnCrash: Boolean = false
) {
    companion object {
        const val DEFAULT_LISTEN_PORT = 2048
        const val DEFAULT_PROXY_URL = "http://127.0.0.1:7890"
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
    }
}

/**
 * 已导入的账户状态文件元数据（不包含凭据正文）。
 */
@Serializable
data class AccountItem(
    val id: String,
    val fileName: String,
    val sizeBytes: Long,
    val updatedAtMs: Long
)

/**
 * 本地 AIStudio2API 守护服务实时运行状态快照。
 */
data class ServiceRuntimeState(
    val isRunning: Boolean = false,
    val isStarting: Boolean = false,
    val pid: Int = -1,
    val rssMb: Int = 0,
    val peakRssMb: Int = 0,
    val healthy: Boolean = false,
    val generationState: String = "STOPPED",
    val modelCount: Int = 0,
    val models: List<String> = emptyList(),
    val accountCount: Int = 0,
    val listenAddr: String = "",
    val errorMessage: String? = null,
    val uptimeSec: Long = 0L
)

/**
 * 单次本机 API 探活结果。
 */
data class ApiProbeResult(
    val healthy: Boolean,
    val generationState: String = "STOPPED",
    val modelCount: Int = 0,
    val models: List<String> = emptyList(),
    val errorMessage: String? = null
)

/**
 * 局域网安全账户导入会话状态（不含二维码位图）。
 */
data class LanImportSession(
    val active: Boolean = false,
    val url: String = "",
    val pin: String = "",
    val expiresAtMs: Long = 0L,
    val remainingSec: Int = 0,
    val locked: Boolean = false,
    val failedAttempts: Int = 0
)
