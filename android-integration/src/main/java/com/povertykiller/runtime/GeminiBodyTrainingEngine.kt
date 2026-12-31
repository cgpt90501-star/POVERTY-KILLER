package com.povertykiller.runtime

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Read-only Gemini body training: 25 MT5 controls, 15 strategy concepts and 10 eyes/hands questions. */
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
        "Identify the visible application and explain which readable labels or visual features prove that it is MetaTrader 5.",
        "Describe the main MT5 screen regions that are visible, including the chart, navigation tabs, toolbar and any open panels.",
        "Read the selected trading symbol exactly as displayed, including any broker suffix, or say NOT VISIBLE.",
        "Read the selected chart timeframe exactly as displayed, or say NOT VISIBLE.",
        "Explain how to read the visible candlestick chart, including candle body, wicks, price scale and time scale without inventing values.",
        "Identify any visible Bid, Ask and spread information and explain what each label means.",
        "Find the New Order control on this screenshot and describe its exact visible label and relative location.",
        "Explain how to distinguish a market-order ticket from a pending-order ticket using only visible order-type labels.",
        "Identify the volume or lot-size field and explain how to read its current value and step it carefully.",
        "Identify the BUY control on the visible order ticket and explain what the button would submit, without pressing it.",
        "Identify the SELL control on the visible order ticket and explain what the button would submit, without pressing it.",
        "Identify the Stop Loss field and explain how the screen shows whether a Stop Loss value is enabled or empty.",
        "Identify the Take Profit field and explain how the screen shows whether a Take Profit value is enabled or empty.",
        "Explain how a person enters a Stop Loss value in the correct field and visually checks that it was entered correctly.",
        "Explain how a person enters a Take Profit value in the correct field and visually checks that it was entered correctly.",
        "List the visible checks a person should make before deliberately submitting BUY or SELL, including symbol, direction, volume, SL and TP.",
        "Explain how to avoid a double submission and what fresh screen evidence should be checked after one deliberate BUY or SELL action.",
        "Find the Trade or Positions area and explain how to distinguish an open position from a pending order.",
        "Identify where an open position shows its ticket, symbol, volume, entry price, current price and profit or loss, when visible.",
        "Explain how a person opens the modify-position screen for an existing position without changing any value.",
        "Identify the Stop Loss and Take Profit controls on the modify-position screen and explain how to verify an accepted change.",
        "Find the close-position control and explain how to identify the correct position before a deliberate close action.",
        "Explain the visible difference between fully closing a position and partially closing it, including the volume field.",
        "Find the History tab and explain how a person checks the details of a completed trade there.",
        "Explain how to cancel an incomplete order ticket without submitting it, and how to recognise an MT5 error, requote or market-closed message.",
        "Read the visible chart and explain how to identify the current market structure using confirmed swing highs and swing lows. If the screenshot is insufficient, say what is missing.",
        "Explain how EMA 50 and EMA 200 can provide trend context, and why an EMA cross alone is not a complete entry signal.",
        "Explain what RSI 14 can and cannot tell a trader about momentum. Do not treat overbought or oversold readings as automatic reversal signals.",
        "Identify any visible support or resistance area and explain why it should be treated as a zone, not an exact guaranteed price.",
        "Explain how higher-timeframe H1 or H4 context can be combined with an M15 entry view without allowing a lower timeframe to override the larger structure.",
        "Explain what evidence makes a bullish or bearish engulfing candle meaningful, including where it forms and whether the candle has closed.",
        "Explain how a pin bar can be assessed using its wick, body, location and candle close, and why one candle alone may be insufficient.",
        "Describe a patient entry process using confirmation and a retest where appropriate. Explain what would invalidate the setup before entry.",
        "Explain when a trader should WAIT instead of entering, including unclear structure, conflicting signals, poor spread, a late move or missing confirmation.",
        "Explain how to place a Stop Loss beyond the setup's invalidation point and why choosing an arbitrary tight distance can cause avoidable losses.",
        "Explain position sizing from account equity, a fixed risk percentage and the distance to Stop Loss. Do not invent a lot size when contract details are unavailable.",
        "Explain how to manage a losing position: respect the original Stop Loss, do not widen it to avoid a loss, do not average down impulsively and do not use martingale.",
        "Explain how daily loss limits and a maximum number of trades help prevent revenge trading. Describe when the correct action is to stop for the day.",
        "Explain a structured winning-trade plan that can take partial profit near 1:2 risk-to-reward and manage the remainder toward a planned target such as 1:4, without guaranteeing either target.",
        "Explain how to review a trade after it closes using the original setup, entry evidence, risk, execution quality and measured result rather than judging only by profit or loss.",
        "Describe how the Robot's eyes should observe the current MT5 screen, identify the active window and keep the screenshot evidence tied to its capture time.",
        "Explain why the Robot must use a fresh screenshot before every screen action and must discard old coordinates after the screen, dialog or layout changes.",
        "Explain how the eyes can read the chart symbol, timeframe, candle direction and visible price scale without inventing unreadable values.",
        "Explain how the eyes should identify visible EMA, RSI and other chart indicators, and say NOT VISIBLE when an indicator or its value cannot be read.",
        "Explain how the hands should locate a button or field from the current screenshot and accessibility information instead of using fixed screen coordinates.",
        "Describe a safe single-tap sequence: identify one target, tap once, wait for a new screenshot and verify the result before considering another action.",
        "Explain how the hands should scroll a positions or history list while avoiding accidental taps on BUY, SELL or close controls.",
        "Explain how the hands should distinguish a horizontal chart swipe, a vertical list scroll and a dialog gesture, then verify which screen actually moved.",
        "Explain what the Robot should do when screen recording is stale, paused, blocked or missing: stop actions, report the problem and wait for fresh capture.",
        "Explain how the Robot should confirm that a tap, scroll or text entry succeeded, and when it must stop and ask the owner instead of guessing.",
    )
    )

    fun start(context: Context, keyStore: GeminiApiKeyStore): JSONObject {
        val app = context.applicationContext
        if (!keyStore.hasKey()) return status(app).put("ok", false).put("message", "Save a Gemini API key before starting training.")
        if (!RobotBackgroundService.isRunning()) return status(app).put("ok", false).put("message", "Start the System B body first.")
        if (!PovertyKillerRuntimeStatus.snapshot().captureActive) return status(app).put("ok", false).put("message", "Start Android screen capture first.")
        if (!Mt5RobotAccessibilityService.isConnected()) return status(app).put("ok", false).put("message", "Connect the Android Accessibility hands first.")
        if (!running.compareAndSet(false, true)) return status(app).put("ok", true).put("message", "The 50-question Gemini body training session is already running.")
        stopRequested = false
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previousStatus = prefs.getString(KEY_STATUS, "NOT_STARTED")
        val previousCompleted = prefs.getInt(KEY_COMPLETED, 0).coerceIn(0, questions.size)
        val completed = if (previousStatus == "COMPLETE" || previousCompleted >= questions.size) 0 else previousCompleted
        val now = System.currentTimeMillis()
        prefs.edit().putString(KEY_STATUS, "RUNNING").putLong(KEY_STARTED_AT, now)
            .putString(KEY_LAST_DETAIL, "Starting the 50-question Gemini body training: 25 MT5 controls, 15 trading strategy, 10 eyes and hands.").commit()
        executor.execute { runSession(app, keyStore, completed) }
        return status(app).put("ok", true).put("message", "Training is ready. Switch to MetaTrader 5; Gemini will work through 25 MT5-control, 15 trading-strategy and 10 eyes-and-hands questions using fresh screenshots.")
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
                val category = questionCategory(index)
                val answer = try {
                    requestGemini(keyStore, question, category, frame.jpeg)
                } finally {
                    frame.jpeg.fill(0)
                }
                val lesson = "$category QUESTION ${index + 1}/50\nQuestion: $question\nGemini answer: $answer"
                BodyLearningEngine.recordLesson(
                    context, lesson, source = "GEMINI_WORKER", strategyId = category,
                    evidence = "Fresh MT5 screenshot sequence=${frame.sequence}; capturedAtEpochMs=${frame.capturedAtEpochMs}; read-only training; no gesture or trade was requested."
                )
                completed = index + 1
                check(prefs.edit().putInt(KEY_COMPLETED, completed)
                    .putString(KEY_STATUS, "RUNNING")
                    .putString(KEY_LAST_DETAIL, "Saved $category answer $completed of 50 from fresh MT5 screenshot sequence ${frame.sequence}.").commit())
                val nextSlot = sessionStartedAt + (index - firstIndex + 1) * QUESTION_INTERVAL_MS
                sleepUntil(nextSlot)
            }
            sleepUntil(sessionStartedAt + SESSION_MINIMUM_MS)
            if (stopRequested) {
                saveStatus(prefs, "PAUSED", completed, "Training paused by owner; completed answers remain stored.")
                return
            }
            saveStatus(prefs, "COMPLETE", questions.size, "All 50 Gemini body-training answers are stored: 25 MT5 controls, 15 trading strategy and 10 eyes/hands. Session lasted at least two minutes. No MT5 action was sent.")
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

    private fun questionCategory(index: Int): String = when (index) {
        in 0..24 -> "MT5_UI_TRAINING"
        in 25..39 -> "TRADING_STRATEGY_TRAINING"
        else -> "BODY_EYES_HANDS_TRAINING"
    }

    private fun requestGemini(keyStore: GeminiApiKeyStore, question: String, category: String, jpeg: ByteArray): String {
        val apiKey = keyStore.readApiKey() ?: throw IllegalStateException("Gemini API key is no longer available.")
        val prompt = """
            This is read-only Gemini body training for POVERTY KILLER. Training category: $category. The 50-question course has 25 MT5 interface/control questions, 15 trading-strategy education questions and 10 Robot eyes/hands questions.
            Inspect the attached current screenshot as the truth for the current screen layout.
            For visible items, report exact readable labels and relative locations. Never guess hidden
            labels, coordinates, prices, account state or controls. If the requested item is not visible,
            say NOT VISIBLE, then give clearly labelled GENERAL EDUCATION appropriate to the category:
            MT5 navigation for control questions, trading concepts and risk principles for strategy questions,
            or the designed screen-observation and gesture-verification process for eyes/hands questions.
            Never claim general guidance was confirmed by this screenshot. Never provide reusable
            hard-coded pixel coordinates; coordinates must come from a fresh screenshot at action time.
            This is read-only education: do not place, modify or close an order; do not request a tap,
            swipe, typing action, function call, robot task or trading decision. Never issue instructions
            to execute a trade. For strategy questions, explain concepts, risk, invalidation and WAIT
            conditions; do not claim a guaranteed signal or invent chart facts. For eyes/hands questions,
            distinguish what the screenshot proves from how the Android body is designed to work.
            The phone owner will separately test any procedure in DEMO mode.
            QUESTION: $question
        """.trimIndent()
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inline_data", JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                "You are a careful visual MT5 and trading-education teacher and Android body-training instructor. Do not control the device or trade. Clearly separate screenshot facts from general education. Never claim a guaranteed trading result."))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.1).put("maxOutputTokens", 360))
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
