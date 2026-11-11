package com.rescuecircle.ui.admin.navigation

import com.rescuecircle.routing.ReroutePolicy
import com.rescuecircle.routing.RouteProgress
import com.rescuecircle.utils.GeoUtils
import com.rescuecircle.utils.ProximityMode
import com.rescuecircle.utils.WALK_MODE_ENTER_M
import com.rescuecircle.utils.nextProximityMode

/**
 * How the responder is currently being guided to the destination. Emergency is fixed for the
 * whole trip (decided once, from how Navigation was opened) and never changes; a normal trip moves
 * between ROAD_ROUTE and WALKING as GPS fixes come in.
 */
enum class NavMode { ROAD_ROUTE, WALKING, EMERGENCY }

/** What the screen should do about one GPS fix. */
sealed class NavStep {
    /** No usable route or start point yet: calculate one now. */
    object InitialReroute : NavStep()

    /** Within [NavigationEngine.ARRIVAL_THRESHOLD_M] of the destination. */
    class Arrived(
        /** Direct-line trip: nothing further to follow, stop location updates. */
        val emergency: Boolean,
        /** Otherwise the screen stays in walking mode on scene (line and status stay live). */
        val walking: WalkingLine?
    ) : NavStep()

    /** Emergency mode: a live dashed line straight to the destination. */
    class EmergencyLine(val bearingDeg: Double, val distM: Double, val etaSec: Double, val reroute: Boolean = false) : NavStep()

    /** Walking mode: a live dashed line straight to the point. [justEntered] on the first fix in it. */
    class WalkingLine(val bearingDeg: Double, val distM: Double, val etaSec: Double, val justEntered: Boolean) : NavStep()

    /** Following the road route. */
    class OnRoad(
        /** The responder just left walking mode (moved away): drop the dashed line, restore the road route. */
        val leftWalking: Boolean,
        val hint: RouteProgress.Hint?,
        val remainingM: Double,
        val etaSec: Double,
        /** Off the route (or the destination moved): the screen should ask for a new route. */
        val reroute: Boolean
    ) : NavStep()
}

/**
 * The decision-making of the Navigation screen: for each GPS fix, what state the trip is in
 * (arrived, walking, emergency line, on the road, off route) and the numbers to show. No Android
 * types and the clock is passed in, so the whole trip can be replayed in a unit test with made-up
 * fixes. The screen only draws what it is told.
 */
class NavigationEngine(
    private val emergency: Boolean,
    destLat: Double, destLon: Double,
    startLat: Double, startLon: Double,
    routePoints: List<Pair<Double, Double>>,
    /** Average speed of the route handed in (distance ÷ time), or <= 0 if unknown. */
    initialSpeedMPerSec: Double,
    private val policy: ReroutePolicy = ReroutePolicy()
) {
    var mode: NavMode = if (emergency) NavMode.EMERGENCY else NavMode.ROAD_ROUTE
        private set

    var destLat = destLat
        private set
    var destLon = destLon
        private set

    var lat = startLat
        private set
    var lon = startLon
        private set

    var routePoints: List<Pair<Double, Double>> = routePoints
        private set

    /** Average speed of the route being followed, used to turn a distance into an ETA. */
    var speedMPerSec = if (initialSpeedMPerSec > 0.0) initialSpeedMPerSec else DEFAULT_SPEED_M_PER_SEC
        private set

    /** The destination the current route was calculated for (see [onDestinationMoved]). */
    private var routeDestLat = destLat
    private var routeDestLon = destLon

    /** No usable start point or no route was handed in: compute one on the first real fix. */
    private var needsInitialReroute = !emergency && ((startLat == 0.0 && startLon == 0.0) || routePoints.isEmpty())

    /** How far from the route the responder was when it was made (see [offRouteM]). */
    private var startGapM = 0.0

    /** A reroute is running. */
    var rerouting = false
        private set

    // ── Events ──────────────────────────────────────────────────────────────

    /**
     * A GPS fix. Returns what to do, or null if the fix is ignored: coarse network fixes cause false
     * "off route" triggers, so anything less accurate than [MIN_FIX_ACCURACY_M] is skipped.
     */
    fun onFix(latitude: Double, longitude: Double, accuracyM: Float?, nowMs: Long): NavStep? {
        if (accuracyM != null && accuracyM > MIN_FIX_ACCURACY_M) return null
        lat = latitude; lon = longitude

        if (needsInitialReroute && !rerouting) {
            needsInitialReroute = false
            return NavStep.InitialReroute
        }

        val distToDest = GeoUtils.distanceMeters(lat, lon, destLat, destLon)

        // Arrival
        if (distToDest <= ARRIVAL_THRESHOLD_M) {
            if (mode == NavMode.EMERGENCY) return NavStep.Arrived(emergency = true, walking = null)
            // Arrived (0 m): stay in walk mode so the dashed line and status remain, and keep updates
            // running so the responder's position (and the line) stay live if they move about the scene
            return NavStep.Arrived(emergency = false, walking = walkingLine(distToDest))
        }

        // Emergency: no road route to reroute onto or drift off of — just keep the direct line current
        if (mode == NavMode.EMERGENCY) {
            // A road emergency route (more than the straight line's two points) is rerouted like a normal one
            var reroute = false
            if (!rerouting && routePoints.size > 2) {
                val offRoute = policy.checkOffRoute(offRouteM(), accuracyM, nowMs)
                val destMoved = policy.checkDestinationDrift(
                    GeoUtils.distanceMeters(routeDestLat, routeDestLon, destLat, destLon), nowMs)
                reroute = offRoute || destMoved
            }
            return NavStep.EmergencyLine(bearingToDest(), distToDest, distToDest / speedMPerSec, reroute)
        }

        // Close enough that road routing no longer helps: a live dashed line straight to the point.
        // Hysteresis (enter at 15 m, leave past 30 m) stops it flapping at the edge.
        val previous = if (mode == NavMode.WALKING) ProximityMode.WALKING else ProximityMode.ROAD_ROUTE
        if (nextProximityMode(previous, distToDest, WALK_MODE_ENTER_M, WALKING_MODE_EXIT_M) == ProximityMode.WALKING) {
            return walkingLine(distToDest)
        }
        val leftWalking = mode == NavMode.WALKING
        if (leftWalking) mode = NavMode.ROAD_ROUTE

        // Off the route → re-route (the destination moving also counts, even with no live update)
        var reroute = false
        if (!rerouting && routePoints.isNotEmpty()) {
            val offRoute = policy.checkOffRoute(offRouteM(), accuracyM, nowMs)
            val destMoved = policy.checkDestinationDrift(
                GeoUtils.distanceMeters(routeDestLat, routeDestLon, destLat, destLon), nowMs)
            reroute = offRoute || destMoved
        }

        // Distance/ETA along the actual route (nearest point → end), not a straight line; ETA from
        // the route's own average speed
        val remaining = RouteProgress.remainingDistance(routePoints, lat, lon) ?: distToDest
        return NavStep.OnRoad(
            leftWalking = leftWalking,
            hint = RouteProgress.nextHint(routePoints, lat, lon),
            remainingM = remaining,
            etaSec = remaining / speedMPerSec,
            reroute = reroute
        )
    }

    /**
     * Metres off the route beyond how far off it the responder already was when it was made: a new route can start
     * on a road 40 m away, and standing there must not ask for another route. Reaching the road lowers the allowance.
     */
    private fun offRouteM(): Double {
        val d = RouteProgress.distanceToRoute(routePoints, lat, lon)
        startGapM = minOf(startGapM, d)
        return d - startGapM
    }

    private fun walkingLine(distToDest: Double): NavStep.WalkingLine {
        val justEntered = mode != NavMode.WALKING
        mode = NavMode.WALKING
        return NavStep.WalkingLine(bearingToDest(), distToDest, distToDest / WALKING_SPEED_M_PER_SEC, justEntered)
    }

    private fun bearingToDest() = GeoUtils.bearingDegrees(lat, lon, destLat, destLon)

    /**
     * The reporter's live position changed. Returns true if the route should be recalculated (not
     * in emergency mode, whose line reads the destination fresh on every fix, and not while a
     * reroute is already running). Compared with the destination the current route was made for,
     * not with the previous update, so a slow drift still ends in a reroute.
     */
    fun onDestinationMoved(newLat: Double, newLon: Double, nowMs: Long): Boolean {
        destLat = newLat; destLon = newLon
        return mode != NavMode.EMERGENCY && !rerouting &&
            policy.checkDestinationDrift(GeoUtils.distanceMeters(routeDestLat, routeDestLon, destLat, destLon), nowMs)
    }

    // ── Rerouting ───────────────────────────────────────────────────────────

    /** A reroute is starting. Returns the destination it is for, even if the live one moves meanwhile. */
    fun rerouteStarted(nowMs: Long): Pair<Double, Double> {
        rerouting = true
        policy.started(nowMs)
        return destLat to destLon
    }

    /**
     * The reroute ended. On success the new route replaces the old one (and walking mode, if any,
     * ends: a fresh road route replaces the dashed line); returns true if walking mode was left.
     */
    fun rerouteSucceeded(
        points: List<Pair<Double, Double>>, distanceM: Double, durationSec: Double,
        forLat: Double, forLon: Double, nowMs: Long
    ): Boolean {
        policy.finished(true, nowMs)
        routeDestLat = forLat; routeDestLon = forLon
        routePoints = points
        startGapM = RouteProgress.distanceToRoute(points, lat, lon)
        if (distanceM > 0.0 && durationSec > 0.0) speedMPerSec = distanceM / durationSec
        rerouting = false
        val leftWalking = mode == NavMode.WALKING
        if (leftWalking) mode = NavMode.ROAD_ROUTE
        return leftWalking
    }

    fun rerouteFailed(nowMs: Long) {
        policy.finished(false, nowMs)
        rerouting = false
    }

    /** Seconds until another reroute is allowed. */
    fun retryInSec(nowMs: Long): Long = policy.waitSeconds(nowMs)

    companion object {
        const val ARRIVAL_THRESHOLD_M = 8.0
        const val WALKING_MODE_EXIT_M = 30.0
        const val WALKING_SPEED_M_PER_SEC = 1.4   // ~5 km/h on foot
        const val MIN_FIX_ACCURACY_M = 50.0
        /** Used until the route's own speed is known. */
        const val DEFAULT_SPEED_M_PER_SEC = 10.0
    }
}
