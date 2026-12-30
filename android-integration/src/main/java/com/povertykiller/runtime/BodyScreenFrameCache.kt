package com.povertykiller.runtime

/** In-memory latest-frame handoff for the independent body; never writes raw screen frames to disk. */
object BodyScreenFrameCache {
    private val lock = Any()
    private var frame: ByteArray? = null
    private var capturedAtEpochMs: Long = 0L

    fun store(jpeg: ByteArray, capturedAt: Long) {
        if (jpeg.isEmpty() || capturedAt <= 0L) return
        synchronized(lock) {
            frame?.fill(0)
            frame = jpeg.copyOf()
            capturedAtEpochMs = capturedAt
        }
    }

    fun latestFrame(): Pair<ByteArray, Long>? = synchronized(lock) {
        val current = frame ?: return@synchronized null
        current.copyOf() to capturedAtEpochMs
    }

    fun ageMs(now: Long = System.currentTimeMillis()): Long = synchronized(lock) {
        if (capturedAtEpochMs <= 0L) Long.MAX_VALUE else (now - capturedAtEpochMs).coerceAtLeast(0L)
    }

    fun clear() {
        synchronized(lock) {
            frame?.fill(0)
            frame = null
            capturedAtEpochMs = 0L
        }
    }
}
