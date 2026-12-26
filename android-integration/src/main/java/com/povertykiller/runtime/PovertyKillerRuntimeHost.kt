package com.povertykiller.runtime

/**
 * Adapter implemented by the Android Application layer.
 *
 * AI Vision and Robot call different methods. The Robot never receives screen
 * frames. The AI receives only an in-memory JPEG and must reject stale/hidden/
 * non-EURUSD charts before requesting an AI decision.
 */
interface PovertyKillerRuntimeHost {
    fun onVisionFrame(jpeg: ByteArray, capturedAtEpochMs: Long)
    fun onVisionUnavailable(reason: String)
    fun runRobotCycle()
    fun onRobotRuntimeState(running: Boolean, detail: String)
}

/** Register from Application.onCreate(); services fail closed if no host exists. */
object PovertyKillerRuntime {
    @Volatile
    var host: PovertyKillerRuntimeHost? = null
}
