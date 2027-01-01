package com.povertykiller.runtime

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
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
    private val sessionHistory = ArrayDeque<String>()
    private var frameNumber = 0
    private var nextRequestAllowedAtMs = 0L
    private var rateLimitBackoffMs = 15_000L

    @Synchronized
    override fun retryAfterMs(): Long = (nextRequestAllowedAtMs - System.currentTimeMillis()).coerceAtLeast(0L)

    @Synchronized fun resetSession() {
        sessionHistory.clear()
        frameNumber = 0
        nextRequestAllowedAtMs = 0L
        rateLimitBackoffMs = 15_000L
    }

    fun testConnection(): String {
        val prompt = "Reply with exactly this JSON object and no other text: {\"connected\":true,\"model\":\"$MODEL\"}"
        val parsed = JSONObject(extractText(request(prompt, null)))
        if (!parsed.optBoolean("connected", false) || parsed.optString("model") != MODEL) {
            throw IllegalStateException("Gemini responded, but the connection identity check failed.")
        }
        return "Gemini API connection successful · $MODEL"
    }

    @Synchronized
    override fun processFrame(jpeg: ByteArray, capturedAtEpochMs: Long): VisionFrameResult {
        if (jpeg.isEmpty()) throw IllegalArgumentException("The captured MT5 image is empty.")
        if (capturedAtEpochMs <= 0L || System.currentTimeMillis() - capturedAtEpochMs > MAX_FRAME_AGE_MS) {
            throw IllegalArgumentException("The MT5 screen frame is stale. AI must WAIT.")
        }
        LatestMt5FrameCache.update(jpeg, capturedAtEpochMs)
        frameNumber += 1
        GeminiRobotActivityLog.record("OUT", "FRAME → GEMINI", "Sending fresh MT5 screen frame #$frameNumber (${jpeg.size} bytes, captured ${capturedAtEpochMs}). Image stays in memory; no screenshot is saved by the monitor.")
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
        val bossState = guidanceMemory?.readBossStateJson() ?: "{}"
        val foregroundPackage = Mt5RobotAccessibilityService.activePackage()
        val pendingExecutionRecord = executionLedger?.latest()?.takeIf {
            it.optString("stage") in setOf("DISPATCHING", "AWAITING_FRESH_EVIDENCE", "FRESH_EVIDENCE_RECEIVED", "UNCERTAIN")
        }
        val pendingExecution = pendingExecutionRecord?.let {
            "Command ID: ${it.optString("id")}\nCurrent stage: ${it.optString("stage")}\n" +
                "Original dispatch detail: ${it.optString("dispatchDetail").ifBlank { it.optString("detail") }}"
        } ?: "No command is currently awaiting visual verification."
        val trustedMt5Foreground = foregroundPackage == RobotInstructionRouter.MT5_PACKAGE
        // Supplement the screenshot with text Android exposes from the same visible MT5 window.
        // This is not broker/API data and is never read from a background app.
        val visibleMt5AccessibilityText = if (trustedMt5Foreground) {
            Mt5RobotAccessibilityService.readVisibleText(3_000).take(3_000)
        } else ""
        val modeInstruction = when {
            activeGuidanceTask?.kind == "EXECUTE_ORDER" ->
                "MANUAL OWNER-AUTHORIZED ORDER MODE. Follow only the exact active order task. Do not create extra trades."
            GeminiAutoMode.isEnabled() ->
                "AUTOMATIC TRADING MODE. Examine BOTH BUY and SELL opportunities. Do not favour BUY/long entries or wait only for long setups. When a clear, strong, evidence-backed opportunity appears in either direction, use the visible MT5 controls to enter it; otherwise WAIT. Never invent prices or signals. Do not inspect or restrict trading based on account type."
            else ->
                "OBSERVATION MODE. Do not start a trade by yourself. Answer screen questions and handle only an explicit owner-authorized Robot task. Otherwise WAIT."
        }
        val chartOnlyRobotLesson = """
            CHART-ONLY MT5 ANDROID ROBOT LESSON (OWNER REQUESTED):
            Keep the user's candlestick chart as the working screen. Do not navigate to Quotes,
            Trade/Positions, History, Messages or Profile for this workflow. Use only controls
            visibly exposed on the chart: its quick/one-click BUY/SELL panel, chart position line,
            inline SL/TP or Modify controls, draggable SL/TP levels and on-chart Close control.
            MT5 layouts vary: never assume a control or coordinate exists. Identify it from the
            current screenshot. If a required control is not exposed on the chart, WAIT and report
            the exact limitation; do not switch tabs as a workaround.
            Before BUY/SELL, preserve the visible symbol and configured volume, and check the side. A one-click button may submit
            immediately, so verify all details before tapping. Send one visible action per fresh
            frame. After BUY or SELL, require a later screenshot showing the matching position,
            symbol, side and volume.
            For a position visible on the chart, select its entry/position line or on-chart control.
            Use visible SL/TP or Modify controls. BUY: SL below entry and TP above entry.
            SELL: SL above entry and TP below entry. If levels can be dragged, drag only the
            intended level and then apply/confirm with the visible MT5 control when required.
            Never invent SL/TP prices; use only owner-supplied or explicitly authorised values.
            Verify both saved values on a later screenshot before reporting modification success.
            To close, select the exact position's chart line and use the visible on-chart Close
            control; confirm the correct position if MT5 asks, then verify it is visibly closed
            on a later screenshot. If no chart Close control is visible, WAIT and explain.
            A gesture is not proof. Keep candles visible, do not impose an account-type restriction, and never use broker
            APIs, MQL5 or hidden execution routes for this lesson.
        """.trimIndent()
        val emaRsiRobotLesson = """
            EMA + RSI OWNER-CHART TRADING LESSON (OWNER REQUESTED):
            Use only the EMA lines and RSI already displayed on the owner's MT5 chart. Never add,
            remove, recolour or reconfigure indicators. Read their visible labels and periods;
            never assume yellow/white identifies a period. Baseline lesson is EMA 50 + EMA 200 +
            RSI 14 only when those exact settings are visibly confirmed. If labels/values are
            unreadable or ambiguous, WAIT and say what cannot be read.
            EMA 200 gives broad trend context; EMA 50 gives nearer trend/pullback context.
            RSI 50 is the momentum reference. RSI 70/30 are context zones, not automatic
            reversal signals. Indicators lag and can fail in sideways markets.
            BUY evidence: EMA 50 above EMA 200, preferably both rising and price generally above
            EMA 200; price pulls back toward EMA 50 or visible support; RSI turns upward and
            regains/holds above 50; then a completed bullish confirmation candle closes. Do not
            chase an extended candle or act before candle close.
            SELL evidence: EMA 50 below EMA 200, preferably both falling and price generally below
            EMA 200; price pulls back toward EMA 50 or visible resistance; RSI turns downward and
            falls/remains below 50; then a completed bearish confirmation candle closes. Do not
            chase an extended candle or act before candle close.
            Prefer H4 broad context, H1 trend alignment and M15 pullback/entry only when those
            timeframes are already available and authorised. Never claim multi-timeframe evidence
            you have not actually seen or change the owner's chart settings to obtain it.
            WAIT if EMA lines are flat/tangled/crossing repeatedly, RSI whipsaws around 50,
            indicators/candles conflict, the confirming candle is unfinished, evidence is hidden,
            or structural risk is unclear. Never trade just to create activity.
            Place BUY SL beyond a visible structural swing low; SELL SL beyond a visible swing high.
            Choose TP from visible structure and the owner's authorised risk rules. Do not invent
            prices, force a 1:4 target, widen risk, change configured volume or use martingale.
            Respect the owner's active risk settings. Do not check or restrict the account type
            in the current visible frame before every order. Follow the chart-only order lesson.
            One action per fresh screenshot; verify all order and protection changes visually.
            Missing, contradictory or unreadable evidence means WAIT, never a guessed signal.
        """.trimIndent()
        val prompt = """
            $modeInstruction

            $chartOnlyRobotLesson

            $emaRsiRobotLesson

            You are GEMINI, the visual MT5 controller. Inspect the current screenshot and follow
            the active owner-authorized task, or the enabled automatic trading mode. Use BUY and SELL
            symmetrically when the evidence supports them. Do not manufacture an entry just to trade.

            TRUSTED ANDROID SCREEN CONTEXT:
            - Android Accessibility currently reports foreground package: $foregroundPackage
            - The approved MetaTrader 5 Android package is ${RobotInstructionRouter.MT5_PACKAGE}.
            - This package identity comes from Android Accessibility, not visual guessing.
            - Supplementary text exposed by this same visible MT5 window (may be incomplete):
            ${visibleMt5AccessibilityText.ifBlank { "No additional Accessibility text is exposed." }}
            - Treat the screenshot as visual truth; use this text only to help read visible labels and figures.
            - If the foreground package matches the approved MT5 package, the MT5 application is
              foreground even when a floating control or activity overlay is visible. Do not call
              that screen ChatGPT, Downloads, or another app merely because an overlay contains text.
            - Still inspect the image to decide whether the actual chart and its details are readable.
            - Separate the MT5 chart from Poverty Killer floating controls, the observing panel,
              Android status/navigation bars and any chat/notification overlays. Never interpret
              overlay text as prices, candles or indicator values. State which chart regions are obscured.
            - Read the visible candlesticks, price/time scales and indicator panels independently.
              Report only swing highs/lows and support/resistance that can be located in visible price
              action. Do not infer hidden candles or fabricate OHLC values.
            - Describe market structure using higher-high/higher-low, lower-high/lower-low, range,
              or unclear only when supported by visible completed swings. Mark unconfirmed swings.
            - Read EMA periods from visible labels; never guess a line's period from its colour.
              Read RSI period/value only when legible. Distinguish indicator evidence from inference.
            - Return the requested chart_readability, trend_structure, swing_highs, swing_lows,
              support_levels, resistance_levels, ema_summary, rsi_summary, signal_status,
              entry_level, stop_loss_level, take_profit_level and overlay_regions fields.
            - The owner-facing observation chart is a cropped live copy of the existing Android screen-recording
              frames. Its source crop is the full screenshot width and vertical range 14.5% through 79.0%.
              The crop contains the MT5 price chart and lower indicator pane. Base chart annotations only
              on this crop, not on phone controls, status/navigation bars, floating panels or buy/sell widgets.
            - The copied candles and indicator pixels are rendered from the existing recording stream by
              Android. You must NEVER create, redraw, recolour, smooth, replace or fabricate candles or EMA/RSI
              lines. Your role is analysis and temporary vector annotations drawn on top of the untouched copy.
            - Return chart_annotations as an array of at most 12 temporary objects. Each object has:
              kind (HORIZONTAL_LINE, TREND_LINE, MARKER or LABEL), x1 and y1 normalized 0..1 relative
              to the cropped chart image, x2 and y2 normalized 0..1 for TREND_LINE only, direction
              (BUY, SELL or NEUTRAL), and a short label. Use HORIZONTAL_LINE for evidence-backed support/
              resistance, TREND_LINE for a visible trendline or structure boundary, MARKER for a confirmed
              swing point or a specific setup candle, and LABEL for a concise chart note. Do not annotate
              every candle. Use only coordinates that map to visible chart evidence; do not guess prices
              or place labels on hidden regions. Return [] when no useful annotation is justified.
            - Annotations are temporary: replace the prior annotation set with the current evidence on
              every analysis. Remove a line/marker when its structure is broken, invalidated or no longer
              visible. Never keep stale levels merely because they appeared in previous analysis.
            - The right information panel is for current market context, current opportunity, EMA/RSI,
              and the reason for BUY/SELL/WAIT. Keep it concise and update it as the chart changes.
            - If chart content is obscured, too small, cropped or unreadable, report PARTIAL/OBSCURED/
              UNREADABLE and decision WAIT. Never call a chart clear merely because MT5 is foreground.
            - If the package does not match, do not claim MT5 is foreground and do not direct Robot actions.

            EVIDENCE RULES:
            - DEMO-only safety is mandatory: inspect visible MT5 account-mode evidence.
              Return account_mode=DEMO only when the screen explicitly proves a demo account; return REAL only when explicitly proved, otherwise UNOBSERVED. Never infer DEMO.
              strategy and current screen evidence support an action.
            - You control only the visible MT5 screen through Android accessibility. Never invent hidden
              broker data or claim a tap succeeded.
            - Request exactly ONE next UI action per screenshot: WAIT, TAP, SWIPE, or TYPE_TEXT.
              TAP and SWIPE coordinates are normalized 0..1 relative to the full screenshot.
              TYPE_TEXT is allowed only when the intended input field is visibly focused.
              Never enter passwords, API keys or account credentials.
            - Before submitting a trade, confirm the visible ticket matches the symbol and direction
              you intend and preserve the user-set volume. Follow the owner's baseline strategy:
              EMA 50/200, RSI 14, H4/H1 trend context, five completed H1 candles for support/resistance,
              M15 entry confirmation, and a completed engulfing or pin-bar candle. Trade only the
              London 10:00-13:00 EAT or New York 15:30-19:00 EAT sessions. Use a structural 12-18 pip
              stop, never exceed 1% equity risk, stop new entries after 2 daily losses or 3 entries,
              and stop at -3% or +4% daily equity change. No martingale or loss-recovery sizing.
              Scale out 50% at 2R and target 4R on the remainder only when the visible structure
              supports it. If a required price, indicator, timeframe, risk value or session condition
              cannot be verified from current permitted evidence, WAIT; never estimate or invent it.
            - WAIT means no new entry is justified. It does not prohibit a separate, clearly
              justified on-chart position-management action (modify SL/TP or close) when the exact
              visible position and chart control are unambiguous. For such management actions keep
              decision=WAIT, provide one TAP/SWIPE/TYPE_TEXT action with a specific action_reason,
              and verify the result from a later screenshot. Never open a new position on a WAIT decision.
            - After an apparent order-submit tap, wait for a later screenshot and inspect the visible
              result. A tap is not proof of an order; report only what MT5 visibly confirms.
            - Identify whether this is a visible MetaTrader 5 screen even when it is NOT a chart.
              Set mt5_screen_visible=true only when the MT5 app UI is clearly recognisable.
            - Keep the chart as the working screen. Do not navigate to account overview,
              Trade/Positions, History, order details or other tabs. Use only controls visibly
              exposed on the chart; if a required position or control cannot be confirmed there,
              choose WAIT and explain the exact limitation.
            - On non-chart screens, do not invent a chart symbol or timeframe. Use empty strings.
            - Analyse the chart and instrument currently selected by the user in MT5. Support any
              symbol exactly as displayed, including broker suffixes such as EURUSDm or XAUUSDm,
              and any timeframe MT5 presents. Never reject, normalize away, or switch a symbol or
              timeframe just because it differs from a previous screenshot. On account, order-menu
              or navigation screens set decision=WAIT and explain the inspection task.
            - Read only visible information. Never invent balance, equity, margin, prices, candles,
              indicators or history.
            - Read account figures only when visible. Preserve the lot/volume already set by the
              user in the MT5 trade ticket. Change it only when the explicitly approved mindset
              clearly instructs Gemini to change the lot size.
            - If covered, stale, unreadable or ambiguous, choose WAIT and explain why.
            - Read and respect whatever timeframe is visible on the user-selected chart. Do not
              require a predefined timeframe list. Do not change it unless your analysis, active user-authorized chat task, or approved
              mindset gives a clear reason to request a different timeframe.
            - When useful, offer short optional next steps in next_options: inspect account balance/equity/margin,
              inspect open orders, change timeframe, or inspect an order Close/Modify menu. Without an active user-authorized chat task, suggestions
              are not actions; choose WAIT until acting is safe.
            - Do not replace, loosen or silently change the owner's baseline strategy or risk limits.
            - YOU control the next observation request. After each analysis choose next_capture_delay_ms
              based on what you need to inspect next: use a short delay when confirming a UI action or fast
              market change, and a longer delay when waiting for a meaningful candle or setup. Do not use
              a fixed periodic schedule. The Android host will capture one bootstrap frame at session start;
              after that it follows your requested delay. Keep the delay between 1000 and 120000 milliseconds.
            - Be willing to WAIT. Confidence must reflect evidence, not optimism.
            - Previous notes are memory; the current screenshot is current market truth.

            OWNER AUTHORITY:
            The owner_instruction_verbatim field inside BOSS STATE is the highest application-level
            instruction. It outranks Gemini preferences and the approved mindset. Preserve it exactly,
            follow it throughout every decision and action, and never silently ignore or rewrite it.
            If it conflicts with an unavailable Android capability or the need for fresh visible
            evidence, explain the limitation and WAIT rather than claiming compliance.

            SHARED BOSS STATE — durable owner instruction, mindset, task, market observation,
            verified procedure journal, recent conversation and stored Gemini body-training lessons. Training lessons are learning notes, not verified procedures or coordinates; re-check every current screenshot and require fresh visual confirmation. Reconstruct your state from this
            bundle on every stateless API call; continue rather than restarting.
            $bossState

            SESSION MEMORY:
            $prior

            ACTIVE USER-AUTHORIZED GEMINI CHAT TASK:
            $guidanceTaskContext
            If a task is active, treat it as a real owner-authorized Robot command. For EXECUTE_ORDER,
            parse the exact action, symbol, lot, SL and TP from the JSON task; use only a ticket or
            position controls visibly available on the chart. Never navigate to another tab. If the
            chart does not expose enough information to confirm the target, set NEEDS_USER and WAIT.
            Use one visible action per fresh frame.
            Preserve the requested symbol and parameters, verify the ticket before submission, and
            verify the resulting position/order on a later screenshot. For CLOSE or MODIFY, locate
            the matching visible position first. Never claim completion from a tap alone. For MONITORING tasks whose instruction is a JSON watch object, translate its exact type,
            value, match and reason into a watch_conditions entry; do not execute an order from a watch.
            For MT5_CONTROL tasks whose instruction is JSON with action TAP, SWIPE or TYPE_TEXT,
            perform only that single requested visible action when the current screenshot confirms the
            target and coordinates/field are valid. Otherwise set guidance_task_status=NEEDS_USER.
            For other task kinds, handle chart navigation or monitoring. Use the current screenshot to plan the next single action. For example,
            a timeframe request may require opening the timeframe menu, selecting the requested
            timeframe, then verifying the chart label on a later screenshot. For a MONITORING task,
            remain ACTIVE until the user cancels or replaces it; do not complete it after one frame.
            Do not guess coordinates;
            identify controls from the current screenshot. Keep the task active across screenshots
            until the requested visible state is confirmed. For ongoing candle/market watching,
            keep analysing fresh frames and choose an appropriate next_capture_delay_ms. If the task
            is impossible or ambiguous, set guidance_task_status=NEEDS_USER and explain the missing
            detail without taking a risky action. When the requested visible state is confirmed,
            set guidance_task_status=COMPLETED for this exact task ID. Never claim completion merely
            because a gesture was dispatched. A user cancellation removes the task before this prompt.
            A chat EXECUTE_ORDER task is an explicit owner-authorized instruction to carry out the
            requested BUY, SELL, CLOSE or MODIFY through the visible MT5 UI. Read the structured
            JSON fields exactly: action, symbol, lot, sl, tp, ticket and instruction. A null field
            means the owner did not supply that parameter; never replace null with an invented value.
            For BUY/SELL, visually confirm symbol, direction and requested lot on the ticket before
            submitting. For CLOSE, match the requested symbol and ticket or volume to the visible
            open position before closing. For MODIFY, change only supplied SL/TP fields on the
            matching visible position and preserve every other field. It does not bypass ticket
            validation, duplicate protection, fresh-frame checks or independent visual execution
            verification. After submission, require a later screenshot: BUY/SELL must show the new
            position/order and its visible symbol/side/volume; CLOSE must show the matching position
            absent or visibly closed; MODIFY must show the same position with the requested SL/TP
            values visibly applied. Put the exact evidence in execution_verification_detail and
            guidance_task_evidence. If the screenshot cannot prove the exact outcome, use UNCERTAIN
            or FAILED and do not say it succeeded. Never report success from a gesture alone.

            PENDING ROBOT EXECUTION:
            $pendingExecution
            If a command is pending, inspect the current screenshot specifically for its
            visible outcome. Do not repeat the action. Return its exact command_id in
            verified_command_id only when the screenshot contains evidence for that command;
            otherwise keep verification UNCERTAIN or NOT_APPLICABLE and explain what is missing.

            VERIFIED ROBOT PROCEDURE EXPERIENCE (historical; never replay blindly):
            ${guidanceMemory?.readVerifiedProcedures()?.ifBlank { "No verified MT5 procedures have been learned yet." }
                ?: "No verified MT5 procedures have been learned yet."}
            Reuse this only as contextual experience when the visible screen and task match.
            Revalidate every screen and target. Never assume old coordinates still point to the same control.
            If the task is unfamiliar, inspect carefully and proceed one visible
            action at a time; store no procedure unless a later fresh screenshot verifies success.

            APPROVED SHARED INSTRUCTION ROOM:
            ${guidanceMemory?.readApprovedMindset()?.let {
                "Current approved mindset version ${it.version}, approved at epoch ms ${it.approvedAtEpochMs}:\n${it.instruction}"
            } ?: "No mindset has been explicitly approved yet."}
            The exact owner_instruction_verbatim field in BOSS STATE is the highest application-level
            instruction and outranks this versioned approved mindset. The approved mindset is the
            next-priority persistent rule. The active user-authorized chat task above is a separate
            short-lived screen/monitoring request. Ordinary chat messages and unapproved suggestions
            are not commands and must not be treated as persistent rules. Apply these sources in
            that priority order where clear and feasible;
            never let them override current visual evidence, safety checks, command expiry, or
            verification. If an approved lot-size preference is unclear or conflicts with visible
            MT5 volume rules or margin, explain and WAIT rather than guessing.
            Never claim a preference was applied until a later screenshot confirms the visible ticket/order.

            CURRENT FRAME NUMBER: $frameNumber
            CAPTURED AT EPOCH MS: $capturedAtEpochMs

            Return exactly one JSON object with:
            mt5_screen_visible (boolean), chart_visible (boolean), symbol (string),
            timeframe (exact visible timeframe string or empty), decision (BUY,SELL,WAIT),
            confidence (number 0..1), rationale (short string), next_options (short conversational
            suggestions relevant to this screen, e.g. inspect balance/margin or switch timeframe),
            market_context (short string), plan (short next-investigation plan),
            next_observation (CONTINUE,REQUEST_TIMEFRAME,WAIT_FOR_CHANGE,NEED_CLEARER_SCREEN),
            next_capture_delay_ms (integer 1000..120000; your chosen delay until the next screenshot),
            requested_timeframe (exact timeframe string or empty), watch_for (short string),
            watch_conditions (array of up to 8 objects with id, type, value, reason, and optional match string; supported
            types: PRICE_ABOVE, PRICE_BELOW, CANDLE_CLOSE, TIME_AT, PNL_ABOVE, PNL_BELOW,
            SPREAD_ABOVE, SPREAD_BELOW, TEXT_CONTAINS. For TEXT_CONTAINS provide a match string
            containing exact visible MT5 text such as an indicator label/value; local watcher
            triggers only when that text appears in the visible MT5 accessibility text. PRICE values are exact visible price levels; CANDLE_CLOSE
            value is candle duration in seconds; TIME_AT value is Unix epoch milliseconds; PNL and
            SPREAD values are thresholds in the visible MT5 units. Use only conditions supported by
            visible MT5 text and the selected chart; do not invent hidden feed data. If a condition
            cannot be monitored locally, request a sensible next observation time instead.)
            invalidation (short string),
            chart_readability (CLEAR,PARTIAL,OBSCURED,UNREADABLE),
            trend_structure (short evidence-based description of trend and market structure),
            swing_highs (visible confirmed swing-high prices or NONE),
            swing_lows (visible confirmed swing-low prices or NONE),
            support_levels (visible confirmed support prices or NONE),
            resistance_levels (visible confirmed resistance prices or NONE),
            ema_summary (visible EMA labels, values and relationship, or NOT READABLE),
            rsi_summary (visible RSI period/value and interpretation, or NOT READABLE),
            signal_status (BUY,SELL,WAIT or SETUP FORMING),
            entry_level (exact visible/derived price only when justified, otherwise NONE),
            stop_loss_level (exact structurally justified price or NONE),
            take_profit_level (exact structurally justified price or NONE),
            overlay_regions (short description of app overlays and regions they obscure),
            chart_annotations (array of up to 12 objects: kind, x1, y1, x2, y2, direction, label;
            coordinates normalized relative to the cropped live chart; [] when no justified annotations),
            setup_strength (weak,moderate,strong,unknown),
            next_action (WAIT,TAP,SWIPE,TYPE_TEXT),
            action_x (number 0..1), action_y (number 0..1), action_end_x (number 0..1),
            action_end_y (number 0..1), action_text (short string),
            action_reason (short string), visible_order_state (OPEN,PENDING,CLOSED,REJECTED,NONE,UNKNOWN),
            command_id (unique stable ID for this deliberate Robot command, or empty for WAIT),
            verified_command_id (ID of a previous command being assessed, or empty),
            execution_verification (VERIFIED,FAILED,UNCERTAIN,NOT_APPLICABLE),
            execution_verification_detail (short evidence-based explanation),
            guidance_task_id (exact active task ID or empty),
            guidance_task_status (ACTIVE,COMPLETED,NEEDS_USER,NOT_APPLICABLE),
            guidance_task_evidence (short description of what is visibly confirmed in this screenshot, or empty),
            verified_action (BUY,SELL,CLOSE,MODIFY or empty), verified_symbol (exact visible symbol or empty),
            verified_ticket (exact visible position ticket or empty), verified_lot (visible volume number or null),
            verified_sl (visible SL number or null), verified_tp (visible TP number or null).
            For a pending EXECUTE_ORDER, fill these verification fields only from this fresh screenshot.
            No markdown fences and no extra fields.
        """.trimIndent()
        val parsed = try {
            JSONObject(extractText(request(prompt, jpeg))).also {
                ChartAnalysisSnapshot.update(it)
                GeminiRobotActivityLog.record("IN", "GEMINI ANALYSIS", "Gemini returned a structured chart and market-structure observation for frame #$frameNumber.")
            }
        } catch (error: Exception) {
            GeminiRobotActivityLog.record("IN", "GEMINI ERROR", (error.message ?: error.javaClass.simpleName).take(260))
            throw error
        }
        // Android Accessibility is the authoritative app-identity signal. Gemini can
        // misread text-heavy overlays as another app, so its visual label must not
        // override a verified MT5 foreground package. Chart readability remains
        // separately determined from the screenshot below.
        val modelMt5ScreenVisible = parsed.optBoolean("mt5_screen_visible", false)
        val mt5ScreenVisible = trustedMt5Foreground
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
        val requestedCaptureDelayMs = parsed.optLong(
            "next_capture_delay_ms",
            if (activeGuidanceTask?.kind == "EXECUTE_ORDER") 3_000L else 120_000L
        )
        val nextCaptureDelayMs = if (activeGuidanceTask?.kind == "EXECUTE_ORDER") {
            requestedCaptureDelayMs.coerceIn(1_000L, 12_000L)
        } else requestedCaptureDelayMs.coerceIn(1_000L, 120_000L)
        guidanceMemory?.saveNextWake(
            capturedAtEpochMs + nextCaptureDelayMs,
            nextCaptureDelayMs,
            parsed.optString("next_observation", "CONTINUE")
        )
        val watchFor = parsed.optString("watch_for", "").take(120)
        val watchConditions = try {
            val rawConditions = parsed.optJSONArray("watch_conditions") ?: JSONArray()
            (0 until rawConditions.length()).mapNotNull { index ->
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
        val accountMode = parsed.optString("account_mode", "UNOBSERVED").uppercase().takeIf { it in setOf("DEMO", "REAL", "UNOBSERVED") } ?: "UNOBSERVED"
        val robotAction = parsed.optString("next_action", "WAIT").uppercase()
        val actionX = parsed.optDouble("action_x", Double.NaN)
        val actionY = parsed.optDouble("action_y", Double.NaN)
        val actionEndX = parsed.optDouble("action_end_x", Double.NaN)
        val actionEndY = parsed.optDouble("action_end_y", Double.NaN)
        val actionText = parsed.optString("action_text", "").take(120)
        val actionReason = parsed.optString("action_reason", "").take(160)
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
        val accepted = mt5ScreenVisible && frameStillFresh && decisionOk && visible && confidenceOk && nextOk &&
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
        GeminiRobotActivityLog.record("IN", "GEMINI DECISION", "screen=$mt5ScreenVisible (Gemini visual label=$modelMt5ScreenVisible, Android package=$foregroundPackage) · symbol=${symbol.ifBlank { "—" }} · timeframe=${timeframe.ifBlank { "—" }} · decision=$decision · confidence=${if (confidence.isFinite()) "${(confidence * 100).toInt()}%" else "unknown"} · account=$accountMode · action=$robotAction · accepted=$accepted · ${rationale.take(130)}")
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
                append(" · Account: ").append(accountMode)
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
            val marketSnapshot = "MT5=${if (mt5ScreenVisible) "foreground" else "unverified"}; symbol=${symbol.ifBlank { "unknown" }}; timeframe=${timeframe.ifBlank { "unknown" }}; decision=$decision; confidence=${if (confidence.isFinite()) (confidence * 100).toInt() else 0}%; setup=$context; rationale=$rationale; plan=$plan; account=$accountMode"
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
            accountMode = if (accepted) accountMode else "UNKNOWN",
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

    @Synchronized
    private fun request(prompt: String, jpeg: ByteArray?): JSONObject {
        val now = System.currentTimeMillis()
        if (now < nextRequestAllowedAtMs) {
            val seconds = ((nextRequestAllowedAtMs - now + 999L) / 1000L).coerceAtLeast(1L)
            throw IllegalStateException("Gemini rate-limit pause: retry in $seconds seconds. AI must WAIT.")
        }
        val apiKey = keyStore.readApiKey()
            ?: throw IllegalStateException("Gemini API key is not saved on this device. Open Settings and add it.")
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (jpeg != null) parts.put(JSONObject().put("inline_data", JSONObject()
            .put("mime_type", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject()
                .put("maxOutputTokens", 900).put("responseMimeType", "application/json"))
        val connection = URL("$API_ROOT/$MODEL:generateContent").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", apiKey)
            GeminiRobotActivityLog.record("OUT", "GEMINI REQUEST", "HTTPS request started · model=$MODEL · image=${if (jpeg == null) "no" else "yes"} · prompt and image payload sent securely.")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                GeminiRobotActivityLog.record("IN", "GEMINI HTTP ERROR", "HTTP $status · response body withheld from activity log to avoid exposing sensitive content.")
                if (status == 429 || status == 503) {
                    val retryDelayMs = parseRetryAfterMs(connection.getHeaderField("Retry-After"))
                        ?: parseGeminiRetryDelayMs(responseText)
                        ?: rateLimitBackoffMs
                    nextRequestAllowedAtMs = System.currentTimeMillis() + retryDelayMs
                    guidanceMemory?.saveQuotaState(nextRequestAllowedAtMs, "HTTP $status")
                    rateLimitBackoffMs = (retryDelayMs * 2L).coerceAtMost(MAX_RATE_LIMIT_BACKOFF_MS)
                    GeminiRobotActivityLog.record(
                        "IN", "GEMINI RETRY SCHEDULED",
                        "HTTP $status · next request held for at least ${retryDelayMs / 1000L}s. Server retry guidance is used when supplied."
                    )
                }
                val detail = try { JSONObject(responseText).optJSONObject("error")?.optString("message") }
                    catch (_: Exception) { null }
                throw IllegalStateException("Gemini API returned HTTP $status" +
                    if (!detail.isNullOrBlank()) ": " + detail.take(220) else ".")
            }
            nextRequestAllowedAtMs = 0L
            guidanceMemory?.saveQuotaState(0L, "CLEAR")
            rateLimitBackoffMs = 15_000L
            return JSONObject(responseText)
        } catch (error: SocketTimeoutException) {
            GeminiRobotActivityLog.record("IN", "GEMINI TIMEOUT", "Timed out while sending or receiving analysis. No Robot action was authorised.")
            throw IllegalStateException("Gemini connection timed out while sending or receiving the screen analysis. Check the internet connection and try again; no Robot action was authorised.", error)
        } finally { connection.disconnect() }
    }

    private fun parseRetryAfterMs(header: String?): Long? {
        val value = header?.trim().orEmpty()
        if (value.isBlank()) return null
        value.toLongOrNull()?.let { seconds ->
            if (seconds >= 0L) return (seconds * 1000L).coerceAtLeast(1_000L)
        }
        return try {
            val date = java.text.SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss z", java.util.Locale.US
            ).parse(value)?.time ?: return null
            (date - System.currentTimeMillis()).coerceAtLeast(1_000L)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseGeminiRetryDelayMs(responseText: String): Long? {
        return try {
            val details = JSONObject(responseText).optJSONObject("error")?.optJSONArray("details")
                ?: return null
            for (index in 0 until details.length()) {
                val detail = details.optJSONObject(index) ?: continue
                if (detail.optString("@type").endsWith("RetryInfo")) {
                    val raw = detail.optString("retryDelay", "")
                    val seconds = Regex("^([0-9]+(?:\\.[0-9]+)?)s$").matchEntire(raw)
                        ?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                    if (seconds != null && seconds.isFinite() && seconds >= 0.0) {
                        return (seconds * 1000.0).toLong().coerceAtLeast(1_000L)
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun extractText(response: JSONObject): String {
        val candidates = response.optJSONArray("candidates") ?: JSONArray()
        val candidate = candidates.optJSONObject(0) ?: throw IllegalStateException("Gemini returned no response candidate.")
        val content = candidate.optJSONObject("content") ?: throw IllegalStateException("Gemini response did not contain text.")
        val parts = content.optJSONArray("parts") ?: JSONArray()
        val output = buildString {
            for (index in 0 until parts.length()) append(parts.optJSONObject(index)?.optString("text", "").orEmpty())
        }.trim()
        if (output.isBlank()) throw IllegalStateException("Gemini returned no readable text.")
        return output
    }

    companion object {
        const val MODEL = "gemini-3.5-flash-lite"
        private const val API_ROOT = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val CONNECT_TIMEOUT_MS = 25_000
        // Gemini image analysis can take longer on mobile networks; avoid a premature 35-second failure.
        private const val READ_TIMEOUT_MS = 90_000
        private const val MAX_FRAME_AGE_MS = 45_000L
        private const val MAX_MEMORY_NOTES = 8
        private const val MAX_RATE_LIMIT_BACKOFF_MS = 120_000L
    }
}
