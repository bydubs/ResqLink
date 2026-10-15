package com.rescuecircle.routing

/**
 * Road travel times from one point to many, in a single request. Used to rank incidents by how
 * long they take to reach rather than how far away they are in a straight line.
 */
interface TravelTimeProvider {
    /**
     * True when the most recent answer came from an estimate rather than a live router (e.g. the
     * bundled road map, with no traffic and assumed speeds), so screens can show it as approximate.
     */
    val lastAnswerApproximate: Boolean get() = false

    /**
     * Seconds by road from (fromLat, fromLon) to each of [destinations], in the same order; an
     * entry is null when that destination can't be reached. The whole result is null when the
     * service is unavailable (offline, rate-limited, error) — callers fall back to estimates.
     * Implementations must not throw.
     */
    suspend fun durationsFrom(
        fromLat: Double, fromLon: Double,
        destinations: List<Pair<Double, Double>>
    ): List<Double?>?
}
