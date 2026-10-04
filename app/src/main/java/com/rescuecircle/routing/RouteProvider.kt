package com.rescuecircle.routing

import com.rescuecircle.model.RouteResult

/**
 * One way of producing a route from A to B (ORS, OSRM, a straight line, …).
 *
 * RoutingService tries providers in order, so adding a new one (e.g. a self-hosted OSRM)
 * means writing one class and adding it to the list — nothing else needs to change.
 */
interface RouteProvider {
    /** Short name used in logs. */
    val name: String

    /**
     * A route from (fromLat, fromLon) to (toLat, toLon), or null if this provider can't produce
     * one right now (no API key, network error, no route found). Implementations must not
     * throw — a failure is reported as null so the next provider gets a turn.
     */
    suspend fun route(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult?
}

/**
 * Optional capability: a provider that can offer a second, different road route. Only ORS
 * supports this, so it's a separate interface rather than a method every provider must
 * stub out.
 */
interface AlternativeRouteProvider {
    /** A second road route distinct from [RouteProvider.route]'s, or null if unavailable. */
    suspend fun alternativeRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult?
}
