package com.rescuecircle.ui.admin.tracking

import com.rescuecircle.model.RouteResult
import com.rescuecircle.routing.RoadChoice
import com.rescuecircle.routing.RouteChoice
import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.routing.RouteRecommendation
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.routing.graph.LocalGraphRouteProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** The routes found for one trip: the road routes (either may be missing) and the always-available direct line. */
class RoutePlan(
    val main: RouteResult?,
    val alt: RouteResult?,
    val direct: RouteResult,
    val recommendation: RouteRecommendation?
) {
    /** Only worth flagging a recommendation when there are two road routes to choose between. */
    val recommendedRoad: RoadChoice? get() = if (alt != null) recommendation?.best else null

    /** The road route to show first: the alternative only when it is the recommended, faster one. */
    val preferAlt: Boolean get() = recommendation?.best == RoadChoice.ALT && alt != null

    /**
     * False when the trip is outside the built-in road map: the emergency route is then only a straight line
     * over whatever lies between, not a way a vehicle can go.
     */
    val emergencyOnRoads: Boolean get() = direct.source == LocalGraphRouteProvider.RULE_FREE_SOURCE

    /** The route whose figures lead the info line, or null when no road route was found. */
    val headline: RouteResult? get() = if (preferAlt) alt else main

    /**
     * The info line, e.g. "3.2 km • 9 min | Alt: 3.6 km | Emergency: 2.1 km" plus a note on
     * why (saved route, built-in map, faster alternative). Null when there is no road route.
     */
    fun infoText(nowMs: Long): String? {
        val main = main ?: return null
        val chosen = headline ?: return null
        val other = when {
            alt == null -> ""
            preferAlt -> " | Main: ${RouteFormat.formatDistance(main.distanceM)}"
            else -> " | Alt: ${RouteFormat.formatDistance(alt.distanceM)}"
        }
        val direct = " | Emergency: ${RouteFormat.formatDistance(direct.distanceM)}"
        val rec = recommendation
        val why = when {
            main.isCached -> "\nOffline — showing the saved route from ${savedAgo(main.cachedAtMs, nowMs)}"
            main.source == LocalGraphRouteProvider.SOURCE ->
                "\nOffline — route from the built-in road map (no live traffic, ETA approximate)"
            rec == null || alt == null -> ""
            preferAlt -> "\n★ Alt route is faster — saves ${RouteFormat.formatDuration(rec.savedSec)}"
            else -> "\n★ Main route is the fastest"
        }
        return "${RouteFormat.formatDistance(chosen.distanceM)} • ${RouteFormat.formatDuration(chosen.durationSec)}$other$direct$why"
    }

    companion object {
        /** "12 min ago" for a saved route's timestamp. */
        fun savedAgo(savedAtMs: Long?, nowMs: Long): String {
            val sec = ((nowMs - (savedAtMs ?: return "earlier")) / 1000.0).coerceAtLeast(0.0)
            return if (sec < 60) "just now" else RouteFormat.formatDuration(sec) + " ago"
        }
    }
}

/** Finds the routes for a trip: main road, alternative, and the direct line. */
class RouteFetcher(private val routing: RoutingService) {
    /**
     * A first plan from the bundled road map alone (no network), or null when the trip is outside
     * it. Meant to be shown while [fetch] is still waiting on the live providers.
     */
    suspend fun preview(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RoutePlan? {
        val main = routing.getOfflineRoute(fromLat, fromLon, toLat, toLon) ?: return null
        val direct = routing.emergencyRoute(fromLat, fromLon, toLat, toLon)
        return RoutePlan(main, null, direct, null)
    }

    suspend fun fetch(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RoutePlan = coroutineScope {
        // The live alternative doesn't depend on the main route, so ask for both at once
        val onlineAlt = async { routing.getOnlineAlternative(fromLat, fromLon, toLat, toLon) }
        val main = routing.getRoute(fromLat, fromLon, toLat, toLon)
        val alt = onlineAlt.await()
            ?: if (main?.source == LocalGraphRouteProvider.SOURCE) routing.getOfflineAlternative(fromLat, fromLon, toLat, toLon) else null
        // The emergency route needs no network call and never fails (a straight line is its last resort)
        val direct = routing.emergencyRoute(fromLat, fromLon, toLat, toLon)
        RoutePlan(main, alt, direct, RouteChoice.recommend(main, alt))
    }
}
