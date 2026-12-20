package com.yansheng.watchaistudio.core

import android.content.Context
import android.system.Os
import android.util.Log
import com.yansheng.watchaistudio.data.AccountItem
import com.yansheng.watchaistudio.data.AppSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.URI
import java.util.UUID

/**
 * 应用设置与账户 JSON 文件仓库：
 * - auth/ 目录权限强制收紧为 0700，账户 .json 文件权限强制收紧为 0600；
 * - 严格校验文件名、防路径穿越（canonicalFile 边界校验）；
 * - 校验账户 JSON 内容必须是合法 JSON 对象且 UTF-8 体积 ≤ 2MB。
 */
class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 私有账户凭据目录（权限 0700）。 */
    val authDir: File = File(appContext.filesDir, "auth").also { dir ->
        if (!dir.exists()) {
            dir.mkdirs()
        }
        enforceDirectoryPermissions(dir)
    }

    @Synchronized
    fun getSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        val parsed = runCatching { json.decodeFromString<AppSettings>(raw) }
            .getOrDefault(AppSettings())
        val safePort = if (parsed.listenPort in AppSettings.MIN_PORT..AppSettings.MAX_PORT) {
            parsed.listenPort
        } else {
            AppSettings.DEFAULT_LISTEN_PORT
        }
        val safeProxy = if (parsed.proxyUrl.isBlank() || validateProxyUrl(parsed.proxyUrl).isSuccess) {
            parsed.proxyUrl.trim()
        } else {
            AppSettings.DEFAULT_PROXY_URL
        }
        return parsed.copy(listenPort = safePort, proxyUrl = safeProxy)
    }

    @Synchronized
    fun saveSettings(settings: AppSettings) {
        val normalized = settings.copy(
            proxyUrl = settings.proxyUrl.trim(),
            apiKey = settings.apiKey.trim()
        )
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(normalized)).apply()
    }

    @Synchronized
    fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        val updated = transform(getSettings())
        saveSettings(updated)
        return updated
    }

    /**
     * 列出 auth/ 目录下所有合规账户文件（按更新时间倒序）。
     */
    @Synchronized
    fun listAccounts(): List<AccountItem> {
        ensureAuthDir()
        val files = authDir.listFiles() ?: return emptyList()
        val canonicalRoot = runCatching { authDir.canonicalFile }.getOrNull() ?: return emptyList()
        return files
            .asSequence()
            .filter { it.isFile && isSafeFileName(it.name) }
            .filter { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull()
                canonical != null && canonical.parentFile == canonicalRoot
            }
            .map { file ->
                AccountItem(
                    id = file.name.removeSuffix(".json"),
                    fileName = file.name,
                    sizeBytes = file.length(),
                    updatedAtMs = file.lastModified()
                )
            }
            .sortedByDescending { it.updatedAtMs }
            .toList()
    }

    @Synchronized
    fun getAccountCount(): Int = listAccounts().size

    /**
     * 校验并原子保存账户 JSON 文件至 auth/（0600 权限）。
     */
    @Synchronized
    fun importAccount(rawFileName: String?, rawContent: String): Result<AccountItem> {
        return runCatching {
            ensureAuthDir()
            val fileName = normalizeOrValidateFileName(rawFileName)
            val contentBytes = rawContent.toByteArray(Charsets.UTF_8)
            require(rawContent.isNotBlank()) { "账户 JSON 内容不能为空" }
            require(contentBytes.size <= MAX_ACCOUNT_FILE_BYTES) {
                "账户文件过大（上限 2MB）"
            }

            val element = runCatching { json.parseToJsonElement(rawContent) }
                .getOrElse { throw IllegalArgumentException("不是合法的 JSON 格式: ${it.message}") }
            require(element is JsonObject) { "账户文件根节点必须是 JSON 对象（{ ... }）" }

            val target = resolveSafeAccountFile(fileName)
            val tmpFile = File(authDir, ".tmp_${UUID.randomUUID()}.tmp")
            try {
                tmpFile.outputStream().use { out ->
                    out.write(contentBytes)
                    out.flush()
                }
                enforceFilePermissions(tmpFile)
                if (!tmpFile.renameTo(target)) {
                    // 部分文件系统不支持直接覆盖 renameTo，先删除旧文件再重命名
                    if (target.exists()) {
                        target.delete()
                    }
                    check(tmpFile.renameTo(target)) { "保存账户文件失败" }
                }
                enforceFilePermissions(target)
            } finally {
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }

            AccountItem(
                id = target.name.removeSuffix(".json"),
                fileName = target.name,
                sizeBytes = target.length(),
                updatedAtMs = target.lastModified()
            )
        }
    }

    /**
     * 根据账户 ID（不含 .json）或完整文件名安全删除账户文件。
     */
    @Synchronized
    fun deleteAccount(idOrFileName: String): Boolean {
        return runCatching {
            ensureAuthDir()
            val fileName = if (idOrFileName.endsWith(".json", ignoreCase = false)) {
                idOrFileName
            } else {
                "$idOrFileName.json"
            }
            val target = resolveSafeAccountFile(fileName)
            if (target.exists() && target.isFile) {
                target.delete()
            } else {
                false
            }
        }.getOrDefault(false)
    }

    /**
     * 清理 auth/ 目录中可能因意外断电残留的临时文件。
     */
    @Synchronized
    fun cleanupTempFiles() {
        runCatching {
            ensureAuthDir()
            val files = authDir.listFiles() ?: return
            for (file in files) {
                if (file.isFile && file.name.startsWith(".tmp_") && file.name.endsWith(".tmp")) {
                    file.delete()
                }
            }
        }.onFailure {
            Log.w(TAG, "Failed cleaning temp files in authDir", it)
        }
    }

    fun validateListenPort(port: Int): Result<Int> = runCatching {
        require(port in AppSettings.MIN_PORT..AppSettings.MAX_PORT) {
            "监听端口必须在 ${AppSettings.MIN_PORT}..${AppSettings.MAX_PORT} 之间"
        }
        port
    }

    fun validateProxyUrl(rawUrl: String): Result<String> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "代理地址不能为空" }
        require(trimmed.none { it == '\r' || it == '\n' || it.isWhitespace() }) {
            "代理地址不能包含换行或空白字符"
        }
        val lower = trimmed.lowercase()
        val validScheme = lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("socks5://")
        require(validScheme) { "代理协议仅支持 http://、https:// 或 socks5://" }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("代理地址格式无效")
        require(!uri.host.isNullOrBlank()) { "代理地址缺少主机名" }
        trimmed
    }

    fun validateFileName(rawName: String): Result<String> = runCatching {
        require(isSafeFileName(rawName)) {
            "文件名仅允许 [a-zA-Z0-9._-]，禁止 .. 或路径分隔符，且必须以 .json 结尾"
        }
        rawName
    }

    private fun normalizeOrValidateFileName(rawFileName: String?): String {
        val trimmed = rawFileName?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return "account-${System.currentTimeMillis()}.json"
        }
        val withExt = if (trimmed.endsWith(".json", ignoreCase = false)) {
            trimmed
        } else {
            "$trimmed.json"
        }
        return validateFileName(withExt).getOrThrow()
    }

    private fun isSafeFileName(name: String): Boolean {
        if (name.isEmpty() || name.length > MAX_FILE_NAME_LENGTH) return false
        if (name.startsWith('.')) return false
        if (name.contains("..")) return false
        if (name.contains('/') || name.contains('\\')) return false
        if (!name.endsWith(".json", ignoreCase = false)) return false
        if (name == ".json") return false
        return SAFE_FILENAME_REGEX.matches(name)
    }

    private fun resolveSafeAccountFile(fileName: String): File {
        require(isSafeFileName(fileName)) { "非法账户文件名: $fileName" }
        val canonicalRoot = authDir.canonicalFile
        val candidate = File(canonicalRoot, fileName)
        val canonicalTarget = candidate.canonicalFile
        require(canonicalTarget.parentFile == canonicalRoot) {
            "检测到非法路径穿越，已拒绝访问"
        }
        return canonicalTarget
    }

    private fun ensureAuthDir() {
        if (!authDir.exists()) {
            authDir.mkdirs()
        }
        enforceDirectoryPermissions(authDir)
    }

    private fun enforceDirectoryPermissions(dir: File) {
        val ok = runCatching {
            Os.chmod(dir.absolutePath, MODE_DIR_0700)
            true
        }.getOrDefault(false)
        if (!ok) {
            dir.setReadable(false, false)
            dir.setWritable(false, false)
            dir.setExecutable(false, false)
            dir.setReadable(true, true)
            dir.setWritable(true, true)
            dir.setExecutable(true, true)
        }
    }

    private fun enforceFilePermissions(file: File) {
        val ok = runCatching {
            Os.chmod(file.absolutePath, MODE_FILE_0600)
            true
        }.getOrDefault(false)
        if (!ok) {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    companion object {
        private const val TAG = "SettingsRepository"
        private const val PREFS_NAME = "watchaistudio_prefs"
        private const val KEY_SETTINGS = "app_settings_v1"
        private const val MAX_FILE_NAME_LENGTH = 120
        const val MAX_ACCOUNT_FILE_BYTES = 2 * 1024 * 1024
        private const val MODE_DIR_0700 = 0b111_000_000
        private const val MODE_FILE_0600 = 0b110_000_000
        private val SAFE_FILENAME_REGEX = Regex("^[a-zA-Z0-9._-]+\\.json$")
    }
}
