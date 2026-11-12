package com.rescuecircle.routing

import com.rescuecircle.model.RouteResult
import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTest {

    private val a = 14.5547 to 121.0198
    private val b = 14.5578 to 121.0244

    private val direct = DirectLineRouteProvider()

    // ── DirectLineRouteProvider ─────────────────────────────────────────────

    @Test fun directRouteIsExactlyTwoPoints() {
        val r = direct.directRoute(a.first, a.second, b.first, b.second)
        assertEquals(listOf(a, b), r.points)
    }

    @Test fun directRouteDistanceMatchesHaversine() {
        val r = direct.directRoute(a.first, a.second, b.first, b.second)
        assertEquals(GeoUtils.distanceMeters(a.first, a.second, b.first, b.second), r.distanceM, 0.5)
    }

    @Test fun directRouteImpliesAboutFiftyKmh() {
        val r = direct.directRoute(a.first, a.second, b.first, b.second)
        assertEquals(50.0, (r.distanceM / r.durationSec) * 3.6, 1.0)
    }

    @Test fun directRouteToSamePointIsZero() {
        val r = direct.directRoute(a.first, a.second, a.first, a.second)
        assertEquals(0.0, r.distanceM, 1e-6)
        assertEquals(0.0, r.durationSec, 1e-6)
    }

    @Test fun directRouteHasWarningStep() {
        assertTrue(direct.directRoute(a.first, a.second, b.first, b.second).steps.first().contains("Direct path"))
    }

    // ── connectedTo ─────────────────────────────────────────────────────────

    private fun route(vararg pts: Pair<Double, Double>) =
        RouteResult(pts.toList(), 500.0, 60.0, emptyList())

    @Test fun connectedToPrependsAndAppendsWhenSnappedAway() {
        val snapped = route(a.first + 0.00009 to a.second, 14.5570 to 121.0230)   // starts about 10 m from A
        val c = snapped.connectedTo(a.first, a.second, b.first, b.second)
        assertEquals(listOf(a) + snapped.points + listOf(b), c.points)
    }

    @Test fun connectedToLeavesAFarStartAloneSoNoLineCutsAcrossBuildings() {
        val snapped = route(14.5560 to 121.0210, 14.5570 to 121.0230)   // starts about 190 m from A
        val c = snapped.connectedTo(a.first, a.second, b.first, b.second)
        assertEquals(snapped.points + listOf(b), c.points)
    }

    @Test fun connectedToSkipsEndsAlreadyOnPoint() {
        val r = route(a, 14.5570 to 121.0230, b)
        assertEquals(3, r.connectedTo(a.first, a.second, b.first, b.second).points.size)
    }

    @Test fun connectedToEmptyIsUnchanged() {
        assertTrue(route().connectedTo(a.first, a.second, b.first, b.second).points.isEmpty())
    }

    // ── RouteFormat ─────────────────────────────────────────────────────────

    @Test fun formatDistance() {
        assertEquals("500 m", RouteFormat.formatDistance(500.0))
        assertEquals("1.0 km", RouteFormat.formatDistance(1000.0))
        assertEquals("2.5 km", RouteFormat.formatDistance(2500.0))
    }

    @Test fun formatDuration() {
        assertEquals("30 min", RouteFormat.formatDuration(1800.0))
        assertEquals("1h 5m", RouteFormat.formatDuration(3900.0))
    }

    // ── OrsRouteProvider.parse ──────────────────────────────────────────────

    private fun feature(dist: Double) = OrsFeature(
        geometry = OrsGeometry(listOf(listOf(121.0, 14.0), listOf(121.1, 14.1))),
        properties = OrsProperties(
            OrsSummary(dist, 100.0),
            listOf(OrsSegment(dist, 100.0, listOf(OrsStep("Turn left", 10.0, 5.0), OrsStep(null, 1.0, 1.0))))
        )
    )

    @Test fun parseSwapsLonLatAndCollectsSteps() {
        val r = OrsRouteProvider.parse(OrsDirectionsResponse(listOf(feature(900.0))), 0)!!
        assertEquals(listOf(14.0 to 121.0, 14.1 to 121.1), r.points)
        assertEquals(900.0, r.distanceM, 0.0)
        assertEquals(100.0, r.durationSec, 0.0)
        assertEquals(listOf("Turn left"), r.steps)
    }

    @Test fun parseReturnsNullWhenIndexMissing() {
        assertNull(OrsRouteProvider.parse(OrsDirectionsResponse(listOf(feature(1.0))), 1))
        assertNull(OrsRouteProvider.parse(OrsDirectionsResponse(null), 0))
    }

    @Test fun parseReturnsNullWithoutGeometry() {
        assertNull(OrsRouteProvider.parse(OrsDirectionsResponse(listOf(OrsFeature(null, null))), 0))
    }

    @Test fun parseSelectsAlternativeByIndex() {
        val r = OrsRouteProvider.parse(OrsDirectionsResponse(listOf(feature(1.0), feature(2.0))), 1)!!
        assertEquals(2.0, r.distanceM, 0.0)
    }

    // ── OrsRouteProvider with a fake API ────────────────────────────────────

    private class FakeOrs(val response: OrsDirectionsResponse? = null, val fail: Boolean = false) : OrsApi {
        var calls = 0
        var lastKey: String? = null
        var lastBody: OrsRouteRequest? = null
        override suspend fun getRoute(apiKey: String, body: OrsRouteRequest): OrsDirectionsResponse {
            calls++; lastKey = apiKey; lastBody = body
            if (fail) throw RuntimeException("boom")
            return response!!
        }
    }

    @Test fun orsWithoutKeyMakesNoCall() = runBlocking {
        val api = FakeOrs(OrsDirectionsResponse(listOf(feature(1.0))))
        assertNull(OrsRouteProvider(api, "  ").route(14.0, 121.0, 14.1, 121.1))
        assertNull(OrsRouteProvider(api, "YOUR_OPENROUTESERVICE_API_KEY").route(14.0, 121.0, 14.1, 121.1))
        assertEquals(0, api.calls)
    }

    @Test fun orsSendsLonLatAndKey() = runBlocking {
        val api = FakeOrs(OrsDirectionsResponse(listOf(feature(1.0))))
        OrsRouteProvider(api, "k").route(14.0, 121.0, 14.1, 121.1)
        assertEquals("k", api.lastKey)
        assertEquals(listOf(listOf(121.0, 14.0), listOf(121.1, 14.1)), api.lastBody!!.coordinates)
        assertNull(api.lastBody!!.alternativeRoutes)
    }

    @Test fun orsNetworkErrorIsNullNotThrown() = runBlocking {
        assertNull(OrsRouteProvider(FakeOrs(fail = true), "k").route(14.0, 121.0, 14.1, 121.1))
    }

    @Test fun orsAlternativeNeedsTwoFeatures() = runBlocking {
        val one = OrsRouteProvider(FakeOrs(OrsDirectionsResponse(listOf(feature(1.0)))), "k")
        assertNull(one.alternativeRoute(14.0, 121.0, 14.1, 121.1))
        val two = FakeOrs(OrsDirectionsResponse(listOf(feature(1.0), feature(2.0))))
        assertEquals(2.0, OrsRouteProvider(two, "k").alternativeRoute(14.0, 121.0, 14.1, 121.1)!!.distanceM, 0.0)
        assertEquals(2, two.lastBody!!.alternativeRoutes!!.targetCount)
    }

    // ── RoutingService ──────────────────────────────────────────────────────

    private class Stub(override val name: String, val result: RouteResult?) : RouteProvider {
        var calls = 0
        override suspend fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? {
            calls++; return result
        }
    }

    @Test fun serviceFallsThroughToNextProvider() = runBlocking {
        val first = Stub("one", null)
        val second = Stub("two", route(a, b))
        val r = RoutingService(listOf(first, second)).getRoute(a.first, a.second, b.first, b.second)
        assertEquals(listOf(a, b), r!!.points)
        assertEquals(1, first.calls)
        assertEquals(1, second.calls)
    }

    @Test fun aSlowProviderIsGivenUpOnSoTheNextOneCanAnswer() = runBlocking {
        val slow = object : RouteProvider {
            override val name = "slow"
            override suspend fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? {
                Thread.sleep(2_000)   // blocking, like a stuck HTTP call
                return route(a, b)
            }
        }
        val fast = Stub("fast", route(a, b))
        val started = System.currentTimeMillis()
        val r = RoutingService(listOf(slow, fast), networkTimeoutMs = 100)
            .getRoute(a.first, a.second, b.first, b.second)
        assertEquals("fast", r!!.source)
        assertTrue("waited ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_000)
    }

    @Test fun serviceStopsAtFirstSuccess() = runBlocking {
        val first = Stub("one", route(a, b))
        val second = Stub("two", route(a, b))
        RoutingService(listOf(first, second)).getRoute(a.first, a.second, b.first, b.second)
        assertEquals(0, second.calls)   // the first answered at once, so the second is never asked
    }

    @Test fun aSilentFirstProviderIsJoinedBySecondAfterTheHedgeAndTheFasterWins() = runBlocking {
        val slow = object : RouteProvider {
            override val name = "slow"
            override suspend fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? {
                kotlinx.coroutines.delay(1_500); return route(a, b)
            }
        }
        val fast = Stub("fast", route(a, b))
        val started = System.currentTimeMillis()
        val r = RoutingService(listOf(slow, fast), hedgeMs = 50).getRoute(a.first, a.second, b.first, b.second)
        assertEquals("fast", r!!.source)
        assertTrue("waited ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 1_000)
    }

    @Test fun serviceConnectsEndsOfProviderResult() = runBlocking {
        val snapped = route(a.first + 0.00009 to a.second, 14.5570 to 121.0230)
        val r = RoutingService(listOf(Stub("one", snapped))).getRoute(a.first, a.second, b.first, b.second)!!
        assertEquals(a, r.points.first())
        assertEquals(b, r.points.last())
    }

    @Test fun serviceReturnsNullWhenAllFail() = runBlocking {
        assertNull(RoutingService(listOf(Stub("one", null))).getRoute(a.first, a.second, b.first, b.second))
    }

    @Test fun serviceSkipsUnsetDestination() = runBlocking {
        val p = Stub("one", route(a, b))
        assertNull(RoutingService(listOf(p)).getRoute(a.first, a.second, 0.0, 0.0))
        assertNull(RoutingService(listOf(p)).getAlternativeRoute(a.first, a.second, 0.0, 0.0))
        assertEquals(0, p.calls)
    }

    // ── RouteChoice ─────────────────────────────────────────────────────────

    private fun timed(sec: Double) = RouteResult(listOf(a, b), 1000.0, sec, emptyList())

    @Test fun clearlyFasterAlternativeIsRecommended() {
        val rec = RouteChoice.recommend(timed(600.0), timed(480.0))!!
        assertEquals(RoadChoice.ALT, rec.best)
        assertEquals(120.0, rec.savedSec, 1e-9)
    }

    @Test fun marginallyFasterAlternativeKeepsMain() {
        // 10 s better is under both the 30 s floor and 5%
        assertEquals(RoadChoice.MAIN, RouteChoice.recommend(timed(600.0), timed(590.0))!!.best)
        // 4% better on a long trip is under 5% even though it is over 30 s
        assertEquals(RoadChoice.MAIN, RouteChoice.recommend(timed(3600.0), timed(3456.0))!!.best)
    }

    @Test fun slowerAlternativeKeepsMain() {
        val rec = RouteChoice.recommend(timed(600.0), timed(900.0))!!
        assertEquals(RoadChoice.MAIN, rec.best)
        assertEquals(300.0, rec.savedSec, 1e-9)
    }

    @Test fun singleRouteIsRecommendedAsIs() {
        assertEquals(RoadChoice.MAIN, RouteChoice.recommend(timed(600.0), null)!!.best)
        assertEquals(RoadChoice.ALT, RouteChoice.recommend(null, timed(600.0))!!.best)
        assertNull(RouteChoice.recommend(null, null))
    }

    @Test fun routeWithoutDurationNeverBeatsOneWithIt() {
        assertEquals(RoadChoice.MAIN, RouteChoice.recommend(timed(600.0), timed(0.0))!!.best)
        assertEquals(RoadChoice.ALT, RouteChoice.recommend(timed(0.0), timed(600.0))!!.best)
    }

    // ── OsrmTableProvider ───────────────────────────────────────────────────

    private val routePrefix = "https://host/routed-car/route/v1/driving/"

    @Test fun tableUrlPutsResponderFirstAndSwapsLonLat() {
        val url = OsrmTableProvider.buildUrl(routePrefix, 14.5, 121.0, listOf(14.6 to 121.1, 14.7 to 121.2))
        assertEquals(
            "https://host/routed-car/table/v1/driving/121.000000,14.500000;121.100000,14.600000;121.200000,14.700000" +
                "?sources=0&annotations=duration",
            url
        )
    }

    @Test fun tableUrlNullForUnrecognisedBase() {
        assertNull(OsrmTableProvider.buildUrl("https://host/other/", 1.0, 1.0, listOf(2.0 to 2.0)))
    }

    @Test fun parseDurationsDropsResponderColumnAndKeepsNullsAsUnreachable() {
        val json = """{"code":"Ok","durations":[[0,120.5,null,300]]}"""
        assertEquals(listOf(120.5, null, 300.0), OsrmTableProvider.parseDurations(json, 3))
    }

    @Test fun parseDurationsRejectsErrorsAndWrongShape() {
        assertNull(OsrmTableProvider.parseDurations("""{"code":"InvalidQuery"}""", 1))
        assertNull(OsrmTableProvider.parseDurations("""{"code":"Ok","durations":[[0,1]]}""", 3))
        assertNull(OsrmTableProvider.parseDurations("not json", 1))
    }

    @Test fun serviceTravelTimesAreNullWithoutAProvider() = runBlocking {
        assertNull(RoutingService(emptyList()).travelTimesFrom(14.5, 121.0, listOf(14.6 to 121.1)))
    }

    @Test fun serviceTravelTimesDelegateToProvider() = runBlocking {
        val provider = object : TravelTimeProvider {
            override suspend fun durationsFrom(fromLat: Double, fromLon: Double, destinations: List<Pair<Double, Double>>) =
                destinations.map { 60.0 }
        }
        val r = RoutingService(emptyList(), travelTimes = provider).travelTimesFrom(14.5, 121.0, listOf(14.6 to 121.1, 14.7 to 121.2))
        assertEquals(listOf(60.0, 60.0), r)
    }
}
