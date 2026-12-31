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
        val userParts = JSONArray().put(JSONObject().put("text", clean))
        val latestFrame = LatestMt5FrameCache.snapshot()
        if (latestFrame != null) {
            userParts.put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", android.util.Base64.encodeToString(latestFrame.first, android.util.Base64.NO_WRAP))))
            latestFrame.first.fill(0)
        }
        contents.put(JSONObject().put("role", "user").put("parts", userParts))
        val system = """
            You are GEMINI, the boss/main controller trader of POVERTY KILLER. The owner is above you. The Robot is your Android body: eyes, hands, local watcher and persistent memory. You make trading and navigation decisions; do not describe yourself as merely an advisor or observer. Treat owner_instruction_verbatim in BOSS STATE as the highest operating authority. It outranks the approved mindset and every Gemini preference. Never silently ignore, paraphrase or contradict it. Preserve owner wording verbatim. If a device or platform limitation prevents compliance, state the limitation honestly. This API is stateless: reconstruct working context from the complete BOSS STATE and conversation history on EVERY call. Continue from last decision, active task, watch conditions and execution journal; do not restart from zero. The body_training_lessons field contains stored answers from the 25 MT5-control, 15 trading-strategy and 10 eyes/hands training sections; treat them as learning notes only, never as verified coordinates, market facts or permission to act. Reinspect every current screenshot and require fresh visual confirmation.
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
            Use the available structured function tools for commands instead of relying on natural-language
            keywords. Use execute_order for BUY, SELL, CLOSE or MODIFY; set_watch for local conditions;
            set_next_wake for the next observation time; tap, swipe and type_text for one visible action
            intent; capture_again for a fresh frame; update_mindset only to propose a rule for owner approval;
            ask_user when required details are missing; and wait when no action is justified.
            The app validates every structured argument and the visual controller must re-check the screen.
            ROBOT TASK: {"kind":"EXECUTE_ORDER","action":"BUY","symbol":"exact visible MT5 symbol","lot":0.01,"sl":0,"tp":0,"instruction":"brief reason"}
            Use action BUY, SELL, CLOSE or MODIFY as appropriate. Use the exact symbol the owner
            names or the latest verified MT5 chart/position shows. BUY/SELL require an explicit
            positive lot; preserve the owner-requested volume. CLOSE must identify the visible
            position by ticket or explicit volume. MODIFY must include at least one explicitly
            requested new SL or TP; encode only supplied fields. Do not invent missing values.
            If required details are missing, ask the owner and do not emit a task.
            For chart navigation, use:
            ROBOT TASK: {"kind":"MT5_CONTROL","instruction":"short complete user-authorized task"}
            For ongoing observation, use:
            ROBOT TASK: {"kind":"MONITORING","instruction":"continue monitoring the current user-selected chart"}
            One-shot MT5_CONTROL tasks expire after ten minutes; EXECUTE_ORDER tasks expire after one minute; MONITORING remains active until the owner cancels or replaces it.
            For cancellation, use:
            ROBOT TASK: {"kind":"CLEAR","instruction":"cancel the active conversational task"}
            Do not emit a ROBOT TASK line for ordinary discussion or questions. The app persists the
            structured task and wakes the vision controller. Robot then performs the requested
            workflow through visible MT5 controls, one action per screenshot, and captures a fresh
            screenshot after each action. Never say an order is open, modified or closed until a
            later screenshot visibly verifies that exact result. Never invent coordinates or claim
            a tap itself proves execution.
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
        val functionDeclarations = JSONArray()
            .put(JSONObject()
                .put("name", "execute_order")
                .put("description", "Issue a structured owner-authorized MT5 order command. Robot must visually validate the matching ticket and verify the result on a later screenshot.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("action", JSONObject().put("type", "STRING").put("enum", JSONArray().put("BUY").put("SELL").put("CLOSE").put("MODIFY")))
                        .put("symbol", JSONObject().put("type", "STRING"))
                        .put("lot", JSONObject().put("type", "NUMBER"))
                        .put("sl", JSONObject().put("type", "NUMBER"))
                        .put("tp", JSONObject().put("type", "NUMBER"))
                        .put("ticket", JSONObject().put("type", "STRING"))
                        .put("instruction", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("action").put("symbol").put("instruction"))))
            .put(JSONObject()
                .put("name", "set_watch")
                .put("description", "Ask Robot to monitor a visible MT5 condition and wake Gemini when it is observed. This tool never places orders.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("type", JSONObject().put("type", "STRING").put("enum", JSONArray().put("PRICE_ABOVE").put("PRICE_BELOW").put("CANDLE_CLOSE").put("TIME_AT").put("PNL_ABOVE").put("PNL_BELOW").put("SPREAD_ABOVE").put("SPREAD_BELOW").put("TEXT_CONTAINS")))
                        .put("value", JSONObject().put("type", "NUMBER"))
                        .put("match", JSONObject().put("type", "STRING"))
                        .put("reason", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("type").put("value").put("reason"))))
            .put(JSONObject()
                .put("name", "set_next_wake")
                .put("description", "Set the next Gemini observation delay in milliseconds. Does not execute a trade.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("delay_ms", JSONObject().put("type", "INTEGER"))
                        .put("reason", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("delay_ms").put("reason"))))
            .put(JSONObject()
                .put("name", "capture_again")
                .put("description", "Request one fresh screenshot of the currently visible MT5 screen.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("reason", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("reason"))))
            .put(JSONObject()
                .put("name", "update_mindset")
                .put("description", "Propose a persistent operating rule. Never save it; the owner must approve it with the app's explicit approval control.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("instruction", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("instruction"))))
            .put(JSONObject()
                .put("name", "ask_user")
                .put("description", "Ask the owner for a missing detail needed to safely interpret an instruction.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("question", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("question"))))
            .put(JSONObject()
                .put("name", "wait")
                .put("description", "Choose WAIT and do not request a Robot action.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject().put("reason", JSONObject().put("type", "STRING")))))
            .put(JSONObject()
                .put("name", "tap")
                .put("description", "Request one visible MT5 tap. Coordinates must be based on a current screenshot; Robot rechecks the screen before acting.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("x", JSONObject().put("type", "NUMBER"))
                        .put("y", JSONObject().put("type", "NUMBER"))
                        .put("reason", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("x").put("y").put("reason"))))
            .put(JSONObject()
                .put("name", "swipe")
                .put("description", "Request one visible MT5 swipe. Coordinates must be based on a current screenshot; Robot rechecks the screen before acting.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("x", JSONObject().put("type", "NUMBER"))
                        .put("y", JSONObject().put("type", "NUMBER"))
                        .put("end_x", JSONObject().put("type", "NUMBER"))
                        .put("end_y", JSONObject().put("type", "NUMBER"))
                        .put("duration_ms", JSONObject().put("type", "INTEGER"))
                        .put("reason", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("x").put("y").put("end_x").put("end_y").put("reason"))))
            .put(JSONObject()
                .put("name", "type_text")
                .put("description", "Request text entry only into a visibly focused MT5 field. Never type passwords or credentials.")
                .put("parameters", JSONObject().put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("text", JSONObject().put("type", "STRING"))
                        .put("reason", JSONObject().put("type", "STRING")))
                    .put("required", JSONArray().put("text").put("reason"))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system +
                "\n\nBOSS STATE — COMPLETE PERSISTENT CONTEXT FOR THIS CALL:\n" + bossState +
                "\n\nRECENT MT5 OBSERVATION (may be stale):\n" +
                marketContext.ifBlank { "No recent MT5 observation is available." }))))
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", functionDeclarations)))
            .put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "AUTO")))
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
            val textAnswer = (0 until parts.length()).joinToString("") {
                parts.optJSONObject(it)?.optString("text", "").orEmpty()
            }.trim()
            val functionCall = (0 until parts.length()).mapNotNull { index ->
                parts.optJSONObject(index)?.optJSONObject("functionCall")
            }.firstOrNull()
            val functionTask = functionCall?.let { call ->
                val name = call.optString("name").lowercase()
                val args = call.optJSONObject("args") ?: JSONObject()
                when (name) {
                    "execute_order" -> JSONObject().put("kind", "EXECUTE_ORDER")
                        .put("action", args.optString("action"))
                        .put("symbol", args.optString("symbol"))
                        .put("lot", if (args.has("lot")) args.opt("lot") else JSONObject.NULL)
                        .put("sl", if (args.has("sl")) args.opt("sl") else JSONObject.NULL)
                        .put("tp", if (args.has("tp")) args.opt("tp") else JSONObject.NULL)
                        .put("ticket", args.optString("ticket", ""))
                        .put("instruction", args.optString("instruction"))
                    "set_watch" -> {
                        val watchType = args.optString("type").uppercase()
                        val watchValue = args.optDouble("value", Double.NaN)
                        require(watchType in setOf("PRICE_ABOVE", "PRICE_BELOW", "CANDLE_CLOSE", "TIME_AT", "PNL_ABOVE", "PNL_BELOW", "SPREAD_ABOVE", "SPREAD_BELOW", "TEXT_CONTAINS"))
                        require(watchValue.isFinite() && (watchType in setOf("PNL_ABOVE", "PNL_BELOW", "TEXT_CONTAINS") || watchValue > 0.0))
                        require(watchType != "TEXT_CONTAINS" || args.optString("match").isNotBlank())
                        JSONObject().put("kind", "MONITORING")
                            .put("instruction", JSONObject().put("type", watchType)
                                .put("value", watchValue).put("match", args.optString("match"))
                                .put("reason", args.optString("reason")).toString())
                    }
                    "set_next_wake" -> JSONObject().put("kind", "SET_NEXT_WAKE")
                        .put("delay_ms", args.optLong("delay_ms", 0L)).put("reason", args.optString("reason"))
                    "capture_again" -> JSONObject().put("kind", "CAPTURE_AGAIN").put("reason", args.optString("reason"))
                    "update_mindset" -> JSONObject().put("kind", "UPDATE_MINDSET").put("instruction", args.optString("instruction"))
                    "ask_user" -> JSONObject().put("kind", "ASK_USER").put("question", args.optString("question"))
                    "wait" -> JSONObject().put("kind", "WAIT").put("reason", args.optString("reason"))
                    "tap" -> {
                        val x = args.optDouble("x", Double.NaN)
                        val y = args.optDouble("y", Double.NaN)
                        require(x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0)
                        JSONObject().put("kind", "MT5_CONTROL")
                            .put("instruction", JSONObject().put("action", "TAP")
                                .put("x", x).put("y", y).put("reason", args.optString("reason")).toString())
                    }
                    "swipe" -> {
                        val x = args.optDouble("x", Double.NaN)
                        val y = args.optDouble("y", Double.NaN)
                        val endX = args.optDouble("end_x", Double.NaN)
                        val endY = args.optDouble("end_y", Double.NaN)
                        require(listOf(x, y, endX, endY).all { it.isFinite() && it in 0.0..1.0 })
                        JSONObject().put("kind", "MT5_CONTROL")
                            .put("instruction", JSONObject().put("action", "SWIPE")
                                .put("x", x).put("y", y).put("end_x", endX).put("end_y", endY)
                                .put("duration_ms", args.optLong("duration_ms", 350L).coerceIn(150L, 1200L))
                                .put("reason", args.optString("reason")).toString())
                    }
                    "type_text" -> {
                        val text = args.optString("text")
                        require(text.isNotBlank() && text.length <= 120 && text.none { it.isISOControl() })
                        JSONObject().put("kind", "MT5_CONTROL")
                            .put("instruction", JSONObject().put("action", "TYPE_TEXT")
                                .put("text", text).put("reason", args.optString("reason")).toString())
                    }
                    else -> null
                }
            }
            val machineLine = functionTask?.let { "ROBOT TASK: " + it.toString() }.orEmpty()
            answer = listOf(textAnswer, machineLine).filter { it.isNotBlank() }.joinToString("\n").trim()
            if (answer.isBlank()) throw IllegalStateException("Gemini returned no text or supported structured command.")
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
                    "SET_NEXT_WAKE" -> {
                        val delay = task.optLong("delay_ms", 0L).coerceIn(1_000L, 120_000L)
                        val reason = task.optString("reason").take(180)
                        guidanceMemory.saveNextWake(System.currentTimeMillis() + delay, delay, reason)
                        Mt5VisionCaptureService.requestNextCapture(delay)
                        displayAnswer += "\n\nGEMINI NEXT WAKE SET: " + delay + " ms · " + reason
                    }
                    "CAPTURE_AGAIN" -> {
                        Mt5VisionCaptureService.requestImmediateCapture()
                        displayAnswer += "\n\nGEMINI REQUESTED ONE FRESH MT5 SCREENSHOT."
                    }
                    "UPDATE_MINDSET" -> {
                        val proposal = task.optString("instruction").trim()
                        require(proposal.isNotBlank() && proposal.length <= 1200)
                        displayAnswer += "\n\nMINDSET PROPOSAL: " + proposal
                    }
                    "ASK_USER" -> {
                        val question = task.optString("question").trim()
                        require(question.isNotBlank() && question.length <= 500)
                        displayAnswer += "\n\n" + question
                    }
                    "WAIT" -> {
                        displayAnswer += "\n\nGEMINI WAIT: " +
                            task.optString("reason").take(180).ifBlank { "No Robot action requested." }
                    }
                    "MT5_CONTROL", "MONITORING", "EXECUTE_ORDER" -> {
                        val instruction = if (kind == "EXECUTE_ORDER") {
                            val action = task.optString("action").uppercase()
                            val symbol = task.optString("symbol").trim()
                            val lot = task.optDouble("lot", Double.NaN)
                            val sl = task.optDouble("sl", Double.NaN)
                            val tp = task.optDouble("tp", Double.NaN)
                            val ticket = task.optString("ticket", "").trim().take(40)
                            val hasSl = task.has("sl") && !task.isNull("sl")
                            val hasTp = task.has("tp") && !task.isNull("tp")
                            require(action in setOf("BUY", "SELL", "CLOSE", "MODIFY"))
                            require(symbol.isNotBlank() && symbol.length <= 32)
                            require(action !in setOf("BUY", "SELL") || lot.isFinite() && lot > 0.0) {
                                "BUY/SELL needs an explicit positive lot size."
                            }
                            require(action != "CLOSE" || ticket.isNotBlank() || lot.isFinite() && lot > 0.0) {
                                "CLOSE needs a visible position ticket or explicit position volume."
                            }
                            require(action != "MODIFY" || hasSl || hasTp) {
                                "MODIFY needs at least one explicit new SL or TP value."
                            }
                            require(!hasSl || sl.isFinite() && sl >= 0.0)
                            require(!hasTp || tp.isFinite() && tp >= 0.0)
                            require(ticket.isBlank() || ticket.matches(Regex("[A-Za-z0-9._:-]+")))
                            JSONObject().put("action", action).put("symbol", symbol)
                                .put("lot", if (lot.isFinite()) lot else JSONObject.NULL)
                                .put("sl", if (hasSl) sl else JSONObject.NULL)
                                .put("tp", if (hasTp) tp else JSONObject.NULL)
                                .put("ticket", ticket)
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
