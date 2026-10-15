package com.rescuecircle.ui.admin.tracking

import com.rescuecircle.model.RouteResult
import com.rescuecircle.routing.RoadChoice
import com.rescuecircle.routing.RouteChoice
import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.routing.RouteRecommendation
import com.rescuecircle.routing.RoutingService
import com.rescuecircle.routing.graph.LocalGraphRouteProvider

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

    /** The route whose figures lead the info line, or null when no road route was found. */
    val headline: RouteResult? get() = if (preferAlt) alt else main

    /**
     * The info line, e.g. "🚗 3.2 km • 9 min | Alt: 3.6 km | 🚨 Direct: 2.1 km" plus a note on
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
        val direct = " | 🚨 Direct: ${RouteFormat.formatDistance(direct.distanceM)}"
        val rec = recommendation
        val why = when {
            main.isCached -> "\n📴 Offline — showing the saved route from ${savedAgo(main.cachedAtMs, nowMs)}"
            main.source == LocalGraphRouteProvider.SOURCE ->
                "\n🗺️ Offline — route from the built-in road map (no live traffic, ETA approximate)"
            rec == null || alt == null -> ""
            preferAlt -> "\n★ Alt route is faster — saves ${RouteFormat.formatDuration(rec.savedSec)}"
            else -> "\n★ Main route is the fastest"
        }
        return "🚗 ${RouteFormat.formatDistance(chosen.distanceM)} • ${RouteFormat.formatDuration(chosen.durationSec)}$other$direct$why"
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
    suspend fun fetch(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RoutePlan {
        val main = routing.getRoute(fromLat, fromLon, toLat, toLon)
        val alt = routing.getAlternativeRoute(fromLat, fromLon, toLat, toLon, main?.source)
        // The direct line needs no network call and never fails — always offered
        val direct = routing.directRoute(fromLat, fromLon, toLat, toLon)
        return RoutePlan(main, alt, direct, RouteChoice.recommend(main, alt))
    }
}
