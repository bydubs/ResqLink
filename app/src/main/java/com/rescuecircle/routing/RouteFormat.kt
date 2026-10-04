package com.rescuecircle.routing

/** Human-readable formatting for route distance/duration. */
object RouteFormat {

    fun formatDistance(metres: Double): String = when {
        metres >= 1000 -> "${"%.1f".format(metres / 1000)} km"
        else           -> "${metres.toInt()} m"
    }

    fun formatDuration(seconds: Double): String {
        val mins = (seconds / 60).toInt()
        return if (mins < 60) "$mins min" else "${mins / 60}h ${mins % 60}m"
    }
}
