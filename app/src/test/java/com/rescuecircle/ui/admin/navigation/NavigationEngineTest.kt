package com.rescuecircle.ui.admin.navigation

import com.rescuecircle.utils.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationEngineTest {

    // A road straight north along lon 121.0, 14.500 → 14.510 (about 1.1 km), a vertex every ~111 m
    private val road = (0..10).map { 14.500 + it * 0.001 to 121.0 }
    private val destLat = 14.510
    private val destLon = 121.0
    private val t0 = 1_000_000L
    /** Length of the road, which is also how far the start is from the destination. */
    private val roadLength = GeoUtils.distanceMeters(14.500, 121.0, 14.510, 121.0)

    /** [m] metres north of the start of the road. */
    private fun north(m: Double) = 14.500 + m / 111_195.0

    /** [m] metres east of the road. */
    private fun east(m: Double) = 121.0 + m / (111_195.0 * Math.cos(Math.toRadians(14.5)))

    private fun engine(
        emergency: Boolean = false, route: List<Pair<Double, Double>> = road,
        startLat: Double = 14.500, speed: Double = 10.0
    ) = NavigationEngine(emergency, destLat, destLon, startLat, 121.0, route, speed)

    private inline fun <reified T : NavStep> NavigationEngine.fix(lat: Double, lon: Double = 121.0, acc: Float? = 5f, now: Long = t0): T =
        onFix(lat, lon, acc, now) as T

    // ── Which fixes count ───────────────────────────────────────────────────

    @Test fun aCoarseFixIsIgnoredAndLeavesThePositionAlone() {
        val e = engine()
        assertNull(e.onFix(14.505, 121.0, 80f, t0))
        assertEquals(14.500, e.lat, 0.0)
    }

    @Test fun aFixWithNoAccuracyIsAccepted() {
        assertNotNull(engine().onFix(14.505, 121.0, null, t0))
    }

    @Test fun aFixAtExactlyTheAccuracyLimitIsAccepted() {
        assertNotNull(engine().onFix(14.505, 121.0, NavigationEngine.MIN_FIX_ACCURACY_M.toFloat(), t0))
    }

    // ── Starting out ────────────────────────────────────────────────────────

    @Test fun noRouteMeansACalculationOnTheFirstFixOnly() {
        val e = engine(route = emptyList())
        assertTrue(e.onFix(14.500, 121.0, 5f, t0) is NavStep.InitialReroute)
        e.rerouteStarted(t0)
        e.rerouteSucceeded(road, 1_100.0, 110.0, destLat, destLon, t0 + 500)
        assertFalse(e.onFix(14.5005, 121.0, 5f, t0 + 3_000) is NavStep.InitialReroute)
    }

    @Test fun noStartPointMeansACalculationOnTheFirstRealFix() {
        val e = NavigationEngine(false, destLat, destLon, 0.0, 0.0, road, 10.0)
        assertTrue(e.onFix(14.500, 121.0, 5f, t0) is NavStep.InitialReroute)
    }

    @Test fun anEmergencyTripNeverCalculatesARoute() {
        val e = engine(emergency = true, route = emptyList())
        assertFalse(e.onFix(14.500, 121.0, 5f, t0) is NavStep.InitialReroute)
    }

    @Test fun startsInTheRightMode() {
        assertEquals(NavMode.ROAD_ROUTE, engine().mode)
        assertEquals(NavMode.EMERGENCY, engine(emergency = true).mode)
    }

    // ── On the road ─────────────────────────────────────────────────────────

    @Test fun followingTheRoadReportsRemainingDistanceEtaAndDirection() {
        val e = engine(speed = 10.0)
        val s = e.fix<NavStep.OnRoad>(north(300.0))
        assertEquals(roadLength - 300.0, s.remainingM, 15.0)
        assertEquals(s.remainingM / 10.0, s.etaSec, 1e-6)
        assertEquals(0.0, s.hint!!.bearingDeg, 1.0)               // due north
        assertFalse(s.reroute)
        assertFalse(s.leftWalking)
    }

    @Test fun remainingDistanceShrinksAsTheResponderAdvances() {
        val e = engine()
        val a = e.fix<NavStep.OnRoad>(north(100.0)).remainingM
        val b = e.fix<NavStep.OnRoad>(north(200.0), now = t0 + 3_000).remainingM
        assertTrue(b < a)
        assertEquals(100.0, a - b, 5.0)
    }

    @Test fun theRoutesOwnSpeedSetsTheEta() {
        val slow = engine(speed = 5.0).fix<NavStep.OnRoad>(north(300.0))
        val fast = engine(speed = 20.0).fix<NavStep.OnRoad>(north(300.0))
        assertEquals(4.0, slow.etaSec / fast.etaSec, 0.01)
    }

    @Test fun anUnknownSpeedFallsBackToTheDefault() {
        val e = engine(speed = 0.0)
        assertEquals(NavigationEngine.DEFAULT_SPEED_M_PER_SEC, e.speedMPerSec, 0.0)
    }

    // ── Off route ───────────────────────────────────────────────────────────

    @Test fun leavingTheRoadAsksForAnotherRouteOnTheThirdFix() {
        val e = engine()
        val flags = (0..2).map { i -> e.fix<NavStep.OnRoad>(north(300.0), east(20.0), now = t0 + i * 3_000L).reroute }
        assertEquals(listOf(false, false, true), flags)
    }

    @Test fun aNoisyFixBesideTheRoadDoesNotAskForAnotherRoute() {
        val e = engine()
        assertFalse(e.fix<NavStep.OnRoad>(north(300.0), east(90.0), acc = 45f).reroute)    // 90 m off but ±45 m
        assertFalse(e.fix<NavStep.OnRoad>(north(310.0), east(2.0), now = t0 + 3_000).reroute)
    }

    @Test fun farOffTheRouteAsksStraightAway() {
        assertTrue(engine().fix<NavStep.OnRoad>(north(300.0), east(250.0)).reroute)
    }

    @Test fun noSecondRequestWhileOneIsRunningOrCoolingDown() {
        val e = engine()
        assertTrue(e.fix<NavStep.OnRoad>(north(300.0), east(250.0)).reroute)
        e.rerouteStarted(t0)
        assertFalse(e.fix<NavStep.OnRoad>(north(300.0), east(250.0), now = t0 + 3_000).reroute)    // running
        e.rerouteFailed(t0 + 4_000)
        assertFalse(e.fix<NavStep.OnRoad>(north(300.0), east(250.0), now = t0 + 6_000).reroute)    // backing off
        assertTrue(e.fix<NavStep.OnRoad>(north(300.0), east(250.0), now = t0 + 40_000).reroute)    // after the wait
    }

    @Test fun afterAFailureTheScreenCanSayWhenItWillRetry() {
        val e = engine()
        e.rerouteStarted(t0); e.rerouteFailed(t0)
        assertTrue(e.retryInSec(t0 + 1_000) in 1..60)
    }

    // ── Rerouting ───────────────────────────────────────────────────────────

    @Test fun aNewRouteReplacesTheOldOneAndItsSpeed() {
        val e = engine(speed = 10.0)
        val (toLat, toLon) = e.rerouteStarted(t0)
        val newRoute = listOf(14.5003 to east(150.0), 14.510 to 121.0)
        e.rerouteSucceeded(newRoute, 1_000.0, 100.0, toLat, toLon, t0 + 1_000)    // 10 m/s
        e.rerouteStarted(t0 + 100_000); e.rerouteSucceeded(newRoute, 1_000.0, 200.0, toLat, toLon, t0 + 100_500)
        assertEquals(newRoute, e.routePoints)
        assertEquals(5.0, e.speedMPerSec, 1e-9)
        assertFalse(e.rerouting)
    }

    @Test fun aRouteWithNoDurationKeepsTheSpeedWeHad() {
        val e = engine(speed = 8.0)
        e.rerouteStarted(t0); e.rerouteSucceeded(road, 0.0, 0.0, destLat, destLon, t0)
        assertEquals(8.0, e.speedMPerSec, 0.0)
    }

    @Test fun theRerouteIsForTheDestinationItStartedWith() {
        val e = engine()
        val (toLat, toLon) = e.rerouteStarted(t0)
        e.onDestinationMoved(14.5102, 121.0, t0 + 1_000)               // moves while it loads
        assertEquals(destLat, toLat, 0.0); assertEquals(destLon, toLon, 0.0)
        assertEquals(14.5102, e.destLat, 0.0)
    }

    // ── The destination moves ───────────────────────────────────────────────

    @Test fun aSmallMoveOfTheDestinationIsNoReason() {
        assertFalse(engine().onDestinationMoved(14.5102, 121.0, t0))                       // ~22 m
    }

    @Test fun aBigMoveAsksForARouteAndSlowDriftEventuallyDoesToo() {
        val e = engine()
        assertTrue(e.onDestinationMoved(14.5105, 121.0, t0))                               // ~55 m from where the route ends
        // A reporter drifting ~11 m at a time, each update compared with the previous one, never
        // looks like a big move — but measured from where the route ends, the 4th step (~44 m) is
        val drifting = engine()
        val results = (1..6).map { i -> drifting.onDestinationMoved(14.510 + i * 0.0001, 121.0, t0 + i * 20_000L) }
        assertEquals(listOf(false, false, false, true, true, true), results)
    }

    @Test fun anEmergencyTripNeverReroutesForADestinationMove() {
        assertFalse(engine(emergency = true).onDestinationMoved(14.52, 121.0, t0))
    }

    @Test fun afterAnewRouteTheDriftIsMeasuredFromTheNewDestination() {
        val e = engine()
        assertTrue(e.onDestinationMoved(14.5105, 121.0, t0))
        e.rerouteStarted(t0); e.rerouteSucceeded(road, 1_100.0, 110.0, 14.5105, 121.0, t0 + 500)
        assertFalse(e.onDestinationMoved(14.5106, 121.0, t0 + 60_000))                     // ~11 m from the new one
    }

    // ── Walking mode ────────────────────────────────────────────────────────

    @Test fun within15MetresItSwitchesToAWalkingLine() {
        val e = engine()
        val s = e.fix<NavStep.WalkingLine>(north(roadLength - 12.0))
        assertTrue(s.justEntered)
        assertEquals(12.0, s.distM, 1.0)
        assertEquals(s.distM / NavigationEngine.WALKING_SPEED_M_PER_SEC, s.etaSec, 1e-6)
        assertEquals(NavMode.WALKING, e.mode)
    }

    @Test fun justOutside50MetresStillFollowsTheRoad() {
        assertTrue(engine().onFix(north(roadLength - 60.0), 121.0, 5f, t0) is NavStep.OnRoad)
    }

    @Test fun onlyTheFirstWalkingFixIsMarkedAsJustEntered() {
        val e = engine()
        assertTrue(e.fix<NavStep.WalkingLine>(north(roadLength - 12.0)).justEntered)
        assertFalse(e.fix<NavStep.WalkingLine>(north(roadLength - 10.0), now = t0 + 3_000).justEntered)
    }

    @Test fun walkingModeIsKeptUntilMoreThan70MetresAway() {
        val e = engine()
        e.fix<NavStep.WalkingLine>(north(roadLength - 45.0))
        assertTrue(e.onFix(north(roadLength - 60.0), 121.0, 5f, t0 + 3_000) is NavStep.WalkingLine)   // 60 m: still walking
        assertTrue(e.onFix(north(roadLength - 69.0), 121.0, 5f, t0 + 6_000) is NavStep.WalkingLine)
        val back = e.fix<NavStep.OnRoad>(north(roadLength - 80.0), now = t0 + 9_000)                 // 80 m: back on the road
        assertTrue(back.leftWalking)
        assertEquals(NavMode.ROAD_ROUTE, e.mode)
    }

    @Test fun hoveringAroundTheEnterThresholdDoesNotFlap() {
        val e = engine()
        val modes = listOf(48.0, 52.0, 48.5, 56.0, 47.0, 53.0, 48.0).mapIndexed { i, d ->
            e.onFix(north(roadLength - d), 121.0, 5f, t0 + i * 3_000L)!!::class.simpleName
        }
        assertEquals(setOf("WalkingLine"), modes.toSet())
    }

    // ── Arrival ─────────────────────────────────────────────────────────────

    @Test fun within8MetresIsArrivedAndStaysInWalkingMode() {
        val e = engine()
        val s = e.fix<NavStep.Arrived>(north(roadLength - 5.0))
        assertFalse(s.emergency)
        assertNotNull(s.walking)
        assertEquals(NavMode.WALKING, e.mode)
    }

    @Test fun between8And15MetresIsWalkingNotArrived() {
        assertTrue(engine().onFix(north(roadLength - 10.0), 121.0, 5f, t0) is NavStep.WalkingLine)
    }

    @Test fun anEmergencyTripArrivesWithoutAWalkingLine() {
        val s = engine(emergency = true).fix<NavStep.Arrived>(north(roadLength - 5.0))
        assertTrue(s.emergency)
        assertNull(s.walking)
    }

    // ── Emergency trips ─────────────────────────────────────────────────────

    @Test fun anEmergencyTripIsADirectLineWithTheRoutesSpeed() {
        val e = engine(emergency = true, route = emptyList(), speed = 13.9)
        val s = e.fix<NavStep.EmergencyLine>(north(500.0))
        assertEquals(610.0, s.distM, 10.0)
        assertEquals(s.distM / 13.9, s.etaSec, 1e-6)
        assertEquals(0.0, s.bearingDeg, 1.0)
        assertEquals(NavMode.EMERGENCY, e.mode)                      // never switches to walking
        assertTrue(e.fix<NavStep.EmergencyLine>(north(1_100.0), now = t0 + 3_000).distM < 20.0)
    }

    @Test fun aNewRouteStartingOnARoadFarAwayDoesNotAskForAnotherWhileStandingThere() {
        val e = engine()
        e.fix<NavStep.OnRoad>(north(300.0), east(40.0))
        e.rerouteStarted(t0); e.rerouteSucceeded(road, 1_100.0, 110.0, destLat, destLon, t0 + 500)   // the road is 40 m away
        val still = (1..4).map { e.fix<NavStep.OnRoad>(north(300.0), east(40.0), now = t0 + 20_000L + it * 3_000L).reroute }
        assertEquals(listOf(false, false, false, false), still)
        val further = (1..3).map { e.fix<NavStep.OnRoad>(north(300.0), east(60.0), now = t0 + 40_000L + it * 3_000L).reroute }
        assertEquals(listOf(false, false, true), further)   // 20 m beyond where it was made
    }

    @Test fun anEmergencyTripOnARoadRoutesAgainWhenFarOffIt() {
        val e = engine(emergency = true)
        assertFalse(e.fix<NavStep.EmergencyLine>(north(500.0)).reroute)                          // on the road
        assertTrue(e.fix<NavStep.EmergencyLine>(north(500.0), east(300.0), now = t0 + 3_000).reroute)   // 300 m off it
    }

    @Test fun anEmergencyStraightLineNeverReroutes() {
        val e = engine(emergency = true, route = listOf(14.500 to 121.0, destLat to destLon))
        assertFalse(e.fix<NavStep.EmergencyLine>(north(500.0), east(300.0)).reroute)
    }

    // ── NavText and ThrottledPosition ───────────────────────────────────────

    @Test fun figuresSwitchToKilometresAndRoundHalfUp() {
        val km = NavText.figures(1_250.0, 130.0)
        assertEquals(Triple("1.3", "km", "2m"), Triple(km.distance, km.unit, km.eta).let { Triple(it.first.replace(',', '.'), it.second, it.third) })
        val m = NavText.figures(480.0, 20.0)
        assertEquals(Triple("480", "m", "1m"), Triple(m.distance, m.unit, m.eta))
    }

    @Test fun figuresAtZeroDistance() {
        val f = NavText.figures(0.0, 99.0)
        assertEquals(Triple("0", "m", "0m"), Triple(f.distance, f.unit, f.eta))
    }

    @Test fun instructionsMentionDirectionAndDistance() {
        assertEquals("Head North — 42m to go", NavText.walkingInstruction(0.0, 42.4))
        assertEquals("Head East — 120m to go", NavText.emergencyInstruction(90.0, 120.9))
        assertEquals("Head South (85m)", NavText.roadInstruction(180.0, 85.2))
    }

    @Test fun positionIsWrittenFirstThenOnlyAfterMovingOrWaiting() {
        val w = ThrottledPosition(minMoveM = 20.0, minIntervalMs = 10_000)
        assertTrue(w.shouldWrite(14.5, 121.0, 1_000))
        assertFalse(w.shouldWrite(14.50005, 121.0, 3_000))          // ~5 m, 2 s later
        assertTrue(w.shouldWrite(14.5003, 121.0, 4_000))            // ~33 m
        assertFalse(w.shouldWrite(14.5003, 121.0, 9_000))           // same spot, 5 s later
        assertTrue(w.shouldWrite(14.5003, 121.0, 14_001))           // same spot but 10 s passed
    }

    @Test fun movementIsMeasuredFromTheLastWrittenPositionNotTheLastFix() {
        val w = ThrottledPosition(20.0, 10_000)
        w.shouldWrite(14.5, 121.0, 1_000)
        assertFalse(w.shouldWrite(14.50010, 121.0, 2_000))          // 11 m
        assertTrue(w.shouldWrite(14.50020, 121.0, 3_000))           // 22 m from the written one, though only 11 m from the last fix
    }
}

class SnapRadiusTest {
    @Test fun theRadiusIsTheFixErrorBetween8And25Metres() {
        assertEquals(8.0, snapRadiusM(3f), 0.0)       // a precise fix still snaps within GPS noise
        assertEquals(15.0, snapRadiusM(15f), 0.0)
        assertEquals(25.0, snapRadiusM(120f), 0.0)    // a poor fix never snaps further than 25 m
        assertEquals(25.0, snapRadiusM(null), 0.0)    // unknown accuracy keeps the old radius
    }
}
