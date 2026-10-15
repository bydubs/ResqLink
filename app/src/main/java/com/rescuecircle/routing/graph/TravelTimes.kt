package com.rescuecircle.routing.graph

import java.util.PriorityQueue

/**
 * Quickest travel time from one node to many in a single sweep (Dijkstra over edges, stopping once
 * every target has been reached). One sweep costs about the same as one A* to the farthest target,
 * so ranking 25 incidents is far cheaper than 25 separate searches.
 */
object TravelTimes {

    /**
     * Seconds from [source] to each of [targets] (same order), using the same edge and turn costs
     * as [AStar]; null for a target that can't be reached.
     */
    fun from(graph: RoadGraph, source: Int, targets: IntArray): Array<Double?> {
        val result = arrayOfNulls<Double>(targets.size)
        if (targets.isEmpty()) return result

        val wanted = HashSet<Int>()
        targets.forEach { if (it != source) wanted.add(it) }
        val reached = HashMap<Int, Double>()
        reached[source] = 0.0

        val dist = DoubleArray(graph.edgeCount) { Double.POSITIVE_INFINITY }
        val settled = BooleanArray(graph.edgeCount)
        val open = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        for (e in graph.edgeStart[source] until graph.edgeStart[source + 1]) {
            dist[e] = graph.edgeSeconds[e].toDouble()
            open.add(dist[e] to e)
        }

        while (open.isNotEmpty() && wanted.isNotEmpty()) {
            val (d, e) = open.poll()
            if (settled[e]) continue
            settled[e] = true
            val node = graph.edgeTo[e]
            // Edges settle in time order, so the first one into a node is the quickest way there
            if (wanted.remove(node)) reached[node] = d
            for (next in graph.edgeStart[node] until graph.edgeStart[node + 1]) {
                if (settled[next]) continue
                val candidate = d + TurnCost.seconds(graph, e, next) + graph.edgeSeconds[next]
                if (candidate < dist[next]) { dist[next] = candidate; open.add(candidate to next) }
            }
        }
        for (i in targets.indices) result[i] = reached[targets[i]]
        return result
    }
}
