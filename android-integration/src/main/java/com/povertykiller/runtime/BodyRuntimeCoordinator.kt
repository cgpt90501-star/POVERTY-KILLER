package com.povertykiller.runtime

import android.content.Context

/** Local System B lifecycle and observation coordinator; Gemini is optional. */
object BodyRuntimeCoordinator {
    fun initialize(context: Context) {
        BodyStrategyLibrary.ensureOwnerStrategy(context)
        BodyStrategyCatalog.ensureSeeded(context)
        BodyMemoryStore.add(context, "BODY_READY",
            "System B local body initialized: rolling screen recorder, on-device OCR, Android accessibility, voice control, durable memory and strategy research catalog.",
            "SYSTEM_B", "READY")
    }

    fun onScreenObservation(context: Context, packageName: String, visibleText: String) {
        if (visibleText.isBlank()) return
        BodyMemoryStore.recordScreenObservation(context, packageName, visibleText)
        if (packageName == RobotInstructionRouter.MT5_PACKAGE) {
            RobotLocalObservationEngine.observe(context, packageName, visibleText)
        }
    }

    fun status(context: Context): String {
        val lessons = BodyLearningEngine.recentLessons(context, 100).size
        val strategies = BodyStrategyCatalog.snapshot(context).length()
        return "System B body is active. Rolling screen buffer: " + BodyScreenRecordingBuffer.status() +
            ". Android hands: " + if (Mt5RobotAccessibilityService.isConnected()) "connected" else "not connected" +
            ". Voice: " + if (VoiceConversationService.isRunning()) "active" else "not active" +
            ". Strategy templates: " + strategies + " (research-only until validated). Stored recent lessons: " + lessons + "."
    }
}
