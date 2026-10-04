package com.rescuecircle.routing

import com.rescuecircle.model.RouteResult
import com.rescuecircle.utils.GeoUtils

/**
 * A straight point-to-point line, ignoring the road network entirely — no network call, so it
 * always succeeds, even offline.
 *
 * ORS/OSRM route "driving-car" against the real road graph, which bakes in one-way streets and
 * turn restrictions; there is no public flag on either service to disable that. An emergency
 * responder running lights & sirens is legally allowed to deviate from some of those rules, so
 * this offers the direct path as an explicit alternative — the responder follows it using their
 * own judgment/lights, not turn-by-turn guidance.
 */
class DirectLineRouteProvider : RouteProvider {

    override val name = "direct"

    override suspend fun route(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult = directRoute(fromLat, fromLon, toLat, toLon)

    /** Non-suspending form, for callers that just want the line without a coroutine. */
    fun directRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult {
        val distanceM = GeoUtils.distanceMeters(fromLat, fromLon, toLat, toLon)
        return RouteResult(
            points      = listOf(fromLat to fromLon, toLat to toLon),
            distanceM   = distanceM,
            durationSec = distanceM / EMERGENCY_SPEED_M_PER_SEC,
            steps       = listOf(
                "🚨 Direct path — not a road route. Deviate from normal traffic rules " +
                "(one-ways, turn restrictions) only where legally permitted for emergency " +
                "response with lights & sirens."
            )
        )
    }

    companion object {
        // Assumed average speed: lights & sirens, no traffic queueing, not bound to the road
        // graph's speed limits or congestion.
        const val EMERGENCY_SPEED_M_PER_SEC = 13.9 // ~50 km/h
    }
}
