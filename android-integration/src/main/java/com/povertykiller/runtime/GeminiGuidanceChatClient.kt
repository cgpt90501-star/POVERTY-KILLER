package com.povertykiller.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.ArrayDeque

/** Separate market conversation. Only a Gemini-authored proposal explicitly approved by the user becomes persistent mindset; chat never drives Robot directly. */
class GeminiGuidanceChatClient(
    private val keyStore: GeminiApiKeyStore,
    private val guidanceMemory: GeminiGuidanceMemory
) {
    private val history = ArrayDeque<Pair<String, String>>()

    @Synchronized
    fun send(message: String): String {
        val clean = message.trim().take(1800)
        require(clean.isNotBlank()) { "Type a message first." }
        val apiKey = keyStore.readApiKey()
            ?: throw IllegalStateException("Gemini API key is not saved. Add it in app Settings first.")
        val contents = JSONArray()
        history.forEach { (role, text) ->
            contents.put(JSONObject().put("role", role)
                .put("parts", JSONArray().put(JSONObject().put("text", text))))
        }
        contents.put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", clean))))
        val system = """
            You are Gemini, the user's conversational trading partner inside POVERTY KILLER.
            This is a genuine, open-ended conversation about the financial markets, the visible
            MT5 chart, trading decisions, positions, entries, exits, timeframes, and position size.
            Speak naturally and remember the conversation. The user may ask what you are seeing,
            why you are waiting, what the market is doing, or may give preferences and instructions
            such as a preferred lot size, a change in trading approach, or when to be more selective.
            Discuss those instructions honestly and acknowledge them. Do not force the user into
            fixed questions or canned replies. Ask a brief clarification only when the instruction
            is genuinely ambiguous.
            The latest visible market context, if supplied, is a recent observation and may be stale.
            Never invent a live price, candle, balance, order, or current market fact. If there is
            no fresh chart observation, say so and explain that the trading brain will reassess
            when it receives the next MT5 frame.
            IMPORTANT SEPARATION: this conversation is not the Robot control channel. Do not output
            machine-readable Robot instructions, coordinates, taps, swipes, or pretend a trade was
            placed. User trading preferences and instructions are saved as context for the separate
            autonomous vision/trading brain, which considers them during its next analysis. They do
            not pause that brain, and the brain continues operating when this chat is closed.
            The trading brain must still verify visible MT5 fields and use its own market judgement;
            a broad request to trade frequently is not a command to force low-quality entries.
            Keep replies natural, direct, and useful.
            If the user asks to change a persistent operating rule, evaluate the request and explain
            your view naturally. Only when you agree that a clear, safe, self-contained rule should
            be proposed, add exactly one final line in this format:
            MINDSET PROPOSAL: [complete operating instruction]
            Do not add this line for ordinary discussion, questions, or requests you do not endorse.
            This is only a proposal; it is not saved unless the user deliberately approves it in the app.
        """.trimIndent()
        val marketContext = guidanceMemory.readLatestMarketContext()
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system +
                "\n\nRECENT MT5 OBSERVATION (may be stale):\n" +
                marketContext.ifBlank { "No recent MT5 observation is available." }))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.65).put("maxOutputTokens", 420))
        val connection = URL("$API_ROOT/$MODEL:generateContent").openConnection() as HttpURLConnection
        val answer: String
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 45_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try { JSONObject(responseText).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw IllegalStateException("Gemini API returned HTTP $status" + if (!detail.isNullOrBlank()) ": " + detail.take(160) else ".")
            }
            val parts = JSONObject(responseText).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini returned no readable reply.")
            answer = (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text", "").orEmpty() }.trim()
            if (answer.isBlank()) throw IllegalStateException("Gemini returned an empty reply.")
        } finally {
            connection.disconnect()
        }
        history.addLast("user" to clean)
        history.addLast("model" to answer)
        while (history.size > 8) history.removeFirst()
        return answer.take(1800)
    }

    /** Called only by the explicit user approval control, never by ordinary chat send. */
    fun approveMindset(instruction: String): ApprovedMindset =
        guidanceMemory.approveMindset(instruction)

    fun currentApprovedMindset(): ApprovedMindset? = guidanceMemory.readApprovedMindset()

    companion object {
        private const val MODEL = "gemini-3.1-flash-lite"
        private const val API_ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
    }
}
