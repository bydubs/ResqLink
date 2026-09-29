package com.rescuecircle.utils

/**
 * Limits automatic SOS triggers (crash, shake, gesture, GPS-off) so a faulty sensor
 * can't spam contacts: at most [limit] per window, then silent until [cooldownMs]
 * after the first one. Manual SOS presses are never blocked and don't use up the limit.
 */
class SosRateLimiter(
    private val limit: Int = 5,
    private val cooldownMs: Long = 600_000L
) {
    var autoCount = 0
        private set
    private var windowStart = 0L

    /** @return true if this SOS may be sent. */
    fun tryAcquire(now: Long, manual: Boolean): Boolean {
        if (manual) return true
        if (autoCount >= limit) {
            if (now - windowStart < cooldownMs) return false
            autoCount = 0
        }
        if (autoCount == 0) windowStart = now
        autoCount++
        return true
    }

    /** "(n/limit)" suffix shown on automatic SOS messages. */
    fun countLabel(): String = "($autoCount/$limit)"
}
