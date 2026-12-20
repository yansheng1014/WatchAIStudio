package com.yansheng.watchaistudio.core

import com.yansheng.watchaistudio.data.ApiProbeResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * 轻量本机 API 探活与控制客户端：
 * 纯原生 HttpURLConnection，严格锁定 127.0.0.1 回环地址，
 * 通过 /api/status 检查真实生成服务状态，通过 /v1/models 拉取模型列表，
 * 并支持在生成服务处于 STOPPED 时调用 POST /api/control/start 自动唤醒。
 */
object AiStudioApiClient {

    private const val TIMEOUT_MS = 4000
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    data class StatusSnapshot(
        val state: String,
        val running: Boolean,
        val ready: Boolean,
        val accountsTotal: Int = 0,
        val accountsReady: Int = 0,
        val accountsAuthRequired: Int = 0
    )

    fun fetchStatus(port: Int, timeoutMs: Int = TIMEOUT_MS): Result<StatusSnapshot> {
        return runCatching {
            val (code, body) = requestLoopback(
                method = "GET",
                port = port,
                path = "/api/status",
                apiKey = "",
                timeoutMs = timeoutMs
            )
            check(code in 200..299) { "HTTP $code" }
            val obj = json.parseToJsonElement(body).jsonObject
            val state = obj["state"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "UNKNOWN"
            val running = obj["running"]?.jsonPrimitive?.booleanOrNull ?: (state == "RUNNING")
            val ready = obj["ready"]?.jsonPrimitive?.booleanOrNull ?: false
            val accObj = obj["accounts"]?.jsonObject
            val total = accObj?.get("total")?.jsonPrimitive?.intOrNull ?: 0
            val accReady = accObj?.get("ready")?.jsonPrimitive?.intOrNull ?: 0
            val authReq = accObj?.get("auth_required")?.jsonPrimitive?.intOrNull ?: 0
            StatusSnapshot(
                state = state,
                running = running,
                ready = ready,
                accountsTotal = total,
                accountsReady = accReady,
                accountsAuthRequired = authReq
            )
        }
    }

    /**
     * 唤醒处于 STOPPED 状态的生成服务。
     */
    fun triggerControlStart(port: Int, timeoutMs: Int = TIMEOUT_MS): Result<Boolean> {
        return runCatching {
            val (code, _) = requestLoopback(
                method = "POST",
                port = port,
                path = "/api/control/start",
                apiKey = "",
                timeoutMs = timeoutMs
            )
            code in 200..299
        }
    }

    /**
     * 拉取 http://127.0.0.1:<port>/v1/models 中的模型 ID 列表。
     */
    fun fetchModels(
        port: Int,
        apiKey: String = "",
        timeoutMs: Int = TIMEOUT_MS
    ): Result<List<String>> {
        return runCatching {
            val (code, body) = requestLoopback(
                method = "GET",
                port = port,
                path = "/v1/models",
                apiKey = apiKey,
                timeoutMs = timeoutMs
            )
            if (code !in 200..299) {
                val errMsg = runCatching {
                    json.parseToJsonElement(body).jsonObject["error"]
                        ?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw IllegalStateException(errMsg ?: "HTTP $code")
            }
            val root = json.parseToJsonElement(body).jsonObject
            val arr = root["data"]?.jsonArray ?: return@runCatching emptyList()
            arr.mapNotNull { item ->
                runCatching { item.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }.distinct()
        }
    }

    /**
     * 组合探活：先查 /api/status 确认真实生成状态，再拉取 /v1/models。
     */
    fun probe(port: Int, apiKey: String = "", timeoutMs: Int = TIMEOUT_MS): ApiProbeResult {
        val statusRes = fetchStatus(port, timeoutMs)
        if (statusRes.isFailure) {
            return ApiProbeResult(
                healthy = false,
                generationState = "STOPPED",
                modelCount = 0,
                models = emptyList(),
                errorMessage = statusRes.exceptionOrNull()?.message
            )
        }
        val status = statusRes.getOrThrow()
        if (!status.running && status.state == "STOPPED") {
            val accErr = fetchFirstAccountError(port, timeoutMs)
            return ApiProbeResult(
                healthy = false,
                generationState = "STOPPED",
                modelCount = 0,
                models = emptyList(),
                errorMessage = accErr ?: "生成服务未激活"
            )
        }

        val modelsRes = fetchModels(port, apiKey, timeoutMs)
        val models = modelsRes.getOrDefault(emptyList())
        val isReady = status.ready || (status.running && models.isNotEmpty())
        val err = when {
            status.accountsAuthRequired > 0 && status.accountsReady == 0 -> "Cookie 已失效，请重导"
            modelsRes.isFailure && status.running -> modelsRes.exceptionOrNull()?.message
            else -> null
        }
        return ApiProbeResult(
            healthy = isReady,
            generationState = status.state,
            modelCount = models.size,
            models = models,
            errorMessage = err
        )
    }

    private fun fetchFirstAccountError(port: Int, timeoutMs: Int): String? {
        return runCatching {
            val (code, body) = requestLoopback("GET", port, "/api/accounts", "", timeoutMs)
            if (code !in 200..299) return@runCatching null
            val arr = json.parseToJsonElement(body).jsonObject["accounts"]?.jsonArray ?: return@runCatching null
            arr.firstNotNullOfOrNull { item ->
                val obj = item.jsonObject
                val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim()
                if (!msg.isNullOrEmpty()) msg else null
            }
        }.getOrNull()
    }

    private fun requestLoopback(
        method: String,
        port: Int,
        path: String,
        apiKey: String,
        timeoutMs: Int
    ): Pair<Int, String> {
        val url = URL("http://127.0.0.1:$port$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "application/json")
            if (method == "POST") {
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $trimmedKey")
            }
        }
        return try {
            if (method == "POST") {
                conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input ->
                val buffer = ByteArray(4096)
                val out = StringBuilder()
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    val remaining = MAX_RESPONSE_BYTES - total
                    if (remaining <= 0) break
                    val count = read.coerceAtMost(remaining)
                    out.append(String(buffer, 0, count, Charsets.UTF_8))
                    total += count
                }
                out.toString()
            }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }
}
