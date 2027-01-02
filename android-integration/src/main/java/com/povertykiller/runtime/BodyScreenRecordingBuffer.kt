package com.povertykiller.runtime

import java.util.ArrayDeque

data class BodyRecordedFrame(
    val sequence: Long,
    val capturedAtEpochMs: Long,
    val jpeg: ByteArray
)

/**
 * Short rolling Robot screen recording made from timestamped frames.
 * Frames remain in bounded memory only; this is a live visual buffer, not a saved Gallery video.
 * Gemini Live receives timestamped video-frame inputs selected from the same capture session.
 */
object BodyScreenRecordingBuffer {
    private const val MAX_FRAMES = 60
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MIN_FRAME_INTERVAL_MS = 200L // up to 5 frames per second

    private val frames = ArrayDeque<BodyRecordedFrame>()
    private var byteCount = 0
    private var nextSequence = 1L
    private var lastAcceptedAt = 0L

    @Synchronized
    fun append(jpeg: ByteArray, capturedAtEpochMs: Long): Long? {
        if (jpeg.isEmpty() || jpeg.size > MAX_BYTES || capturedAtEpochMs <= 0L) return null
        if (lastAcceptedAt > 0L && capturedAtEpochMs - lastAcceptedAt < MIN_FRAME_INTERVAL_MS) return null
        val copy = jpeg.copyOf()
        val item = BodyRecordedFrame(nextSequence++, capturedAtEpochMs, copy)
        frames.addLast(item)
        byteCount += copy.size
        lastAcceptedAt = capturedAtEpochMs
        while (frames.size > MAX_FRAMES || byteCount > MAX_BYTES) {
            val removed = frames.removeFirst()
            byteCount -= removed.jpeg.size
            removed.jpeg.fill(0)
        }
        return item.sequence
    }

    @Synchronized
    fun latest(): BodyRecordedFrame? = frames.peekLast()?.let {
        BodyRecordedFrame(it.sequence, it.capturedAtEpochMs, it.jpeg.copyOf())
    }

    @Synchronized
    fun after(sequence: Long, limit: Int = 30): List<BodyRecordedFrame> =
        frames.asSequence().filter { it.sequence > sequence }.take(limit.coerceIn(1, MAX_FRAMES))
            .map { BodyRecordedFrame(it.sequence, it.capturedAtEpochMs, it.jpeg.copyOf()) }.toList()

    @Synchronized
    fun status(nowEpochMs: Long = System.currentTimeMillis()): String {
        val latest = frames.peekLast()
            ?: return "no frames recorded"
        val age = (nowEpochMs - latest.capturedAtEpochMs).coerceAtLeast(0L)
        return "${frames.size} frames / ${byteCount} bytes / latest age ${age}ms"
    }

    @Synchronized
    fun clear() {
        while (frames.isNotEmpty()) frames.removeFirst().jpeg.fill(0)
        byteCount = 0
        lastAcceptedAt = 0L
    }
}
