package com.rescuecircle.routing.graph

import com.rescuecircle.utils.GeoUtils
import java.util.PriorityQueue

/** A path through a [RoadGraph]: node indices from start to goal, with its totals. */
class GraphPath(val nodes: IntArray, val distanceM: Double, val durationSec: Double)

/**
 * A* shortest-time search on a [RoadGraph].
 *
 * Cost of an edge is its travel time (length ÷ the road class's speed). The heuristic is the
 * straight-line distance to the goal at the *fastest* speed in the graph — it never overestimates
 * (no road is faster than that, nor shorter than a straight line), so the first time the goal is
 * taken off the queue the path is optimal, while still steering the search toward the goal instead
 * of flooding outward like plain Dijkstra.
 */
object AStar {

    private val MAX_SPEED_M_PER_SEC = RoadClass.MAX_KMH / 3.6

    /** The quickest path from [from] to [to], or null if [to] can't be reached. */
    fun shortestPath(graph: RoadGraph, from: Int, to: Int): GraphPath? {
        require(from in 0 until graph.nodeCount && to in 0 until graph.nodeCount) { "node out of range" }
        if (from == to) return GraphPath(intArrayOf(from), 0.0, 0.0)

        val n = graph.nodeCount
        val g = DoubleArray(n) { Double.POSITIVE_INFINITY }   // best known seconds from the start
        val cameFrom = IntArray(n) { -1 }
        val done = BooleanArray(n)

        fun h(node: Int) = GeoUtils.distanceMeters(graph.lat[node], graph.lon[node], graph.lat[to], graph.lon[to]) /
            MAX_SPEED_M_PER_SEC

        // Entries are (estimated total, node); a node can be queued more than once, stale ones are skipped
        val open = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        g[from] = 0.0
        open.add(h(from) to from)

        while (open.isNotEmpty()) {
            val (_, node) = open.poll()
            if (done[node]) continue
            if (node == to) return build(graph, cameFrom, from, to, g[to])
            done[node] = true

            for (e in graph.edgeStart[node] until graph.edgeStart[node + 1]) {
                val next = graph.edgeTo[e]
                if (done[next]) continue
                val seconds = graph.edgeLengthM[e] / (RoadClass.kmh(graph.edgeClass[e].toInt()) / 3.6)
                val candidate = g[node] + seconds
                if (candidate < g[next]) {
                    g[next] = candidate
                    cameFrom[next] = node
                    open.add(candidate + h(next) to next)
                }
            }
        }
        return null
    }

    private fun build(graph: RoadGraph, cameFrom: IntArray, from: Int, to: Int, seconds: Double): GraphPath {
        val reversed = ArrayList<Int>()
        var at = to
        while (at != -1) { reversed.add(at); at = if (at == from) -1 else cameFrom[at] }
        val nodes = reversed.reversed().toIntArray()
        var metres = 0.0
        for (i in 0 until nodes.size - 1) {
            metres += GeoUtils.distanceMeters(graph.lat[nodes[i]], graph.lon[nodes[i]], graph.lat[nodes[i + 1]], graph.lon[nodes[i + 1]])
        }
        return GraphPath(nodes, metres, seconds)
    }
}
