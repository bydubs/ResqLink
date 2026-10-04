package com.rescuecircle.ui.admin.navigation

import com.rescuecircle.utils.GeoUtils

/** The words and figures Navigation shows, worked out from the numbers. */
object NavText {

    /** "🚶 Head North — 42m to go". */
    fun walkingInstruction(bearingDeg: Double, distM: Double) =
        "🚶 ${GeoUtils.compassDirection(bearingDeg)} — ${distM.toInt()}m to go"

    /** "🚨 Head East — 120m to go". */
    fun emergencyInstruction(bearingDeg: Double, distM: Double) =
        "🚨 ${GeoUtils.compassDirection(bearingDeg)} — ${distM.toInt()}m to go"

    /** "Head North (85m)". */
    fun roadInstruction(bearingDeg: Double, distM: Double) =
        "${GeoUtils.compassDirection(bearingDeg)} (${distM.toInt()}m)"

    /** Distance as a number and unit, and the ETA, e.g. ("1.2", "km", "4m"). */
    class Figures(val distance: String, val unit: String, val eta: String)

    fun figures(distM: Double, etaSec: Double): Figures {
        if (distM == 0.0) return Figures("0", "m", "0m")
        val (value, unit) = if (distM >= 1000) "%.1f".format(distM / 1000) to "km" else "${distM.toInt()}" to "m"
        val mins = (etaSec / 60).toInt().coerceAtLeast(1)
        return Figures(value, unit, "${mins}m")
    }
}
