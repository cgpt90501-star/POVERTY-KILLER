package com.povertykiller.runtime

import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

data class VisionFrameResult(
    val commandId: String = "",
    val verifiedCommandId: String = "",
    val executionVerification: String = "NOT_APPLICABLE",
    val executionVerificationDetail: String = "",
    val chartIdentityVerified: Boolean,
    val symbol: String,
    val timeframe: String,
    val analysisAccepted: Boolean,
    val message: String,
    val decision: String = "WAIT",
    val confidence: Double = 0.0,
    val rationale: String = "",
    val requestedTimeframe: String = "",
    val capturedAtEpochMs: Long = 0L,
    val accountMode: String = "UNKNOWN",
    val robotAction: String = "WAIT",
    val actionX: Double = 0.0,
    val actionY: Double = 0.0,
    val actionEndX: Double = 0.0,
    val actionEndY: Double = 0.0,
    val actionText: String = "",
    val actionReason: String = "",
    val visibleOrderState: String = "UNKNOWN",
    val mt5ScreenVerified: Boolean = false,
    val nextOptions: String = "",
    val watchConditions: List<RobotWatchCondition> = emptyList(),
    /** Gemini-selected delay for its next requested observation; capture remains owned by Android. */
    val nextCaptureDelayMs: Long = 60_000L
)

fun interface VisionFrameProcessor {
    /** Consume the in-memory JPEG synchronously; do not retain the byte array. */
    fun processFrame(jpeg: ByteArray, capturedAtEpochMs: Long): VisionFrameResult

    /** Remaining server-directed cooldown after a quota/rate-limit response, if any. */
    fun retryAfterMs(): Long = 0L
}

fun interface RobotCycleRunner {
    /** Run one Robot action using the latest accepted visual observation. */
    fun runCycle()
}

interface VisionResultConsumer {
    fun onVisionResult(result: VisionFrameResult)
    fun onVisionUnavailable(reason: String) {}
}

interface RuntimeFeatureEvents {
    fun onAiStatus(ready: Boolean, detail: String) {}
    fun onRobotStatus(running: Boolean, detail: String) {}
}

object NoOpRuntimeFeatureEvents : RuntimeFeatureEvents

class ConnectedPovertyKillerRuntimeHost(
    private val visionProcessor: VisionFrameProcessor?,
    private val robotRunner: RobotCycleRunner?,
    private val events: RuntimeFeatureEvents = NoOpRuntimeFeatureEvents
) : PovertyKillerRuntimeHost {

    private val visionBusy = AtomicBoolean(false)
    private val pendingObservationRequested = AtomicBoolean(false)
    private val robotBusy = AtomicBoolean(false)
    private val visionExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PK-Gemini-Agent").apply { isDaemon = true }
    }

    init {
        PovertyKillerRuntimeStatus.configure(
            visionConfigured = visionProcessor != null,
            robotConfigured = robotRunner != null
        )
    }

    override fun onVisionFrame(jpeg: ByteArray, capturedAtEpochMs: Long) {
        val processor = visionProcessor
        if (processor == null) {
            jpeg.fill(0)
            val message = "AI vision processor is not configured. AI must WAIT."
            PovertyKillerRuntimeStatus.clearVision(message)
            (robotRunner as? VisionResultConsumer)?.onVisionUnavailable(message)
            events.onAiStatus(false, message)
            return
        }
        if (jpeg.isEmpty() || capturedAtEpochMs <= 0L ||
            System.currentTimeMillis() - capturedAtEpochMs > MAX_FRAME_AGE_MS
        ) {
            jpeg.fill(0)
            val message = "Screen frame is empty or stale. AI must WAIT."
            PovertyKillerRuntimeStatus.clearVision(message)
            (robotRunner as? VisionResultConsumer)?.onVisionUnavailable(message)
            events.onAiStatus(false, message)
            return
        }
        if (!visionBusy.compareAndSet(false, true)) {
            jpeg.fill(0)
            // Preserve a significant Robot event that arrives during an in-flight
            // Gemini turn. The current turn finishes first; then one fresh frame is
            // requested, rather than overlapping or duplicating Gemini requests.
            pendingObservationRequested.set(true)
            events.onAiStatus(false, "Gemini is still analysing the previous frame; the latest event is queued for one follow-up observation.")
            return
        }

        try {
            visionExecutor.execute {
                try {
                    val result = processor.processFrame(jpeg, capturedAtEpochMs)
                    RuntimeRecoveryManager.recordSuccess("GEMINI")
                    (robotRunner as? VisionResultConsumer)?.onVisionResult(result)
                    // Keep the existing Robot hand-off unchanged. Gemini selects only when
                    // its next observation is due; Android schedules it on the shared recorder.
                    robotRunner?.runCycle()
                    Mt5VisionCaptureService.requestNextCapture(result.nextCaptureDelayMs)
                    PovertyKillerRuntimeStatus.setVisionResult(
                        verified = result.chartIdentityVerified,
                        screenVerified = result.mt5ScreenVerified,
                        symbol = result.symbol,
                        timeframe = result.timeframe,
                        accepted = result.analysisAccepted,
                        message = result.message,
                        decision = result.decision,
                        confidence = result.confidence,
                        rationale = result.rationale,
                        requestedTimeframe = result.requestedTimeframe
                    )
                    val ready = result.mt5ScreenVerified && result.analysisAccepted
                    events.onAiStatus(ready, result.message)
                } catch (error: Exception) {
                    val message = "AI frame processing failed (${error.javaClass.simpleName}); AI must WAIT."
                    PovertyKillerRuntimeStatus.clearVision(message)
                    (robotRunner as? VisionResultConsumer)?.onVisionUnavailable(message)
                    events.onAiStatus(false, message)
                    RuntimeRecoveryManager.recordFailure("GEMINI")
                    val serverCooldown = try { processor.retryAfterMs() } catch (_: Exception) { 0L }
                    val retryDelay = RuntimeRecoveryManager.nextRetryDelayMs("GEMINI", serverCooldown)
                    Mt5VisionCaptureService.requestNextCapture(retryDelay)
                } finally {
                    jpeg.fill(0)
                    visionBusy.set(false)
                    if (pendingObservationRequested.getAndSet(false)) {
                        Mt5VisionCaptureService.requestImmediateCapture()
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            jpeg.fill(0)
            visionBusy.set(false)
            val message = "Gemini agent worker is unavailable. AI must WAIT."
            PovertyKillerRuntimeStatus.clearVision(message)
            (robotRunner as? VisionResultConsumer)?.onVisionUnavailable(message)
            events.onAiStatus(false, message)
        }
    }

    override fun onVisionUnavailable(reason: String) {
        PovertyKillerRuntimeStatus.clearVision(reason)
        (robotRunner as? VisionResultConsumer)?.onVisionUnavailable(reason)
        events.onAiStatus(false, reason)
    }

    override fun runRobotCycle() {
        val runner = robotRunner
        if (runner == null) {
            val message = "Robot market-data runner is not configured; no cycle was executed."
            PovertyKillerRuntimeStatus.setRobotRunning(false, message)
            events.onRobotStatus(false, message)
            return
        }
        if (!robotBusy.compareAndSet(false, true)) {
            events.onRobotStatus(true, "Previous Robot cycle is running; overlapping cycle skipped.")
            return
        }
        try {
            runner.runCycle()
            val state = PovertyKillerRuntimeStatus.snapshot()
            events.onRobotStatus(state.robotRunning, state.robotMessage)
        } catch (error: Exception) {
            val message = "Robot cycle failed (${error.javaClass.simpleName}); analysis paused."
            PovertyKillerRuntimeStatus.setRobotRunning(false, message)
            events.onRobotStatus(false, message)
        } finally {
            robotBusy.set(false)
        }
    }

    override fun onRobotRuntimeState(running: Boolean, detail: String) {
        PovertyKillerRuntimeStatus.setRobotRunning(running, detail)
        events.onRobotStatus(running, detail)
    }

    companion object {
        private const val MAX_FRAME_AGE_MS = 45_000L
    }
}

object PovertyKillerRuntimeInstaller {
    @Synchronized
    fun install(
        vision: VisionFrameProcessor?,
        robot: RobotCycleRunner?,
        events: RuntimeFeatureEvents = NoOpRuntimeFeatureEvents
    ): ConnectedPovertyKillerRuntimeHost {
        val connected = ConnectedPovertyKillerRuntimeHost(vision, robot, events)
        PovertyKillerRuntime.host = connected
        return connected
    }

    @Synchronized
    fun clear() {
        PovertyKillerRuntime.host = null
        PovertyKillerRuntimeStatus.configure(false, false)
        PovertyKillerRuntimeStatus.clearVision("Runtime host removed.")
        PovertyKillerRuntimeStatus.setRobotRunning(false, "Robot stopped.")
    }
}
