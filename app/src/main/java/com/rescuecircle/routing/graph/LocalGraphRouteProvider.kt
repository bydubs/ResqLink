package com.rescuecircle.routing.graph

import android.util.Log
import com.rescuecircle.model.RouteResult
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
) : RouteProvider {

    override val name = SOURCE

    override suspend fun route(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? = withContext(Dispatchers.Default) {
        try {
            val graph = graphSource() ?: return@withContext null
            val start = graph.nearestNode(fromLat, fromLon, SNAP_MAX_M)
            val goal = graph.nearestNode(toLat, toLon, SNAP_MAX_M)
            if (start == null || goal == null) {
                Log.i(TAG, "Outside the bundled map — no local route")
                return@withContext null
            }
            val path = AStar.shortestPath(graph, start, goal) ?: return@withContext null
            RouteResult(
                points = path.nodes.map { graph.lat[it] to graph.lon[it] },
                distanceM = path.distanceM,
                durationSec = path.durationSec,
                steps = listOf("Offline route from the built-in road map — no live traffic."),
                source = SOURCE
            )
        } catch (e: Exception) {
            Log.w(TAG, "Local route failed: ${e.message}")
            null
        }
    }

    companion object {
        /** [RouteResult.source] of routes made here. */
        const val SOURCE = "local"
        private const val TAG = "LocalGraphRoute"
        /** An endpoint farther than this from any mapped road is outside the graph's coverage. */
        const val SNAP_MAX_M = 500.0
    }
}
