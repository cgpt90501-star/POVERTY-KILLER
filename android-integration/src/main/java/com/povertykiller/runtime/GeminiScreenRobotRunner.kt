package com.povertykiller.runtime

import android.content.Context

/**
 * Connects Gemini's latest visual plan to Android's visible-screen hands.
 * No broker API or external MT5 integration is used. Every action is limited
 * to the visible MT5 app. Robot dispatch is permitted only while the explicitly
 * started Robot service is running and the fresh MT5 screen is in the foreground.
 */
class GeminiScreenRobotRunner(context: Context) : RobotCycleRunner, VisionResultConsumer {
    @Volatile private var latest: VisionFrameResult? = null
    @Volatile private var lastConsumedFrameAt = 0L
    private val appContext = context.applicationContext
    private val router = RobotInstructionRouter(context.applicationContext)
    private val ledger = RobotExecutionLedger(context.applicationContext)

    override fun onVisionResult(result: VisionFrameResult) {
        latest = result
        val testPrefs = appContext.getSharedPreferences("pk_demo_press_test", Context.MODE_PRIVATE)
        val testPhase = testPrefs.getString("phase", "").orEmpty()
        val demoTestOwnsPnlWatch = testPrefs.getBoolean("automatic_test_active", false) &&
            testPhase in setOf("BUY_WATCH", "SELL_WATCH")
        if (!demoTestOwnsPnlWatch) RobotLocalObservationEngine.replaceWatchConditions(appContext, result.watchConditions)
        val pending = ledger.latest()
        val freshEvidenceForPending = pending != null &&
            pending.optString("stage") in setOf("DISPATCHING", "AWAITING_FRESH_EVIDENCE", "FRESH_EVIDENCE_RECEIVED", "UNCERTAIN") &&
            result.capturedAtEpochMs > pending.optLong("updatedAt", 0L)
        if (freshEvidenceForPending && pending != null) {
            ledger.record(pending.optString("id"), "FRESH_EVIDENCE_RECEIVED",
                "New MT5 frame captured after gesture. Visible order state=${result.visibleOrderState}; awaiting Gemini verification.")
        }
        if (freshEvidenceForPending && pending != null && result.verifiedCommandId == pending.optString("id")) {
            val verificationStage = when (result.executionVerification) {
                "VERIFIED" -> "VERIFIED"
                "FAILED" -> "FAILED"
                "UNCERTAIN" -> "UNCERTAIN"
                else -> ""
            }
            if (verificationStage.isNotBlank()) {
                val dispatchDetail = pending.optString("dispatchDetail").ifBlank { pending.optString("detail") }
                ledger.record(pending.optString("id"), verificationStage,
                    result.executionVerificationDetail.ifBlank { "Gemini supplied a $verificationStage execution assessment." })
                if (verificationStage == "VERIFIED" && result.executionVerificationDetail.isNotBlank()) {
                    val stored = GeminiGuidanceMemory(appContext).saveVerifiedProcedure(
                        commandId = pending.optString("id"),
                        dispatchDetail = dispatchDetail,
                        verificationDetail = result.executionVerificationDetail,
                        symbol = result.symbol,
                        timeframe = result.timeframe,
                        verifiedAtEpochMs = result.capturedAtEpochMs
                    )
                    GeminiRobotActivityLog.record(
                        if (stored) "IN" else "BLOCKED",
                        "VERIFIED PROCEDURE MEMORY",
                        if (stored) "Verified Robot procedure was added to shared experience memory."
                        else "Verified procedure could not be saved; it will not be reused as learned experience."
                    )
                }
            }
        }
        GeminiRobotActivityLog.record("IN", "ROBOT ← GEMINI", "Validated ${result.decision} analysis · ${result.timeframe.ifBlank { "screen inspection" }} · ${result.robotAction} · account=${result.accountMode}.")
        DemoTradingTestEngine.onVisionResult(appContext, result)
    }

    override fun onVisionUnavailable(reason: String) {
        latest = null
        GeminiRobotActivityLog.record("IN", "VISION UNAVAILABLE", reason.take(220))
    }

    @Synchronized
    override fun runCycle() {
        if (!RobotBackgroundService.isRunning()) {
            PovertyKillerRuntimeStatus.setRobotRunning(false, "Robot is stopped. Start Automatic to allow Robot actions.")
            return
        }
        val result = latest ?: run {
            PovertyKillerRuntimeStatus.setRobotRunning(true, "Robot is running and waiting for Gemini's first MT5 screen observation.")
            return
        }
        val now = System.currentTimeMillis()
        if (!result.analysisAccepted || !result.mt5ScreenVerified ||
            result.capturedAtEpochMs <= 0L || now - result.capturedAtEpochMs !in 0L..45_000L
        ) {
            PovertyKillerRuntimeStatus.setRobotRunning(true, "Robot is running but paused: Gemini has not verified a fresh MT5 screen observation.")
            return
        }
        if (Mt5RobotAccessibilityService.activePackage() != RobotInstructionRouter.MT5_PACKAGE) {
            PovertyKillerRuntimeStatus.setRobotRunning(true, "Robot is running and waiting for MT5 to be in the foreground.")
            return
        }
        val activeTask = GeminiGuidanceMemory(appContext).readPendingGuidanceTask()
        val activeTestTask = activeTask?.takeIf { it.kind == "EXECUTE_ORDER" }
        val chatControlTask = activeTask?.kind == "MT5_CONTROL"
        val automaticTradingMode = GeminiAutoMode.isEnabled()
        if (activeTestTask == null && !chatControlTask && !automaticTradingMode) {
            PovertyKillerRuntimeStatus.setRobotRunning(
                true,
                "Robot is ready. Gemini conversation tasks can be handled; automatic trading is off."
            )
            return
        }
        val requestedEntryDirection = if (activeTestTask != null) {
            try {
                org.json.JSONObject(activeTestTask.instruction).optString("action").uppercase()
            } catch (_: Exception) { "" }
        } else result.decision
        if (!chatControlTask && requestedEntryDirection in setOf("BUY", "SELL") && result.accountMode != "DEMO") {
            GeminiRobotActivityLog.record("BLOCKED", "DEMO-ONLY SAFETY GATE", "New entry blocked because visible DEMO proof is missing or failed.")
            PovertyKillerRuntimeStatus.setRobotRunning(true, "DEMO-only protection: visible DEMO account verification is missing or failed.")
            return
        }
        if (!chatControlTask && requestedEntryDirection in setOf("BUY", "SELL") &&
            (activeTestTask != null || automaticTradingMode) &&
            (activeTestTask != null || result.robotAction in setOf("TAP", "SWIPE", "TYPE_TEXT"))
        ) {
            val localBlock = BodyRuntimeCoordinator.localExecutionApproval(
                result.symbol, requestedEntryDirection, now
            )
            if (localBlock != null) {
                GeminiRobotActivityLog.record(
                    "BLOCKED", "LOCAL STRATEGY VETO",
                    "Requested $requestedEntryDirection, but the independent local strategy did not approve: $localBlock"
                )
                PovertyKillerRuntimeStatus.setRobotRunning(
                    true, "Local strategy protection: $localBlock"
                )
                return
            }
        }
        if (automaticTradingMode && activeTestTask == null && !chatControlTask) {
            // WAIT blocks a new entry, but does not block a clearly justified on-chart
            // position-management gesture (for example, modifying SL/TP or closing).
            // The action still requires fresh chart evidence, a validated action type,
            // an explicit reason and the normal duplicate/ledger checks below.
            if (result.robotAction !in setOf("TAP", "SWIPE", "TYPE_TEXT") || result.actionReason.isBlank()) {
                PovertyKillerRuntimeStatus.setRobotRunning(true, "Gemini is watching BUY and SELL opportunities and visible position-management controls. No safe action is currently available.")
                return
            }
        }
        val failedTestCommand = activeTestTask?.let { task ->
            ledger.latest()?.takeIf {
                it.optString("stage") == "FAILED" && it.optLong("updatedAt", 0L) >= task.createdAtEpochMs
            }
        }
        if (failedTestCommand != null && activeTestTask != null) {
            val failedAction = try { org.json.JSONObject(activeTestTask.instruction).optString("action") } catch (_: Exception) { "TEST" }
            PovertyKillerRuntimeStatus.setRobotRunning(
                true,
                "TEST $failedAction FAILED. Robot stopped this test step; no automatic retry. Check the execution journal screenshot."
            )
            return
        }
        if (result.capturedAtEpochMs == lastConsumedFrameAt) return
        lastConsumedFrameAt = result.capturedAtEpochMs
        val unresolved = ledger.latest()?.takeIf {
            it.optString("stage") in setOf("DISPATCHING", "AWAITING_FRESH_EVIDENCE", "FRESH_EVIDENCE_RECEIVED", "UNCERTAIN")
        }
        if (unresolved != null) {
            PovertyKillerRuntimeStatus.setRobotRunning(
                true,
                "Robot is holding new actions because command ${unresolved.optString("id")} is not yet visually verified."
            )
            GeminiRobotActivityLog.record("BLOCKED", "UNRESOLVED COMMAND", "No new Robot action dispatched while the previous command remains uncertain.")
            return
        }
        val action = when (result.robotAction) {
            "TAP" -> RobotActionType.TAP
            "SWIPE" -> RobotActionType.SWIPE
            "TYPE_TEXT" -> RobotActionType.TYPE_TEXT
            else -> {
                val options = result.nextOptions.takeIf { it.isNotBlank() }?.let { " Suggested next steps: $it" }.orEmpty()
                GeminiRobotActivityLog.record("OUT", "ROBOT WAIT", "Gemini chose WAIT. No screen action sent.$options")
                PovertyKillerRuntimeStatus.setRobotRunning(true, "Gemini chose WAIT. Robot hands are idle; eyes remain active.$options")
                return
            }
        }
        val instruction = RobotInstruction(
            id = result.commandId.ifBlank { "gemini-frame-${result.capturedAtEpochMs}" },
            issuedAtEpochMs = now,
            expiresAtEpochMs = now + 4_000L,
            targetPackage = RobotInstructionRouter.MT5_PACKAGE,
            action = action,
            x = result.actionX.toFloat(),
            y = result.actionY.toFloat(),
            endX = result.actionEndX.toFloat(),
            endY = result.actionEndY.toFloat(),
            text = result.actionText,
            reason = result.actionReason
        )
        GeminiRobotActivityLog.record("OUT", "ROBOT ACTION", "Sending ${action.name} to visible MT5 · x=${result.actionX} y=${result.actionY} · ${result.actionReason.take(120)}")
        val outcome = router.execute(instruction)
        GeminiRobotActivityLog.record(if (outcome.status == RobotInstructionStatus.EXECUTION_ACCEPTED) "IN" else "FAILED", "ROBOT RESULT", outcome.message.take(220))
        if (outcome.status != RobotInstructionStatus.EXECUTION_ACCEPTED) {
            val failedAction = activeTestTask?.let {
                try { org.json.JSONObject(it.instruction).optString("action") } catch (_: Exception) { "TEST" }
            } ?: result.decision
            ledger.record(instruction.id, "FAILED", "Robot $failedAction action failed: ${outcome.message}")
            Mt5VisionCaptureService.requestImmediateCapture()
        }
        val message = if (outcome.status == RobotInstructionStatus.EXECUTION_ACCEPTED) {
            "Robot hands accepted Gemini's ${action.name} request. Waiting for a new screen observation to inspect the visible result."
        } else {
            "Robot action blocked: ${outcome.message}"
        }
        PovertyKillerRuntimeStatus.setRobotRunning(true, message)
    }
}
