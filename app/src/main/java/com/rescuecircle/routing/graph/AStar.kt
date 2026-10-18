package com.rescuecircle.routing.graph

import com.rescuecircle.utils.GeoUtils
import java.util.PriorityQueue

/**
 * A path through a [RoadGraph]: node indices from start to goal, the edges between them, and its
 * totals. [durationSec] is the true driving time including turn costs, even for a path found with
 * [AStar]'s `edgeFactor` penalties.
 */
class GraphPath(
    val nodes: IntArray,
    val distanceM: Double,
    val durationSec: Double,
    val edges: IntArray = IntArray(0)
)

/**
 * A* shortest-time search on a [RoadGraph].
 *
 * The search runs over *edges*, not nodes, because the cost of leaving a junction depends on the
 * way you arrived (see [TurnCost]). Cost of an edge is its travel time (length ÷ the road class's
 * speed) plus the turn cost from the previous edge. The heuristic is the straight-line distance to
 * the goal at the *fastest* speed in the graph — it never overestimates (no road is faster than
 * that, nor shorter than a straight line, and turns only add time), so the first time the goal is
 * taken off the queue the path is optimal, while still steering the search toward the goal instead
 * of flooding outward like plain Dijkstra.
 */
object AStar {

    private val MAX_SPEED_M_PER_SEC = RoadClass.MAX_KMH / 3.6

    /**
     * The quickest path from [from] to [to], or null if [to] can't be reached.
     *
     * [edgeFactor] (one entry per edge, each ≥ 1) multiplies an edge's driving time while
     * searching, to steer the search away from roads — used to find an alternative route. The
     * returned path's durations are still the real ones.
     *
     * [ignoreTurns] drops every turn cost (U-turns included): the cost of a route that is not
     * bound by junction rules. One-way streets are a property of the graph, see [RoadGraph.twoWay].
     */
    fun shortestPath(
        graph: RoadGraph, from: Int, to: Int,
        edgeFactor: FloatArray? = null, ignoreTurns: Boolean = false
    ): GraphPath? {
        require(from in 0 until graph.nodeCount && to in 0 until graph.nodeCount) { "node out of range" }
        require(edgeFactor == null || edgeFactor.size == graph.edgeCount) { "edgeFactor needs one entry per edge" }
        if (from == to) return GraphPath(intArrayOf(from), 0.0, 0.0)

        val m = graph.edgeCount
        val g = DoubleArray(m) { Double.POSITIVE_INFINITY }   // best known seconds to the end of each edge
        val cameFrom = IntArray(m) { -1 }                     // the edge taken before it
        val done = BooleanArray(m)

        fun drive(e: Int): Double = (graph.edgeSeconds[e] * (edgeFactor?.get(e) ?: 1f)).toDouble()
        fun h(node: Int) = GeoUtils.distanceMeters(graph.lat[node], graph.lon[node], graph.lat[to], graph.lon[to]) /
            MAX_SPEED_M_PER_SEC

        // Entries are (estimated total, edge); an edge can be queued more than once, stale ones are skipped
        val open = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        for (e in graph.edgeStart[from] until graph.edgeStart[from + 1]) {
            g[e] = drive(e)
            open.add(g[e] + h(graph.edgeTo[e]) to e)
        }

        while (open.isNotEmpty()) {
            val (_, e) = open.poll()
            if (done[e]) continue
            done[e] = true
            val node = graph.edgeTo[e]
            if (node == to) return build(graph, cameFrom, e, from, ignoreTurns)

            for (next in graph.edgeStart[node] until graph.edgeStart[node + 1]) {
                if (done[next]) continue
                val candidate = g[e] + (if (ignoreTurns) 0.0 else TurnCost.seconds(graph, e, next)) + drive(next)
                if (candidate < g[next]) {
                    g[next] = candidate
                    cameFrom[next] = e
                    open.add(candidate + h(graph.edgeTo[next]) to next)
                }
            }
        }
        return null
    }

    private fun build(graph: RoadGraph, cameFrom: IntArray, last: Int, from: Int, ignoreTurns: Boolean): GraphPath {
        val reversed = ArrayList<Int>()
        var at = last
        while (at != -1) { reversed.add(at); at = cameFrom[at] }
        val edges = reversed.reversed().toIntArray()
        val nodes = IntArray(edges.size + 1)
        nodes[0] = from
        var metres = 0.0
        var seconds = 0.0
        for (i in edges.indices) {
            nodes[i + 1] = graph.edgeTo[edges[i]]
            metres += graph.edgeLengthM[edges[i]]
            seconds += graph.edgeSeconds[edges[i]].toDouble()
            if (i > 0 && !ignoreTurns) seconds += TurnCost.seconds(graph, edges[i - 1], edges[i])
        }
        return GraphPath(nodes, metres, seconds, edges)
    }
}
