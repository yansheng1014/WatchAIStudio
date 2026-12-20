package com.yansheng.watchaistudio.core

import com.yansheng.watchaistudio.data.ServiceRuntimeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 全局运行时状态中心：同步前台守护服务、Wear Compose UI 与表盘 Tile 磁贴。
 */
object WatchAiStudioStateHolder {

    private const val MAX_LOG_LINES = AiStudioProcessManager.MAX_LOG_LINES

    private val _runtime = MutableStateFlow(ServiceRuntimeState())
    val runtime: StateFlow<ServiceRuntimeState> = _runtime.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    fun setStarting(listenAddr: String, accountCount: Int) {
        _runtime.update {
            it.copy(
                isRunning = false,
                isStarting = true,
                pid = -1,
                rssMb = 0,
                peakRssMb = 0,
                healthy = false,
                generationState = "STARTING",
                modelCount = 0,
                models = emptyList(),
                accountCount = accountCount,
                listenAddr = listenAddr,
                errorMessage = null,
                uptimeSec = 0L
            )
        }
    }

    fun setRunning(pid: Int, listenAddr: String, accountCount: Int) {
        _runtime.update {
            it.copy(
                isRunning = true,
                isStarting = false,
                pid = pid,
                listenAddr = listenAddr,
                accountCount = accountCount,
                errorMessage = null
            )
        }
    }

    fun updatePoll(
        pid: Int,
        rssMb: Int,
        healthy: Boolean,
        generationState: String,
        models: List<String>,
        accountCount: Int,
        uptimeSec: Long,
        errorMessage: String? = null
    ) {
        _runtime.update { old ->
            val newPeak = maxOf(old.peakRssMb, rssMb)
            old.copy(
                pid = pid,
                rssMb = rssMb,
                peakRssMb = newPeak,
                healthy = healthy,
                generationState = generationState,
                modelCount = models.size,
                models = models,
                accountCount = accountCount,
                uptimeSec = uptimeSec,
                errorMessage = errorMessage
            )
        }
    }

    fun setAccountCount(count: Int) {
        _runtime.update { it.copy(accountCount = count) }
    }

    fun setListenAddr(addr: String) {
        _runtime.update { it.copy(listenAddr = addr) }
    }

    fun setStopped(accountCount: Int, listenAddr: String, errorMessage: String? = null) {
        _runtime.update { old ->
            old.copy(
                isRunning = false,
                isStarting = false,
                pid = -1,
                rssMb = 0,
                healthy = false,
                generationState = "STOPPED",
                modelCount = 0,
                models = emptyList(),
                accountCount = accountCount,
                listenAddr = listenAddr,
                errorMessage = errorMessage,
                uptimeSec = 0L
            )
        }
    }

    fun appendLog(line: String) {
        _logs.update { current ->
            if (current.size >= MAX_LOG_LINES) {
                current.drop(current.size - MAX_LOG_LINES + 1) + line
            } else {
                current + line
            }
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }
}
