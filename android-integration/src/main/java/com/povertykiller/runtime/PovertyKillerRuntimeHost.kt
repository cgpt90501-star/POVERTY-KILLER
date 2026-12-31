package com.povertykiller.runtime

/**
 * Adapter implemented by the Android Application layer.
 *
 * AI Vision and Robot call different methods. The Robot never receives screen
 * frames. The AI receives only an in-memory JPEG and must reject stale, hidden,
 * unreadable or unverified MT5 screens before requesting an AI decision.
 */
interface PovertyKillerRuntimeHost {
    fun onVisionFrame(jpeg: ByteArray, capturedAtEpochMs: Long)
    fun onVisionUnavailable(reason: String)
    fun runRobotCycle()
    fun onRobotRuntimeState(running: Boolean, detail: String)

    /** Voice conversation is informational only; it cannot issue Robot actions directly. */
    fun onVoiceMessage(message: String): String =
        "I heard you, but the AI conversation controller is not connected yet. Trading remains governed by the AI runtime."
}

/** Register from Application.onCreate(); services fail closed if no host exists. */
object PovertyKillerRuntime {
    @Volatile
    var host: PovertyKillerRuntimeHost? = null
}
