package com.rescuecircle.routing

import com.rescuecircle.utils.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProgressTest {

    // A straight road heading north along lon 121.0: five vertices, 0.001° (~111 m) apart
    private val north = (0..4).map { 14.500 + it * 0.001 to 121.0 }
    private val northLength = GeoUtils.distanceMeters(14.500, 121.0, 14.504, 121.0)

    // An L: north for ~222 m, then east for ~104 m
    private val ell = listOf(14.500 to 121.000, 14.501 to 121.000, 14.502 to 121.000, 14.502 to 121.001)
    private val ellLength = GeoUtils.distanceMeters(14.500, 121.0, 14.502, 121.0) +
        GeoUtils.distanceMeters(14.502, 121.0, 14.502, 121.001)

    private fun dist(a: Pair<Double, Double>, b: Pair<Double, Double>) =
        GeoUtils.distanceMeters(a.first, a.second, b.first, b.second)

    // ── distanceToRoute ─────────────────────────────────────────────────────

    @Test fun onTheRouteIsZero() {
        assertEquals(0.0, RouteProgress.distanceToRoute(north, 14.5015, 121.0), 0.01)
        assertEquals(0.0, RouteProgress.distanceToRoute(north, 14.502, 121.0), 0.01)   // exactly on a vertex
    }

    @Test fun sidewaysOffsetIsThePerpendicularDistance() {
        val expected = GeoUtils.distanceMeters(14.5015, 121.0, 14.5015, 121.0009)
        assertEquals(expected, RouteProgress.distanceToRoute(north, 14.5015, 121.0009), 1.0)
        assertTrue(expected in 90.0..105.0)   // sanity: about 97 m
    }

    @Test fun beyondTheEndsIsMeasuredToTheEndpoint() {
        assertEquals(dist(14.499 to 121.0, 14.500 to 121.0), RouteProgress.distanceToRoute(north, 14.499, 121.0), 0.5)
        assertEquals(dist(14.505 to 121.0, 14.504 to 121.0), RouteProgress.distanceToRoute(north, 14.505, 121.0), 0.5)
    }

    @Test fun usesTheNearestSegmentOfALongerRoute() {
        // Beside the eastward leg of the L, 50 m north of it
        val d = RouteProgress.distanceToRoute(ell, 14.5025, 121.0005)
        assertEquals(GeoUtils.distanceMeters(14.5025, 121.0005, 14.502, 121.0005), d, 1.0)
    }

    @Test fun noRouteMeansNeverOffRoute() {
        assertEquals(0.0, RouteProgress.distanceToRoute(emptyList(), 14.5, 121.0), 0.0)
        assertEquals(0.0, RouteProgress.distanceToRoute(listOf(14.5 to 121.0), 14.6, 121.1), 0.0)
    }

    @Test fun zeroLengthSegmentDoesNotBreakIt() {
        val route = listOf(14.5 to 121.0, 14.5 to 121.0, 14.501 to 121.0)
        assertEquals(0.0, RouteProgress.distanceToRoute(route, 14.5005, 121.0), 0.01)
    }

    // ── closest ─────────────────────────────────────────────────────────────

    @Test fun closestReportsSegmentAndFraction() {
        val c = RouteProgress.closest(north, 14.5025, 121.0)!!
        assertEquals(2, c.segment)
        assertEquals(0.5, c.t, 0.01)
        assertEquals(14.5025, c.lat, 1e-6)
    }

    @Test fun closestOfTooShortARouteIsNull() {
        assertNull(RouteProgress.closest(emptyList(), 14.5, 121.0))
        assertNull(RouteProgress.closest(listOf(14.5 to 121.0), 14.5, 121.0))
    }

    // ── remainingDistance ───────────────────────────────────────────────────

    @Test fun atTheStartTheWholeRouteRemains() {
        assertEquals(northLength, RouteProgress.remainingDistance(north, 14.500, 121.0)!!, 0.5)
    }

    @Test fun atTheEndNothingRemains() {
        assertEquals(0.0, RouteProgress.remainingDistance(north, 14.504, 121.0)!!, 0.5)
    }

    @Test fun halfWayHalfRemains() {
        assertEquals(northLength / 2, RouteProgress.remainingDistance(north, 14.502, 121.0)!!, 1.0)
    }

    @Test fun fallsSmoothlyBetweenVerticesInsteadOfJumping() {
        // Walk up the middle of the first 111 m segment: remaining must drop steadily, in step
        // with the distance covered (the old nearest-vertex version stalled, then jumped).
        val start = RouteProgress.remainingDistance(north, 14.5000, 121.0)!!
        var previous = start
        for (step in 1..10) {
            val lat = 14.5000 + step * 0.0001
            val remaining = RouteProgress.remainingDistance(north, lat, 121.0)!!
            assertTrue("step $step should reduce the remaining distance", remaining < previous)
            assertEquals(start - dist(14.5 to 121.0, lat to 121.0), remaining, 1.0)
            previous = remaining
        }
    }

    @Test fun followsTheCornerOfAnLShapedRoute() {
        assertEquals(ellLength, RouteProgress.remainingDistance(ell, 14.500, 121.0)!!, 0.5)
        // At the corner only the eastward leg remains
        assertEquals(dist(14.502 to 121.0, 14.502 to 121.001), RouteProgress.remainingDistance(ell, 14.502, 121.0)!!, 0.5)
    }

    @Test fun beingOffTheRouteAddsTheWayBackToIt() {
        val onRoute = RouteProgress.remainingDistance(north, 14.5015, 121.0)!!
        val sideways = RouteProgress.remainingDistance(north, 14.5015, 121.0009)!!
        val offset = RouteProgress.distanceToRoute(north, 14.5015, 121.0009)
        assertEquals(onRoute + offset, sideways, 1.0)
    }

    @Test fun remainingIsNullWithoutARoute() {
        assertNull(RouteProgress.remainingDistance(emptyList(), 14.5, 121.0))
        assertNull(RouteProgress.remainingDistance(listOf(14.5 to 121.0), 14.5, 121.0))
    }

    // ── nextHint ────────────────────────────────────────────────────────────

    @Test fun hintPointsAlongTheRoute() {
        val hint = RouteProgress.nextHint(north, 14.500, 121.0)!!
        // 5 vertices ahead of the first is capped at the last one: due north, ~444 m
        assertEquals(0.0, hint.bearingDeg, 0.5)
        assertEquals(northLength, hint.distM, 1.0)
    }

    @Test fun hintLooksAtMostFiveVerticesAhead() {
        val long = (0..10).map { 14.500 + it * 0.001 to 121.0 }
        val hint = RouteProgress.nextHint(long, 14.500, 121.0)!!
        assertEquals(dist(14.500 to 121.0, 14.505 to 121.0), hint.distM, 1.0)
    }

    @Test fun hintFollowsTheTurn() {
        // Standing at the corner of the L, the next vertex is east of us
        val hint = RouteProgress.nextHint(ell, 14.502, 121.0)!!
        assertEquals(90.0, hint.bearingDeg, 1.0)
    }

    @Test fun noHintAtTheLastVertexOrWithoutARoute() {
        assertNull(RouteProgress.nextHint(north, 14.504, 121.0))
        assertNull(RouteProgress.nextHint(emptyList(), 14.5, 121.0))
    }

    // ── Off-route detection end to end (distance + ReroutePolicy) ───────────

    private val t0 = 1_000_000L

    private fun offRoute(policy: ReroutePolicy, lat: Double, lon: Double, accuracy: Float, now: Long) =
        policy.checkOffRoute(RouteProgress.distanceToRoute(north, lat, lon), accuracy, now)

    @Test fun drivingAlongTheRouteNeverReroutes() {
        val policy = ReroutePolicy()
        for (i in 0..40) {
            val lat = 14.500 + i * 0.0001
            assertFalse(offRoute(policy, lat, 121.0 + 0.00007, 8f, t0 + i * 3_000L))   // ~6.5 m lane offset
        }
    }

    @Test fun leavingTheRouteRerouteAfterThreeFixes() {
        val policy = ReroutePolicy()
        // Turns east off the road at 14.502; fixes every 3 s, drifting 12 m, then 15 m, then 20 m away (past 10 m, short of the 30 m that reroutes at once)
        val results = listOf(0.000125, 0.00015, 0.00019).mapIndexed { i, east ->
            offRoute(policy, 14.502, 121.0 + east, 4f, t0 + i * 3_000L)   // a good fix: the 10 m base threshold applies
        }
        assertEquals(listOf(false, false, true), results)
    }

    @Test fun aGpsSpikeBesideTheRoadIsIgnored() {
        val policy = ReroutePolicy()
        assertFalse(offRoute(policy, 14.502, 121.0, 8f, t0))
        assertFalse(offRoute(policy, 14.502, 121.0010, 60f, t0 + 3_000))   // ~108 m away but ±60 m fix
        assertFalse(offRoute(policy, 14.5025, 121.0, 8f, t0 + 6_000))
        assertFalse(offRoute(policy, 14.5030, 121.0, 8f, t0 + 9_000))
    }

    @Test fun takingAWrongTurnFarFromTheRouteReroutesAtOnce() {
        assertTrue(offRoute(ReroutePolicy(), 14.502, 121.002, 8f, t0))   // ~215 m off
    }

    @Test fun afterAReroutePointsAreMeasuredAgainstTheNewRoute() {
        val policy = ReroutePolicy()
        assertNotNull(RouteProgress.closest(north, 14.502, 121.0))
        // The new route heads east from where we left; being on it is no longer "off route"
        val newRoute = listOf(14.502 to 121.0009, 14.502 to 121.0020)
        assertFalse(policy.checkOffRoute(RouteProgress.distanceToRoute(newRoute, 14.502, 121.0015), 8f, t0))
    }
}
