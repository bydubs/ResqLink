package com.rescuecircle.routing

import android.util.Log
import com.rescuecircle.model.RouteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * OpenRouteService road routes. Needs an API key; with a blank/placeholder key it reports
 * "unavailable" (null) so RoutingService moves on to the next provider.
 */
class OrsRouteProvider(
    private val api: OrsApi,
    apiKey: String
) : RouteProvider, AlternativeRouteProvider {

    override val name = "ors"

    private val key = apiKey.trim()
    private val hasKey get() = key.isNotBlank() && key != PLACEHOLDER_KEY

    override suspend fun route(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? {
        if (!hasKey) {
            Log.w(TAG, "ORS API key not configured — skipping ORS")
            return null
        }
        return fetch(buildRequest(fromLat, fromLon, toLat, toLon, alternatives = false), index = 0)
    }

    override suspend fun alternativeRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? {
        if (!hasKey) return null
        return fetch(buildRequest(fromLat, fromLon, toLat, toLon, alternatives = true), index = 1)
    }

    internal fun buildRequest(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double,
        alternatives: Boolean
    ) = OrsRouteRequest(
        coordinates       = listOf(listOf(fromLon, fromLat), listOf(toLon, toLat)),
        instructions      = true,
        alternativeRoutes = if (alternatives) OrsRouteOptions(targetCount = 2) else null
    )

    /** The [index]th route of the response, or null on any failure (including too few routes). */
    private suspend fun fetch(request: OrsRouteRequest, index: Int): RouteResult? =
        withContext(Dispatchers.IO) {
            try {
                parse(api.getRoute(key, request), index)
            } catch (e: Exception) {
                // Alternative routes may be unsupported on the free tier — not worth an error.
                Log.w(TAG, "ORS route failed: ${e.message}")
                null
            }
        }

    companion object {
        private const val TAG = "ORS"
        private const val PLACEHOLDER_KEY = "YOUR_OPENROUTESERVICE_API_KEY"

        /** Maps the [index]th feature of [response] to a RouteResult, or null if absent/malformed. */
        internal fun parse(response: OrsDirectionsResponse, index: Int): RouteResult? {
            val feature = response.features?.getOrNull(index) ?: return null
            val coords  = feature.geometry?.coordinates ?: return null
            val points  = coords.filter { it.size >= 2 }.map { it[1] to it[0] }
            if (points.isEmpty()) return null
            val summary = feature.properties?.summary
            val steps   = feature.properties?.segments
                ?.flatMap { seg -> seg.steps?.mapNotNull { it.instruction } ?: emptyList() }
                ?: emptyList()
            return RouteResult(
                points      = points,
                distanceM   = summary?.distance ?: 0.0,
                durationSec = summary?.duration ?: 0.0,
                steps       = steps
            )
        }
    }
}
