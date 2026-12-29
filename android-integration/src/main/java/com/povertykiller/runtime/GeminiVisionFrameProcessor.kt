package com.povertykiller.runtime

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.ArrayDeque

/** Stateful Gemini agent adapter with bounded session memory and no broker execution. */
class GeminiVisionFrameProcessor(private val keyStore: GeminiApiKeyStore) : VisionFrameProcessor {
    private val sessionHistory = ArrayDeque<String>()
    private var frameNumber = 0
    private var nextRequestAllowedAtMs = 0L
    private var rateLimitBackoffMs = 15_000L

    @Synchronized fun resetSession() {
        sessionHistory.clear()
        frameNumber = 0
        nextRequestAllowedAtMs = 0L
        rateLimitBackoffMs = 15_000L
    }

    fun testConnection(): String {
        val prompt = "Reply with exactly this JSON object and no other text: {\"connected\":true,\"model\":\"$MODEL\"}"
        val parsed = JSONObject(extractText(request(prompt, null)))
        if (!parsed.optBoolean("connected", false) || parsed.optString("model") != MODEL) {
            throw IllegalStateException("Gemini responded, but the connection identity check failed.")
        }
        return "Gemini API connection successful · $MODEL"
    }

    @Synchronized
    override fun processFrame(jpeg: ByteArray, capturedAtEpochMs: Long): VisionFrameResult {
        if (jpeg.isEmpty()) throw IllegalArgumentException("The captured MT5 image is empty.")
        if (capturedAtEpochMs <= 0L || System.currentTimeMillis() - capturedAtEpochMs > MAX_FRAME_AGE_MS) {
            throw IllegalArgumentException("The MT5 screen frame is stale. AI must WAIT.")
        }
        frameNumber += 1
        val prior = sessionHistory.joinToString("\n") { "- $it" }.ifBlank { "No previous observations in this session." }
        val prompt = """
            You are GEMINI, the independent market-analysis brain for POVERTY KILLER.
            You are not a fixed-indicator signal generator. Make your own reasoned assessment
            from visible evidence. Choose which market features matter, decide whether the
            current timeframe is sufficient, and say what additional observation would help.
            Use prior session notes as context, not as current market facts.

            EVIDENCE RULES:
            - This is DEMO-only development. This response is analysis, not order execution.
            - Never claim an order was sent, accepted, filled or closed.
            - Only analyse EUR/USD (EURUSD, EURUSDm or EUR/USD). Otherwise chart_visible=false and WAIT.
            - Read only visible information. Never invent prices, candles, indicators or history.
            - If covered, stale, unreadable or ambiguous, choose WAIT and explain why.
            - You may request any supported visible timeframe: M1,M5,M15,M30,H1,H4,D1,W1,MN1.
            - Do not assume a fixed strategy, indicator combination, session or trade frequency.
            - Be willing to WAIT. Confidence must reflect evidence, not optimism.
            - Previous notes are memory; the current screenshot is current market truth.

            SESSION MEMORY:
            $prior

            CURRENT FRAME NUMBER: $frameNumber
            CAPTURED AT EPOCH MS: $capturedAtEpochMs

            Return exactly one JSON object with:
            chart_visible (boolean), symbol (string), timeframe (supported timeframe or empty),
            decision (BUY,SELL,WAIT), confidence (number 0..1), rationale (short string),
            market_context (short string), plan (short next-investigation plan),
            next_observation (CONTINUE,REQUEST_TIMEFRAME,WAIT_FOR_CHANGE,NEED_CLEARER_SCREEN),
            requested_timeframe (supported timeframe or empty), watch_for (short string),
            invalidation (short string), setup_strength (weak,moderate,strong,unknown).
            No markdown fences and no extra fields.
        """.trimIndent()
        val parsed = JSONObject(extractText(request(prompt, jpeg)))
        val visible = parsed.optBoolean("chart_visible", false)
        val symbol = parsed.optString("symbol", "")
        val timeframe = parsed.optString("timeframe", "").uppercase()
        val decision = parsed.optString("decision", "WAIT").uppercase()
        val confidence = parsed.optDouble("confidence", Double.NaN)
        val rationale = parsed.optString("rationale", "No rationale supplied.").take(220)
        val context = parsed.optString("market_context", "").take(160)
        val plan = parsed.optString("plan", "").take(160)
        val nextObservation = parsed.optString("next_observation", "CONTINUE").uppercase()
        val requestedTimeframe = parsed.optString("requested_timeframe", "").uppercase()
        val watchFor = parsed.optString("watch_for", "").take(120)
        val invalidation = parsed.optString("invalidation", "").take(120)
        val normalizedSymbol = symbol.trim().uppercase().replace("/", "").removeSuffix("M")
        val identityOk = visible && normalizedSymbol == "EURUSD"
        val timeframeOk = timeframe in SUPPORTED_TIMEFRAMES
        val decisionOk = decision in setOf("BUY", "SELL", "WAIT")
        val confidenceOk = confidence.isFinite() && confidence in 0.0..1.0
        val nextOk = nextObservation in setOf("CONTINUE", "REQUEST_TIMEFRAME", "WAIT_FOR_CHANGE", "NEED_CLEARER_SCREEN")
        val requestTimeframeOk = requestedTimeframe.isBlank() || requestedTimeframe in SUPPORTED_TIMEFRAMES
        val accepted = identityOk && timeframeOk && decisionOk && confidenceOk && nextOk && requestTimeframeOk
        val message = if (accepted) {
            buildString {
                append("Gemini $decision · ").append((confidence * 100).toInt()).append("% · ").append(timeframe)
                if (rationale.isNotBlank()) append(" · ").append(rationale)
                if (context.isNotBlank()) append(" · Context: ").append(context)
                if (plan.isNotBlank()) append(" · Next plan: ").append(plan)
                if (nextObservation == "REQUEST_TIMEFRAME" && requestedTimeframe.isNotBlank()) {
                    append(" · Gemini requests ").append(requestedTimeframe).append(" chart view")
                }
                if (watchFor.isNotBlank()) append(" · Watch: ").append(watchFor)
                if (invalidation.isNotBlank()) append(" · Invalidation: ").append(invalidation)
                append(" · Analysis only; no order was sent.")
            }
        } else {
            "Gemini could not verify a clear EUR/USD chart or valid reasoning response. AI must WAIT."
        }
        if (accepted) {
            sessionHistory.addLast("Frame $frameNumber: $timeframe $decision (${(confidence * 100).toInt()}%). $rationale Next: $plan".take(340))
            while (sessionHistory.size > MAX_MEMORY_NOTES) sessionHistory.removeFirst()
        }
        return VisionFrameResult(
            chartIdentityVerified = identityOk && timeframeOk,
            symbol = symbol,
            timeframe = timeframe,
            analysisAccepted = accepted,
            message = message,
            decision = if (accepted) decision else "WAIT",
            confidence = if (accepted) confidence else 0.0,
            rationale = if (accepted) rationale else "Chart identity or AI response was not validated.",
            requestedTimeframe = if (accepted && nextObservation == "REQUEST_TIMEFRAME") requestedTimeframe else ""
        )
    }

    @Synchronized
    private fun request(prompt: String, jpeg: ByteArray?): JSONObject {
        val now = System.currentTimeMillis()
        if (now < nextRequestAllowedAtMs) {
            val seconds = ((nextRequestAllowedAtMs - now + 999L) / 1000L).coerceAtLeast(1L)
            throw IllegalStateException("Gemini rate-limit pause: retry in $seconds seconds. AI must WAIT.")
        }
        val apiKey = keyStore.readApiKey()
            ?: throw IllegalStateException("Gemini API key is not saved on this device. Open Settings and add it.")
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (jpeg != null) parts.put(JSONObject().put("inline_data", JSONObject()
            .put("mime_type", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.35)
                .put("maxOutputTokens", 900).put("responseMimeType", "application/json"))
        val connection = URL("$API_ROOT/$MODEL:generateContent").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                if (status == 429 || status == 503) {
                    nextRequestAllowedAtMs = System.currentTimeMillis() + rateLimitBackoffMs
                    rateLimitBackoffMs = (rateLimitBackoffMs * 2L).coerceAtMost(MAX_RATE_LIMIT_BACKOFF_MS)
                }
                val detail = try { JSONObject(responseText).optJSONObject("error")?.optString("message") }
                    catch (_: Exception) { null }
                throw IllegalStateException("Gemini API returned HTTP $status" +
                    if (!detail.isNullOrBlank()) ": " + detail.take(220) else ".")
            }
            nextRequestAllowedAtMs = 0L
            rateLimitBackoffMs = 15_000L
            return JSONObject(responseText)
        } finally { connection.disconnect() }
    }

    private fun extractText(response: JSONObject): String {
        val candidates = response.optJSONArray("candidates") ?: JSONArray()
        val candidate = candidates.optJSONObject(0) ?: throw IllegalStateException("Gemini returned no response candidate.")
        val content = candidate.optJSONObject("content") ?: throw IllegalStateException("Gemini response did not contain text.")
        val parts = content.optJSONArray("parts") ?: JSONArray()
        val output = buildString {
            for (index in 0 until parts.length()) append(parts.optJSONObject(index)?.optString("text", "").orEmpty())
        }.trim()
        if (output.isBlank()) throw IllegalStateException("Gemini returned no readable text.")
        return output
    }

    companion object {
        const val MODEL = "gemini-3.1-flash-lite"
        private const val API_ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 35_000
        private const val MAX_FRAME_AGE_MS = 45_000L
        private const val MAX_MEMORY_NOTES = 8
        private const val MAX_RATE_LIMIT_BACKOFF_MS = 120_000L
        private val SUPPORTED_TIMEFRAMES = setOf("M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1")
    }
}
