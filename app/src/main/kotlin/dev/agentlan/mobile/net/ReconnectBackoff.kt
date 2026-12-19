package dev.agentlan.mobile.net

/**
 * Reconnect policy for a host connection: 0.5, 1, 2, 4 then 8 seconds, held at
 * 8 s. Only an active app connection retries; the caller decides when to stop.
 */
class ReconnectBackoff(private val stepsMs: List<Long> = DEFAULT_STEPS_MS) {
    init {
        require(stepsMs.isNotEmpty()) { "stepsMs must not be empty" }
        require(stepsMs.all { it >= 0 }) { "stepsMs must not be negative" }
    }

    /** Delay before retry number [attempt] (0-based). */
    fun delayFor(attempt: Int): Long = stepsMs[attempt.coerceIn(0, stepsMs.lastIndex)]

    fun label(attempt: Int): String = "${delayFor(attempt) / 1000.0}s"

    companion object {
        val DEFAULT_STEPS_MS: List<Long> = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L)
        const val MAX_STEP_MS = 8_000L
    }
}
