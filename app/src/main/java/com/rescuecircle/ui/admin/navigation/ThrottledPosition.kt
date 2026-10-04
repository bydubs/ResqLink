package com.rescuecircle.ui.admin.navigation

import com.rescuecircle.utils.GeoUtils

/**
 * Decides when the responder's position is worth writing back to the incident, so the reporter's
 * app shows real movement without a write on every GPS fix: the first fix, then only after moving
 * [minMoveM] or after [minIntervalMs] has passed.
 */
class ThrottledPosition(
    private val minMoveM: Double = 20.0,
    private val minIntervalMs: Long = 10_000L
) {
    private var lastAt = 0L
    private var lastLat = 0.0
    private var lastLon = 0.0

    /** True if this position should be written now (and records it as the last one written). */
    fun shouldWrite(lat: Double, lon: Double, nowMs: Long): Boolean {
        val moved = GeoUtils.distanceMeters(lastLat, lastLon, lat, lon)
        if (lastAt != 0L && nowMs - lastAt < minIntervalMs && moved < minMoveM) return false
        lastAt = nowMs; lastLat = lat; lastLon = lon
        return true
    }
}
