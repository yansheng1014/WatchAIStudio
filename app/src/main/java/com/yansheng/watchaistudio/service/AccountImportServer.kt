package com.yansheng.watchaistudio.service

import com.yansheng.watchaistudio.core.SettingsRepository
import com.yansheng.watchaistudio.data.AccountItem
import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 安全局域网账户导入服务（NanoHTTPD，默认端口 8089）：
 * - 仅在用户手动打开导入页面时按需启动；
 * - 5 分钟无操作自动关闭；
 * - 每次启动通过 SecureRandom 生成 4 位随机数字 PIN 码；
 * - POST /api/import-account 强制校验请求头 X-Import-Pin（常数时间比较 MessageDigest.isEqual）；
 * - 错误次数达到 5 次后自动锁定，提示在手表端重新生成 PIN；
 * - 全响应附加 X-Content-Type-Options: nosniff、Cache-Control: no-store 与 HTML 转义防 XSS；
 * - 全程使用纯 UTF-8 JSON 提交，规避 multipart 中文文件名乱码问题。
 */
class AccountImportServer(
    private val settingsRepo: SettingsRepository,
    port: Int = DEFAULT_PORT,
    private val onImported: (AccountItem) -> Unit,
    private val onLockout: () -> Unit = {},
    private val onExpired: () -> Unit = {},
    private val onFailureAttempt: (Int) -> Unit = {}
) : NanoHTTPD(port) {

    private val json = Json { ignoreUnknownKeys = true }
    private val failedAttempts = AtomicInteger(0)
    private val locked = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val expiresAtMs = AtomicLong(System.currentTimeMillis() + AUTO_STOP_MS)

    private val timerExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "import-server-idle-timer").apply { isDaemon = true }
    }

    @Volatile
    private var idleStopTask: ScheduledFuture<*>? = null

    /** 本次会话随机生成的 4 位数字 PIN 码。 */
    val pin: String = generatePin()

    @Serializable
    private data class ApiResp(val ok: Boolean, val message: String)

    override fun start() {
        stopped.set(false)
        super.start()
        resetIdleTimer()
    }

    override fun start(timeout: Int, daemon: Boolean) {
        stopped.set(false)
        super.start(timeout, daemon)
        resetIdleTimer()
    }

    override fun stop() {
        if (stopped.compareAndSet(false, true)) {
            idleStopTask?.cancel(false)
            idleStopTask = null
            timerExecutor.shutdownNow()
            super.stop()
        }
    }

    fun isLocked(): Boolean = locked.get()

    fun getFailedAttempts(): Int = failedAttempts.get()

    fun getExpiresAtMs(): Long = expiresAtMs.get()

    fun getRemainingSeconds(): Int {
        val remain = ((expiresAtMs.get() - System.currentTimeMillis()) / 1000L).toInt()
        return remain.coerceAtLeast(0)
    }

    private fun resetIdleTimer() {
        if (stopped.get()) return
        expiresAtMs.set(System.currentTimeMillis() + AUTO_STOP_MS)
        idleStopTask?.cancel(false)
        idleStopTask = runCatching {
            timerExecutor.schedule({
                if (!stopped.get()) {
                    stop()
                    onExpired()
                }
            }, AUTO_STOP_MS, TimeUnit.MILLISECONDS)
        }.getOrNull()
    }

    override fun serve(session: IHTTPSession): Response {
        if (!locked.get()) {
            resetIdleTimer()
        }
        val uri = session.uri
        return when {
            session.method == Method.GET && uri == "/" -> {
                htmlResp(renderPage(title = "WatchAIStudio 账户导入"))
            }
            session.method == Method.POST && uri == "/api/import-account" -> {
                handleImportAccount(session)
            }
            session.method == Method.OPTIONS -> {
                withSecurityHeaders(newFixedLengthResponse(Response.Status.NO_CONTENT, MIME_PLAINTEXT, ""))
            }
            else -> {
                withSecurityHeaders(
                    newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found")
                )
            }
        }
    }

    private fun handleImportAccount(session: IHTTPSession): Response {
        if (locked.get()) {
            return jsonResp(
                Response.Status.TOO_MANY_REQUESTS,
                ok = false,
                msg = "PIN 错误次数过多，当前导入会话已锁定，请在手表端重新开启以生成新 PIN。"
            )
        }

        val providedPin = session.headers["x-import-pin"]?.trim().orEmpty()
        if (!verifyPinConstantTime(pin, providedPin)) {
            val attempts = failedAttempts.incrementAndGet()
            onFailureAttempt(attempts)
            if (attempts >= MAX_PIN_ATTEMPTS) {
                locked.set(true)
                onLockout()
                return jsonResp(
                    Response.Status.TOO_MANY_REQUESTS,
                    ok = false,
                    msg = "PIN 错误已达 $MAX_PIN_ATTEMPTS 次，会话已锁定，请在手表端重新生成 PIN。"
                )
            }
            val remain = MAX_PIN_ATTEMPTS - attempts
            return jsonResp(
                Response.Status.UNAUTHORIZED,
                ok = false,
                msg = "PIN 码不正确（剩余 $remain 次机会）"
            )
        }

        return try {
            val rawBody = readRawUtf8Body(session)
            if (rawBody.isBlank()) {
                return jsonResp(Response.Status.BAD_REQUEST, false, "提交内容不能为空")
            }

            val (fileName, accountJsonText) = extractFileNameAndPayload(session, rawBody)
            val result = settingsRepo.importAccount(fileName, accountJsonText)
            if (result.isSuccess) {
                val item = result.getOrThrow()
                onImported(item)
                jsonResp(Response.Status.OK, true, "账户「${item.fileName}」导入成功")
            } else {
                jsonResp(
                    Response.Status.BAD_REQUEST,
                    false,
                    result.exceptionOrNull()?.message ?: "账户校验失败"
                )
            }
        } catch (e: IllegalArgumentException) {
            jsonResp(Response.Status.BAD_REQUEST, false, e.message ?: "请求参数无效")
        } catch (e: Exception) {
            jsonResp(Response.Status.BAD_REQUEST, false, "导入失败: ${e.message ?: "未知错误"}")
        }
    }

    /**
     * 支持两种纯 UTF-8 JSON 请求体：
     * 1. 包装格式：{ "fileName": "demo.json", "content": "{...}" 或 {...} }
     * 2. 直接提交账户 JSON 对象（文件名从可选请求头 X-File-Name 获取）
     */
    private fun extractFileNameAndPayload(session: IHTTPSession, rawBody: String): Pair<String, String> {
        val headerNameEncoded = session.headers["x-file-name"].orEmpty()
        val headerName = runCatching {
            URLDecoder.decode(headerNameEncoded, Charsets.UTF_8.name())
        }.getOrDefault(headerNameEncoded)

        val element = runCatching { json.parseToJsonElement(rawBody) }.getOrNull()
        val obj = element as? JsonObject
        if (obj != null && obj.containsKey("content") && obj.keys.all { it == "fileName" || it == "content" }) {
            val wrappedName = (obj["fileName"] as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { headerName }
            val contentElem = obj["content"]
            val payload = when (contentElem) {
                is JsonPrimitive -> if (contentElem.isString) contentElem.content else contentElem.toString()
                is JsonObject -> contentElem.toString()
                else -> throw IllegalArgumentException("content 必须是账户 JSON 对象或 JSON 字符串")
            }
            return wrappedName to payload
        }

        return headerName to rawBody
    }

    private fun readRawUtf8Body(session: IHTTPSession): String {
        val contentLength = session.headers["content-length"]?.toIntOrNull()
            ?: throw IllegalArgumentException("缺少 Content-Length 请求头")
        if (contentLength <= 0) return ""
        require(contentLength <= MAX_REQUEST_BYTES) {
            "请求体过大（上限 2MB）"
        }
        val buf = ByteArray(contentLength)
        var readTotal = 0
        val input = session.inputStream
        while (readTotal < contentLength) {
            val n = input.read(buf, readTotal, contentLength - readTotal)
            if (n <= 0) break
            readTotal += n
        }
        return String(buf, 0, readTotal, Charsets.UTF_8)
    }

    private fun htmlResp(html: String): Response {
        val resp = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
        resp.addHeader(
            "Content-Security-Policy",
            "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'"
        )
        return withSecurityHeaders(resp)
    }

    private fun jsonResp(status: Response.Status, ok: Boolean, msg: String): Response {
        val body = json.encodeToString(ApiResp.serializer(), ApiResp(ok, msg))
        val resp = newFixedLengthResponse(status, "application/json; charset=utf-8", body)
        return withSecurityHeaders(resp)
    }

    private fun withSecurityHeaders(resp: Response): Response {
        resp.addHeader("X-Content-Type-Options", "nosniff")
        resp.addHeader("Cache-Control", "no-store")
        resp.addHeader("Pragma", "no-cache")
        resp.addHeader("X-Frame-Options", "DENY")
        resp.addHeader("Referrer-Policy", "no-referrer")
        return resp
    }

    private fun renderPage(title: String): String {
        val safeTitle = escapeHtml(title)
        val safeNotice = escapeHtml("请输入手表屏幕显示的 4 位 PIN 码；导入服务 5 分钟无操作自动关闭。")
        return """
        <!doctype html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>$safeTitle</title>
          <style>
            :root { color-scheme: dark; }
            * { box-sizing: border-box; }
            body {
              margin: 0; padding: 20px 14px;
              font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
              background: #0b1020; color: #e8eefc;
            }
            .wrap { max-width: 520px; margin: 0 auto; }
            .head { margin-bottom: 14px; }
            h1 { margin: 0 0 6px; font-size: 20px; color: #7cd6ff; letter-spacing: 0.2px; }
            .sub { margin: 0; font-size: 13px; color: #94a3b8; line-height: 1.5; }
            .card {
              background: #131b31; border: 1px solid #243252; border-radius: 16px;
              padding: 16px; margin-bottom: 14px;
            }
            label { display: block; font-size: 12px; color: #b7c6e0; margin: 12px 0 6px; }
            label:first-of-type { margin-top: 0; }
            input, textarea {
              width: 100%; border-radius: 10px; border: 1px solid #2f4169;
              background: #0e1528; color: #f1f5ff; padding: 10px 12px;
              font-size: 14px; font-family: inherit;
            }
            input.pin { letter-spacing: 6px; font-size: 18px; text-align: center; font-weight: 600; }
            textarea { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; line-height: 1.45; }
            button {
              width: 100%; margin-top: 14px; padding: 12px; border: 0; border-radius: 12px;
              background: #4bb8f0; color: #05131f; font-size: 15px; font-weight: 700; cursor: pointer;
            }
            button:disabled { opacity: 0.55; cursor: not-allowed; }
            #msg {
              display: none; border-radius: 12px; padding: 11px 13px; font-size: 13px;
              margin-bottom: 14px; line-height: 1.45;
            }
            #msg.ok { display: block; background: #103224; border: 1px solid #277954; color: #8ff0be; }
            #msg.err { display: block; background: #3b171b; border: 1px solid #8c303a; color: #ffb4bc; }
            .foot { font-size: 12px; color: #7484a3; text-align: center; margin-top: 8px; }
          </style>
        </head>
        <body>
          <div class="wrap">
            <div class="head">
              <h1>$safeTitle</h1>
              <p class="sub">$safeNotice</p>
            </div>
            <div id="msg"></div>
            <div class="card">
              <label for="pin">配对 PIN 码（4 位数字）</label>
              <input id="pin" class="pin" type="password" inputmode="numeric" maxlength="4" placeholder="••••" autocomplete="off" />

              <label for="fileName">保存文件名（可选，仅支持字母/数字/._-，自动补全 .json）</label>
              <input id="fileName" type="text" maxlength="120" placeholder="例如：my-account.json" autocomplete="off" />

              <label for="fileInput">选择本地账户 .json 文件</label>
              <input id="fileInput" type="file" accept=".json,application/json" />

              <label for="jsonText">或直接粘贴账户 JSON 对象内容</label>
              <textarea id="jsonText" rows="7" placeholder='{"cookies":[...]}'></textarea>

              <button id="submitBtn" type="button">验证 PIN 并上传账户</button>
            </div>
            <div class="foot">凭据仅写入手表应用私有目录（权限 0600），不会上传至任何第三方服务器。</div>
          </div>

          <script>
            const msgEl = document.getElementById('msg');
            const pinEl = document.getElementById('pin');
            const nameEl = document.getElementById('fileName');
            const fileEl = document.getElementById('fileInput');
            const textEl = document.getElementById('jsonText');
            const btn = document.getElementById('submitBtn');

            function showMsg(ok, text) {
              msgEl.className = ok ? 'ok' : 'err';
              msgEl.textContent = text;
              window.scrollTo({ top: 0, behavior: 'smooth' });
            }

            btn.addEventListener('click', async function () {
              const pin = pinEl.value.trim();
              if (!/^\d{4}$/.test(pin)) {
                return showMsg(false, '请输入手表显示的 4 位数字 PIN 码');
              }

              let fileName = nameEl.value.trim();
              let content = textEl.value;
              if (fileEl.files && fileEl.files.length > 0) {
                const f = fileEl.files[0];
                if (f.size > 2 * 1024 * 1024) {
                  return showMsg(false, '文件过大，上限为 2MB');
                }
                if (!fileName) fileName = f.name;
                content = await f.text();
              }

              if (!content || !content.trim()) {
                return showMsg(false, '请选择 .json 文件或粘贴账户 JSON 内容');
              }

              let parsed;
              try {
                parsed = JSON.parse(content);
              } catch (e) {
                return showMsg(false, 'JSON 格式无效: ' + e.message);
              }
              if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
                return showMsg(false, '账户文件内容必须是 JSON 对象（{ ... }）');
              }

              btn.disabled = true;
              btn.textContent = '正在校验并导入...';
              try {
                const res = await fetch('/api/import-account', {
                  method: 'POST',
                  headers: {
                    'Content-Type': 'application/json; charset=utf-8',
                    'X-Import-Pin': pin
                  },
                  body: JSON.stringify({ fileName, content })
                });
                const data = await res.json();
                showMsg(Boolean(data.ok), data.message || (data.ok ? '导入成功' : '导入失败'));
                if (data.ok) {
                  fileEl.value = '';
                  textEl.value = '';
                }
              } catch (e) {
                showMsg(false, '上传失败: ' + e.message);
              } finally {
                btn.disabled = false;
                btn.textContent = '验证 PIN 并上传账户';
              }
            });
          </script>
        </body>
        </html>
        """.trimIndent()
    }

    companion object {
        const val DEFAULT_PORT = 8089
        const val AUTO_STOP_MS = 5 * 60 * 1000L
        const val MAX_PIN_ATTEMPTS = 5
        private const val MAX_REQUEST_BYTES = SettingsRepository.MAX_ACCOUNT_FILE_BYTES + 64 * 1024
        private val secureRandom = SecureRandom()

        fun generatePin(): String {
            return String.format(Locale.US, "%04d", secureRandom.nextInt(10_000))
        }

        /**
         * 常数时间比较 PIN 码，防止时序侧信道。
         */
        fun verifyPinConstantTime(expected: String, supplied: String): Boolean {
            val a = expected.toByteArray(Charsets.UTF_8)
            val b = supplied.toByteArray(Charsets.UTF_8)
            return MessageDigest.isEqual(a, b)
        }

        /**
         * 严格 HTML 转义，防止 XSS。
         */
        fun escapeHtml(raw: String): String {
            return buildString(raw.length) {
                for (ch in raw) {
                    when (ch) {
                        '&' -> append("&amp;")
                        '<' -> append("&lt;")
                        '>' -> append("&gt;")
                        '"' -> append("&quot;")
                        '\'' -> append("&#39;")
                        else -> append(ch)
                    }
                }
            }
        }

        /**
         * 获取手表当前局域网 IPv4 地址（优先无线局域网）。
         */
        fun getLocalIpAddress(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (intf in interfaces) {
                    if (!intf.isUp || intf.isLoopback) continue
                    for (addr in intf.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress
                        }
                    }
                }
                null
            }.getOrNull()
        }
    }
}
