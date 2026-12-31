package com.povertykiller.runtime

/** Bounded, in-memory and secret-free trace of actual Gemini/Robot hand-offs. */
data class GeminiRobotActivityEvent(
    val atEpochMs: Long,
    val direction: String,
    val stage: String,
    val detail: String
)

object GeminiRobotActivityLog {
    private const val MAX_EVENTS = 120
    private val events = ArrayDeque<GeminiRobotActivityEvent>()

    @Synchronized
    fun record(direction: String, stage: String, detail: String) {
        events.addLast(GeminiRobotActivityEvent(
            System.currentTimeMillis(),
            direction.take(12),
            stage.take(48),
            detail.replace(Regex("(?i)(api[_ -]?key|authorization|bearer)\\s*[:=]\\s*[^\\s,;]+"), "[REDACTED]").take(320)
        ))
        while (events.size > MAX_EVENTS) events.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<GeminiRobotActivityEvent> = events.toList()
}
