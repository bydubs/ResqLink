package com.rescuecircle.model

/**
 * Result of a successful route calculation, independent of which provider produced it.
 *
 * @param points  list of (lat, lon) pairs forming the polyline.
 * @param distanceM  total distance in metres.
 * @param durationSec  estimated travel time in seconds.
 * @param steps  human-readable turn-by-turn steps (may be empty).
 */
data class RouteResult(
    val points: List<Pair<Double, Double>>,
    val distanceM: Double,
    val durationSec: Double,
    val steps: List<String>
)
