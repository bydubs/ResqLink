package com.rescuecircle.routing.graph

import android.util.Log
import com.rescuecircle.model.RouteResult
import com.rescuecircle.routing.AlternativeRouteProvider
import com.rescuecircle.routing.RouteProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Road routes computed on the phone from a bundled road network, with no internet. It is the
 * last router tried: slower to be useful than ORS/OSRM (no live traffic, a fixed area, modest
 * assumed speeds) but it always answers inside the area it covers.
 *
 * [graphSource] loads the graph (null if unavailable); it is called off the main thread and its
 * result should be kept by the caller, since reading the file is the expensive part.
 */
class LocalGraphRouteProvider(
    private val graphSource: () -> RoadGraph?
) : RouteProvider, AlternativeRouteProvider {

    override val name = SOURCE

    override suspend fun route(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? = compute(fromLat, fromLon, toLat, toLon, alternative = false)

    /**
     * A second road route that avoids most of the first, found by making the first route's roads
     * cost [AVOID_FACTOR] times as much and searching again. Null when the area has no real
     * alternative: it shares too much with the main route, or is far slower than it.
     */
    override suspend fun alternativeRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? = compute(fromLat, fromLon, toLat, toLon, alternative = true)

    /**
     * A route over the same roads that ignores the rules: one-way streets can be driven the wrong
     * way and turns cost nothing. Null outside the bundled map, so the caller falls back to a
     * straight line. Only for an emergency response legally allowed to deviate.
     */
    suspend fun ruleFreeRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? = withContext(Dispatchers.Default) {
        try {
            val graph = graphSource()?.twoWay ?: return@withContext null
            val start = graph.nearestNode(fromLat, fromLon, SNAP_MAX_M)
            val goal = graph.nearestNode(toLat, toLon, SNAP_MAX_M)
            if (start == null || goal == null) return@withContext null
            val path = AStar.shortestPath(graph, start, goal, ignoreTurns = true) ?: return@withContext null
            RouteResult(
                points = path.nodes.map { graph.lat[it] to graph.lon[it] },
                distanceM = path.distanceM,
                durationSec = path.durationSec,
                steps = listOf(
                    "🚨 Emergency route — follows the roads but ignores one-ways and turn rules. " +
                    "Deviate from them only where legally permitted for emergency response."
                ),
                source = RULE_FREE_SOURCE
            )
        } catch (e: Exception) {
            Log.w(TAG, "Rule-free route failed: ${e.message}")
            null
        }
    }

    private suspend fun compute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double,
        alternative: Boolean
    ): RouteResult? = withContext(Dispatchers.Default) {
        try {
            val graph = graphSource() ?: return@withContext null
            val start = graph.nearestNode(fromLat, fromLon, SNAP_MAX_M)
            val goal = graph.nearestNode(toLat, toLon, SNAP_MAX_M)
            if (start == null || goal == null) {
                Log.i(TAG, "Outside the bundled map — no local route")
                return@withContext null
            }
            val best = AStar.shortestPath(graph, start, goal) ?: return@withContext null
            val path = if (alternative) alternativeTo(graph, best, start, goal) ?: return@withContext null else best
            RouteResult(
                points = path.nodes.map { graph.lat[it] to graph.lon[it] },
                distanceM = path.distanceM,
                durationSec = path.durationSec,
                steps = TurnInstructions.from(graph, path) +
                    "Offline route from the built-in road map — no live traffic.",
                source = SOURCE
            )
        } catch (e: Exception) {
            Log.w(TAG, "Local route failed: ${e.message}")
            null
        }
    }

    private fun alternativeTo(graph: RoadGraph, best: GraphPath, start: Int, goal: Int): GraphPath? {
        if (best.edges.isEmpty()) return null
        val factor = FloatArray(graph.edgeCount) { 1f }
        val onBest = HashSet<Int>()
        for (e in best.edges) {
            factor[e] = AVOID_FACTOR
            onBest.add(e)
        }
        val alt = AStar.shortestPath(graph, start, goal, factor) ?: return null
        var shared = 0.0
        for (e in alt.edges) if (e in onBest) shared += graph.edgeLengthM[e]
        val sharedFraction = if (alt.distanceM > 0) shared / alt.distanceM else 1.0
        return alt.takeIf { sharedFraction <= MAX_SHARED_FRACTION && it.durationSec <= best.durationSec * MAX_SLOWER }
    }

    companion object {
        /** [RouteResult.source] of routes made here. */
        const val SOURCE = "local"
        /** [RouteResult.source] of the emergency route that ignores one-ways and turn rules. */
        const val RULE_FREE_SOURCE = "local-rule-free"
        private const val TAG = "LocalGraphRoute"
        /** An endpoint farther than this from any mapped road is outside the graph's coverage. */
        const val SNAP_MAX_M = 500.0
        /** How much dearer the main route's roads are made when looking for an alternative. */
        private const val AVOID_FACTOR = 3f
        /** An alternative sharing more than this fraction of its length with the main route isn't one. */
        private const val MAX_SHARED_FRACTION = 0.7
        /** An alternative more than this many times slower than the main route isn't worth offering. */
        private const val MAX_SLOWER = 1.5
    }
}
