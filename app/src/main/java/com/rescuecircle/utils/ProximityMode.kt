package com.rescuecircle.utils

/**
 * Whether the responder should currently be shown the road route or the close-range direct
 * line to the destination. Extracted as a plain, no-Android-deps function specifically so the
 * hysteresis behavior (entering Walking at one threshold, only exiting past a wider one) is
 * unit-testable — it previously lived inline inside AdminNavigationActivity.onLocationChanged,
 * where it could only be verified by physically walking a phone through the 50m/70m boundary.
 */
enum class ProximityMode { ROAD_ROUTE, WALKING }

/** Distance to the destination at which navigation switches to walk mode. */
const val WALK_MODE_ENTER_M = 50.0

/** Tracking suggests walk mode when the responder is already closer than [WALK_MODE_ENTER_M]. */
fun shouldSuggestWalkMode(distanceM: Double): Boolean = distanceM < WALK_MODE_ENTER_M

/**
 * Decides the next [ProximityMode] given the [previous] one and the current distance to the
 * destination. Hysteresis: enters WALKING at [enterM], but once in WALKING only exits back to
 * ROAD_ROUTE past [exitM] (which must be >= [enterM]) — this stops it flapping back and forth
 * when the distance hovers right at the boundary.
 */
fun nextProximityMode(
    previous: ProximityMode,
    distToDestM: Double,
    enterM: Double,
    exitM: Double
): ProximityMode {
    val staysInWalking = previous == ProximityMode.WALKING && distToDestM <= exitM
    return if (distToDestM <= enterM || staysInWalking) ProximityMode.WALKING else ProximityMode.ROAD_ROUTE
}
