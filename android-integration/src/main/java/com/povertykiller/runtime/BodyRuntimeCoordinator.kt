package com.povertykiller.runtime

import android.content.Context

/** Local System B lifecycle and observation coordinator; Gemini is optional. */
object BodyRuntimeCoordinator {
    private const val PREFS = "pk_system_b_body_memory"
    private const val KEY_BODY_READY = "body_ready_recorded_v1"

    fun initialize(context: Context) {
        BodyStrategyLibrary.ensureOwnerStrategy(context)
        BodyStrategyCatalog.ensureSeeded(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_BODY_READY, false)) {
            BodyMemoryStore.add(context, "BODY_READY",
                "System B local body initialized: rolling screen recorder, on-device OCR, Android accessibility, voice control, durable memory and strategy research catalog.",
                "SYSTEM_B", "READY")
            prefs.edit().putBoolean(KEY_BODY_READY, true).apply()
        }
    }

    fun onScreenObservation(context: Context, packageName: String, visibleText: String) {
        if (visibleText.isBlank()) return
        BodyMemoryStore.recordScreenObservation(context, packageName, visibleText)
        if (packageName == RobotInstructionRouter.MT5_PACKAGE) {
            RobotLocalObservationEngine.observe(context, packageName, visibleText)
        }
    }

    fun assessMarket(context: Context, evidence: BodyMarketEvidence): BodyStrategyAssessment {
        val assessment = BodyTradingEngine.assess(context, evidence)
        BodyMemoryStore.add(
            context,
            "LOCAL_STRATEGY_ASSESSMENT",
            "decision=" + assessment.decision + "; strategy=" + assessment.strategyId +
                "; confidence=" + assessment.confidence + "; reasons=" + assessment.reasons.joinToString(" | "),
            "SYSTEM_B_LOCAL_STRATEGY",
            if (assessment.decision == "WAIT") "WAIT" else "SIGNAL_ONLY"
        )
        return assessment
    }

    fun recordWorkerLesson(context: Context, lesson: String, strategyId: String, evidence: String = ""): String =
        BodyLearningEngine.recordLesson(context, lesson, source = "GEMINI_WORKER", strategyId = strategyId, evidence = evidence)

    fun status(context: Context): String {
        val lessons = BodyLearningEngine.recentLessons(context, 100).size
        val strategies = BodyStrategyCatalog.snapshot(context).length()
        val hands = if (Mt5RobotAccessibilityService.isConnected()) "connected" else "not connected"
        val voice = if (VoiceConversationService.isRunning()) "active" else "not active"
        val training = GeminiBodyTrainingEngine.status(context)
        val trainingProgress = training.optInt("completed", 0).toString() + "/50 Gemini training questions stored (" + training.optString("status") + ")"
        val modes = BodyTradingModes.snapshot(context)
        val selectedModes = modes.selected.joinToString { it.key.uppercase() }.ifBlank { "NONE (existing Robot behaviour preserved)" }
        return "System B body is active. Rolling screen buffer: " + BodyScreenRecordingBuffer.status() +
            ". Android hands: " + hands + ". Voice: " + voice +
            ". Optional Robot trading modes: " + selectedModes + ". Strategy templates: " + strategies +
            " (research-only until validated). Stored recent lessons: " + lessons + ". Gemini training: " + trainingProgress + "."
    }
}
