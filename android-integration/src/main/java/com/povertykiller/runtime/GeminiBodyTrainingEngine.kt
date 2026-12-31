package com.povertykiller.runtime

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Read-only Gemini MT5 training: 50 questions, each paired with a fresh in-memory screenshot. */
object GeminiBodyTrainingEngine {
    private const val PREFS = "pk_gemini_body_training"
    private const val KEY_STATUS = "status"
    private const val KEY_COMPLETED = "completed"
    private const val KEY_STARTED_AT = "started_at"
    private const val KEY_LAST_DETAIL = "last_detail"
    private const val SESSION_MINIMUM_MS = 120_000L
    private const val QUESTION_INTERVAL_MS = 2_400L
    private const val MAX_FRAME_AGE_MS = 5_000L
    private const val FRAME_WAIT_MS = 120_000L

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PK-Gemini-Body-Training").apply { isDaemon = true }
    }
    private val running = AtomicBoolean(false)
    @Volatile private var stopRequested = false
    @Volatile private var lastFrameSequence = 0L

    private val questions = listOf(
        "Identify the visible application and explain what visual evidence proves it is MetaTrader 5.",
        "Describe the screen orientation and the main visible regions without guessing hidden content.",
        "Read the chart symbol exactly as displayed, including any broker suffix, or say NOT VISIBLE.",
        "Read the chart timeframe exactly as displayed, or say NOT VISIBLE.",
        "Point out the visible chart area and distinguish it from toolbars, tabs and order panels.",
        "Identify the visible New Order control, its exact label and its location relative to the screen edges.",
        "Explain how a person can open the MT5 order ticket from this exact screen without submitting an order.",
        "Identify the visible Trade tab or positions area and explain how a person can open it.",
        "On this screenshot, identify the BUY control if it is visible; describe its label and relative location only.",
        "On this screenshot, identify the SELL control if it is visible; describe its label and relative location only.",
        "Identify the volume or lot-size field if visible and explain how its current value is displayed.",
        "Explain how a person can focus and edit the volume field without changing any other field.",
        "Identify any order-type selector visible and list only the options actually readable on screen.",
        "Explain how to distinguish a market order ticket from a pending-order ticket using visible labels.",
        "Identify the Stop Loss field if visible and explain how a user can tell whether it is enabled.",
        "Identify the Take Profit field if visible and explain how a user can tell whether it is enabled.",
        "Explain how a person can enter a Stop Loss value and verify that the value appears in the correct field.",
        "Explain how a person can enter a Take Profit value and verify that the value appears in the correct field.",
        "Identify the final BUY or SELL submission button on the ticket, but do not press it or recommend pressing it.",
        "Explain what visible checks should be completed before a user deliberately submits a market order.",
        "Identify the close, cancel or back control that exits an order ticket without submitting it.",
        "Explain how to avoid double-tapping a BUY or SELL submission control.",
        "Describe what visible evidence would show that the order ticket is still open and no order was submitted.",
        "Describe what visible evidence would confirm that an order was actually opened after a deliberate user action.",
        "Identify where the order or position ticket number appears, if it is visible.",
        "Explain how to distinguish an open position from a pending order using visible MT5 labels.",
        "Identify where the position's volume, entry price, current price and profit/loss are shown, if visible.",
        "Explain how a person can open the modify-position interface for an existing position without changing it.",
        "Identify the Stop Loss and Take Profit controls in the modify-position interface if visible.",
        "Explain how a person can verify that a changed Stop Loss or Take Profit was accepted on screen.",
        "Identify the close-position control and explain what screen evidence appears before a close is confirmed.",
        "Explain how to distinguish a full close from a partial close using the visible controls and volume.",
        "Identify the History tab and explain how it differs from the current Trade tab.",
        "Explain where a person can inspect a completed order in account history.",
        "Identify any visible error, requote or market-closed message and explain what it means without guessing.",
        "Explain how to verify minimum lot size and volume step from MT5's visible symbol specification screen.",
        "Explain how to recognize a broker symbol suffix and why the exact displayed symbol must be preserved.",
        "Identify any visible bid, ask or spread information and explain which labels support that reading.",
        "Describe the safest way to return from the order ticket to the chart without submitting an order.",
        "Explain how the user can confirm the currently selected chart before opening an order ticket.",
        "Describe which screen elements may move when the phone rotates or display size changes.",
        "Explain why coordinates must be recalculated from a fresh screenshot instead of reused from an old image.",
        "Identify any visible overlay or floating control that could cover an MT5 button and explain how to avoid tapping through it.",
        "Explain how to verify that the intended symbol and volume still appear immediately before a deliberate order submission.",
        "Explain how to recognize that an MT5 button is disabled or unavailable from visible evidence.",
        "Describe what the body should do if the BUY, SELL, Stop Loss or Take Profit control cannot be identified confidently.",
        "Explain how a person can cancel an incomplete order ticket and confirm that the chart is visible again.",
        "Describe the screenshot evidence needed after each individual UI action before another action is considered.",
        "Explain how to detect that MT5 has changed to a different screen or dialog and why the previous coordinates are no longer safe.",
        "Summarize the visible MT5 navigation path for opening and reviewing an order ticket, while explicitly stating that this training session must not place or modify an order."
    )

    fun start(context: Context, keyStore: GeminiApiKeyStore): JSONObject {
        val app = context.applicationContext
        if (!keyStore.hasKey()) return status(app).put("ok", false).put("message", "Save a Gemini API key before starting training.")
        if (!RobotBackgroundService.isRunning()) return status(app).put("ok", false).put("message", "Start the System B body first.")
        if (!PovertyKillerRuntimeStatus.snapshot().captureActive) return status(app).put("ok", false).put("message", "Start Android screen capture first.")
        if (!Mt5RobotAccessibilityService.isConnected()) return status(app).put("ok", false).put("message", "Connect the Android Accessibility hands first.")
        if (!running.compareAndSet(false, true)) return status(app).put("ok", true).put("message", "The 50-question Gemini training session is already running.")
        stopRequested = false
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previousStatus = prefs.getString(KEY_STATUS, "NOT_STARTED")
        val previousCompleted = prefs.getInt(KEY_COMPLETED, 0).coerceIn(0, questions.size)
        val completed = if (previousStatus == "COMPLETE" || previousCompleted >= questions.size) 0 else previousCompleted
        val now = System.currentTimeMillis()
        prefs.edit().putString(KEY_STATUS, "RUNNING").putLong(KEY_STARTED_AT, now)
            .putString(KEY_LAST_DETAIL, "Starting the read-only 50-question MT5 screen training.").commit()
        executor.execute { runSession(app, keyStore, completed) }
        return status(app).put("ok", true).put("message", "Training is ready. Switch to MetaTrader 5; Gemini will begin asking the 50 questions with fresh MT5 screenshots.")
    }

    fun stop(context: Context): JSONObject {
        stopRequested = true
        return status(context).put("ok", true).put("message", "Training stop requested. The current Gemini request will finish before stopping.")
    }

    fun status(context: Context): JSONObject {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val completed = prefs.getInt(KEY_COMPLETED, 0).coerceIn(0, questions.size)
        return JSONObject().put("status", prefs.getString(KEY_STATUS, "NOT_STARTED"))
            .put("completed", completed).put("total", questions.size)
            .put("startedAt", prefs.getLong(KEY_STARTED_AT, 0L))
            .put("lastDetail", prefs.getString(KEY_LAST_DETAIL, "").orEmpty())
            .put("running", running.get())
    }

    private fun runSession(context: Context, keyStore: GeminiApiKeyStore, firstIndex: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var completed = firstIndex
        var sessionStartedAt = 0L
        try {
            for (index in firstIndex until questions.size) {
                if (stopRequested) {
                    saveStatus(prefs, "PAUSED", completed, "Training paused by owner; completed answers remain stored.")
                    return
                }
                val frame = awaitFreshMt5Frame()
                if (frame == null) {
                    val detail = if (stopRequested) "Training paused by owner; completed answers remain stored."
                        else "Training paused because a fresh MT5 screenshot or foreground confirmation was unavailable. Return to MT5 and resume."
                    saveStatus(prefs, "PAUSED", completed, detail)
                    return
                }
                if (sessionStartedAt == 0L) {
                    sessionStartedAt = System.currentTimeMillis()
                    prefs.edit().putLong(KEY_STARTED_AT, sessionStartedAt).commit()
                }
                val question = questions[index]
                val answer = try {
                    requestGemini(keyStore, question, frame.jpeg)
                } finally {
                    frame.jpeg.fill(0)
                }
                val lesson = "MT5 UI TRAINING QUESTION ${index + 1}/50\nQuestion: $question\nGemini visual answer: $answer"
                BodyLearningEngine.recordLesson(
                    context, lesson, source = "GEMINI_WORKER", strategyId = "MT5_UI_TRAINING",
                    evidence = "Fresh MT5 screenshot sequence=${frame.sequence}; capturedAtEpochMs=${frame.capturedAtEpochMs}; read-only training; no gesture or trade was requested."
                )
                completed = index + 1
                check(prefs.edit().putInt(KEY_COMPLETED, completed)
                    .putString(KEY_STATUS, "RUNNING")
                    .putString(KEY_LAST_DETAIL, "Saved Gemini answer $completed of 50 from MT5 screenshot sequence ${frame.sequence}.").commit())
                val nextSlot = sessionStartedAt + (index - firstIndex + 1) * QUESTION_INTERVAL_MS
                sleepUntil(nextSlot)
            }
            sleepUntil(sessionStartedAt + SESSION_MINIMUM_MS)
            if (stopRequested) {
                saveStatus(prefs, "PAUSED", completed, "Training paused by owner; completed answers remain stored.")
                return
            }
            saveStatus(prefs, "COMPLETE", questions.size, "All 50 Gemini questions and screenshot-based answers are stored. Session lasted at least two minutes. No MT5 action was sent.")
        } catch (error: Exception) {
            saveStatus(prefs, "FAILED", completed, "Training stopped at question ${completed + 1}/50: ${(error.message ?: error.javaClass.simpleName).take(180)}. Completed answers are saved and can be resumed.")
        } finally {
            running.set(false)
            stopRequested = false
        }
    }

    private fun awaitFreshMt5Frame(): BodyRecordedFrame? {
        val deadline = System.currentTimeMillis() + FRAME_WAIT_MS
        while (System.currentTimeMillis() <= deadline && !stopRequested) {
            if (Mt5RobotAccessibilityService.activePackage() == RobotInstructionRouter.MT5_PACKAGE) {
                val frame = BodyScreenRecordingBuffer.latest()
                if (frame != null && frame.sequence > lastFrameSequence &&
                    System.currentTimeMillis() - frame.capturedAtEpochMs in 0L..MAX_FRAME_AGE_MS
                ) {
                    lastFrameSequence = frame.sequence
                    return frame
                }
                frame?.jpeg?.fill(0)
            }
            Thread.sleep(250L)
        }
        return null
    }

    private fun requestGemini(keyStore: GeminiApiKeyStore, question: String, jpeg: ByteArray): String {
        val apiKey = keyStore.readApiKey() ?: throw IllegalStateException("Gemini API key is no longer available.")
        val prompt = """
            This is question-only MT5 interface training for the Android body of POVERTY KILLER.
            Inspect the attached current screenshot as the truth for the current screen layout.
            For visible items, report exact readable labels and relative locations. Never guess hidden
            labels, coordinates, prices, account state or controls. If the requested item is not visible,
            say NOT VISIBLE, then you may give clearly labelled GENERAL MT5 GUIDANCE about the usual
            navigation path and name the screen the owner should open to teach the body that step.
            Never claim general guidance was confirmed by this screenshot. Never provide reusable
            hard-coded pixel coordinates; coordinates must come from a fresh screenshot at action time.
            This is read-only education: do not place, modify or close an order; do not request a tap,
            swipe, typing action, function call, robot task or trading decision. Never issue instructions
            to execute a trade. The phone owner will separately test any procedure in DEMO mode.
            QUESTION: $question
        """.trimIndent()
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                "You are a careful visual MT5 interface teacher. Use only the attached screenshot. Do not control the device or trade. Clearly separate visible facts from general navigation guidance."))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.1).put("maxOutputTokens", 260))
        val connection = URL("https://generativelanguage.googleapis.com/v1beta/models/${GeminiVisionFrameProcessor.MODEL}:generateContent")
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw IllegalStateException("Gemini HTTP $code" + if (detail.isNullOrBlank()) "." else ": " + detail.take(140))
            }
            val candidates = JSONObject(response).optJSONArray("candidates")
                ?: throw IllegalStateException("Gemini returned no training answer.")
            val responseParts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini returned no readable training answer.")
            val answer = (0 until responseParts.length()).joinToString("") {
                responseParts.optJSONObject(it)?.optString("text").orEmpty()
            }.trim()
            if (answer.isBlank()) throw IllegalStateException("Gemini returned an empty training answer.")
            return answer.take(1800)
        } finally {
            connection.disconnect()
        }
    }

    private fun saveStatus(prefs: android.content.SharedPreferences, state: String, completed: Int, detail: String) {
        check(prefs.edit().putString(KEY_STATUS, state).putInt(KEY_COMPLETED, completed)
            .putString(KEY_LAST_DETAIL, detail.take(500)).commit())
    }

    private fun sleepUntil(targetEpochMs: Long) {
        while (!stopRequested) {
            val remaining = targetEpochMs - System.currentTimeMillis()
            if (remaining <= 0L) return
            Thread.sleep(remaining.coerceAtMost(250L))
        }
    }
}
