package com.rescuecircle.routing.graph

import com.rescuecircle.routing.RouteFormat
import com.rescuecircle.utils.GeoUtils

/**
 * Turn-by-turn text for a [GraphPath]. The graph carries no street names, so instructions are
 * "After 350 m, turn left". Only real junctions count: a bend in a road with no side streets is
 * followed, not announced.
 */
object TurnInstructions {

    fun from(graph: RoadGraph, path: GraphPath): List<String> = from(graph, path.edges)

    fun from(graph: RoadGraph, edges: IntArray): List<String> {
        if (edges.isEmpty()) return emptyList()

        val steps = ArrayList<String>()
        steps.add(GeoUtils.compassDirection(graph.edgeBearing[edges[0]].toDouble()))
        var sinceLast = 0.0
        for (i in edges.indices) {
            sinceLast += graph.edgeLengthM[edges[i]]
            if (i == edges.size - 1) break
            val action = action(graph, edges[i], edges[i + 1]) ?: continue
            steps.add("After ${RouteFormat.formatDistance(sinceLast)}, $action")
            sinceLast = 0.0
        }
        steps.add("After ${RouteFormat.formatDistance(sinceLast)}, arrive at your destination")
        return steps
    }

    /** What to say when going from edge [from] onto edge [to], or null if nothing needs saying. */
    private fun action(graph: RoadGraph, from: Int, to: Int): String? {
        if (graph.edgeTo[to] == graph.edgeFrom[from]) return "make a U-turn"
        val node = graph.edgeTo[from]
        if (graph.edgeStart[node + 1] - graph.edgeStart[node] <= 2) return null
        val turn = TurnCost.signedTurnDegrees(graph.edgeBearing[from], graph.edgeBearing[to])
        val abs = Math.abs(turn)
        if (abs < TurnCost.STRAIGHT_BELOW_DEG) return null
        val side = if (turn > 0) "right" else "left"
        return when {
            abs > TurnCost.SHARP_ABOVE_DEG -> "make a sharp $side turn"
            abs < 60.0 -> "bear $side"
            else -> "turn $side"
        }
    }
}
