package com.povertykiller.runtime

import android.media.AudioManager
import android.media.ToneGenerator

/**
 * Quiet, sound-only cue for a fresh, accepted BUY/SELL entry signal.
 * This deliberately does not create an Android notification or display text.
 */
object EntrySignalNotifier {
    private const val SOUND_DURATION_MS = 2_000
    private const val SOUND_VOLUME = 35
    private const val DUPLICATE_SUPPRESSION_MS = 90_000L

    @Volatile private var toneGenerator: ToneGenerator? = null
    @Volatile private var lastSignalKey = ""
    @Volatile private var lastPlayedAtMs = 0L

    @Synchronized
    fun play(decision: String, symbol: String, timeframe: String, now: Long = System.currentTimeMillis()): Boolean {
        val side = decision.trim().uppercase()
        if (side !in setOf("BUY", "SELL")) return false
        val instrument = symbol.trim().uppercase()
        val period = timeframe.trim().uppercase()
        if (instrument.isBlank() || period.isBlank()) return false

        val key = "$side|$instrument|$period"
        if (key == lastSignalKey && now - lastPlayedAtMs in 0L until DUPLICATE_SUPPRESSION_MS) {
            return false
        }

        return try {
            val generator = toneGenerator ?: ToneGenerator(
                AudioManager.STREAM_NOTIFICATION,
                SOUND_VOLUME
            ).also { toneGenerator = it }
            val started = generator.startTone(ToneGenerator.TONE_PROP_BEEP, SOUND_DURATION_MS)
            if (started) {
                lastSignalKey = key
                lastPlayedAtMs = now
            }
            started
        } catch (_: RuntimeException) {
            false
        }
    }

    @Synchronized
    fun resetForTests() {
        try { toneGenerator?.release() } catch (_: RuntimeException) { }
        toneGenerator = null
        lastSignalKey = ""
        lastPlayedAtMs = 0L
    }
}
