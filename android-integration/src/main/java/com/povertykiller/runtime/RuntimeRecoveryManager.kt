package com.povertykiller.runtime

/**
 * Coordinates bounded recovery delays without replaying commands. Server retry
 * guidance wins; local exponential backoff is only a fallback for transient failures.
 */
object RuntimeRecoveryManager {
    private const val MIN_RETRY_MS = 3_000L
    private const val MAX_RETRY_MS = 120_000L
    private val failures = linkedMapOf<String, Int>()

    @Synchronized
    fun recordFailure(component: String): Int {
        val key = component.trim().uppercase().take(32).ifBlank { "UNKNOWN" }
        val count = (failures[key] ?: 0) + 1
        failures[key] = count.coerceAtMost(16)
        GeminiRobotActivityLog.record("RECOVERY", "FAILURE", "$key failure count=" + (failures[key] ?: count) + ".")
        return failures[key] ?: count
    }

    @Synchronized
    fun recordSuccess(component: String) {
        val key = component.trim().uppercase().take(32).ifBlank { "UNKNOWN" }
        failures.remove(key)
    }

    @Synchronized
    fun nextRetryDelayMs(component: String, serverRetryAfterMs: Long = 0L): Long {
        if (serverRetryAfterMs > 0L) {
            return serverRetryAfterMs.coerceAtLeast(1_000L).coerceAtMost(MAX_RETRY_MS)
        }
        val key = component.trim().uppercase().take(32).ifBlank { "UNKNOWN" }
        val exponent = ((failures[key] ?: 1) - 1).coerceIn(0, 6)
        return (MIN_RETRY_MS * (1L shl exponent)).coerceAtMost(MAX_RETRY_MS)
    }

    @Synchronized
    fun snapshot(): Map<String, Int> = failures.toMap()
}
