package com.povertykiller.runtime

import android.content.Context

/** Local System B lifecycle and observation coordinator; Gemini is optional. */
object BodyRuntimeCoordinator {
    private const val PREFS = "pk_system_b_body_memory"
    private const val KEY_BODY_READY = "body_ready_recorded_v1"
    private const val MAX_EXECUTION_ASSESSMENT_AGE_MS = 30_000L
    @Volatile private var latestAssessment: BodyStrategyAssessment? = null
    @Volatile private var latestAssessmentSymbol: String = ""
    @Volatile private var latestAssessmentAtEpochMs: Long = 0L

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
            // The Robot filters locally observed MT5 watch conditions. Only a newly
            // triggered significant event requests one fresh Gemini observation; the
            // existing rolling recorder continues independently and is not restarted.
            if (RobotLocalObservationEngine.observe(context, packageName, visibleText)) {
                Mt5VisionCaptureService.requestImmediateCapture()
            }
        }
    }

    fun assessMarket(context: Context, evidence: BodyMarketEvidence): BodyStrategyAssessment {
        val assessment = BodyTradingEngine.assess(context, evidence)
        latestAssessment = assessment
        latestAssessmentSymbol = evidence.symbol.trim().uppercase()
        latestAssessmentAtEpochMs = evidence.nowEpochMs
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

    fun localExecutionApproval(symbol: String, direction: String, nowEpochMs: Long = System.currentTimeMillis()): String? {
        val assessment = latestAssessment ?: return "Local strategy has not assessed a verified market snapshot."
        if (latestAssessmentSymbol != symbol.trim().uppercase()) return "Local strategy evidence is for a different instrument."
        val age = nowEpochMs - latestAssessmentAtEpochMs
        if (age !in 0L..MAX_EXECUTION_ASSESSMENT_AGE_MS) return "Local strategy assessment is missing or stale."
        if (assessment.decision != direction.trim().uppercase()) return "Local strategy disagrees with Gemini or has chosen WAIT."
        if (!assessment.executionAuthorized) return assessment.reasons.joinToString(" | ").ifBlank { "Local strategy did not authorise this entry." }
        return null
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
