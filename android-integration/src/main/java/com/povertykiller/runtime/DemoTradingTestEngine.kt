package com.povertykiller.runtime

import android.content.Context
import android.widget.Toast
import org.json.JSONObject

/** One-tap, visual-only MT5 DEMO test sequence controller. */
object DemoTradingTestEngine {
    private const val PREFS = "pk_demo_press_test"
    private const val EXPIRY_MS = 1800000L
    private const val WATCH_TIMEOUT_MS = 300000L

    @Synchronized fun start(context: Context) {
        val app = context.applicationContext
        val runtime = PovertyKillerRuntimeStatus.snapshot()
        if (!runtime.captureActive || !RobotBackgroundService.isRunning() ||
            !Mt5RobotAccessibilityService.isConnected() ||
            Mt5RobotAccessibilityService.activePackage() != RobotInstructionRouter.MT5_PACKAGE) {
            notify(app, "TEST TRADING BLOCKED", "Start screen capture and Robot, then keep MT5 in the foreground.")
            return
        }
        if (!runtime.visionReady) {
            notify(app, "TEST TRADING BLOCKED", "Gemini vision is not ready. Connect Gemini before starting the automatic test.")
            return
        }
        val memory = GeminiGuidanceMemory(app)
        if (memory.readPendingGuidanceTask() != null) {
            notify(app, "TEST TRADING BLOCKED", "Another Robot task is still active.")
            return
        }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("automatic_test_active", false)) {
            notify(app, "TEST TRADING ALREADY RUNNING", "The automatic test sequence is already active.")
            return
        }
        prefs.edit().putBoolean("automatic_test_active", true).putString("phase", "BUY_OPEN")
            .putLong("watchStartedAt", 0L).apply()
        try {
            queue(app, "BUY", false, "Open exactly one EURUSD BUY on the visible MT5 chart. Read and preserve the lot size already configured in the MT5 order ticket; never hardcode or substitute a volume.  Verify the actual open position, direction, symbol and visible volume from a later screenshot.")
            notify(app, "TEST TRADING STARTED", "Automatic test sequence started.")
        } catch (e: Exception) { fail(app, "START", e.message ?: "Could not queue the first step.") }
    }

    @Synchronized fun onVisionResult(context: Context, result: VisionFrameResult) {
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean("automatic_test_active", false)) return
        val activeTask = GeminiGuidanceMemory(app).readPendingGuidanceTask()
        if (activeTask != null) return
        val phaseNow = p.getString("phase", "").orEmpty()
        if (phaseNow in setOf("BUY_WATCH", "SELL_WATCH")) {
            val watchStartedAt = p.getLong("watchStartedAt", 0L)
            if (watchStartedAt > 0L && System.currentTimeMillis() - watchStartedAt > WATCH_TIMEOUT_MS) {
                val side = if (phaseNow == "BUY_WATCH") "BUY" else "SELL"
                val cleanupPhase = if (side == "BUY") "BUY_TIMEOUT_CLOSE" else "SELL_TIMEOUT_CLOSE"
                p.edit().putString("phase", cleanupPhase).apply()
                clearWatch(app)
                queue(app, "CLOSE", false,
                    "The $side test position reached the five-minute safety timeout without a P/L threshold. Close only the single EURUSD $side position opened by this test. Verify the matching position is CLOSED from a fresh MT5 screenshot. Do not close any other position. Do not continue the test sequence.")
                notify(app, "TEST TIMEOUT — CLOSING POSITION", "The test is stopping and requesting a verified close of its own $side test position.")
                return
            }
        }
        val latest = RobotExecutionLedger(app).latest()
        if (latest == null || latest.optLong("updatedAt", 0L) <= p.getLong("queuedAt", 0L)) {
            val phase = p.getString("phase", "").orEmpty()
            val queuedAt = p.getLong("queuedAt", 0L)
            if (phase !in setOf("BUY_WATCH", "SELL_WATCH") && queuedAt > 0L &&
                System.currentTimeMillis() - queuedAt > 45000L) {
                fail(app, phase, "The stage ended without a verified MT5 result. No later test stage was started.")
            }
            return
        }
        if (latest.optString("stage") == "FAILED") { fail(app, p.getString("phase", "TEST").orEmpty(), latest.optString("detail", "Visual verification failed.")); return }
        if (latest.optString("stage") != "VERIFIED") return
        when (p.getString("phase", "")) {
            "BUY_OPEN" -> { p.edit().putString("phase", "BUY_WATCH").apply(); watch(app, "BUY"); notify(app, "BUY OPEN VERIFIED", "Watching P/L for +0.05 or -0.10 account currency.") }
            "BUY_CLOSE" -> { p.edit().putString("phase", "SELL_OPEN").apply(); notify(app, "BUY TEST PASSED", "BUY opened and its threshold-triggered closure was verified."); queue(app, "SELL", false, "Open one EURUSD SELL using the same MT5-configured volume proven in the BUY test. Verify the open position on a fresh screenshot.") }
            "SELL_OPEN" -> { p.edit().putString("phase", "SELL_WATCH").apply(); watch(app, "SELL"); notify(app, "SELL OPEN VERIFIED", "Watching P/L for +0.05 or -0.10 account currency.") }
            "SELL_CLOSE" -> { p.edit().putString("phase", "BUY_SLTP").apply(); notify(app, "SELL TEST PASSED", "SELL opened and its threshold-triggered closure was verified."); queue(app, "BUY", true, "Open one EURUSD BUY using the MT5-configured volume. Set SL and TP using existing visible configured values only; do not invent values. Verify both non-zero values on the open position in a fresh screenshot. If configured values are not visible, stop and report NEEDS_USER.") }
            "BUY_SLTP" -> { p.edit().putString("phase", "BUY_SLTP_CLOSE").apply(); notify(app, "BUY SL/TP TEST PASSED", "BUY position and both SL/TP values were verified."); queue(app, "CLOSE", false, "Close only the EURUSD BUY position whose SL and TP were just verified in this test. Confirm the matching position and verify CLOSED from a fresh screenshot.") }
            "BUY_SLTP_CLOSE" -> { p.edit().putString("phase", "SELL_SLTP").apply(); notify(app, "BUY SL/TP POSITION CLOSED", "BUY test position closure was verified."); queue(app, "SELL", true, "Open one EURUSD SELL using the MT5-configured volume. Set SL and TP using existing visible configured values only; do not invent values. Verify both non-zero values on the open position in a fresh screenshot. If configured values are not visible, stop and report NEEDS_USER.") }
            "SELL_SLTP" -> { p.edit().putString("phase", "SELL_SLTP_CLOSE").apply(); notify(app, "SELL SL/TP TEST PASSED", "SELL position and both SL/TP values were verified."); queue(app, "CLOSE", false, "Close only the EURUSD SELL position whose SL and TP were just verified in this test. Confirm the matching position and verify CLOSED from a fresh screenshot.") }
            "SELL_SLTP_CLOSE" -> { p.edit().putBoolean("automatic_test_active", false).putString("phase", "ALL_TESTS_PASSED").apply(); clearWatch(app); notify(app, "SELL SL/TP POSITION CLOSED", "SELL test position closure was verified."); notify(app, "ALL TESTS PASSED", "BUY and SELL threshold-close tests passed; BUY and SELL SL/TP were verified and both test positions were closed from fresh MT5 screenshots.") }
            "BUY_TIMEOUT_CLOSE", "SELL_TIMEOUT_CLOSE" -> {
                val side = if (p.getString("phase", "") == "BUY_TIMEOUT_CLOSE") "BUY" else "SELL"
                p.edit().putBoolean("automatic_test_active", false).putString("phase", "TEST_TIMEOUT_CLEANED").apply()
                clearWatch(app)
                notify(app, "TEST STOPPED — POSITION CLOSED", "The $side test position was closed and verified from a fresh MT5 screenshot after the safety timeout. No further test trades were opened.")
            }
        }
    }

    @Synchronized fun onPnlWatchTriggered(context: Context) {
        val app = context.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean("automatic_test_active", false)) return
        when (p.getString("phase", "")) {
            "BUY_WATCH" -> { p.edit().putString("phase", "BUY_CLOSE").apply(); clearWatch(app); queue(app, "CLOSE", false, "Close only the single EURUSD BUY position opened by this test. Its visible floating P/L reached +0.05 profit or -0.10 loss in account currency. Verify CLOSED from a fresh screenshot; do not close any other position.") }
            "SELL_WATCH" -> { p.edit().putString("phase", "SELL_CLOSE").apply(); clearWatch(app); queue(app, "CLOSE", false, "Close only the single EURUSD SELL position opened by this test. Its visible floating P/L reached +0.05 profit or -0.10 loss in account currency. Verify CLOSED from a fresh screenshot; do not close any other position.") }
        }
    }

    private fun queue(c: Context, action: String, sltp: Boolean, detail: String) {
        val app = c.applicationContext
        val payload = JSONObject().put("action", action).put("symbol", "EURUSD")
            .put("ticket", "").put("require_sl_tp", sltp)
            .put("instruction", "OWNER-AUTHORIZED AUTOMATIC MT5 TEST. $detail One visible action per screenshot. Never claim success without later screenshot evidence.")
        val task = GeminiGuidanceMemory(app).saveGuidanceTask(payload.toString(), "EXECUTE_ORDER", EXPIRY_MS)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("taskId", task.id).putLong("queuedAt", task.createdAtEpochMs).apply()
        GeminiRobotActivityLog.record("OUT", "AUTOMATIC DEMO TEST STEP", "$action queued · task=${task.id}")
        Mt5VisionCaptureService.requestImmediateCapture()
    }

    private fun watch(c: Context, side: String) {
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong("watchStartedAt", System.currentTimeMillis()).apply()
        RobotLocalObservationEngine.replaceWatchConditions(c, listOf(
            RobotWatchCondition("demo-${side}-profit", "PNL_ABOVE", 0.05, "Close at +0.05 account currency."),
            RobotWatchCondition("demo-${side}-loss", "PNL_BELOW", -0.10, "Close at -0.10 account currency.")
        ))
        Mt5VisionCaptureService.requestImmediateCapture()
    }

    private fun clearWatch(c: Context) {
        RobotLocalObservationEngine.replaceWatchConditions(c, emptyList())
        c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove("watchStartedAt").apply()
    }
    private fun fail(c: Context, stage: String, reason: String) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("automatic_test_active", false).putString("phase", "FAILED").remove("watchStartedAt").apply()
        clearWatch(c)
        notify(c, "TEST FAILED — $stage", "$reason Remaining stages stopped. Check the execution journal.")
    }
    private fun notify(c: Context, title: String, body: String) {
        GeminiRobotActivityLog.record(if (title.contains("FAILED") || title.contains("BLOCKED")) "FAILED" else "IN", title, body)
        Toast.makeText(c, "$title: $body", Toast.LENGTH_LONG).show()
    }
}
