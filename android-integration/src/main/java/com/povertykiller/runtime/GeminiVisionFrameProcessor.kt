package com.povertykiller.runtime

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Direct, stateless Gemini REST client. The API key is never placed in the URL or logs. */
class GeminiVisionFrameProcessor(private val keyStore: GeminiApiKeyStore) : VisionFrameProcessor {

    fun testConnection(): String {
        val prompt = "Reply with exactly this JSON object and no other text: {\"connected\":true,\"model\":\"gemini-3.1-flash-lite\"}"
        val response = request(prompt, null)
        if (extractText(response).isBlank()) throw IllegalStateException("Gemini returned an empty response.")
        return "Gemini API connection successful · $MODEL"
    }

    override fun processFrame(jpeg: ByteArray, capturedAtEpochMs: Long): VisionFrameResult {
        if (jpeg.isEmpty()) throw IllegalArgumentException("The captured MT5 image is empty.")
        val prompt = """
            You are the chart-reading AI for POVERTY KILLER. Inspect this current screenshot only.
            This is observation and testing, NOT permission to place a trade. Never claim an order was sent.
            Read only information clearly visible in the chart. If the screenshot is not clearly a MetaTrader
            chart, or the instrument/timeframe cannot be read confidently, set chart_visible=false and decision=WAIT.
            The only permitted instrument for this test is EUR/USD (EURUSD or EURUSDm). Do not infer missing
            prices, indicators, candles, or timeframe. If uncertain, WAIT.
            Return one JSON object with exactly these fields:
            chart_visible (boolean), symbol (string), timeframe (string; M1,M5,M15,M30,H1,H4,D1,W1,MN1 or empty),
            decision (BUY, SELL, or WAIT), confidence (number 0 to 1), rationale (short string),
            invalidation (short string), setup_strength (weak, moderate, strong, or unknown).
            Do not include markdown fences or extra fields.
        """.trimIndent()
        val parsed = JSONObject(extractText(request(prompt, jpeg)))
        val visible = parsed.optBoolean("chart_visible", false)
        val symbol = parsed.optString("symbol", "")
        val timeframe = parsed.optString("timeframe", "").uppercase()
        val decision = parsed.optString("decision", "WAIT").uppercase()
        val confidence = parsed.optDouble("confidence", Double.NaN)
        val rationale = parsed.optString("rationale", "No rationale supplied.").take(240)
        val invalidation = parsed.optString("invalidation", "").take(160)
        val normalizedSymbol = symbol.trim().uppercase().replace("/", "").removeSuffix("M")
        val identityOk = visible && normalizedSymbol == "EURUSD"
        val timeframeOk = timeframe in SUPPORTED_TIMEFRAMES
        val decisionOk = decision in setOf("BUY", "SELL", "WAIT")
        val confidenceOk = confidence.isFinite() && confidence in 0.0..1.0
        val accepted = identityOk && timeframeOk && decisionOk && confidenceOk
        val message = if (accepted) {
            "Gemini $decision · " + (confidence * 100).toInt() + "% · $timeframe · $rationale" +
                if (invalidation.isNotBlank()) " · Invalidation: $invalidation" else ""
        } else {
            "Gemini could not verify a clear EUR/USD chart, timeframe or valid response. AI must WAIT."
        }
        return VisionFrameResult(identityOk && timeframeOk, symbol, timeframe, accepted, message)
    }

    private fun request(prompt: String, jpeg: ByteArray?): JSONObject {
        val apiKey = keyStore.readApiKey()
            ?: throw IllegalStateException("Gemini API key is not saved on this device. Open Settings and add it.")
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (jpeg != null) {
            parts.put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)))
            )
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.2)
                .put("maxOutputTokens", 500).put("responseMimeType", "application/json"))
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
                val detail = try { JSONObject(responseText).optJSONObject("error")?.optString("message") }
                    catch (_: Exception) { null }
                throw IllegalStateException("Gemini API returned HTTP $status" +
                    if (!detail.isNullOrBlank()) ": " + detail.take(220) else ".")
            }
            return JSONObject(responseText)
        } finally {
            connection.disconnect()
        }
    }

    private fun extractText(response: JSONObject): String {
        val candidates = response.optJSONArray("candidates") ?: JSONArray()
        val candidate = candidates.optJSONObject(0)
            ?: throw IllegalStateException("Gemini returned no response candidate.")
        val content = candidate.optJSONObject("content")
            ?: throw IllegalStateException("Gemini response did not contain text.")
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
        private const val READ_TIMEOUT_MS = 25_000
        private val SUPPORTED_TIMEFRAMES = setOf("M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1")
    }
}
