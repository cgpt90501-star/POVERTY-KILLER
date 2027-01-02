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
        val textPart = JSONObject().put("text", prompt)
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
        const val INITIAL_RATE_LIMIT_BACKOFF_MS = 15_000L
        const val MAX_RATE_LIMIT_BACKOFF_MS = 120_000L
        val RETRY_DELAY_PATTERN = Regex("""retryDelay\s*:\s*"(\d+(?:\.\d+)?)s""", RegexOption.IGNORE_CASE)
    }
}
