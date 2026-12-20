package com.yansheng.watchaistudio.core

import android.content.Context
import android.system.Os
import android.util.Log
import com.yansheng.watchaistudio.data.AccountItem
import com.yansheng.watchaistudio.data.AppSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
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
     * 列出 auth/ 目录下所有合规账户（按更新时间倒序）。
     * 原生目录格式：auth/<账户ID>/storage-state.json；若检测到旧版平铺 auth/<ID>.json 会自动迁移。
     */
    @Synchronized
    fun listAccounts(): List<AccountItem> {
        ensureAuthDir()
        migrateLegacyFlatAccounts()
        val entries = authDir.listFiles() ?: return emptyList()
        val canonicalRoot = runCatching { authDir.canonicalFile }.getOrNull() ?: return emptyList()
        return entries
            .asSequence()
            .filter { it.isDirectory && isSafeAccountId(it.name) }
            .mapNotNull { dir ->
                val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return@mapNotNull null
                if (canonicalDir.parentFile != canonicalRoot) return@mapNotNull null
                val stateFile = File(canonicalDir, STORAGE_STATE_FILE)
                if (!stateFile.isFile) return@mapNotNull null
                val displayNote = readAccountNote(File(canonicalDir, ACCOUNT_CONFIG_FILE))
                AccountItem(
                    id = dir.name,
                    fileName = if (displayNote.isNotBlank()) displayNote else dir.name,
                    sizeBytes = stateFile.length(),
                    updatedAtMs = stateFile.lastModified()
                )
            }
            .sortedByDescending { it.updatedAtMs }
            .toList()
    }

    @Synchronized
    fun getAccountCount(): Int = listAccounts().size

    /**
     * 校验、自动归一化并原子保存账户至 auth/<邮箱ID>/storage-state.json（目录 0700，文件 0600）。
     * 兼容 4 种导入格式：StorageState 对象、Cookie 数组、Netscape cookies.txt、原始 Cookie 头。
     */
    @Synchronized
    fun importAccount(rawFileName: String?, rawContent: String): Result<AccountItem> {
        return runCatching {
            ensureAuthDir()
            val displayNote = rawFileName?.trim()?.let { stripKnownExtension(it).trim() }.orEmpty()
            val accountId = normalizeToValidEmailId(displayNote)
            val rawBytes = rawContent.toByteArray(Charsets.UTF_8)
            require(rawContent.isNotBlank()) { "账户内容不能为空" }
            require(rawBytes.size <= MAX_ACCOUNT_FILE_BYTES) {
                "账户文件过大（上限 2MB）"
            }

            val normalizedJson = normalizeAccountPayloadToStorageState(rawContent)
            val contentBytes = normalizedJson.toByteArray(Charsets.UTF_8)
            require(contentBytes.size <= MAX_ACCOUNT_FILE_BYTES) {
                "转换后的账户文件过大（上限 2MB）"
            }

            val accountDir = resolveSafeAccountDir(accountId)
            if (!accountDir.exists()) {
                check(accountDir.mkdirs()) { "创建账户目录失败" }
            }
            enforceDirectoryPermissions(accountDir)

            val target = File(accountDir, STORAGE_STATE_FILE)
            val tmpFile = File(accountDir, ".tmp_${UUID.randomUUID()}.tmp")
            try {
                tmpFile.outputStream().use { out ->
                    out.write(contentBytes)
                    out.flush()
                }
                enforceFilePermissions(tmpFile)
                if (!tmpFile.renameTo(target)) {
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

            // 同步写出符合 AIStudio2API AccountConfig.Validate() 规范的 account.json
            val accountCfgFile = File(accountDir, ACCOUNT_CONFIG_FILE)
            writeValidAccountConfig(
                cfgFile = accountCfgFile,
                emailId = accountId,
                displayNote = displayNote
            )

            AccountItem(
                id = accountId,
                fileName = if (displayNote.isNotBlank()) displayNote else accountId,
                sizeBytes = target.length(),
                updatedAtMs = target.lastModified()
            )
        }
    }

    private data class NormalizedCookie(
        val name: String,
        val value: String,
        val domain: String,
        val path: String,
        val expires: Double,
        val httpOnly: Boolean,
        val secure: Boolean,
        val sameSite: String
    )

    private fun normalizeAccountPayloadToStorageState(rawInput: String): String {
        val text = rawInput.removePrefix("\uFEFF").trim()
        require(text.isNotEmpty()) { "账户内容不能为空" }

        var origins: JsonArray = JsonArray(emptyList())
        val rawCookies: List<NormalizedCookie> = when {
            text.startsWith("{") -> {
                val root = runCatching { json.parseToJsonElement(text) }
                    .getOrElse { throw IllegalArgumentException("JSON 格式无效: ${it.message}") }
                val obj = root as? JsonObject
                    ?: throw IllegalArgumentException("JSON 对象格式无效")
                val cookiesElem = obj["cookies"] as? JsonArray
                    ?: throw IllegalArgumentException("JSON 对象缺少 cookies 数组字段")
                val originsElem = obj["origins"] as? JsonArray
                if (originsElem != null) {
                    origins = originsElem
                }
                parseCookieJsonArray(cookiesElem)
            }
            text.startsWith("[") -> {
                val root = runCatching { json.parseToJsonElement(text) }
                    .getOrElse { throw IllegalArgumentException("Cookie JSON 数组格式无效: ${it.message}") }
                val arr = root as? JsonArray
                    ?: throw IllegalArgumentException("Cookie JSON 数组格式无效")
                parseCookieJsonArray(arr)
            }
            text.contains('\t') -> parseNetscapeCookies(text)
            else -> parseCookieHeader(text)
        }

        val deduped = LinkedHashMap<Triple<String, String, String>, NormalizedCookie>()
        for (c in rawCookies) {
            deduped[Triple(c.domain.lowercase(), c.path, c.name)] = c
        }
        val finalCookies = deduped.values.toList()
        require(finalCookies.isNotEmpty()) {
            "未解析到有效的 Google Cookie（请确认包含 .google.com 域 Cookie）"
        }

        val names = finalCookies.map { it.name }.toSet()
        val hasAuthCookie = names.contains("__Secure-1PSID") ||
            names.contains("__Secure-3PSID") ||
            names.contains("SAPISID")
        require(hasAuthCookie) {
            "缺少登录态 Cookie（需包含 __Secure-1PSID / SAPISID 等），请在已登录 AI Studio 的浏览器中导出"
        }

        val stateObj = buildJsonObject {
            put("cookies", buildJsonArray {
                for (c in finalCookies) {
                    add(buildJsonObject {
                        put("name", c.name)
                        put("value", c.value)
                        put("domain", c.domain)
                        put("path", c.path)
                        put("expires", c.expires)
                        put("httpOnly", c.httpOnly)
                        put("secure", c.secure)
                        put("sameSite", c.sameSite)
                    })
                }
            })
            put("origins", origins)
        }
        return stateObj.toString()
    }

    private fun parseCookieJsonArray(array: JsonArray): List<NormalizedCookie> {
        val result = ArrayList<NormalizedCookie>(array.size)
        for (elem in array) {
            val obj = elem as? JsonObject ?: continue
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val value = (obj["value"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val domain = (obj["domain"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty() || value.isEmpty() || !isGoogleCookieDomain(domain)) continue
            if (hasNonEmptyPartitionKey(obj["partitionKey"])) continue

            val session = (obj["session"] as? JsonPrimitive)?.booleanOrNull ?: false
            val expiresVal = (obj["expires"] as? JsonPrimitive)?.doubleOrNull
            val expDateVal = (obj["expirationDate"] as? JsonPrimitive)?.doubleOrNull
            val expires = when {
                session -> -1.0
                expiresVal != null && expiresVal != 0.0 -> expiresVal
                expDateVal != null && expDateVal != 0.0 -> expDateVal
                else -> -1.0
            }
            val path = (obj["path"] as? JsonPrimitive)?.contentOrNull?.ifBlank { "/" } ?: "/"
            val httpOnly = (obj["httpOnly"] as? JsonPrimitive)?.booleanOrNull ?: false
            val secure = (obj["secure"] as? JsonPrimitive)?.booleanOrNull ?: false
            val rawSameSite = (obj["sameSite"] as? JsonPrimitive)?.contentOrNull
            result.add(
                NormalizedCookie(
                    name = name,
                    value = value,
                    domain = domain,
                    path = path,
                    expires = expires,
                    httpOnly = httpOnly,
                    secure = secure,
                    sameSite = normalizeSameSite(rawSameSite)
                )
            )
        }
        return result
    }

    private fun parseNetscapeCookies(text: String): List<NormalizedCookie> {
        val result = ArrayList<NormalizedCookie>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val httpOnly = line.startsWith("#HttpOnly_", ignoreCase = true)
            val effective = if (httpOnly) {
                line.substring("#HttpOnly_".length)
            } else if (line.startsWith("#")) {
                continue
            } else {
                line
            }
            val cols = effective.split('\t')
            if (cols.size < 7) continue
            val domain = cols[0].trim()
            val path = cols[2].trim().ifEmpty { "/" }
            val secure = cols[3].trim().equals("TRUE", ignoreCase = true)
            val expires = cols[4].trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: -1.0
            val name = cols[5].trim()
            val value = cols[6]
            if (name.isEmpty() || value.isEmpty() || !isGoogleCookieDomain(domain)) continue
            result.add(
                NormalizedCookie(
                    name = name,
                    value = value,
                    domain = domain,
                    path = path,
                    expires = expires,
                    httpOnly = httpOnly,
                    secure = secure,
                    sameSite = if (secure) "None" else "Lax"
                )
            )
        }
        return result
    }

    private fun parseCookieHeader(text: String): List<NormalizedCookie> {
        val cleaned = text
            .replace("\r", "")
            .replace("\n", "; ")
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .trim()
        val result = ArrayList<NormalizedCookie>()
        for (pair in cleaned.split(';')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val name = pair.substring(0, idx).trim()
            val value = pair.substring(idx + 1).trim()
            if (name.isEmpty() || value.isEmpty()) continue
            result.add(
                NormalizedCookie(
                    name = name,
                    value = value,
                    domain = ".google.com",
                    path = "/",
                    expires = -1.0,
                    httpOnly = name.startsWith("__Secure-") || name.endsWith("SID") || name == "NID",
                    secure = true,
                    sameSite = "Lax"
                )
            )
        }
        return result
    }

    private fun isGoogleCookieDomain(domain: String): Boolean {
        val clean = domain.trim().removePrefix(".").lowercase()
        return clean == "google.com" || clean.endsWith(".google.com")
    }

    private fun hasNonEmptyPartitionKey(elem: JsonElement?): Boolean {
        if (elem == null || elem is JsonNull) return false
        return when (elem) {
            is JsonPrimitive -> !elem.contentOrNull.isNullOrBlank()
            is JsonObject -> elem.isNotEmpty()
            is JsonArray -> elem.isNotEmpty()
        }
    }

    private fun normalizeSameSite(raw: String?): String {
        return when (raw?.trim()?.lowercase()) {
            "none", "no_restriction" -> "None"
            "strict" -> "Strict"
            else -> "Lax"
        }
    }

    /**
     * 根据账户 ID（或带 .json 后缀）安全递归删除整个账户目录。
     */
    @Synchronized
    fun deleteAccount(idOrFileName: String): Boolean {
        return runCatching {
            ensureAuthDir()
            val accountId = stripKnownExtension(idOrFileName.trim())
            val dir = resolveSafeAccountDir(accountId)
            if (dir.exists() && dir.isDirectory) {
                dir.deleteRecursively()
            } else {
                false
            }
        }.getOrDefault(false)
    }

    /**
     * 自动将旧版平铺的 auth/<id>.json 或非邮箱目录名 auth/<中文>/ 迁移为合规邮箱目录名，
     * 并自动修复缺少 label（邮箱）字段的 account.json。
     */
    private fun migrateLegacyFlatAccounts() {
        runCatching {
            val entries = authDir.listFiles() ?: return
            for (entry in entries) {
                if (entry.isFile && entry.name.endsWith(".json", ignoreCase = true)) {
                    val rawName = stripKnownExtension(entry.name)
                    val emailId = normalizeToValidEmailId(rawName)
                    val dir = resolveSafeAccountDir(emailId)
                    if (!dir.exists()) dir.mkdirs()
                    enforceDirectoryPermissions(dir)
                    val dest = File(dir, STORAGE_STATE_FILE)
                    if (!dest.exists()) {
                        entry.copyTo(dest, overwrite = false)
                        enforceFilePermissions(dest)
                    }
                    val cfg = File(dir, ACCOUNT_CONFIG_FILE)
                    writeValidAccountConfig(cfg, emailId = emailId, displayNote = rawName)
                    entry.delete()
                } else if (entry.isDirectory && isSafeAccountId(entry.name)) {
                    val stateFile = File(entry, STORAGE_STATE_FILE)
                    if (!stateFile.isFile) continue
                    var targetDir = entry
                    var targetId = entry.name
                    if (!isLikelyEmail(entry.name)) {
                        val migratedId = normalizeToValidEmailId(entry.name)
                        val migratedDir = resolveSafeAccountDir(migratedId)
                        if (!migratedDir.exists() && entry.renameTo(migratedDir)) {
                            targetDir = migratedDir
                            targetId = migratedId
                        }
                    }
                    val cfg = File(targetDir, ACCOUNT_CONFIG_FILE)
                    val needsRepair = !cfg.exists() || !runCatching {
                        val obj = json.parseToJsonElement(cfg.readText(Charsets.UTF_8)) as? JsonObject
                        val lbl = (obj?.get("label") as? JsonPrimitive)?.contentOrNull.orEmpty()
                        isLikelyEmail(lbl)
                    }.getOrDefault(false)
                    if (needsRepair) {
                        writeValidAccountConfig(cfg, emailId = targetId, displayNote = entry.name)
                    }
                }
            }
        }.onFailure {
            Log.w(TAG, "Legacy account migration failed", it)
        }
    }

    private fun readAccountNote(cfgFile: File): String {
        if (!cfgFile.isFile) return ""
        return runCatching {
            val obj = json.parseToJsonElement(cfgFile.readText(Charsets.UTF_8)) as? JsonObject
            (obj?.get("note") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        }.getOrDefault("")
    }

    /**
     * 写出严格符合 AIStudio2API AccountConfig 结构的 account.json。
     */
    private fun writeValidAccountConfig(cfgFile: File, emailId: String, displayNote: String) {
        val cfgObj = buildJsonObject {
            put("label", emailId)
            if (displayNote.isNotBlank() && !displayNote.equals(emailId, ignoreCase = true)) {
                put("note", displayNote)
            }
            put("enabled", true)
            put("proxy", "")
            put("locale", "en-US")
            put("timezone", "Asia/Shanghai")
        }
        cfgFile.writeText(cfgObj.toString() + "\n", Charsets.UTF_8)
        enforceFilePermissions(cfgFile)
    }

    private fun normalizeToValidEmailId(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (isLikelyEmail(trimmed) && isSafeAccountId(trimmed.lowercase())) {
            return trimmed.lowercase()
        }
        val slug = trimmed.lowercase().replace(Regex("[^a-z0-9._-]"), "")
        val localPart = when {
            slug.length >= 2 -> slug.take(24).trim('.')
            trimmed.isNotEmpty() -> "watch${Integer.toHexString(trimmed.hashCode())}"
            else -> "watch${System.currentTimeMillis() % 100000}"
        }.ifEmpty { "watchuser" }
        return "$localPart@gmail.com"
    }

    private fun isLikelyEmail(candidate: String): Boolean {
        val parts = candidate.split('@')
        return parts.size == 2 &&
            parts[0].isNotBlank() &&
            parts[1].contains('.') &&
            !candidate.any { it.isWhitespace() }
    }

    /**
     * 清理 auth/ 目录及各账户子目录中可能残留的临时文件。
     */
    @Synchronized
    fun cleanupTempFiles() {
        runCatching {
            ensureAuthDir()
            val entries = authDir.listFiles() ?: return
            for (entry in entries) {
                if (entry.isFile && entry.name.startsWith(".tmp_") && entry.name.endsWith(".tmp")) {
                    entry.delete()
                } else if (entry.isDirectory) {
                    entry.listFiles()?.forEach { child ->
                        if (child.isFile && child.name.startsWith(".tmp_") && child.name.endsWith(".tmp")) {
                            child.delete()
                        }
                    }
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

    private fun stripKnownExtension(name: String): String {
        return when {
            name.endsWith(".json", ignoreCase = true) -> name.dropLast(5)
            name.endsWith(".txt", ignoreCase = true) -> name.dropLast(4)
            else -> name
        }
    }

    private fun isSafeAccountId(id: String): Boolean {
        if (id.isEmpty() || id.length > MAX_FILE_NAME_LENGTH) return false
        if (id.startsWith('.')) return false
        if (id.contains("..")) return false
        if (id.contains('/') || id.contains('\\')) return false
        return SAFE_ACCOUNT_ID_REGEX.matches(id)
    }

    private fun resolveSafeAccountDir(accountId: String): File {
        require(isSafeAccountId(accountId)) { "非法账户名: $accountId" }
        val canonicalRoot = authDir.canonicalFile
        val candidate = File(canonicalRoot, accountId)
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
        const val STORAGE_STATE_FILE = "storage-state.json"
        const val ACCOUNT_CONFIG_FILE = "account.json"
        private val SAFE_ACCOUNT_ID_REGEX = Regex("^[\\p{L}\\p{N}._@-]+$")
    }
}
