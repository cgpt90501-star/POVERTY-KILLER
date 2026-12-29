package com.povertykiller.runtime

import android.content.Context
import java.util.UUID

/**
 * Connects Gemini's latest visual plan to Android's visible-screen hands.
 * No broker API or external MT5 integration is used. Every action is limited
 * to the visible MT5 app. Account identity is informational and never blocks
 * the trading loop.
 */
class GeminiScreenRobotRunner(context: Context) : RobotCycleRunner, VisionResultConsumer {
    private val appContext = context.applicationContext
    @Volatile private var latest: VisionFrameResult? = null
    @Volatile private var lastConsumedFrameAt = 0L
    private val router = RobotInstructionRouter(context.applicationContext)

    override fun onVisionResult(result: VisionFrameResult) {
        latest = result
        GeminiRobotActivityLog.record("IN", "ROBOT ← GEMINI", "Validated ${result.decision} analysis · ${result.timeframe.ifBlank { "screen inspection" }} · ${result.robotAction} · account=${result.accountMode}.")
    }

    override fun onVisionUnavailable(reason: String) {
        latest = null
        GeminiRobotActivityLog.record("IN", "VISION UNAVAILABLE", reason.take(220))
    }

    @Synchronized
    override fun runCycle() {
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
        if (result.capturedAtEpochMs == lastConsumedFrameAt) return
        lastConsumedFrameAt = result.capturedAtEpochMs
        if (Mt5RobotAccessibilityService.activePackage() != RobotInstructionRouter.MT5_PACKAGE) {
            PovertyKillerRuntimeStatus.setRobotRunning(true, "Robot is running and waiting for MT5 to be in the foreground.")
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
        // Gemini returns normalized screenshot coordinates (0..1). Android
        // Accessibility gestures require physical screen pixels; convert here.
        val metrics = appContext.resources.displayMetrics
        val maxX = (metrics.widthPixels - 1).coerceAtLeast(1).toFloat()
        val maxY = (metrics.heightPixels - 1).coerceAtLeast(1).toFloat()
        fun screenX(value: Double): Float = (value.coerceIn(0.0, 1.0) * maxX).toFloat()
        fun screenY(value: Double): Float = (value.coerceIn(0.0, 1.0) * maxY).toFloat()
        val instruction = RobotInstruction(
            id = UUID.randomUUID().toString(),
            issuedAtEpochMs = now,
            expiresAtEpochMs = now + 4_000L,
            targetPackage = RobotInstructionRouter.MT5_PACKAGE,
            action = action,
            x = screenX(result.actionX),
            y = screenY(result.actionY),
            endX = screenX(result.actionEndX),
            endY = screenY(result.actionEndY),
            text = result.actionText
        )
        GeminiRobotActivityLog.record("OUT", "ROBOT ACTION", "Sending ${action.name} to visible MT5 · x=${result.actionX} y=${result.actionY} · ${result.actionReason.take(120)}")
        val outcome = router.execute(instruction)
        GeminiRobotActivityLog.record(if (outcome.status == RobotInstructionStatus.EXECUTION_ACCEPTED) "IN" else "BLOCKED", "ROBOT RESULT", outcome.message.take(220))
        val message = if (outcome.status == RobotInstructionStatus.EXECUTION_ACCEPTED) {
            "Robot hands accepted Gemini's ${action.name} request. Waiting for a new screen observation to inspect the visible result."
        } else {
            "Robot action blocked: ${outcome.message}"
        }
        PovertyKillerRuntimeStatus.setRobotRunning(true, message)
    }
}
