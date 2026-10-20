package com.rescuecircle.routing

import com.rescuecircle.utils.GeoUtils

/**
 * Where a responder is relative to a route: how far off it, how much is left, and which way to
 * head. Pure functions over a polyline of (lat, lon) points — pulled out of AdminNavigationActivity
 * so the off-route and progress maths can be unit-tested without a map or a GPS.
 *
 * Like [GeoUtils.pointToSegmentDistanceMeters], positions are projected onto segments treating
 * lat/lon as locally flat, which is accurate at the sub-kilometre segment lengths routes use.
 */
object RouteProgress {

    /** The point on the route closest to a position. */
    data class Closest(
        /** The segment is points[segment] → points[segment + 1]. */
        val segment: Int,
        /** How far along that segment, 0.0 (its start) to 1.0 (its end). */
        val t: Double,
        /** Metres from the position to that point on the route. */
        val distM: Double,
        val lat: Double,
        val lon: Double
    )

    /** Compass bearing and distance to a point a few vertices ahead. */
    data class Hint(val bearingDeg: Double, val distM: Double)

    /** How many route vertices ahead the direction hint looks. */
    const val LOOK_AHEAD_POINTS = 5

    /** The closest point on the route to ([lat], [lon]), or null if the route has fewer than 2 points. */
    fun closest(points: List<Pair<Double, Double>>, lat: Double, lon: Double): Closest? {
        if (points.size < 2) return null
        var best: Closest? = null
        for (i in 0 until points.size - 1) {
            val (ax, ay) = points[i]
            val (bx, by) = points[i + 1]
            val dx = bx - ax
            val dy = by - ay
            val t = if (dx == 0.0 && dy == 0.0) 0.0
                    else (((lat - ax) * dx + (lon - ay) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
            val pLat = ax + t * dx
            val pLon = ay + t * dy
            val d = GeoUtils.distanceMeters(lat, lon, pLat, pLon)
            if (best == null || d < best.distM) best = Closest(i, t, d, pLat, pLon)
        }
        return best
    }

    /**
     * Metres from ([lat], [lon]) to the nearest point of the route. 0 when there is no route
     * (fewer than 2 points), so a missing route never counts as "off route".
     */
    fun distanceToRoute(points: List<Pair<Double, Double>>, lat: Double, lon: Double): Double =
        closest(points, lat, lon)?.distM ?: 0.0

    /**
     * Metres still to travel: back to the route if off it, then along it to its end. Measured from
     * the nearest point *on* the route, so it falls smoothly as you move instead of jumping at each
     * vertex. Null when the route has fewer than 2 points (callers fall back to a straight line).
     */
    fun remainingDistance(points: List<Pair<Double, Double>>, lat: Double, lon: Double): Double? {
        val c = closest(points, lat, lon) ?: return null
        var total = c.distM + GeoUtils.distanceMeters(c.lat, c.lon, points[c.segment + 1].first, points[c.segment + 1].second)
        for (i in c.segment + 1 until points.size - 1) {
            total += GeoUtils.distanceMeters(points[i].first, points[i].second, points[i + 1].first, points[i + 1].second)
        }
        return total
    }

    /**
     * The part of the route still ahead: the nearest point on it, then the remaining vertices.
     * Null when there is no route or the position is farther than [maxOffM] from it (off route,
     * the whole line stays so the responder can see where to rejoin).
     */
    fun remainingPoints(
        points: List<Pair<Double, Double>>, lat: Double, lon: Double, maxOffM: Double = 40.0
    ): List<Pair<Double, Double>>? {
        val c = closest(points, lat, lon) ?: return null
        if (c.distM > maxOffM) return null
        return listOf(c.lat to c.lon) + points.subList(c.segment + 1, points.size)
    }

    /**
     * Bearing and distance to the route vertex [LOOK_AHEAD_POINTS] after the one nearest to the
     * position (capped at the last), or null when already at the last vertex or there is no route.
     */
    fun nextHint(points: List<Pair<Double, Double>>, lat: Double, lon: Double): Hint? {
        if (points.isEmpty()) return null
        var nearest = 0
        var minDist = Double.MAX_VALUE
        points.forEachIndexed { i, p ->
            val d = GeoUtils.distanceMeters(lat, lon, p.first, p.second)
            if (d < minDist) { minDist = d; nearest = i }
        }
        val ahead = minOf(nearest + LOOK_AHEAD_POINTS, points.size - 1)
        if (ahead <= nearest) return null
        val target = points[ahead]
        return Hint(
            bearingDeg = GeoUtils.bearingDegrees(lat, lon, target.first, target.second),
            distM = GeoUtils.distanceMeters(lat, lon, target.first, target.second)
        )
    }
}
