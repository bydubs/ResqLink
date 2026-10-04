package com.rescuecircle.routing

import com.rescuecircle.model.RouteResult
import com.rescuecircle.utils.GeoUtils

/**
 * ORS/OSRM snap both ends of a route to the nearest road, so the returned polyline rarely
 * touches the exact A (responder) and B (victim) points — it can start/end tens of metres away.
 * Prepend/append the real points so the drawn line is truly point-to-point, skipping either end
 * if the route already starts/ends there.
 *
 * Applied once by RoutingService to every provider's result, rather than each provider having
 * to remember to do it (it's a no-op for an already-exact route such as the direct line).
 */
internal fun RouteResult.connectedTo(
    fromLat: Double, fromLon: Double,
    toLat: Double, toLon: Double
): RouteResult {
    if (points.isEmpty()) return this
    val pts = points.toMutableList()

    val first = pts.first()
    if (GeoUtils.distanceMeters(fromLat, fromLon, first.first, first.second) > SNAP_TOLERANCE_M) {
        pts.add(0, fromLat to fromLon)
    }

    val last = pts.last()
    if (GeoUtils.distanceMeters(toLat, toLon, last.first, last.second) > SNAP_TOLERANCE_M) {
        pts.add(toLat to toLon)
    }

    return copy(points = pts)
}

/** Ends closer than this to the requested A/B are treated as already on the point. */
private const val SNAP_TOLERANCE_M = 1.0
