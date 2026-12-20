package com.yansheng.watchaistudio.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yansheng.watchaistudio.WatchAiStudioApp
import com.yansheng.watchaistudio.core.AiStudioApiClient
import com.yansheng.watchaistudio.core.WatchAiStudioStateHolder
import com.yansheng.watchaistudio.data.AccountItem
import com.yansheng.watchaistudio.data.AppSettings
import com.yansheng.watchaistudio.data.LanImportSession
import com.yansheng.watchaistudio.data.MemoryProfile
import com.yansheng.watchaistudio.data.ServiceRuntimeState
import com.yansheng.watchaistudio.service.AccountImportServer
import com.yansheng.watchaistudio.service.AiStudioForegroundService
import com.yansheng.watchaistudio.service.QrCodeGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * WatchAIStudio UI 业务协调层：
 * 统一向 Wear Compose UI 暴露运行状态、日志、配置、账户列表与局域网安全导入状态。
 */
class WatchAiStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as WatchAiStudioApp
    private val settingsRepo = app.settingsRepository

    /** 本地守护服务实时运行状态（与前台服务、Tile 实时同步）。 */
    val runtime: StateFlow<ServiceRuntimeState> = WatchAiStudioStateHolder.runtime

    /** 脱敏后的内核运行日志（环形队列，最多 200 行）。 */
    val logs: StateFlow<List<String>> = WatchAiStudioStateHolder.logs

    private val _settings = MutableStateFlow(settingsRepo.getSettings())
    /** 持久化应用配置。 */
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _accounts = MutableStateFlow(settingsRepo.listAccounts())
    /** 已导入的账户 `.json` 元数据列表。 */
    val accounts: StateFlow<List<AccountItem>> = _accounts.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    /** 一次性提示消息；UI 展示后需调用 [consumeToast] 清空。 */
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _isProbing = MutableStateFlow(false)
    /** 是否正在手动探测本机 API 健康状态。 */
    val isProbing: StateFlow<Boolean> = _isProbing.asStateFlow()

    private val _lanImportSession = MutableStateFlow(LanImportSession())
    /** 局域网安全导入会话状态（URL、4 位 PIN、剩余秒数、锁定状态）。 */
    val lanImportSession: StateFlow<LanImportSession> = _lanImportSession.asStateFlow()

    private val _lanQrBitmap = MutableStateFlow<Bitmap?>(null)
    /** 局域网导入地址对应的二维码位图（未开启时为 null）。 */
    val lanQrBitmap: StateFlow<Bitmap?> = _lanQrBitmap.asStateFlow()

    private var importServer: AccountImportServer? = null
    private var importCountdownJob: Job? = null

    /**
     * 刷新本地设置与账户列表，并同步数量与地址到全局状态中心。
     */
    fun refreshLocalState() {
        val currentSettings = settingsRepo.getSettings()
        val list = settingsRepo.listAccounts()
        _settings.value = currentSettings
        _accounts.value = list
        WatchAiStudioStateHolder.setAccountCount(list.size)
        if (!runtime.value.isRunning && !runtime.value.isStarting) {
            WatchAiStudioStateHolder.setListenAddr("127.0.0.1:${currentSettings.listenPort}")
        }
    }

    /**
     * 清空当前待展示的提示消息。
     */
    fun consumeToast() {
        _toastMessage.value = null
    }

    /**
     * 确认并持久化免责声明同意状态。
     */
    fun acceptDisclaimer() {
        updateSettingsInternal { it.copy(disclaimerAccepted = true) }
    }

    /**
     * 启动本地 AIStudio2API 前台守护服务。
     */
    fun startService() {
        AiStudioForegroundService.startService(app)
    }

    /**
     * 安全停止本地 AIStudio2API 前台守护服务。
     */
    fun stopService() {
        AiStudioForegroundService.stopService(app)
    }

    /**
     * 重启本地 AIStudio2API 前台守护服务（应用最新设置/账户变更）。
     */
    fun restartService() {
        AiStudioForegroundService.restartService(app)
    }

    /**
     * 一键切换服务启停状态。
     */
    fun toggleService() {
        val state = runtime.value
        if (state.isRunning || state.isStarting) {
            stopService()
        } else {
            startService()
        }
    }

    /**
     * 手动执行一次本机 `/api/status` 与 `/v1/models` 探活。
     */
    fun probeHealthNow() {
        if (_isProbing.value) return
        _isProbing.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cfg = _settings.value
                val result = AiStudioApiClient.probe(cfg.listenPort, cfg.apiKey)
                val snap = runtime.value
                WatchAiStudioStateHolder.updatePoll(
                    pid = snap.pid,
                    rssMb = snap.rssMb,
                    healthy = result.healthy,
                    generationState = result.generationState,
                    models = result.models,
                    accountCount = settingsRepo.getAccountCount(),
                    uptimeSec = snap.uptimeSec,
                    errorMessage = result.errorMessage
                )
                _toastMessage.value = if (result.healthy) {
                    "已就绪 · ${result.modelCount} 个模型"
                } else {
                    result.errorMessage ?: "服务未就绪"
                }
            } finally {
                _isProbing.value = false
            }
        }
    }

    /**
     * 复制文本到系统剪贴板并给出简短提示（用于长按复制 API 地址或模型 ID）。
     */
    fun copyToClipboard(label: String, text: String, toast: String = "已复制") {
        val cm = getApplication<Application>().getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
            _toastMessage.value = toast
        }
    }

    /**
     * 清空内存中的脱敏日志缓冲。
     */
    fun clearLogs() {
        WatchAiStudioStateHolder.clearLogs()
        _toastMessage.value = "日志已清空"
    }

    /**
     * 更新监听端口（仅允许 1024..65535，绑定地址固定为 127.0.0.1）。
     */
    fun setListenPort(port: Int): Boolean {
        val valid = settingsRepo.validateListenPort(port)
        if (valid.isFailure) {
            _toastMessage.value = valid.exceptionOrNull()?.message ?: "端口无效"
            return false
        }
        updateSettingsInternal { it.copy(listenPort = port) }
        if (runtime.value.isRunning) {
            restartService()
            _toastMessage.value = "端口已改为 $port，正在重启"
        } else {
            WatchAiStudioStateHolder.setListenAddr("127.0.0.1:$port")
            _toastMessage.value = "端口已更新为 $port"
        }
        return true
    }

    /**
     * 开关上游代理。
     */
    fun setProxyEnabled(enabled: Boolean) {
        updateSettingsInternal { it.copy(proxyEnabled = enabled) }
        if (runtime.value.isRunning) {
            restartService()
            _toastMessage.value = if (enabled) "已开启代理，正在重启" else "已切为直连，正在重启"
        }
    }

    /**
     * 更新上游代理地址（仅允许 http://、https:// 或 socks5://）。
     */
    fun setProxyUrl(url: String): Boolean {
        val valid = settingsRepo.validateProxyUrl(url)
        if (valid.isFailure) {
            _toastMessage.value = valid.exceptionOrNull()?.message ?: "代理地址无效"
            return false
        }
        updateSettingsInternal { it.copy(proxyUrl = valid.getOrThrow()) }
        if (runtime.value.isRunning) {
            restartService()
            _toastMessage.value = "代理已更新，正在重启"
        } else {
            _toastMessage.value = "代理已更新"
        }
        return true
    }

    /**
     * 更新本地 API 访问密钥（对应 `PROXY_API_KEY`，留空表示不启用）。
     */
    fun setApiKey(apiKey: String) {
        updateSettingsInternal { it.copy(apiKey = apiKey.trim()) }
        if (runtime.value.isRunning) {
            restartService()
            _toastMessage.value = if (apiKey.isBlank()) "已关闭密钥鉴权，正在重启" else "密钥已更新，正在重启"
        } else {
            _toastMessage.value = if (apiKey.isBlank()) "已清除密钥" else "密钥已保存"
        }
    }

    /**
     * 生成高强度随机本地 API Key（sk-watch-...）。
     */
    fun generateRandomApiKey() {
        val bytes = ByteArray(12)
        java.security.SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        setApiKey("sk-watch-$hex")
    }

    /**
     * 清除本地 API Key（关闭鉴权）。
     */
    fun clearApiKey() {
        setApiKey("")
    }

    /**
     * 切换手表内存优化档位（省电 / 均衡 / 宽松）。
     */
    fun setMemoryProfile(profile: MemoryProfile) {
        updateSettingsInternal { it.copy(memoryProfile = profile) }
        if (runtime.value.isRunning) {
            restartService()
            _toastMessage.value = "已切为${profile.displayName}档，正在重启"
        } else {
            _toastMessage.value = "已切为${profile.displayName}档"
        }
    }

    /**
     * 设置内核意外退出时是否自动重启。
     */
    fun setAutoRestartOnCrash(enabled: Boolean) {
        updateSettingsInternal { it.copy(autoRestartOnCrash = enabled) }
    }

    /**
     * 直接校验并导入一个账户 JSON。
     */
    fun importAccountJson(fileName: String?, jsonContent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = settingsRepo.importAccount(fileName, jsonContent)
            if (res.isSuccess) {
                val item = res.getOrThrow()
                refreshLocalState()
                if (runtime.value.isRunning) {
                    restartService()
                    _toastMessage.value = "已导入 ${item.fileName}，正在重载"
                } else {
                    _toastMessage.value = "已导入 ${item.fileName}"
                }
            } else {
                _toastMessage.value = res.exceptionOrNull()?.message ?: "账户导入失败"
            }
        }
    }

    /**
     * 根据账户 ID 或文件名删除已保存的账户凭据。
     */
    fun deleteAccount(idOrFileName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = settingsRepo.deleteAccount(idOrFileName)
            refreshLocalState()
            if (ok && runtime.value.isRunning) {
                restartService()
                _toastMessage.value = "已删除账户，正在重载"
            } else {
                _toastMessage.value = if (ok) "已删除账户" else "未找到对应账户文件"
            }
        }
    }

    /**
     * 启动临时局域网安全账户导入服务（端口 8089，生成新 4 位 PIN，5 分钟无操作自动停止）。
     */
    fun startLanImportServer() {
        stopLanImportServer()
        val ip = AccountImportServer.getLocalIpAddress()
        if (ip == null) {
            _toastMessage.value = "请先让手表连接 Wi-Fi"
            return
        }
        val url = "http://$ip:${AccountImportServer.DEFAULT_PORT}"
        val server = AccountImportServer(
            settingsRepo = settingsRepo,
            port = AccountImportServer.DEFAULT_PORT,
            onImported = { item ->
                viewModelScope.launch {
                    refreshLocalState()
                    if (runtime.value.isRunning) {
                        restartService()
                        _toastMessage.value = "已导入 ${item.fileName}，正在重载"
                    } else {
                        _toastMessage.value = "已导入 ${item.fileName}"
                    }
                }
            },
            onFailureAttempt = { attempts ->
                _lanImportSession.update { it.copy(failedAttempts = attempts) }
            },
            onLockout = {
                _lanImportSession.update {
                    it.copy(locked = true, failedAttempts = AccountImportServer.MAX_PIN_ATTEMPTS)
                }
                _toastMessage.value = "PIN 错误次数过多，导入服务已锁定"
            },
            onExpired = {
                viewModelScope.launch {
                    clearLanImportState()
                    _toastMessage.value = "导入服务已超时自动关闭"
                }
            }
        )

        runCatching {
            server.start()
            importServer = server
            _lanQrBitmap.value = QrCodeGenerator.generate(url, 220)
            _lanImportSession.value = LanImportSession(
                active = true,
                url = url,
                pin = server.pin,
                expiresAtMs = server.getExpiresAtMs(),
                remainingSec = server.getRemainingSeconds(),
                locked = false,
                failedAttempts = 0
            )
            startImportCountdown(server)
        }.onFailure {
            runCatching { server.stop() }
            clearLanImportState()
            _toastMessage.value = "局域网服务启动失败: ${it.message}"
        }
    }

    /**
     * 重新启动导入服务以生成全新的 4 位随机 PIN 并解除锁定。
     */
    fun regenerateLanImportPin() {
        startLanImportServer()
    }

    /**
     * 手动停止局域网账户导入服务并清除二维码与 PIN 状态。
     */
    fun stopLanImportServer() {
        importCountdownJob?.cancel()
        importCountdownJob = null
        runCatching { importServer?.stop() }
        importServer = null
        clearLanImportState()
    }

    private fun startImportCountdown(server: AccountImportServer) {
        importCountdownJob?.cancel()
        importCountdownJob = viewModelScope.launch {
            while (isActive && importServer === server) {
                val remain = server.getRemainingSeconds()
                _lanImportSession.update {
                    it.copy(
                        expiresAtMs = server.getExpiresAtMs(),
                        remainingSec = remain,
                        locked = server.isLocked(),
                        failedAttempts = server.getFailedAttempts()
                    )
                }
                if (remain <= 0) {
                    stopLanImportServer()
                    break
                }
                delay(1000L)
            }
        }
    }

    private fun clearLanImportState() {
        _lanImportSession.value = LanImportSession()
        _lanQrBitmap.value = null
    }

    private fun updateSettingsInternal(transform: (AppSettings) -> AppSettings) {
        val updated = settingsRepo.updateSettings(transform)
        _settings.value = updated
    }

    override fun onCleared() {
        stopLanImportServer()
        super.onCleared()
    }
}
