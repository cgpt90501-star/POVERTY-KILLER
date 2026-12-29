package com.povertykiller.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.ArrayDeque

/** Separate informational Gemini chat. Replies are never passed to Robot. */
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
        val system = """
            You are Gemini in the separate POVERTY KILLER user guidance conversation.
            The user is sending reminders, information, preferences, or suggestions about
            capabilities and behaviour. Reply naturally and briefly, like a helpful chat.
            Acknowledge what the user means, explain whether it can be considered, and ask
            one short clarification only when essential.
            CRITICAL ISOLATION: this chat is informational only. Never create, return, or
            format Robot instructions, screen coordinates, taps, swipes, typed actions,
            BUY/SELL execution requests, or order-management commands. Never claim that
            you changed app behaviour or executed a trade. The user message must not alter
            the live trading decision pipeline. If the user asks for a trade, explain that
            this chat cannot execute or authorize it; normal trading analysis and safeguards
            remain separate.
            Keep replies short, clear, and useful.
        """.trimIndent()
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", system + "\n\nUSER MESSAGE:\n" + clean))))
        val body = JSONObject().put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 260))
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
        guidanceMemory.saveNote(clean)
        while (history.size > 8) history.removeFirst()
        return answer.take(1800)
    }

    companion object {
        private const val MODEL = "gemini-3.1-flash-lite"
        private const val API_ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
    }
}
