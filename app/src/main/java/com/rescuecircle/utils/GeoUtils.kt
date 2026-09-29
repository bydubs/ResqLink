package com.rescuecircle.utils

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Plain-Kotlin geo helpers (no Android dependencies, so they are unit-testable). */
object GeoUtils {

    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Great-circle distance in metres (haversine). */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a))
    }

    /**
     * Throttle for periodic writes: true if nothing was written yet, the user moved at
     * least [minMoveM] metres, or [maxIntervalMs] has passed since the last write.
     */
    fun shouldWrite(
        lastLat: Double?, lastLon: Double?, lastTime: Long,
        lat: Double, lon: Double, now: Long,
        minMoveM: Double, maxIntervalMs: Long
    ): Boolean {
        if (lastLat == null || lastLon == null) return true
        if (now - lastTime >= maxIntervalMs) return true
        return distanceMeters(lastLat, lastLon, lat, lon) >= minMoveM
    }
}
