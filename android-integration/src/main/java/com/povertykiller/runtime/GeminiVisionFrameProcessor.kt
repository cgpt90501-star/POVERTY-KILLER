package com.povertykiller.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/** Stateful Gemini agent adapter with bounded session memory and no broker execution. */
/** In-memory latest MT5 frame shared by chat and autonomous Gemini calls; never written to disk. */
object LatestMt5FrameCache {
    private const val MAX_AGE_MS = 45_000L
    @Volatile private var latestJpeg: ByteArray? = null
    @Volatile private var capturedAtEpochMs: Long = 0L

    @Synchronized
    fun update(jpeg: ByteArray, capturedAt: Long) {
        latestJpeg?.fill(0)
        latestJpeg = jpeg.copyOf()
        capturedAtEpochMs = capturedAt
    }

    @Synchronized
    fun snapshot(now: Long = System.currentTimeMillis()): Pair<ByteArray, Long>? {
        val current = latestJpeg ?: return null
        val age = now - capturedAtEpochMs
        if (age !in 0L..MAX_AGE_MS) return null
        return current.copyOf() to capturedAtEpochMs
    }

    @Synchronized
    fun clear() {
        latestJpeg?.fill(0)
        latestJpeg = null
        capturedAtEpochMs = 0L
    }
}

class GeminiVisionFrameProcessor(
    private val keyStore: GeminiApiKeyStore,
    private val guidanceMemory: GeminiGuidanceMemory? = null,
    private val executionLedger: RobotExecutionLedger? = null
) : VisionFrameProcessor {
    private val liveSession = GeminiLiveVideoSession(keyStore)
    private val requestLock = java.util.concurrent.locks.ReentrantLock()
    private val sessionHistory = ArrayDeque<String>()
    private var frameNumber = 0

    @Synchronized fun resetSession() {
        liveSession.close()
        sessionHistory.clear()
        frameNumber = 0
    }

    // The test reads one fresh still image from the existing MT5 rolling buffer.
    fun testConnection(): String {
        // The screenshot itself is the input. Do not block the test on Android's focused-app identity;
        // floating windows can change accessibility focus while the MT5 chart remains on screen.
        val frame = BodyScreenRecordingBuffer.latest()
            ?: throw IllegalStateException("No MT5 screenshot is available. Start screen observation while MetaTrader 5 is visible, then test Gemini.")
        try {
            val age = System.currentTimeMillis() - frame.capturedAtEpochMs
            if (age !in 0L..2_500L) {
                throw IllegalStateException("The latest MT5 screenshot is not fresh yet. Keep MT5 visible while the screen recorder captures the next frame, then test again.")
            }
            if (!requestLock.tryLock()) {
                throw IllegalStateException("Gemini is already analysing an MT5 screenshot. Wait for that result, then test again.")
            }
            try {
                val testPrompt = """
                    Read this ONE still JPEG screenshot from the user's MetaTrader 5 display.
                    This is a screenshot-reading test, not a video/live session. Inspect the image visually.
                    Return exactly one JSON object with:
                    screenshot_read (boolean), mt5_visible (boolean), chart_visible (boolean),
                    symbol (string or NOT READABLE), timeframe (string or NOT READABLE),
                    readability (CLEAR, PARTIAL, OBSCURED, UNREADABLE),
                    visible_evidence (short description of what you can actually read),
                    limitation (short string or empty).
                    Do not guess prices, symbol, timeframe, candles or indicators. If unreadable, say so.
                """.trimIndent()
                val result = liveSession.analyze(testPrompt, frame.jpeg)
                val read = result.optBoolean("screenshot_read", false)
                val visible = result.optBoolean("chart_visible", false)
                val symbol = result.optString("symbol", "NOT READABLE")
                val readability = result.optString("readability", "UNKNOWN")
                if (!read) throw IllegalStateException("Gemini received the screenshot but did not confirm that it read it.")
                return "Screenshot analysis test passed. MT5 visible: ${result.optBoolean("mt5_visible", false)}; chart visible: $visible; symbol: $symbol; readability: $readability."
            } finally {
                requestLock.unlock()
            }
        } finally {
            frame.jpeg.fill(0)
        }
    }

    override fun retryAfterMs(): Long = liveSession.retryAfterMs()

    @Synchronized
    override fun processFrame(jpeg: ByteArray, capturedAtEpochMs: Long): VisionFrameResult {
        if (jpeg.isEmpty()) throw IllegalArgumentException("The captured MT5 image is empty.")
        if (capturedAtEpochMs <= 0L || System.currentTimeMillis() - capturedAtEpochMs > MAX_FRAME_AGE_MS) {
            throw IllegalArgumentException("The MT5 screen frame is stale. AI must WAIT.")
        }
        LatestMt5FrameCache.update(jpeg, capturedAtEpochMs)
        frameNumber += 1
        GeminiRobotActivityLog.record("OUT", "FRAME → GEMINI", "Sending one fresh MT5 JPEG screenshot #$frameNumber (${jpeg.size} bytes, captured ${capturedAtEpochMs}) for Gemini image analysis. No video or recording is sent.")
        val prior = sessionHistory.joinToString("\n") { "- $it" }.ifBlank { "No previous observations in this session." }
        val activeGuidanceTask = guidanceMemory?.readPendingGuidanceTask()
        val failedTestRecord = if (activeGuidanceTask?.kind == "EXECUTE_ORDER") {
            executionLedger?.latest()?.takeIf {
                it.optString("stage") == "FAILED" &&
                    it.optLong("updatedAt", 0L) >= activeGuidanceTask.createdAtEpochMs
            }
        } else null
        if (failedTestRecord != null) {
            val screenshotPath = executionLedger?.attachFailureScreenshot(failedTestRecord.optString("id"), jpeg)
            val failedAction = try { JSONObject(activeGuidanceTask!!.instruction).optString("action") } catch (_: Exception) { "TEST" }
            GeminiRobotActivityLog.record(
                if (screenshotPath != null) "FAILED" else "BLOCKED",
                "TEST $failedAction FAILURE SCREENSHOT",
                if (screenshotPath != null) "Exact failed step screenshot saved and linked in journal: $screenshotPath"
                else "TEST $failedAction failed; screenshot could not be saved."
            )
        }
        val guidanceTaskContext = activeGuidanceTask?.let {
            "Task ID: ${it.id}\nTask kind: ${it.kind}\nUser-authorized task: ${it.instruction}\nCreated at: ${it.createdAtEpochMs}\nExpires at: ${if (it.expiresAtEpochMs > 0L) it.expiresAtEpochMs else "until user cancels or replaces it"}"
        } ?: "No active conversational Robot task."
        val bossState = guidanceMemory?.readCompactVisionBossStateJson() ?: "{}"
        val foregroundPackage = Mt5RobotAccessibilityService.visibleMt5Package()
        val pendingExecutionRecord = executionLedger?.latest()?.takeIf {
            it.optString("stage") in setOf("DISPATCHING", "AWAITING_FRESH_EVIDENCE", "FRESH_EVIDENCE_RECEIVED", "UNCERTAIN")
        }
        val pendingExecution = pendingExecutionRecord?.let {
            "Command ID: ${it.optString("id")}\nCurrent stage: ${it.optString("stage")}\n" +
                "Original dispatch detail: ${it.optString("dispatchDetail").ifBlank { it.optString("detail") }}"
        } ?: "No command is currently awaiting visual verification."
        val prompt = """
            ROLE AND PURPOSE:
            You are Gemini, an intelligent visual reasoning assistant. Examine the actual still screenshot
            attached to this request and independently work out what is visible and what it means.
            Do not follow a hard-coded candle-reading recipe or assume a particular symbol, timeframe,
            indicator, market condition or chart layout. Use your own visual reasoning and explain the
            evidence you can genuinely see. The user may have floating windows, panels and other screen
            elements visible; understand the screenshot as a whole and distinguish the MT5 chart from
            those other elements. If something is covered or too small to read, say so.

            IMAGE INPUT:
            - The attached JPEG is the visual source of truth for this observation.
            - It is one still screenshot, not a video, recording or sequence.
            - Do not rely on Android foreground-app labels, accessibility focus, OCR text supplied by the
              application, external prices, hidden data or assumptions about what should be on screen.
            - Identify whether an MT5 chart is actually visible from the pixels. If it is not visible,
              report that honestly; do not infer visibility from application metadata.
            - Read whatever useful details the screenshot supports. You choose which visual clues,
              chart features, indicators, structure, price action or context matter to the analysis.
            - Never invent a symbol, timeframe, price, spread, candle value, indicator reading, level,
              order state or event. Mark unreadable or uncertain information clearly.
            - Analyse the chart and instrument currently selected by the user in MT5. Support any symbol
              exactly as shown, including suffixes such as EURUSDm or XAUUSDm, and any timeframe MT5 presents.
            - The screenshot is the sole visual evidence. Read and respect whatever timeframe is visible.
              Use your own reasoning rather than a fixed-indicator signal generator or a mandatory candle recipe.
            - Read EMA periods from visible labels rather than guessing from colours. Read RSI period/value only when legible.
              Consider visible indicators as evidence, not requirements.
            - The existing floating candle window uses the full screenshot width and vertical range
              vertical range 14.5% through 67.5%; its copied candle window excludes the lower RSI pane.
              The original screenshot sent to Gemini remains the full screen.

            INDEPENDENT REASONING:
            - Think freely about the chart and the surrounding visible context. Do not force every
              observation into a predefined pattern or claim that a structure exists when the image
              does not support it.
            - You may discuss any meaningful bullish, bearish, neutral, developing or unclear evidence.
              Explain why, distinguish observation from interpretation, and mention important
              alternative explanations or uncertainty where useful.
            - Provide useful market context and possible areas of interest only when supported by the
              screenshot. Do not manufacture exact entry, stop-loss or take-profit prices.
            - You may return chart annotations when you can anchor them confidently to visible pixels.
              Otherwise leave annotations empty. Never redraw or alter the original chart image.
            - Choose the next observation time based on what you see. Use local watch conditions only for events the existing local watcher can genuinely observe; do not pretend it can detect
              visual-only pattern changes. Supported watch types include PRICE_ABOVE, PRICE_BELOW, SPREAD_ABOVE,
              SPREAD_BELOW, CANDLE_CLOSE and TIME_AT.
            - Examine BOTH BUY and SELL opportunities symmetrically, but do not force a directional answer. Consider visible market structure.
              WAIT means no new entry is justified by Gemini's visual analysis; the independent Robot manages its own strategy and positions.
            - You must NEVER create, redraw, recolour, smooth, replace or fabricate candles or EMA/RSI lines.
              Original MT5 pixels remain unchanged; chart annotations are temporary overlay metadata only.
            - Use the Robot's local event filter sparingly. Do not create watches for every small price movement.
              Keep a stable id for each unchanged condition. Keep the delay between 1000 and 300000 milliseconds.
            - Choose next_capture_delay_ms adaptively from the screenshot. next_capture_delay_ms (integer 1000..300000) is the returned observation interval.
            - The Robot's filtered event state below may summarize visible MT5 text and the selected chart.
              This context is not a replacement for the screenshot.

            ROLE BOUNDARY:
            - You are GEMINI, the MT5 visual market-analysis assistant, NOT the Robot.
            - You are the visual reasoning assistant, not the phone controller or order executor.
            - Do not tap, swipe, type, navigate MT5, submit, modify or close an order.
            - next_action must always be WAIT.

            - Do not tap, swipe, type, navigate MT5, submit, modify or close orders.
            - Keep next_action as WAIT and all action coordinates at zero. The independent Robot and
              its existing systems remain responsible for their own strategy and actions.
            - When checking a pending Robot action, report only what this screenshot visibly proves.
              report only what this screenshot visibly confirms. Do not execute or repeat the action. A dispatched gesture is not proof of success.
            - Gemini analysis is supporting information; it must not replace or control the Robot.

            CURRENT CONTEXT:
            PENDING ROBOT EXECUTION:
            $pendingExecution

            Current owner-requested analysis context:
            $guidanceTaskContext

            APPROVED SHARED INSTRUCTION ROOM:
            The exact owner_instruction_verbatim field in BOSS STATE is the highest application-level instruction.
            The approved mindset is the next-priority persistent rule.
            ACTIVE USER-AUTHORIZED GEMINI CHAT TASK:
            The active user-authorized chat task above is a separate short-lived screen/monitoring request.
            Treat it as analysis focus only; do not perform UI actions. Without an active user-authorized chat task, next_options are suggestions only. Keep task status ACTIVE until the owner cancels
            or replaces it. keep task status ACTIVE until the owner cancels or replaces it. Do not guess coordinates.
            VERIFIED ROBOT PROCEDURE EXPERIENCE:
            Use stored verified procedures only as explanatory context; re-check every detail against this screenshot.
            Never assume old coordinates still point to the same control.
            BOSS STATE includes stored Gemini body-training lessons and recent decisions; training notes are context, not proof.

            SESSION MEMORY:
            $prior

            FRAME METADATA:
            frame_number=$frameNumber
            captured_at_epoch_ms=$capturedAtEpochMs

            GEMINI SCREENSHOT JSON OUTPUT CONTRACT:
            OUTPUT:
            Return exactly one valid JSON object. No markdown fences, no extra text.
            Include:
            mt5_screen_visible (boolean), chart_visible (boolean), symbol (string),
            timeframe (exact visible timeframe string or empty), decision (BUY, SELL or WAIT as analysis only),
            confidence (0..1), rationale (short), next_options (short optional suggestions),
            market_context, plan, current_price (exact currently visible price/quote with side label when readable, otherwise NOT READABLE),
            spread_summary (exact visible spread and its units when readable, otherwise NOT READABLE),
            next_observation (CONTINUE, REQUEST_TIMEFRAME, WAIT_FOR_CHANGE, NEED_CLEARER_SCREEN),
            next_capture_delay_ms (1000..300000), requested_timeframe, watch_for,
            watch_conditions (up to 8; id, type, value, reason, optional match),
            invalidation, chart_readability (CLEAR, PARTIAL, OBSCURED, UNREADABLE),
            trend_structure, structure_events (HH/HL/LH/LL/BOS/CHOCH with exact visible levels),
            candle_patterns, momentum_summary, liquidity_sweeps, key_price_levels,
            swing_highs, swing_lows, support_levels, resistance_levels, ema_summary, rsi_summary,
            signal_status (BUY, SELL, WAIT or SETUP FORMING),
            entry_level, stop_loss_level, take_profit_level, overlay_regions,
            chart_annotations (up to 12 objects described above),
            setup_strength (weak, moderate, strong, unknown),
            next_action (always WAIT), action_x (0), action_y (0), action_end_x (0),
            action_end_y (0), action_text (empty), action_reason (analysis-only),
            visible_order_state (OPEN, PENDING, CLOSED, REJECTED, NONE or UNKNOWN),
            command_id (empty), verified_command_id (only when verifying a Robot command),
            execution_verification (VERIFIED, FAILED, UNCERTAIN or NOT_APPLICABLE),
            execution_verification_detail, guidance_task_id (empty),
            guidance_task_status (ACTIVE,COMPLETED,NEEDS_USER,NOT_APPLICABLE), guidance_task_evidence,
            verified_action (BUY, SELL, CLOSE, MODIFY or empty), verified_symbol, verified_ticket, verified_lot, verified_sl, verified_tp.
            Do not generate a Robot command. next_action must remain WAIT.
        """.trimIndent()
        """.trimIndent()
        val parsed = try {
            requestLock.lock()
            try {
                liveSession.analyze(prompt, jpeg).also {
                    GeminiRobotActivityLog.record("IN", "GEMINI ANALYSIS", "Gemini returned structured chart and market-structure analysis from screenshot #$frameNumber.")
                }
            } finally {
                requestLock.unlock()
            }
        } catch (error: Exception) {
            GeminiRobotActivityLog.record("IN", "GEMINI ERROR", (error.message ?: error.javaClass.simpleName).take(260))
            throw error
        }
        // Gemini verifies the chart from the screenshot itself. Android package/focus
        // detection is not a prerequisite for visual analysis because floating windows
        // can own accessibility focus while the MT5 chart remains visible.
        val modelMt5ScreenVisible = parsed.optBoolean("mt5_screen_visible", false)
        val mt5ScreenVisible = modelMt5ScreenVisible
        val visible = parsed.optBoolean("chart_visible", false)
        val symbol = parsed.optString("symbol", "")
        val nextOptions = parsed.optString("next_options", "").take(220)
        val timeframe = parsed.optString("timeframe", "").uppercase()
        val decision = parsed.optString("decision", "WAIT").trim().uppercase()
            .takeIf { it in setOf("BUY", "SELL", "WAIT") } ?: "WAIT"
        val confidence = parsed.optDouble("confidence", Double.NaN)
        val rationale = parsed.optString("rationale", "No rationale supplied.").take(220)
        val context = parsed.optString("market_context", "").take(160)
        val plan = parsed.optString("plan", "").take(160)
        val nextObservation = parsed.optString("next_observation", "CONTINUE").uppercase()
        val requestedTimeframe = parsed.optString("requested_timeframe", "").uppercase()
        val requestedCaptureDelayMs = parsed.optLong("next_capture_delay_ms", 120_000L)
        val nextCaptureDelayMs = requestedCaptureDelayMs.coerceIn(1_000L, 300_000L)
        guidanceMemory?.saveNextWake(
            capturedAtEpochMs + nextCaptureDelayMs,
            nextCaptureDelayMs,
            parsed.optString("next_observation", "CONTINUE")
        )
        val watchFor = parsed.optString("watch_for", "").take(120)
        val watchConditions = try {
            val rawConditions = parsed.optJSONArray("watch_conditions") ?: JSONArray()
            (0 until minOf(rawConditions.length(), 8)).mapNotNull { index ->
                val item = rawConditions.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").trim()
                val type = item.optString("type").trim().uppercase()
                val value = item.optDouble("value", Double.NaN)
                if (id.isBlank() || type.isBlank() || !value.isFinite()) null
                else RobotWatchCondition(
                    id = id,
                    type = type,
                    value = value,
                    reason = item.optString("reason", "").take(120),
                    match = item.optString("match", "").take(80)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
        guidanceMemory?.saveRuntimeState("trade", JSONObject()
            .put("symbol", symbol)
            .put("timeframe", timeframe)
            .put("decision", decision)
            .put("visible_order_state", parsed.optString("visible_order_state", "UNKNOWN"))
            .put("position_summary", parsed.optString("position_summary", "").take(300))
            .put("pnl_visible", parsed.optString("pnl_visible", "").take(80))
            .put("observed_at_epoch_ms", capturedAtEpochMs))
        guidanceMemory?.saveRuntimeState("robot", JSONObject()
            .put("foreground_package", foregroundPackage)
            .put("mt5_screen_verified", mt5ScreenVisible)
            .put("last_action", parsed.optString("next_action", "WAIT").uppercase())
            .put("last_action_reason", parsed.optString("action_reason", "").take(160))
            .put("last_command_id", parsed.optString("command_id", "").take(80))
            .put("execution_verification", parsed.optString("execution_verification", "NOT_APPLICABLE"))
            .put("updated_at_epoch_ms", System.currentTimeMillis()))
        guidanceMemory?.saveRuntimeState("strategy", JSONObject()
            .put("phase", parsed.optString("strategy_phase", "").take(100))
            .put("watch_for", watchFor)
            .put("watch_conditions", JSONArray().also { array ->
                watchConditions.forEach { condition ->
                    array.put(JSONObject().put("id", condition.id).put("type", condition.type)
                        .put("value", condition.value).put("reason", condition.reason).put("match", condition.match))
                }
            })
            .put("next_wake_at_epoch_ms", capturedAtEpochMs + nextCaptureDelayMs)
            .put("next_wake_delay_ms", nextCaptureDelayMs))
        guidanceMemory?.saveRuntimeState("decision", JSONObject()
            .put("decision", decision)
            .put("confidence", if (confidence.isFinite()) confidence else JSONObject.NULL)
            .put("rationale", rationale)
            .put("plan", plan)
            .put("stopped_at", parsed.optString("stopped_at", "").take(160))
            .put("updated_at_epoch_ms", System.currentTimeMillis()))
        val invalidation = parsed.optString("invalidation", "").take(120)
        val robotAction = "WAIT" // Gemini supplies visual analysis only; the independent Robot owns all actions.
        val actionX = 0.0
        val actionY = 0.0
        val actionEndX = 0.0
        val actionEndY = 0.0
        val actionText = ""
        val actionReason = "Gemini visual analysis only; Robot actions remain independent."
        val orderState = parsed.optString("visible_order_state", "UNKNOWN").uppercase()
        val rawCommandId = parsed.optString("command_id", "").trim().take(80)
        val commandId = rawCommandId.takeIf { it.matches(Regex("[A-Za-z0-9._:-]{16,80}")) }
            ?: "gemini-frame-$capturedAtEpochMs"
        val verifiedCommandId = parsed.optString("verified_command_id", "").trim().take(80)
        val executionVerification = parsed.optString("execution_verification", "NOT_APPLICABLE").uppercase()
        val executionVerificationDetail = parsed.optString("execution_verification_detail", "").take(200)
        val guidanceTaskId = parsed.optString("guidance_task_id", "").trim().take(100)
        val guidanceTaskStatus = parsed.optString("guidance_task_status", "NOT_APPLICABLE").uppercase()
        val guidanceTaskEvidence = parsed.optString("guidance_task_evidence", "").trim().take(220)
        val verifiedAction = parsed.optString("verified_action", "").uppercase()
        val verifiedSymbol = parsed.optString("verified_symbol", "").trim()
        val verifiedTicket = parsed.optString("verified_ticket", "").trim()
        val verifiedLot = parsed.optDouble("verified_lot", Double.NaN)
        val verifiedSl = parsed.optDouble("verified_sl", Double.NaN)
        val verifiedTp = parsed.optDouble("verified_tp", Double.NaN)
        val expectedOrder = activeGuidanceTask?.takeIf { it.kind == "EXECUTE_ORDER" }?.let {
            try { JSONObject(it.instruction) } catch (_: Exception) { null }
        }
        val orderEvidenceMatches = expectedOrder?.let { expected ->
            val expectedAction = expected.optString("action").uppercase()
            val expectedSymbol = expected.optString("symbol").trim()
            val expectedTicket = expected.optString("ticket", "").trim()
            val expectedLot = expected.optDouble("lot", Double.NaN)
            val expectedSlPresent = expected.has("sl") && !expected.isNull("sl")
            val expectedTpPresent = expected.has("tp") && !expected.isNull("tp")
            val expectedSl = expected.optDouble("sl", Double.NaN)
            val expectedTp = expected.optDouble("tp", Double.NaN)
            val requireSlTp = expected.optBoolean("require_sl_tp", false)
            val requiredSlTpVisible = !requireSlTp ||
                (verifiedSl.isFinite() && verifiedSl > 0.0 && verifiedTp.isFinite() && verifiedTp > 0.0)
            val symbolMatches = expectedSymbol.isNotBlank() && verifiedSymbol.equals(expectedSymbol, ignoreCase = true)
            val ticketMatches = expectedTicket.isBlank() || verifiedTicket == expectedTicket
            val lotMatches = !expectedLot.isFinite() || verifiedLot.isFinite() && kotlin.math.abs(verifiedLot - expectedLot) < 0.000001
            val slMatches = !expectedSlPresent || verifiedSl.isFinite() && kotlin.math.abs(verifiedSl - expectedSl) < 0.000001
            val tpMatches = !expectedTpPresent || verifiedTp.isFinite() && kotlin.math.abs(verifiedTp - expectedTp) < 0.000001
            val stateMatches = when (expectedAction) {
                "BUY", "SELL" -> orderState == "OPEN"
                "CLOSE" -> orderState == "CLOSED"
                "MODIFY" -> orderState == "OPEN"
                else -> false
            }
            verifiedAction == expectedAction && symbolMatches && ticketMatches &&
                (expectedAction != "CLOSE" || if (expectedTicket.isNotBlank()) ticketMatches else lotMatches) &&
                (expectedAction == "CLOSE" || lotMatches) && slMatches && tpMatches &&
                requiredSlTpVisible && stateMatches
        } ?: true
        val identityOk = visible
        val decisionOk = decision in setOf("BUY", "SELL", "WAIT")
        val confidenceOk = confidence.isFinite() && confidence in 0.0..1.0
        val nextOk = nextObservation in setOf("CONTINUE", "REQUEST_TIMEFRAME", "WAIT_FOR_CHANGE", "NEED_CLEARER_SCREEN")
        val actionOk = robotAction in setOf("WAIT", "TAP", "SWIPE", "TYPE_TEXT") &&
            (robotAction !in setOf("TAP", "SWIPE") || (actionX.isFinite() && actionY.isFinite() && actionX in 0.0..1.0 && actionY in 0.0..1.0)) &&
            (robotAction != "SWIPE" || (actionEndX.isFinite() && actionEndY.isFinite() && actionEndX in 0.0..1.0 && actionEndY in 0.0..1.0)) &&
            (robotAction != "TYPE_TEXT" || actionText.isNotBlank())
        val orderStateOk = orderState in setOf("OPEN", "PENDING", "CLOSED", "REJECTED", "NONE", "UNKNOWN")
        val verificationOk = executionVerification in setOf("VERIFIED", "FAILED", "UNCERTAIN", "NOT_APPLICABLE") &&
            (verifiedCommandId.isBlank() || verifiedCommandId.matches(Regex("[A-Za-z0-9._:-]{16,80}"))) &&
            (executionVerification != "VERIFIED" || orderEvidenceMatches)
        val guidanceTaskStatusOk = guidanceTaskStatus in setOf("ACTIVE", "COMPLETED", "NEEDS_USER", "NOT_APPLICABLE")
        // Network latency can make a once-fresh screenshot stale while Gemini is responding.
        // Never dispatch an action or clear a task from evidence older than the live-frame limit.
        val frameStillFresh = (System.currentTimeMillis() - capturedAtEpochMs) in 0L..MAX_FRAME_AGE_MS
        val screenContextOk = visible || (modelMt5ScreenVisible && decision == "WAIT")
        val accepted = mt5ScreenVisible && frameStillFresh && decisionOk && screenContextOk && confidenceOk && nextOk &&
            actionOk && orderStateOk && verificationOk && guidanceTaskStatusOk
        if (executionVerification == "FAILED" && activeGuidanceTask?.kind == "EXECUTE_ORDER" &&
            pendingExecutionRecord != null
        ) {
            val failedId = verifiedCommandId.takeIf {
                it == pendingExecutionRecord.optString("id")
            } ?: pendingExecutionRecord.optString("id")
            val failedAction = try { JSONObject(activeGuidanceTask.instruction).optString("action") } catch (_: Exception) { "TEST" }
            val savedPath = executionLedger?.attachFailureScreenshot(failedId, jpeg)
            executionLedger?.record(
                failedId, "FAILED",
                "TEST $failedAction failed visual verification: ${executionVerificationDetail.ifBlank { "screenshot did not prove the requested result" }}"
            )
            GeminiRobotActivityLog.record(
                if (savedPath != null) "FAILED" else "BLOCKED",
                "MT5 TEST SCREENSHOT",
                if (savedPath != null) "TEST $failedAction failed. Screenshot saved in Pictures/POVERTY KILLER Test Failures and linked in journal: $savedPath"
                else "TEST $failedAction failed; failure screenshot could not be saved."
            )
        }
        GeminiRobotActivityLog.record("IN", "GEMINI DECISION", "screen=$mt5ScreenVisible (Gemini visual label=$modelMt5ScreenVisible, Android package=$foregroundPackage) · symbol=${symbol.ifBlank { "—" }} · timeframe=${timeframe.ifBlank { "—" }} · decision=$decision · confidence=${if (confidence.isFinite()) "${(confidence * 100).toInt()}%" else "unknown"} · action=$robotAction · accepted=$accepted · ${rationale.take(130)}")
        val message = if (accepted) {
            buildString {
                append(if (identityOk) "Gemini $decision · ${(confidence * 100).toInt()}% · $timeframe" else "Gemini screen inspection · WAIT")
                if (nextOptions.isNotBlank()) append(" · Options: ").append(nextOptions)
                if (rationale.isNotBlank()) append(" · ").append(rationale)
                if (context.isNotBlank()) append(" · Context: ").append(context)
                if (plan.isNotBlank()) append(" · Next plan: ").append(plan)
                if (nextObservation == "REQUEST_TIMEFRAME" && requestedTimeframe.isNotBlank()) {
                    append(" · Gemini requests ").append(requestedTimeframe).append(" chart view")
                }
                if (watchFor.isNotBlank()) append(" · Watch: ").append(watchFor)
                if (invalidation.isNotBlank()) append(" · Invalidation: ").append(invalidation)
                append(" · Robot: ").append(robotAction)
                if (actionReason.isNotBlank()) append(" · Action: ").append(actionReason)
                append(" · Visible order state: ").append(orderState)
            }
        } else if (!frameStillFresh) {
            "The MT5 screenshot became stale while Gemini was analysing it. AI must WAIT for a new frame."
        } else {
            "Gemini could not verify a clear MT5 screen or valid reasoning response. AI must WAIT."
        }
        val taskCompletionEvidenceOk = accepted &&
            guidanceTaskStatus == "COMPLETED" &&
            activeGuidanceTask != null &&
            activeGuidanceTask.kind in setOf("MT5_CONTROL", "EXECUTE_ORDER") &&
            guidanceTaskId == activeGuidanceTask.id &&
            guidanceTaskEvidence.isNotBlank() &&
            (activeGuidanceTask.kind != "EXECUTE_ORDER" ||
                (executionVerification == "VERIFIED" && verifiedCommandId.isNotBlank() &&
                    orderState in setOf("OPEN", "CLOSED") && orderEvidenceMatches)) &&
            robotAction == "WAIT" &&
            (pendingExecutionRecord == null ||
                (verifiedCommandId == pendingExecutionRecord.optString("id") &&
                    executionVerification == "VERIFIED" &&
                    executionVerificationDetail.isNotBlank()))
        if (guidanceTaskStatus == "COMPLETED" && activeGuidanceTask?.kind == "MONITORING") {
            GeminiRobotActivityLog.record("BLOCKED", "MONITORING TASK RETAINED", "Ongoing monitoring tasks remain active until the user cancels or replaces them.")
        } else if (guidanceTaskStatus == "COMPLETED" && !taskCompletionEvidenceOk && activeGuidanceTask != null) {
            GeminiRobotActivityLog.record("BLOCKED", "TASK COMPLETION NOT VERIFIED", "Completion was withheld because this screenshot did not include sufficient matching task evidence.")
        } else if (taskCompletionEvidenceOk && activeGuidanceTask != null) {
            if (guidanceMemory?.clearGuidanceTask(activeGuidanceTask.id) == true) {
                GeminiRobotActivityLog.record("IN", "CHAT TASK COMPLETED", "Gemini supplied matching visible evidence for " + activeGuidanceTask.id + ": " + guidanceTaskEvidence)
            }
        }
        if (accepted && guidanceTaskStatus == "NEEDS_USER" && activeGuidanceTask != null &&
            guidanceTaskId == activeGuidanceTask.id
        ) {
            if (guidanceMemory?.clearGuidanceTask(activeGuidanceTask.id) == true) {
                GeminiRobotActivityLog.record("IN", "CHAT TASK NEEDS USER", "Gemini needs clarification for " + activeGuidanceTask.id + "; task cleared to prevent repeated actions.")
            }
        }
        if (accepted) {
            // Only a validated fresh MT5 analysis may replace the chart annotations.
            ChartAnalysisSnapshot.update(parsed)
            val marketSnapshot = "MT5=${if (mt5ScreenVisible) "foreground" else "unverified"}; symbol=${symbol.ifBlank { "unknown" }}; timeframe=${timeframe.ifBlank { "unknown" }}; decision=$decision; confidence=${if (confidence.isFinite()) (confidence * 100).toInt() else 0}%; setup=$context; rationale=$rationale; plan=$plan"
            guidanceMemory?.saveLatestMarketContext(marketSnapshot)
            guidanceMemory?.recordWorkerLesson(
                lesson = "GEMINI VISUAL DECISION: $marketSnapshot",
                strategyId = "GEMINI_VISUAL_DECISION",
                evidence = "Accepted fresh MT5 screenshot frame=${frameNumber}; capturedAtEpochMs=${capturedAtEpochMs}; orderState=${orderState}; action=${robotAction}."
            )
            sessionHistory.addLast("Frame $frameNumber: $timeframe $decision (${(confidence * 100).toInt()}%). $rationale Next: $plan".take(340))
            if (watchFor.isNotBlank()) sessionHistory.addLast("Watch condition: $watchFor".take(220))
            while (sessionHistory.size > MAX_MEMORY_NOTES) sessionHistory.removeFirst()
        }
        return VisionFrameResult(
            commandId = commandId,
            verifiedCommandId = if (accepted) verifiedCommandId else "",
            executionVerification = if (accepted) executionVerification else "NOT_APPLICABLE",
            executionVerificationDetail = if (accepted) executionVerificationDetail else "",
            chartIdentityVerified = identityOk,
            mt5ScreenVerified = accepted,
            nextOptions = if (accepted) nextOptions else "",
            symbol = symbol,
            timeframe = timeframe,
            analysisAccepted = accepted,
            message = message,
            decision = if (accepted) decision else "WAIT",
            confidence = if (accepted) confidence else 0.0,
            rationale = if (accepted) rationale else "Chart identity or AI response was not validated.",
            requestedTimeframe = if (accepted && nextObservation == "REQUEST_TIMEFRAME") requestedTimeframe else "",
            capturedAtEpochMs = capturedAtEpochMs,
            accountMode = "NOT_READ",
            robotAction = if (accepted) robotAction else "WAIT",
            actionX = if (accepted && actionX.isFinite()) actionX else 0.0,
            actionY = if (accepted && actionY.isFinite()) actionY else 0.0,
            actionEndX = if (accepted && actionEndX.isFinite()) actionEndX else 0.0,
            actionEndY = if (accepted && actionEndY.isFinite()) actionEndY else 0.0,
            actionText = if (accepted) actionText else "",
            actionReason = if (accepted) actionReason else "AI response was not validated.",
            visibleOrderState = if (accepted) orderState else "UNKNOWN",
            watchConditions = if (accepted) watchConditions else emptyList(),
            nextCaptureDelayMs = nextCaptureDelayMs
        )
    }

    companion object {
        const val MODEL = "gemini-3.8-flash"
        private const val MAX_FRAME_AGE_MS = 45_000L
        private const val MAX_MEMORY_NOTES = 8
        private const val SCREENSHOT_TEST_WAIT_MS = 12_000L
    }
}
