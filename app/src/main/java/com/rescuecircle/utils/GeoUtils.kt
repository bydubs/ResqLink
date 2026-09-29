package com.rescuecircle.utils

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plain-Kotlin geo helpers (no Android dependencies, so they are unit-testable).
 * Was previously duplicated as private functions across AdminTrackingActivity and
 * AdminNavigationActivity — consolidated here so it's tested once and shared everywhere.
 */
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

    /** Initial compass bearing in degrees [0, 360) from point 1 to point 2. */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLon = Math.toRadians(lon2 - lon1)
        val lat1R = Math.toRadians(lat1)
        val lat2R = Math.toRadians(lat2)
        val y = sin(dLon) * cos(lat2R)
        val x = cos(lat1R) * sin(lat2R) - sin(lat1R) * cos(lat2R) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** Human-readable 8-point compass direction for a [bearingDegrees] value. */
    fun compassDirection(bearingDegrees: Double): String = when {
        bearingDegrees < 22.5  || bearingDegrees >= 337.5 -> "Head North"
        bearingDegrees < 67.5  -> "Head Northeast"
        bearingDegrees < 112.5 -> "Head East"
        bearingDegrees < 157.5 -> "Head Southeast"
        bearingDegrees < 202.5 -> "Head South"
        bearingDegrees < 247.5 -> "Head Southwest"
        bearingDegrees < 292.5 -> "Head West"
        else                   -> "Head Northwest"
    }

    /**
     * Distance in metres from point P to the nearest point on segment A→B, treating
     * lat/lon as locally flat (fine at the short, sub-km segment lengths routes use).
     */
    fun pointToSegmentDistanceMeters(
        px: Double, py: Double,
        ax: Double, ay: Double,
        bx: Double, by: Double
    ): Double {
        val dx = bx - ax
        val dy = by - ay
        if (dx == 0.0 && dy == 0.0) return distanceMeters(px, py, ax, ay)
        val t = ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)
        val tc = t.coerceIn(0.0, 1.0)
        return distanceMeters(px, py, ax + tc * dx, ay + tc * dy)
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
