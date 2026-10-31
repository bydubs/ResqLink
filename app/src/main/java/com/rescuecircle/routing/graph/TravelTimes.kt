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
            val (d, e) = open.remove()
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

    /**
     * Seconds from a spot on a road ([source]) to each of [targets], also spots on roads (null for a
     * target outside the map or unreachable), with the same costs as [from]. Leaves in either
     * direction where the street allows and ends part-way along the target's street, so the figure
     * matches the route drawn to it (see [AStar.shortestPath]) instead of counting junction to junction.
     */
    fun from(graph: RoadGraph, source: EdgeSnap, targets: List<EdgeSnap?>): Array<Double?> {
        val result = arrayOfNulls<Double>(targets.size)
        if (targets.all { it == null }) return result

        // Edges that reach a target, with the fraction along them where it sits
        val onEdge = HashMap<Int, MutableList<Pair<Int, Double>>>()
        targets.forEachIndexed { i, t ->
            if (t == null) return@forEachIndexed
            onEdge.getOrPut(t.edge) { mutableListOf() }.add(i to t.fraction)
            graph.reverseEdge(t.edge)?.let { r -> onEdge.getOrPut(r) { mutableListOf() }.add(i to 1.0 - t.fraction) }
        }
        var pending = targets.count { it != null }
        val best = DoubleArray(targets.size) { Double.POSITIVE_INFINITY }
        val maxEdgeSec = graph.edgeSeconds.maxOrNull()?.toDouble() ?: 0.0

        val dist = DoubleArray(graph.edgeCount) { Double.POSITIVE_INFINITY }
        val settled = BooleanArray(graph.edgeCount)
        val enteredAt = HashMap<Int, Double>()
        val open = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        fun seed(e: Int, from: Double) {
            enteredAt[e] = from
            dist[e] = graph.edgeSeconds[e] * (1.0 - from)
            open.add(dist[e] to e)
        }
        seed(source.edge, source.fraction)
        graph.reverseEdge(source.edge)?.let { seed(it, 1.0 - source.fraction) }

        while (open.isNotEmpty()) {
            val (d, e) = open.remove()
            if (settled[e]) continue
            // Reaching a target part-way along an edge costs less than the whole edge, so a target
            // is final only once the sweep is a longest-edge past its best figure
            if (pending == 0 && targets.indices.all { targets[it] == null || d - maxEdgeSec >= best[it] }) break
            settled[e] = true
            onEdge[e]?.forEach { (i, at) ->
                if (at < (enteredAt[e] ?: 0.0)) return@forEach
                val cost = d - graph.edgeSeconds[e] * (1.0 - at)
                if (best[i] == Double.POSITIVE_INFINITY) pending--
                if (cost < best[i]) best[i] = cost
            }
            val node = graph.edgeTo[e]
            for (next in graph.edgeStart[node] until graph.edgeStart[node + 1]) {
                if (settled[next]) continue
                val candidate = d + TurnCost.seconds(graph, e, next) + graph.edgeSeconds[next]
                if (candidate < dist[next]) { dist[next] = candidate; enteredAt.remove(next); open.add(candidate to next) }
            }
        }
        for (i in targets.indices) if (best[i] != Double.POSITIVE_INFINITY) result[i] = best[i]
        return result
    }
}
