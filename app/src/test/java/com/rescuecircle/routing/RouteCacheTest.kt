package com.rescuecircle.routing

import com.rescuecircle.model.RouteResult
import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCacheTest {

    private class MemoryStore : RouteCacheStore {
        var json: String? = null
        override fun load() = json
        override fun save(json: String) { this.json = json }
    }

    private var clock = 1_000_000_000L
    private val store = MemoryStore()
    private val cache = RouteCache(store, clock = { clock })

    // A straight road heading north along lon 121.0, from 14.50 to 14.54 (about 4.4 km)
    private val road = (0..4).map { 14.50 + it * 0.01 to 121.0 }
    private val dest = road.last()
    private val full = RouteResult(road, distanceM = 4450.0, durationSec = 600.0, steps = listOf("Head north"))

    // ── put / get ───────────────────────────────────────────────────────────

    @Test fun nothingSavedMeansNothingReturned() {
        assertNull(cache.get(14.50, 121.0, dest.first, dest.second))
    }

    @Test fun savedRouteIsReturnedFlaggedAsCached() {
        cache.put(dest.first, dest.second, full)
        val r = cache.get(14.50, 121.0, dest.first, dest.second)!!
        assertTrue(r.isCached)
        assertEquals(1_000_000_000L, r.cachedAtMs)
        assertEquals(listOf("Head north"), r.steps)
    }

    @Test fun routeIsTrimmedToStartAtTheResponder() {
        cache.put(dest.first, dest.second, full)
        // Responder is half way along, between the 2nd and 3rd points
        val r = cache.get(14.515, 121.0, dest.first, dest.second)!!
        assertEquals(14.515 to 121.0, r.points.first())
        assertEquals(dest, r.points.last())
        assertEquals(road.subList(2, 5), r.points.drop(1))
    }

    @Test fun distanceAndTimeShrinkWithTheRemainingPath() {
        cache.put(dest.first, dest.second, full)
        val r = cache.get(14.52, 121.0, dest.first, dest.second)!!   // roughly half the road left
        val remaining = GeoUtils.distanceMeters(14.52, 121.0, dest.first, dest.second)
        assertEquals(remaining, r.distanceM, 1.0)
        assertEquals(600.0 * remaining / 4450.0, r.durationSec, 1.0)
        assertTrue(r.durationSec < 600.0)
    }

    // ── relevance ───────────────────────────────────────────────────────────

    @Test fun differentDestinationIsNotServed() {
        cache.put(dest.first, dest.second, full)
        assertNull(cache.get(14.50, 121.0, 14.60, 121.0))
    }

    @Test fun destinationThatDriftedALittleStillMatches() {
        cache.put(dest.first, dest.second, full)
        assertNotNull(cache.get(14.50, 121.0, dest.first + 0.0005, dest.second))   // ~55 m
    }

    @Test fun responderFarFromTheSavedPathGetsNothing() {
        cache.put(dest.first, dest.second, full)
        assertNull(cache.get(14.50, 121.05, dest.first, dest.second))   // ~5 km east of the road
    }

    @Test fun expiredEntryIsNotServed() {
        cache.put(dest.first, dest.second, full)
        clock += RouteCache.MAX_AGE_MS + 1
        assertNull(cache.get(14.50, 121.0, dest.first, dest.second))
    }

    // ── what is stored ──────────────────────────────────────────────────────

    @Test fun cachedRoutesAreNeverResaved() {
        cache.put(dest.first, dest.second, full.copy(cachedAtMs = 5L))
        assertNull(store.json)
    }

    @Test fun routeWithTooFewPointsIsNotSaved() {
        cache.put(dest.first, dest.second, full.copy(points = listOf(dest)))
        assertNull(store.json)
    }

    @Test fun newerRouteForTheSameDestinationReplacesTheOld() {
        cache.put(dest.first, dest.second, full)
        clock += 60_000
        cache.put(dest.first, dest.second, full.copy(durationSec = 300.0))
        val r = cache.get(14.50, 121.0, dest.first, dest.second)!!
        assertEquals(300.0 * r.distanceM / 4450.0, r.durationSec, 1.0)
        assertEquals(1_000_060_000L, r.cachedAtMs)
    }

    @Test fun onlyTheMostRecentDestinationsAreKept() {
        val c = RouteCache(store, clock = { clock }, maxEntries = 2)
        val a = listOf(14.50 to 121.0, 14.51 to 121.0)
        val b = listOf(14.60 to 121.0, 14.61 to 121.0)
        val d = listOf(14.70 to 121.0, 14.71 to 121.0)
        c.put(a.last().first, a.last().second, full.copy(points = a))
        c.put(b.last().first, b.last().second, full.copy(points = b))
        c.put(d.last().first, d.last().second, full.copy(points = d))
        assertNull(c.get(a.first().first, a.first().second, a.last().first, a.last().second))
        assertNotNull(c.get(d.first().first, d.first().second, d.last().first, d.last().second))
    }

    @Test fun survivesBeingReadByAnotherInstance() {
        cache.put(dest.first, dest.second, full)
        val other = RouteCache(store, clock = { clock })
        assertNotNull(other.get(14.50, 121.0, dest.first, dest.second))
    }

    @Test fun corruptStoreIsTreatedAsEmpty() {
        store.json = "{not json"
        assertNull(cache.get(14.50, 121.0, dest.first, dest.second))
        cache.put(dest.first, dest.second, full)   // and can recover by saving again
        assertNotNull(cache.get(14.50, 121.0, dest.first, dest.second))
    }

    // ── RoutingService integration ──────────────────────────────────────────

    private class Switchable(var result: RouteResult?) : RouteProvider {
        override val name = "switchable"
        override suspend fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) = result
    }

    @Test fun serviceFallsBackToSavedRouteWhenProvidersFail() = runBlocking {
        val provider = Switchable(full)
        val service = RoutingService(listOf(provider), cache = cache)

        val online = service.getRoute(14.50, 121.0, dest.first, dest.second)!!
        assertFalse(online.isCached)

        provider.result = null   // connection lost
        val offline = service.getRoute(14.51, 121.0, dest.first, dest.second)!!
        assertTrue(offline.isCached)
        assertEquals(14.51 to 121.0, offline.points.first())
    }

    @Test fun serviceWithoutCacheStillReturnsNullWhenOffline() = runBlocking {
        assertNull(RoutingService(listOf(Switchable(null))).getRoute(14.50, 121.0, dest.first, dest.second))
    }

    @Test fun serviceReturnsNullOfflineWhenResponderLeftTheSavedPath() = runBlocking {
        val provider = Switchable(full)
        val service = RoutingService(listOf(provider), cache = cache)
        service.getRoute(14.50, 121.0, dest.first, dest.second)
        provider.result = null
        assertNull(service.getRoute(14.50, 121.05, dest.first, dest.second))
    }
}
