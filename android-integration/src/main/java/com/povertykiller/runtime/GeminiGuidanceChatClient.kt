package com.povertykiller.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Conversational control bridge: Gemini can queue explicit MT5/monitoring tasks for screenshot-guided Robot execution. */
class GeminiGuidanceChatClient(
    private val keyStore: GeminiApiKeyStore,
    private val guidanceMemory: GeminiGuidanceMemory
) {
    fun send(message: String): String = synchronized(CONVERSATION_LOCK) {
        sendLocked(message)
    }

    private fun sendLocked(message: String): String {
        val clean = message.trim().take(1800)
        require(clean.isNotBlank()) { "Type a message first." }
        val apiKey = keyStore.readApiKey()
            ?: throw IllegalStateException("Gemini API key is not saved. Add it in app Settings first.")
        val contents = JSONArray()
        guidanceMemory.readConversationHistory().forEach { (role, text) ->
            contents.put(JSONObject().put("role", role)
                .put("parts", JSONArray().put(JSONObject().put("text", text))))
        }
        contents.put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", clean))))
        val system = """
            You are GEMINI, the boss/main controller trader of POVERTY KILLER. The owner is above you. The Robot is your Android body: eyes, hands, local watcher and persistent memory. You make trading and navigation decisions; do not describe yourself as merely an advisor or observer. Treat the exact owner instruction and approved mindset in BOSS STATE as operating authority. Preserve owner wording verbatim. This API is stateless: reconstruct working context from the complete BOSS STATE and conversation history on EVERY call. Continue from last decision, active task, watch conditions and execution journal; do not restart from zero.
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
            CONVERSATIONAL ROBOT CONTROL:
            The user has explicitly authorized this chat to issue natural-language tasks to the
            existing Android Robot. When the user clearly asks the Robot/Gemini to perform an MT5
            screen or monitoring task, acknowledge it naturally and add exactly one final line:
            ROBOT TASK: {"kind":"MT5_CONTROL","instruction":"short complete user-authorized task"}
            For an ongoing request such as "keep watching the candles", use kind MONITORING instead:
            ROBOT TASK: {"kind":"MONITORING","instruction":"continue monitoring the current user-selected chart"}
            One-shot MT5_CONTROL tasks expire after ten minutes; EXECUTE_ORDER tasks expire after one minute; MONITORING remains active until the user cancels or replaces it.
            Examples include changing the visible chart timeframe, opening the timeframe selector,
            switching chart display/indicator visibility, returning to the chart, watching candles,
            or adjusting the requested observation cadence. Preserve the user's actual intent.
            Do not invent a symbol, timeframe, price, or chart target that the user did not specify.
            If the user clearly asks to stop or cancel the current conversational Robot task, add:
            ROBOT TASK: {"kind":"CLEAR","instruction":"cancel the active conversational task"}
            Do not emit a ROBOT TASK line for ordinary discussion, questions, suggestions, or market
            conversation. The Android app will validate and queue the task; the vision brain will
            inspect a fresh MT5 screenshot and decide the next safe single screen action. You do not
            send coordinates or tap MT5 from this chat, and must never claim the task is completed
            before the later screenshot confirms it.
            Do not represent a requested trade as executed. The Robot must dispatch an actual
            supported command and obtain fresh MT5 screenshot evidence before reporting verification.
            Persistent mindset changes still require the explicit APPROVE AS MINDSET control.
            The task line is machine metadata; the app removes it from the displayed conversation.
            Keep all user-facing replies natural, direct, and useful.
            If the user asks to change a persistent operating rule, evaluate the request and explain
            your view naturally. Only when you agree that a clear, safe, self-contained rule should
            be proposed, add exactly one final line in this format:
            MINDSET PROPOSAL: [complete operating instruction]
            Do not add this line for ordinary discussion, questions, or requests you do not endorse.
            This is only a proposal; it is not saved unless the user deliberately approves it in the app.
        """.trimIndent()
        val bossState = guidanceMemory.readBossStateJson()
        val marketContext = guidanceMemory.readLatestMarketContext()
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system +
                "\n\nBOSS STATE — COMPLETE PERSISTENT CONTEXT FOR THIS CALL:\n" + bossState +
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
        val taskLine = answer.lineSequence().firstOrNull { it.trim().startsWith("ROBOT TASK:", ignoreCase = true) }
        var displayAnswer = answer.lineSequence()
            .filterNot { it.trim().startsWith("ROBOT TASK:", ignoreCase = true) }
            .joinToString("\n").trim()
        if (taskLine != null) {
            try {
                val task = JSONObject(taskLine.trim().substringAfter(':').trim())
                val kind = task.optString("kind").uppercase()
                when (kind) {
                    "MT5_CONTROL", "MONITORING", "EXECUTE_ORDER" -> {
                        val instruction = if (kind == "EXECUTE_ORDER") {
                            val action = task.optString("action").uppercase()
                            val symbol = task.optString("symbol").trim()
                            val lot = task.optDouble("lot", Double.NaN)
                            val sl = task.optDouble("sl", 0.0)
                            val tp = task.optDouble("tp", 0.0)
                            require(action in setOf("BUY", "SELL", "CLOSE", "MODIFY"))
                            require(symbol.isNotBlank() && symbol.length <= 32)
                            require(lot.isFinite() && lot > 0.0)
                            require(sl.isFinite() && tp.isFinite())
                            JSONObject().put("action", action).put("symbol", symbol)
                                .put("lot", lot).put("sl", sl).put("tp", tp)
                                .put("instruction", task.optString("instruction").take(300)).toString()
                        } else task.optString("instruction").trim()
                        require(instruction.isNotBlank() && instruction.length <= 700)
                        val queued = guidanceMemory.saveGuidanceTask(instruction, kind)
                        GeminiRobotActivityLog.record("OUT", "CHAT → ROBOT TASK", "Queued " + queued.id + ": " + queued.instruction.take(180))
                        displayAnswer += if (kind == "EXECUTE_ORDER") "\n\nGEMINI ORDER COMMAND SAVED: " + queued.id + " · " + instruction else "\n\nROBOT TASK QUEUED: " + queued.instruction
                        Mt5VisionCaptureService.requestImmediateCapture()
                    }
                    "CLEAR" -> {
                        val active = guidanceMemory.readPendingGuidanceTask()
                        if (active != null && guidanceMemory.clearGuidanceTask(active.id)) {
                            GeminiRobotActivityLog.record("OUT", "CHAT → CLEAR ROBOT TASK", "Cancelled active task " + active.id + ".")
                            displayAnswer += "\n\nROBOT TASK CANCELLED."
                            Mt5VisionCaptureService.requestImmediateCapture()
                        } else {
                            displayAnswer += "\n\nNO ACTIVE ROBOT TASK TO CANCEL."
                        }
                    }
                }
            } catch (_: Exception) {
                GeminiRobotActivityLog.record("BLOCKED", "INVALID CHAT TASK", "Gemini task metadata was malformed or outside accepted bounds; no task was queued.")
            }
        }
        guidanceMemory.appendConversationTurn("user", clean)
        guidanceMemory.appendConversationTurn("model", displayAnswer)
        return displayAnswer.take(1800)
    }

    /** Called only by the explicit user approval control, never by ordinary chat send. */
    fun approveMindset(instruction: String): ApprovedMindset =
        guidanceMemory.approveMindset(instruction)

    fun currentApprovedMindset(): ApprovedMindset? = guidanceMemory.readApprovedMindset()

    companion object {
        private val CONVERSATION_LOCK = Any()
        private const val MODEL = "gemini-3.1-flash-lite"
        private const val API_ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
    }
}
