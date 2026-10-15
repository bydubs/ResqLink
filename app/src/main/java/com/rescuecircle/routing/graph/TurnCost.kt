package com.rescuecircle.routing.graph

/**
 * Seconds lost making a turn, on top of the driving time of the roads on either side. Without it
 * the router treats a left across oncoming traffic like a straight run and zig-zags through side
 * streets to save a few metres, which no responder would drive.
 *
 * Traffic drives on the right (as in the Philippines), so right turns are cheap and lefts cross
 * oncoming traffic. A node with only two exits is a bend in the road, not a junction, so it costs
 * nothing — except a U-turn, which is allowed (a dead end needs one) but heavily discouraged.
 */
object TurnCost {
    const val STRAIGHT_SEC = 2.0
    const val RIGHT_SEC = 5.0
    const val LEFT_SEC = 10.0
    const val SHARP_EXTRA_SEC = 5.0
    const val U_TURN_SEC = 45.0

    /** Turns smaller than this are "straight on". */
    const val STRAIGHT_BELOW_DEG = 25.0
    /** Turns sharper than this get [SHARP_EXTRA_SEC] more. */
    const val SHARP_ABOVE_DEG = 120.0

    /**
     * The cost of leaving edge [from] by edge [to] (which must start where [from] ends).
     * Signed turn angle is positive to the right, negative to the left.
     */
    fun seconds(graph: RoadGraph, from: Int, to: Int): Double {
        if (graph.edgeTo[to] == graph.edgeFrom[from]) return U_TURN_SEC
        val node = graph.edgeTo[from]
        if (graph.edgeStart[node + 1] - graph.edgeStart[node] <= 2) return 0.0   // a bend, not a junction
        return seconds(signedTurnDegrees(graph.edgeBearing[from], graph.edgeBearing[to]))
    }

    /** Cost of a turn of [signedDeg] degrees at a junction (positive = right). */
    fun seconds(signedDeg: Double): Double {
        val abs = Math.abs(signedDeg)
        val base = when {
            abs < STRAIGHT_BELOW_DEG -> STRAIGHT_SEC
            signedDeg > 0 -> RIGHT_SEC
            else -> LEFT_SEC
        }
        return if (abs > SHARP_ABOVE_DEG) base + SHARP_EXTRA_SEC else base
    }

    /** The turn from heading [inBearing] to heading [outBearing], in (-180, 180], positive = right. */
    fun signedTurnDegrees(inBearing: Float, outBearing: Float): Double {
        var d = (outBearing - inBearing).toDouble() % 360.0
        if (d > 180.0) d -= 360.0
        if (d <= -180.0) d += 360.0
        return d
    }
}
