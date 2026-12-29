package com.povertykiller.runtime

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
    val robotMessage: String = "Robot market-data runner is not configured."
) {
    val visionReady: Boolean
        get() = visionProcessorConfigured && captureActive && analysisAccepted &&
            chartIdentityVerified && symbol == "EURUSD" && timeframe == "M15"

    val canStartAutomatic: Boolean
        get() = androidBridgeReady && visionReady &&
            robotRunnerConfigured && chartIdentityVerified

    fun blockers(): List<String> = buildList {
        if (!androidBridgeReady) add("Android bridge is unavailable.")
        if (!visionProcessorConfigured) add("AI MT5 vision processor is not configured.")
        if (!captureActive) add("MT5 screen capture is not active.")
        if (!chartIdentityVerified) add("EUR/USD M15 chart has not been verified by AI.")
        if (chartIdentityVerified && symbol != "EURUSD") add("Only EUR/USD is permitted.")
        if (chartIdentityVerified && timeframe != "M15") add("Only M15 is permitted.")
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
            robotMessage = if (robotConfigured) "Robot runner configured; waiting for validated market data." else "Robot market-data runner is not configured.",
            robotRunning = false
        )
    }

    @Synchronized
    fun setCaptureActive(active: Boolean, message: String) {
        current = current.copy(
            captureActive = active,
            chartIdentityVerified = if (active) current.chartIdentityVerified else false,
            symbol = if (active) current.symbol else "",
            timeframe = if (active) current.timeframe else "",
            aiMessage = message
        )
    }

    @Synchronized
    fun setVisionResult(
        verified: Boolean,
        symbol: String,
        timeframe: String,
        accepted: Boolean,
        message: String
    ) {
        val normalizedSymbol = symbol.trim().uppercase().replace("/", "")
        val normalizedTimeframe = timeframe.trim().uppercase()
        val identityMatches = verified &&
            normalizedSymbol == "EURUSD" &&
            normalizedTimeframe == "M15"
        current = current.copy(
            chartIdentityVerified = identityMatches,
            analysisAccepted = accepted && identityMatches,
            symbol = if (identityMatches) normalizedSymbol else "",
            timeframe = if (identityMatches) normalizedTimeframe else "",
            aiMessage = if (accepted && identityMatches) message else "AI WAIT — $message"
        )
    }

    @Synchronized
    fun clearVision(message: String) {
        current = current.copy(
            chartIdentityVerified = false,
            analysisAccepted = false,
            symbol = "",
            timeframe = "",
            aiMessage = message
        )
    }

    @Synchronized
    fun setRobotRunning(running: Boolean, message: String) {
        current = current.copy(robotRunning = running, robotMessage = message)
    }
}
