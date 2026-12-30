package com.povertykiller.runtime

private const val MAX_VISION_AGE_MS = 90_000L

/**
 * One truthful status source for the Android dashboard and both foreground services.
 * "Connected" is never inferred from the app merely launching.
 */
data class RuntimeStatusSnapshot(
    val androidBridgeReady: Boolean = true,
    val visionProcessorConfigured: Boolean = false,
    val robotRunnerConfigured: Boolean = false,
    val captureActive: Boolean = false,
    val chartIdentityVerified: Boolean = false,
    val analysisAccepted: Boolean = false,
    val symbol: String = "",
    val timeframe: String = "",
    val robotRunning: Boolean = false,
    val aiMessage: String = "AI vision processor is not configured.",
    val aiDecision: String = "WAIT",
    val aiConfidence: Double = 0.0,
    val aiRationale: String = "",
    val requestedTimeframe: String = "",
    val robotMessage: String = "Robot visual-action runner is not configured.",
    val lastVisionAtEpochMs: Long = 0L
) {
    val visionReady: Boolean
        get() = visionProcessorConfigured && captureActive && analysisAccepted &&
            chartIdentityVerified &&
            lastVisionAtEpochMs > 0L && System.currentTimeMillis() - lastVisionAtEpochMs <= MAX_VISION_AGE_MS

    /**
     * Allows the user to start the Robot while the screen observer is active.
     * The Robot may wait safely for MT5 to be opened and a fresh user-selected
     * chart to be visually inspected; symbol and timeframe are not fixed here.
     */
    val canStartAutomatic: Boolean
        get() = androidBridgeReady && visionProcessorConfigured &&
            captureActive && robotRunnerConfigured

    fun blockers(): List<String> = buildList {
        if (!androidBridgeReady) add("Android bridge is unavailable.")
        if (!visionProcessorConfigured) add("AI MT5 vision processor is not configured.")
        if (!captureActive) add("MT5 screen capture is not active.")
        if (!chartIdentityVerified) add("MT5 chart has not yet been visually confirmed by AI.")
        if (chartIdentityVerified && lastVisionAtEpochMs > 0L && System.currentTimeMillis() - lastVisionAtEpochMs > MAX_VISION_AGE_MS) add("Gemini observation is stale; a fresh chart analysis is required.")
        if (!robotRunnerConfigured) add("Robot market-data runner is not configured.")
    }
}

object PovertyKillerRuntimeStatus {
    @Volatile
    private var current = RuntimeStatusSnapshot()

    fun snapshot(): RuntimeStatusSnapshot = current

    @Synchronized
    fun configure(visionConfigured: Boolean, robotConfigured: Boolean) {
        current = current.copy(
            visionProcessorConfigured = visionConfigured,
            robotRunnerConfigured = robotConfigured,
            aiMessage = if (visionConfigured) "AI vision processor configured; waiting for verified chart." else "AI vision processor is not configured.",
            aiDecision = "WAIT",
            aiConfidence = 0.0,
            aiRationale = "",
            requestedTimeframe = "",
            robotMessage = if (robotConfigured) "Robot visual-action runner configured; waiting for Gemini and MT5 screen." else "Robot market-data runner is not configured.",
            robotRunning = false
        )
    }

    @Synchronized
    fun setCaptureActive(active: Boolean, message: String) {
        current = current.copy(
            captureActive = active,
            chartIdentityVerified = false,
            analysisAccepted = false,
            symbol = "",
            timeframe = "",
            aiMessage = message,
            aiDecision = "WAIT",
            aiConfidence = 0.0,
            aiRationale = message.take(220),
            requestedTimeframe = "",
            lastVisionAtEpochMs = 0L
        )
    }

    @Synchronized
    fun setVisionResult(
        verified: Boolean,
        screenVerified: Boolean = false,
        symbol: String,
        timeframe: String,
        accepted: Boolean,
        message: String,
        decision: String = "WAIT",
        confidence: Double = 0.0,
        rationale: String = "",
        requestedTimeframe: String = ""
    ) {
        val normalizedSymbol = symbol.trim().uppercase().replace("/", "")
        val normalizedTimeframe = timeframe.trim().uppercase()
        val identityMatches = verified
        val normalizedDecision = decision.trim().uppercase()
        // Sound only for a fresh, accepted BUY/SELL signal while the Robot is running.
        // It never blocks, authorizes or submits an order.
        if (accepted && screenVerified && identityMatches && current.robotRunning &&
            normalizedDecision in setOf("BUY", "SELL") && confidence.isFinite() &&
            normalizedSymbol.isNotBlank() && normalizedTimeframe.isNotBlank()
        ) {
            EntrySignalNotifier.play(normalizedDecision, normalizedSymbol, normalizedTimeframe)
        }
        current = current.copy(
            chartIdentityVerified = identityMatches,
            analysisAccepted = accepted && screenVerified,
            symbol = if (identityMatches) normalizedSymbol else "",
            timeframe = if (identityMatches) normalizedTimeframe else "",
            aiMessage = if (accepted && screenVerified) message else "AI WAIT — $message",
            aiDecision = if (accepted && identityMatches && decision in setOf("BUY", "SELL", "WAIT")) decision else "WAIT",
            aiConfidence = if (accepted && identityMatches && confidence.isFinite()) confidence.coerceIn(0.0, 1.0) else 0.0,
            aiRationale = if (accepted && screenVerified) rationale.take(220) else message.take(220),
            requestedTimeframe = if (accepted && screenVerified) requestedTimeframe.trim().uppercase() else "",
            lastVisionAtEpochMs = if (accepted && screenVerified) System.currentTimeMillis() else 0L
        )
    }

    @Synchronized
    fun clearVision(message: String) {
        current = current.copy(
            chartIdentityVerified = false,
            analysisAccepted = false,
            symbol = "",
            timeframe = "",
            aiMessage = message,
            aiDecision = "WAIT",
            aiConfidence = 0.0,
            aiRationale = message.take(220),
            requestedTimeframe = "",
            lastVisionAtEpochMs = 0L
        )
    }

    @Synchronized
    fun setRobotRunning(running: Boolean, message: String) {
        current = current.copy(robotRunning = running, robotMessage = message)
    }
}
