package com.povertykiller.runtime

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Concrete in-process bridge shared by the two Android foreground services.
 *
 * This deliberately contains NO broker, cTrader, OpenAI, or network client.
 * Those credentials/connections are pending and are added behind the ports
 * later. The bridge guarantees strict feature separation:
 * - MT5 frames are delivered only to VisionFrameProcessor.
 * - Robot ticks are delivered only to RobotCycleRunner.
 * - Neither feature can call the other's port.
 *
 * Install once from the future Android Application.onCreate():
 * PovertyKillerRuntimeInstaller.install(
 *     vision = yourVisionProcessor,
 *     robot = yourRobotCycleRunner,
 *     events = yourRuntimeEvents
 * )
 *
 * If either port is absent, that feature fails closed and reports WAIT /
 * unavailable rather than pretending that analysis or a Robot cycle ran.
 */
fun interface VisionFrameProcessor {
    /** Consume an in-memory JPEG synchronously; do not retain it after return. */
    fun processFrame(jpeg: ByteArray, capturedAtEpochMs: Long)
}

fun interface RobotCycleRunner {
    /** Run one local Robot cycle using its own prepared data source. */
    fun runCycle()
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
    private val robotBusy = AtomicBoolean(false)

    override fun onVisionFrame(jpeg: ByteArray, capturedAtEpochMs: Long) {
        if (visionProcessor == null) {
            events.onAiStatus(false, "AI image processor is not configured. No AI analysis was performed.")
            jpeg.fill(0)
            return
        }
        if (jpeg.isEmpty() || capturedAtEpochMs <= 0L) {
            events.onAiStatus(false, "Invalid or timestamp-free screen frame; AI must WAIT.")
            jpeg.fill(0)
            return
        }
        if (!visionBusy.compareAndSet(false, true)) {
            events.onAiStatus(false, "Previous AI frame is still processing; this frame was discarded.")
            jpeg.fill(0)
            return
        }
        try {
            // Synchronous ownership: the service's byte array is cleared on
            // return, including exceptions. A future network adapter must
            // finish consuming it inside this call or make its own bounded copy.
            visionProcessor.processFrame(jpeg, capturedAtEpochMs)
            events.onAiStatus(true, "MT5 frame delivered to the configured AI vision processor.")
        } catch (error: Exception) {
            events.onAiStatus(false, "AI frame processing failed: ${error.javaClass.simpleName}; AI must WAIT.")
        } finally {
            jpeg.fill(0)
            visionBusy.set(false)
        }
    }

    override fun onVisionUnavailable(reason: String) {
        events.onAiStatus(false, reason)
    }

    override fun runRobotCycle() {
        val runner = robotRunner
        if (runner == null) {
            events.onRobotStatus(false, "Robot cycle runner is not configured; no trading action was taken.")
            return
        }
        if (!robotBusy.compareAndSet(false, true)) {
            events.onRobotStatus(true, "Previous Robot cycle is still running; overlapping cycle skipped.")
            return
        }
        try {
            runner.runCycle()
            events.onRobotStatus(true, "Robot cycle runner completed.")
        } catch (error: Exception) {
            events.onRobotStatus(true, "Robot cycle failed: ${error.javaClass.simpleName}; remain paused.")
        } finally {
            robotBusy.set(false)
        }
    }

    override fun onRobotRuntimeState(running: Boolean, detail: String) {
        events.onRobotStatus(running, detail)
    }
}

/** Single installation point used by the Android Application layer. */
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
    }
}
