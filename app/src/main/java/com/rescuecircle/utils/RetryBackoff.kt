package com.rescuecircle.utils

/**
 * How long to wait before retrying a failed upload: [baseMs], then double each time, up to [maxMs].
 * A success resets it. Retrying at a fixed short interval would hammer a struggling server and
 * drain the battery; waiting too long would leave an SOS unsent when the fault was momentary.
 */
class RetryBackoff(
    private val baseMs: Long = 5_000L,
    private val maxMs: Long = 300_000L
) {
    private var nextMs = baseMs

    /** The delay to use now; the following call returns twice as long (up to the cap). */
    fun nextDelayMs(): Long {
        val delay = nextMs
        nextMs = minOf(nextMs * 2, maxMs)
        return delay
    }

    fun reset() { nextMs = baseMs }
}
