package com.yansheng.watchaistudio.core

import com.yansheng.watchaistudio.data.ApiProbeResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * 轻量本机 API 探活客户端：
 * 纯原生 HttpURLConnection（零额外第三方网络库依赖），仅访问 127.0.0.1 回环地址，
 * 短超时（3s），禁用重定向，用于探测 /health 与 /v1/models。
 */
object AiStudioApiClient {

    private const val TIMEOUT_MS = 3000
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 探测 http://127.0.0.1:<port>/health。
     */
    fun checkHealth(port: Int, timeoutMs: Int = TIMEOUT_MS): Result<Boolean> {
        return runCatching {
            val (code, body) = getLoopback(port, "/health", apiKey = "", timeoutMs = timeoutMs)
            if (code !in 200..299) {
                return@runCatching false
            }
            if (body.isBlank()) return@runCatching true
            val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            val status = obj?.get("status")?.jsonPrimitive?.content
            status == null || status.equals("ok", ignoreCase = true)
        }
    }

    /**
     * 获取 http://127.0.0.1:<port>/v1/models 中的模型数量。
     */
    fun fetchModelCount(
        port: Int,
        apiKey: String = "",
        timeoutMs: Int = TIMEOUT_MS
    ): Result<Int> {
        return runCatching {
            val (code, body) = getLoopback(port, "/v1/models", apiKey = apiKey, timeoutMs = timeoutMs)
            check(code in 200..299) { "HTTP $code" }
            val root = json.parseToJsonElement(body).jsonObject
            root["data"]?.jsonArray?.size ?: 0
        }
    }

    /**
     * 组合探活：先检查 /health，健康后再读取 /v1/models 数量。
     */
    fun probe(port: Int, apiKey: String = "", timeoutMs: Int = TIMEOUT_MS): ApiProbeResult {
        val healthRes = checkHealth(port, timeoutMs)
        val healthy = healthRes.getOrDefault(false)
        if (!healthy) {
            val err = healthRes.exceptionOrNull()?.message
            return ApiProbeResult(healthy = false, modelCount = 0, errorMessage = err)
        }
        val modelsRes = fetchModelCount(port, apiKey, timeoutMs)
        return ApiProbeResult(
            healthy = true,
            modelCount = modelsRes.getOrDefault(0),
            errorMessage = null
        )
    }

    private fun getLoopback(
        port: Int,
        path: String,
        apiKey: String,
        timeoutMs: Int
    ): Pair<Int, String> {
        val url = URL("http://127.0.0.1:$port$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept", "application/json")
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $trimmedKey")
            }
        }
        return try {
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
