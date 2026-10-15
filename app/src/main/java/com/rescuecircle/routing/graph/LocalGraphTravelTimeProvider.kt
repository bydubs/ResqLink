package com.rescuecircle.routing.graph

import android.util.Log
import com.rescuecircle.routing.TravelTimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Road travel times computed on the phone from the bundled road network, so incidents can still be
 * ranked by time-to-reach with no internet. Same caveats as [LocalGraphRouteProvider]: no live
 * traffic, modest fixed speeds, and only inside the area the graph covers. The short walk from a
 * point to its nearest mapped road is not counted.
 */
class LocalGraphTravelTimeProvider(
    private val graphSource: () -> RoadGraph?
) : TravelTimeProvider {

    override val lastAnswerApproximate: Boolean get() = true

    override suspend fun durationsFrom(
        fromLat: Double, fromLon: Double,
        destinations: List<Pair<Double, Double>>
    ): List<Double?>? = withContext(Dispatchers.Default) {
        try {
            val graph = graphSource() ?: return@withContext null
            // The responder outside the map means we can't say anything about any incident
            val source = graph.nearestNode(fromLat, fromLon, LocalGraphRouteProvider.SNAP_MAX_M)
                ?: return@withContext null

            val nodes = destinations.map { graph.nearestNode(it.first, it.second, LocalGraphRouteProvider.SNAP_MAX_M) }
            val reachable = nodes.filterNotNull().distinct().toIntArray()
            val seconds = TravelTimes.from(graph, source, reachable)
            val byNode = reachable.indices.associate { reachable[it] to seconds[it] }
            nodes.map { n -> n?.let { byNode[it] } }
        } catch (e: Exception) {
            Log.w("LocalGraphTimes", "Local travel times failed: ${e.message}")
            null
        }
    }
}
