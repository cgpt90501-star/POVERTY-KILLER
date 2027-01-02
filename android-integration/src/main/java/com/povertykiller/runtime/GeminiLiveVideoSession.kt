package com.povertykiller.runtime

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Stateless Gemini screenshot analyser.
 * Each request contains exactly one in-memory JPEG screenshot plus its text instructions.
 * No persistent session, video stream, audio, or uploaded recording is used.
 */
internal class GeminiLiveVideoSession(private val keyStore: GeminiApiKeyStore) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(100, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(110, TimeUnit.SECONDS)
        .build()

    @Volatile private var nextRequestAllowedAtMs = 0L
    @Volatile private var rateLimitBackoffMs = INITIAL_RATE_LIMIT_BACKOFF_MS

    fun retryAfterMs(): Long =
        (nextRequestAllowedAtMs - System.currentTimeMillis()).coerceAtLeast(0L)

    private fun scheduleRateLimitCooldown(retryAfterHeader: String?, errorBody: String, statusCode: Int?) {
        val limited = statusCode == 429 || statusCode == 503 ||
            errorBody.contains("RESOURCE_EXHAUSTED", true) ||
            errorBody.contains("rate limit", true) ||
            errorBody.contains("quota", true) ||
            errorBody.contains("UNAVAILABLE", true)
        if (!limited) return
        val headerDelay = retryAfterHeader?.trim()?.toLongOrNull()?.let { it * 1_000L }
        val bodyDelay = RETRY_DELAY_PATTERN.find(errorBody)?.groupValues?.getOrNull(1)
            ?.toDoubleOrNull()?.times(1_000.0)?.toLong()
        val delay = (headerDelay ?: bodyDelay ?: rateLimitBackoffMs)
            .coerceIn(1_000L, MAX_RATE_LIMIT_BACKOFF_MS)
        nextRequestAllowedAtMs = maxOf(nextRequestAllowedAtMs, System.currentTimeMillis() + delay)
        rateLimitBackoffMs = (delay * 2L).coerceAtMost(MAX_RATE_LIMIT_BACKOFF_MS)
    }

    fun analyze(prompt: String, jpeg: ByteArray): JSONObject {
        require(jpeg.isNotEmpty()) { "The MT5 screenshot is empty." }
        val cooldown = retryAfterMs()
        if (cooldown > 0L) {
            throw IllegalStateException("Gemini rate-limit pause: retry in ${cooldown / 1000L}s.")
        }
        val key = keyStore.readApiKey()
            ?: throw IllegalStateException("Gemini API key is not saved on this device.")
        val imagePart = JSONObject()
            .put(
                "inlineData",
                JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            )
            .put("mediaResolution", JSONObject().put("level", "MEDIA_RESOLUTION_HIGH"))
        // The full screenshot is the analysis source, while the floating candle window
        // displays the exact full-width vertical crop (14.5%..67.5%) from that screenshot.
        // Give Gemini an explicit coordinate contract so its structures land on the same
        // original candles instead of being interpreted as whole-screen coordinates.
        val effectivePrompt = if (prompt.contains("chart_annotations")) {
            prompt + CHART_ANNOTATION_CONTRACT
        } else prompt
        val textPart = JSONObject().put("text", effectivePrompt)
        val requestJson = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(imagePart).put(textPart))
            ))
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("maxOutputTokens", 16384)
                .put("thinkingConfig", JSONObject().put("thinkingLevel", "HIGH")))

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", key)
            .header("Content-Type", "application/json")
            .post(requestJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                scheduleRateLimitCooldown(response.header("Retry-After"), body, response.code)
                val detail = try {
                    JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
                } catch (_: Exception) { "" }
                throw IllegalStateException(
                    "Gemini screenshot request failed (HTTP ${response.code}): ${detail.ifBlank { body.take(220) }}"
                )
            }
            val root = try { JSONObject(body) } catch (_: Exception) {
                throw IllegalStateException("Gemini returned an unreadable API response.")
            }
            val candidates = root.optJSONArray("candidates")
            val candidate = candidates?.optJSONObject(0)
                ?: throw IllegalStateException(
                    "Gemini returned no analysis candidate. ${root.optJSONObject("promptFeedback")?.toString().orEmpty()}".trim()
                )
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
            val rawText = buildString {
                if (parts != null) for (index in 0 until parts.length()) {
                    append(parts.optJSONObject(index)?.optString("text").orEmpty())
                }
            }.trim()
            if (rawText.isBlank()) {
                throw IllegalStateException(
                    "Gemini received the screenshot but returned no text analysis (finish: ${candidate.optString("finishReason", "unknown")})."
                )
            }
            val jsonText = rawText
                .removePrefix("```json").removePrefix("```")
                .removeSuffix("```").trim()
            val parsed = try { JSONObject(jsonText) } catch (_: Exception) {
                val start = jsonText.indexOf('{')
                val end = jsonText.lastIndexOf('}')
                if (start >= 0 && end > start) {
                    try { JSONObject(jsonText.substring(start, end + 1)) } catch (_: Exception) { null }
                } else null
            } ?: throw IllegalStateException("Gemini read the screenshot but did not return the required structured chart JSON.")
            nextRequestAllowedAtMs = 0L
            rateLimitBackoffMs = INITIAL_RATE_LIMIT_BACKOFF_MS
            return parsed
        }
    }

    fun close() {
        nextRequestAllowedAtMs = 0L
        rateLimitBackoffMs = INITIAL_RATE_LIMIT_BACKOFF_MS
    }

    private companion object {
        const val MODEL = "gemini-3.8-flash"
        private const val CHART_ANNOTATION_CONTRACT = """

            PRECISE CHART-OVERLAY ANNOTATION CONTRACT:
            The Android candle window displays the ORIGINAL MT5 pixels cropped from the
            full screenshot: full screenshot width, vertical range y=14.5% through y=67.5%.
            Gemini still analyses the complete, uncropped screenshot. For chart_annotations,
            express every x/y coordinate RELATIVE TO THAT DISPLAYED CROP, not relative to
            the full phone screenshot and not relative to the whole app window:
            - x=0.0 is the left edge of the displayed crop; x=1.0 is its right edge.
            - y=0.0 is the top edge at 14.5% of the full screenshot; y=1.0 is the
              bottom edge at 67.5% of the full screenshot.
            - Anchor points to the actual visible candle wick, candle body, or price level.
              Do not estimate positions from memory or place labels in empty unrelated space.
            - Use normalized numeric coordinates from 0.0 to 1.0. Never return screen pixels.
            - If the candle chart is covered, too small, or cannot be mapped confidently,
              return an empty chart_annotations array rather than guessed coordinates.

            Return up to 16 chart_annotations. Every object must use:
            {"kind":"HORIZONTAL_LINE|TREND_LINE|MARKER|LABEL",
             "x1":0.0,"y1":0.0,"x2":1.0,"y2":1.0,
             "label":"short visible structure name",
             "direction":"BULLISH|BEARISH|NEUTRAL",
             "price_level":"exact visible price or NONE"}.
            x2 and y2 are required for TREND_LINE; other kinds may repeat x1/y1.
            Use these drawing conventions:
            - HORIZONTAL_LINE: support, resistance, equal highs/lows, BOS or CHOCH level.
              The line is drawn across the chart at y1; anchor x1/y1 on the actual level.
            - TREND_LINE: connect two actual swing points (for example HL-to-HH or LH-to-LL).
            - MARKER: mark the exact candle wick/turning point for HH, HL, LH, LL or a
              liquidity sweep. Put the label at that same point.
            - Also mark a clearly justified potential BUY POINT or SELL POINT on the exact
              candle/price area that supports the setup. Use label BUY POINT or SELL POINT,
              direction BULLISH or BEARISH, and MARKER kind. These are visual analysis
              annotations only, not orders or Robot execution commands. Do not force a point
              when neither side has a defensible setup.
            - LABEL: place a text label at the exact relevant candle/level without a line.
            - Label swing points explicitly as HH, HL, LH, LL. Label breaks as BOS ↑/↓
              or CHOCH ↑/↓ only when the screenshot proves the break.
            - Label horizontal zones SUPPORT or RESISTANCE and include the exact price in
              price_level only when legible. Do not invent numeric prices.
            - Use BULLISH for green structures, BEARISH for red structures, NEUTRAL for
              yellow structures. Keep labels short and avoid covering candle bodies.
            - Prefer the most important visible swing points, support/resistance, and
              confirmed structure breaks. Do not draw every candle or create decorative
              structures. Each drawing must be supported by visible chart pixels.
            - The chart annotations are a transparent overlay on the original MT5 chart.
              Never alter, recreate, recolour, or replace the candlesticks or indicators.
        """
        const val INITIAL_RATE_LIMIT_BACKOFF_MS = 15_000L
        const val MAX_RATE_LIMIT_BACKOFF_MS = 120_000L
        val RETRY_DELAY_PATTERN = Regex("""retryDelay\s*:\s*"(\d+(?:\.\d+)?)s""", RegexOption.IGNORE_CASE)
    }
}
