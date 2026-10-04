package com.rescuecircle.routing.graph

import java.util.PriorityQueue

/**
 * Quickest travel time from one node to many in a single sweep (Dijkstra, stopping once every
 * target has been reached). One sweep costs about the same as one A* to the farthest target, so
 * ranking 25 incidents is far cheaper than 25 separate searches.
 */
object TravelTimes {

    /**
     * Seconds from [source] to each of [targets] (same order), using the same edge costs as
     * [AStar]; null for a target that can't be reached.
     */
    fun from(graph: RoadGraph, source: Int, targets: IntArray): Array<Double?> {
        val result = arrayOfNulls<Double>(targets.size)
        if (targets.isEmpty()) return result

        val wanted = HashSet<Int>()
        targets.forEach { wanted.add(it) }

        val dist = DoubleArray(graph.nodeCount) { Double.POSITIVE_INFINITY }
        val settled = BooleanArray(graph.nodeCount)
        dist[source] = 0.0
        val open = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        open.add(0.0 to source)

        while (open.isNotEmpty() && wanted.isNotEmpty()) {
            val (d, node) = open.poll()
            if (settled[node]) continue
            settled[node] = true
            wanted.remove(node)
            for (e in graph.edgeStart[node] until graph.edgeStart[node + 1]) {
                val next = graph.edgeTo[e]
                if (settled[next]) continue
                val candidate = d + graph.edgeLengthM[e] / (RoadClass.kmh(graph.edgeClass[e].toInt()) / 3.6)
                if (candidate < dist[next]) { dist[next] = candidate; open.add(candidate to next) }
            }
        }
        for (i in targets.indices) if (settled[targets[i]]) result[i] = dist[targets[i]]
        return result
    }
}
