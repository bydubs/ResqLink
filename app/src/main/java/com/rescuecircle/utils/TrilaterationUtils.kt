package com.rescuecircle.utils

import kotlin.math.*

/**
 * Utility for calculating a victim's location using Trilateration.
 *
 * In this context:
 * A = Victim (Unknown position)
 * B = Rescuer (Known position: x1, y1)
 * C = Cell Tower (Known position: x2, y2)
 *
 * We assume we have distances:
 * d1 = distance from Rescuer to Victim
 * d2 = distance from Cell Tower to Victim
 *
 * Since we only have two known points (B and C), trilateration will result in two possible
 * intersection points. In a real-world rescue scenario, you might use a third point or
 * assume the point closer to the last known location.
 */
object TrilaterationUtils {

    data class Point(val lat: Double, val lon: Double)

    /**
     * Calculates two possible locations for the victim (A) given:
     * @param pB Rescuer's location (Point B)
     * @param dB Distance from Rescuer to Victim
     * @param pC Cell Tower location (Point C)
     * @param dC Distance from Cell Tower to Victim
     *
     * Note: This uses a simplified flat-earth approximation for small distances.
     * For global distances, Great Circle calculations would be needed.
     */
    fun locateVictim(pB: Point, dB: Double, pC: Point, dC: Double): List<Point> {
        // Convert lat/lon to "meters" relative to pB for calculation
        // 1 degree lat approx 111,320 meters
        // 1 degree lon approx 111,320 * cos(lat) meters
        val latToMeters = 111320.0
        val lonToMeters = 111320.0 * cos(Math.toRadians(pB.lat))

        val x2 = (pC.lon - pB.lon) * lonToMeters
        val y2 = (pC.lat - pB.lat) * latToMeters

        val d = sqrt(x2 * x2 + y2 * y2)

        if (d > dB + dC) return emptyList() // Circles don't touch
        if (d < abs(dB - dC)) return emptyList() // One circle inside another

        val a = (dB * dB - dC * dC + d * d) / (2 * d)
        val h = sqrt(max(0.0, dB * dB - a * a))

        val x0 = a * x2 / d
        val y0 = a * y2 / d

        val rx = -y2 * (h / d)
        val ry = x2 * (h / d)

        val p1 = Point(
            pB.lat + (y0 + ry) / latToMeters,
            pB.lon + (x0 + rx) / lonToMeters
        )
        val p2 = Point(
            pB.lat + (y0 - ry) / latToMeters,
            pB.lon + (x0 - rx) / lonToMeters
        )

        return if (h == 0.0) listOf(p1) else listOf(p1, p2)
    }
}
