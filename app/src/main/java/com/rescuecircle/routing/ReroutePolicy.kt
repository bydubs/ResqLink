package com.rescuecircle.routing

/**
 * Decides when Navigation should ask for a new route. Plain Kotlin with the time passed in, so the
 * rules can be unit-tested without a phone driving off a route.
 *
 * It exists to stop three problems the old single-fix check had:
 *  - one noisy GPS fix more than 50 m from the road triggered a reroute;
 *  - a failing reroute (offline, rate-limited) was retried on the very next fix, every few seconds;
 *  - a destination that drifted slowly was never followed, because each live update was compared
 *    with the previous update rather than with the destination the current route was made for.
 *
 * Off route means: farther from the route than max([offRouteThresholdM], 2 × the fix's accuracy)
 * for [confirmFixes] fixes in a row — or [immediateFactor] × that far, which is clearly a real
 * departure and needs no confirming. Any reroute is held back by a cooldown that grows after
 * each failure and resets after a success.
 */
class ReroutePolicy(
    private val offRouteThresholdM: Double = 50.0,
    private val confirmFixes: Int = 3,
    private val immediateFactor: Double = 3.0,
    private val destinationDriftM: Double = 40.0,
    private val cooldownMs: Long = 15_000L,
    private val maxBackoffMs: Long = 120_000L
) {
    private var offRouteCount = 0
    private var nextAllowedAt = 0L
    private var backoffMs = cooldownMs

    /** Call with every usable GPS fix. True when the responder has really left the route. */
    fun checkOffRoute(distToRouteM: Double, accuracyM: Float?, nowMs: Long): Boolean {
        val threshold = maxOf(offRouteThresholdM, 2.0 * (accuracyM ?: 0f))
        if (distToRouteM <= threshold) {
            offRouteCount = 0
            return false
        }
        offRouteCount++
        val confirmed = offRouteCount >= confirmFixes || distToRouteM > threshold * immediateFactor
        return confirmed && nowMs >= nextAllowedAt
    }

    /**
     * Call when the destination may have moved. [driftM] is how far it is now from the destination
     * the current route was calculated for (not from its previous position).
     */
    fun checkDestinationDrift(driftM: Double, nowMs: Long): Boolean =
        driftM > destinationDriftM && nowMs >= nextAllowedAt

    /** Call when a reroute is requested, whatever the reason. Starts the cooldown. */
    fun started(nowMs: Long) {
        offRouteCount = 0
        nextAllowedAt = nowMs + backoffMs
    }

    /** Call with the outcome. A failure lengthens the wait before the next try; a success resets it. */
    fun finished(success: Boolean, nowMs: Long) {
        if (success) {
            backoffMs = cooldownMs
            nextAllowedAt = nowMs + cooldownMs
        } else {
            backoffMs = minOf(backoffMs * 2, maxBackoffMs)
            nextAllowedAt = nowMs + backoffMs
        }
    }

    /** Seconds until another reroute is allowed, 0 if one is allowed now. */
    fun waitSeconds(nowMs: Long): Long = maxOf(0L, (nextAllowedAt - nowMs + 999) / 1000)
}
