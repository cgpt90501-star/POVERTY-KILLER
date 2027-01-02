package com.povertykiller.runtime

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Persistent Gemini Live WebSocket that receives the existing MT5 recording frames. */
internal class GeminiLiveVideoSession(private val keyStore: GeminiApiKeyStore) {
    private val client = OkHttpClient.Builder().connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS).writeTimeout(25, TimeUnit.SECONDS).build()
    private val lock = Any()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var pending: Pending? = null
    @Volatile private var lastInputAt = 0L
    @Volatile private var nextRequestAllowedAtMs = 0L
    @Volatile private var rateLimitBackoffMs = INITIAL_RATE_LIMIT_BACKOFF_MS

    fun retryAfterMs(): Long = (nextRequestAllowedAtMs - System.currentTimeMillis()).coerceAtLeast(0L)

    private fun scheduleRateLimitCooldown(retryAfterHeader: String?, errorBody: String, statusCode: Int?) {
        val isRateLimited = statusCode == 429 || statusCode == 503 ||
            errorBody.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
            errorBody.contains("rate limit", ignoreCase = true) ||
            errorBody.contains("quota", ignoreCase = true) ||
            errorBody.contains("UNAVAILABLE", ignoreCase = true)
        if (!isRateLimited) return
        val headerDelay = retryAfterHeader?.trim()?.toLongOrNull()?.let { it * 1_000L }
        val bodyDelay = RETRY_DELAY_PATTERN.find(errorBody)?.groupValues?.getOrNull(1)
            ?.toDoubleOrNull()?.times(1_000.0)?.toLong()
        val delay = (headerDelay ?: bodyDelay ?: rateLimitBackoffMs)
            .coerceIn(1_000L, MAX_RATE_LIMIT_BACKOFF_MS)
        nextRequestAllowedAtMs = maxOf(nextRequestAllowedAtMs, System.currentTimeMillis() + delay)
        rateLimitBackoffMs = (delay * 2L).coerceAtMost(MAX_RATE_LIMIT_BACKOFF_MS)
    }

    private class Pending {
        val done = CountDownLatch(1)
        val result = AtomicReference<JSONObject?>()
        val error = AtomicReference<String?>()
    }

    fun testConnection(): String = synchronized(lock) {
        if (socket == null) connectLocked()
        "Gemini Live WebSocket session established."
    }

    fun analyze(prompt: String, jpeg: ByteArray): JSONObject = synchronized(lock) {
        require(jpeg.isNotEmpty()) { "Empty MT5 video frame." }
        val cooldown = retryAfterMs()
        if (cooldown > 0L) throw IllegalStateException("Gemini rate-limit pause: retry in ${cooldown / 1000L}s.")
        if (socket == null || System.currentTimeMillis() - lastInputAt > 100_000L) {
            closeLocked()
            connectLocked()
        }
        val ws = socket ?: throw IllegalStateException("Gemini Live is disconnected.")
        val turn = Pending()
        pending = turn
        val frame = JSONObject().put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            .put("mimeType", "image/jpeg")
        if (!ws.send(JSONObject().put("realtimeInput", JSONObject().put("video", frame)).toString())) {
            pending = null
            closeLocked()
            throw IllegalStateException("Gemini Live rejected the MT5 video frame.")
        }
        if (!ws.send(JSONObject().put("realtimeInput", JSONObject().put("text", prompt)).toString())) {
            pending = null
            closeLocked()
            throw IllegalStateException("Gemini Live rejected the chart-analysis prompt.")
        }
        lastInputAt = System.currentTimeMillis()
        if (!turn.done.await(TURN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            pending = null
            closeLocked()
            throw IllegalStateException("Gemini Live analysis timed out.")
        }
        pending = null
        turn.error.get()?.let { throw IllegalStateException(it) }
        turn.result.get() ?: throw IllegalStateException("Gemini Live returned no structured chart analysis.")
    }

    private fun connectLocked() {
        val key = keyStore.readApiKey() ?: throw IllegalStateException("Gemini API key is not saved on this device.")
        val connectionLatch = CountDownLatch(1)
        val connectionError = AtomicReference<String?>()
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=" +
            java.net.URLEncoder.encode(key, "UTF-8")
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val schema = JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("analysis_json", JSONObject().put("type", "STRING")
                        .put("description", "Complete JSON chart-analysis object requested in the current prompt.")))
                    .put("required", JSONArray().put("analysis_json"))
                val fn = JSONObject().put("name", "report_chart_analysis")
                    .put("description", "Return the requested structured MT5 chart analysis.")
                    .put("behavior", "BLOCKING")
                    .put("parameters", schema)
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/gemini-live-1")
                    .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")).put("maxOutputTokens", 2048))
                    .put("outputAudioTranscription", JSONObject())
                    .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().put(fn)))))
                if (!ws.send(setup.toString())) {
                    connectionError.set("Gemini Live setup could not be sent.")
                    connectionLatch.countDown()
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (socket !== ws) return
                try {
                    val message = JSONObject(text)
                    if (message.has("setupComplete")) connectionLatch.countDown()
                    if (message.has("error")) {
                        val error = message.optJSONObject("error")
                        val detail = error?.toString().orEmpty()
                        val detailMessage = "Gemini Live API error: " + (error?.optString("message").orEmpty()).take(200)
                        scheduleRateLimitCooldown(null, detail, error?.optInt("code"))
                        connectionError.set(detailMessage)
                        pending?.let { it.error.set(detailMessage); it.done.countDown() }
                        connectionLatch.countDown()
                    }
                    val calls = message.optJSONObject("toolCall")?.optJSONArray("functionCalls")
                    if (calls != null) for (i in 0 until calls.length()) {
                        val call = calls.optJSONObject(i) ?: continue
                        if (call.optString("name") != "report_chart_analysis") continue
                        val raw = call.optJSONObject("args")?.optString("analysis_json").orEmpty()
                        val parsed = try { JSONObject(raw) } catch (_: Exception) { null }
                        if (parsed == null) pending?.error?.set("Gemini Live returned invalid chart JSON.")
                        else pending?.result?.set(parsed)
                        val id = call.optString("id")
                        if (id.isNotBlank()) ws.send(JSONObject().put("toolResponse", JSONObject()
                            .put("functionResponses", JSONArray().put(JSONObject()
                                .put("name", "report_chart_analysis").put("id", id)
                                .put("response", JSONObject().put("result", JSONObject().put("accepted", parsed != null))))))
                            .toString())
                    }
                    if (message.optJSONObject("serverContent")?.optBoolean("turnComplete", false) == true) {
                        if (pending?.result?.get() != null) {
                            nextRequestAllowedAtMs = 0L
                            rateLimitBackoffMs = INITIAL_RATE_LIMIT_BACKOFF_MS
                        }
                        pending?.done?.countDown()
                    }
                    if (message.has("goAway")) ws.close(1000, "Renew session")
                } catch (e: Exception) {
                    pending?.let { it.error.set("Gemini Live response parse failed."); it.done.countDown() }
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val responseBody = try { response?.body?.string().orEmpty() } catch (_: Exception) { "" }
                val statusCode = response?.code
                scheduleRateLimitCooldown(response?.header("Retry-After"), responseBody, statusCode)
                val detail = "Gemini Live connection failed" + (statusCode?.let { " (HTTP $it)" } ?: "") + ": " + (t.message ?: t.javaClass.simpleName).take(160)
                connectionError.set(detail)
                connectionLatch.countDown()
                if (socket === ws) {
                    pending?.let { it.error.set(detail); it.done.countDown() }
                    socket = null
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (socket !== ws) return
                socket = null
                pending?.let {
                    if (it.result.get() == null) it.error.set("Gemini Live session closed before analysis completed.")
                    it.done.countDown()
                }
            }
        })
        if (!connectionLatch.await(30, TimeUnit.SECONDS)) {
            closeLocked()
            throw IllegalStateException("Gemini Live setup timed out.")
        }
        connectionError.get()?.let { closeLocked(); throw IllegalStateException(it) }
        if (socket == null) throw IllegalStateException("Gemini Live closed during setup.")
        lastInputAt = System.currentTimeMillis()
    }

    fun close() = synchronized(lock) {
        closeLocked()
        nextRequestAllowedAtMs = 0L
        rateLimitBackoffMs = INITIAL_RATE_LIMIT_BACKOFF_MS
    }

    private fun closeLocked() {
        try { socket?.close(1000, "POVERTY KILLER reset") } catch (_: Exception) { }
        socket = null
        pending?.let { it.error.set("Gemini Live session reset."); it.done.countDown() }
        pending = null
        lastInputAt = 0L
    }

    private companion object {
        const val TURN_TIMEOUT_MS = 90_000L
        const val INITIAL_RATE_LIMIT_BACKOFF_MS = 15_000L
        const val MAX_RATE_LIMIT_BACKOFF_MS = 120_000L
        val RETRY_DELAY_PATTERN = Regex("""retryDelay\\s*""" + """\\s*:\\s*""" + """\\s*"(\\d+(?:\\.\\d+)?)s""", RegexOption.IGNORE_CASE)
    }
}
