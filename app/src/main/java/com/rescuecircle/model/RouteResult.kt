package com.rescuecircle.model

/**
 * Result of a successful route calculation, independent of which provider produced it.
 *
 * @param points  list of (lat, lon) pairs forming the polyline.
 * @param distanceM  total distance in metres.
 * @param durationSec  estimated travel time in seconds.
 * @param steps  human-readable turn-by-turn steps (may be empty).
 * @param cachedAtMs  null for a freshly calculated route; for one served from the offline cache,
 *   when it was originally calculated.
 * @param source  which provider produced it ("ors", "osrm", "local", …), null if unknown.
 */
data class RouteResult(
    val points: List<Pair<Double, Double>>,
    val distanceM: Double,
    val durationSec: Double,
    val steps: List<String>,
    val cachedAtMs: Long? = null,
    val source: String? = null
) {
    /** True when this is a saved route shown because a fresh one couldn't be calculated. */
    val isCached: Boolean get() = cachedAtMs != null
}
