package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class PlaceNameResolverTest {

    private var now = 1_000_000L
    private var calls = 0
    private var next: Geocode = Geocode.Place("Rizal Ave, Santa Cruz, Manila")
    private var onFetch: () -> Unit = {}

    private val resolver = PlaceNameResolver(
        fetch = { _, _ -> calls++; onFetch(); next },
        clock = { now }
    )

    private val coordsHere = "14.59950, 120.98420"
    private val here = 14.5995 to 120.9842
    // ~110 m north: past the 50 m reuse radius
    private val farther = 14.6005 to 120.9842

    private fun at(p: Pair<Double, Double>) = resolver.resolve(p.first, p.second)

    // ── Reuse ───────────────────────────────────────────────────────────────

    @Test fun firstLookupAsksTheServiceAndAddsExactCoordinates() {
        assertEquals("Rizal Ave, Santa Cruz, Manila ($coordsHere)", at(here))
        assertEquals(1, calls)
    }

    @Test fun staysWithin50MetresReusesTheNameWithTheNewExactCoordinates() {
        at(here)
        now += 10_000
        val r = resolver.resolve(14.59970, 120.9842)          // ~22 m away
        assertEquals("Rizal Ave, Santa Cruz, Manila (14.59970, 120.98420)", r)
        assertEquals(1, calls)
    }

    @Test fun anAnswerFarFromTheLastLookupAsksAgainOnceAllowed() {
        at(here)
        now += 5_000
        next = Geocode.Place("Quezon Blvd, Quiapo, Manila")
        assertEquals("Quezon Blvd, Quiapo, Manila (14.60050, 120.98420)", at(farther))
        assertEquals(2, calls)
    }

    @Test fun aSpotSeenBeforeComesFromTheCacheEvenAfterMovingAway() {
        at(here)
        now += 5_000; next = Geocode.Place("Quezon Blvd, Quiapo, Manila"); at(farther)
        now += 5_000
        assertEquals("Rizal Ave, Santa Cruz, Manila ($coordsHere)", at(here))   // back where we started
        assertEquals(2, calls)
    }

    @Test fun theCellCacheIsBounded() {
        // Visit more distinct spots than the cache holds; the oldest is forgotten and asked about again
        at(here)
        repeat(PlaceNameResolver.CELL_CACHE_SIZE + 5) { i ->
            now += 2_000
            resolver.resolve(14.60 + (i + 1) * 0.001, 120.99)            // each ~110 m apart
        }
        val before = calls
        now += 2_000
        at(here)
        assertEquals(before + 1, calls)
    }

    // ── Rate limit: no more than one request a second ───────────────────────

    @Test fun aSecondRequestWithinTheMinimumIntervalIsNotMadeAndReturnsCoordinates() {
        at(here)
        now += 500
        assertEquals("14.60050, 120.98420", at(farther))
        assertEquals(1, calls)
    }

    @Test fun requestsAreNeverCloserThanTheMinimumInterval() {
        val times = mutableListOf<Long>()
        val r = PlaceNameResolver(fetch = { _, _ -> times += now; Geocode.Place("X") }, clock = { now })
        repeat(200) { i ->
            now += 137                                                    // fixes arriving faster than the limit
            r.resolve(14.50 + i * 0.001, 121.0)                          // always somewhere new
        }
        assertTrue(times.size > 5)
        assertTrue(times.zipWithNext().all { (a, b) -> b - a >= PlaceNameResolver.MIN_INTERVAL_MS })
    }

    @Test fun onlyOneRequestRunsAtATime() {
        onFetch = {
            now += 5_000                                                  // the request is slow…
            // …and meanwhile another caller wants a different spot: it must not start a second request
            assertEquals("14.60050, 120.98420", at(farther))
        }
        at(here)
        assertEquals(1, calls)
    }

    @Test fun manyThreadsAtOnceMakeOneRequest() {
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val r = PlaceNameResolver(
            fetch = { _, _ -> calls++; started.countDown(); release.await(); Geocode.Place("X") },
            clock = { now }
        )
        val results = java.util.Collections.synchronizedList(mutableListOf<String>())
        val first = thread { results += r.resolve(14.5995, 120.9842) }
        started.await()
        now += 5_000
        val others = (1..6).map { i -> thread { results += r.resolve(14.60 + i * 0.01, 120.99) } }
        others.forEach { it.join() }
        release.countDown(); first.join()
        assertEquals(1, calls)
        assertEquals(7, results.size)
    }

    // ── Failures back off ───────────────────────────────────────────────────

    @Test fun aFailureReturnsCoordinatesNotAnError() {
        next = Geocode.Failed()
        assertEquals(coordsHere, at(here))
    }

    @Test fun afterAFailureNothingIsAskedUntilTheBackoffPasses() {
        next = Geocode.Failed()
        at(here)
        now += 29_000
        assertEquals("14.60050, 120.98420", at(farther))
        assertEquals(1, calls)
        now += 2_000                                                      // 31 s since the failure
        at(farther)
        assertEquals(2, calls)
    }

    @Test fun repeatedFailuresBackOffLongerAndLongerUpToACap() {
        next = Geocode.Failed()
        val gaps = mutableListOf<Long>()
        var spot = 0
        repeat(8) {
            val before = calls
            var waited = 0L
            while (calls == before) {                                     // wait until it asks again
                now += 1_000; waited += 1_000
                resolver.resolve(14.5 + spot * 0.001, 121.0)
                if (waited > 400_000) break
            }
            spot++
            gaps += waited
        }
        assertEquals(30_000L, gaps[1])                                    // first wait after a failure
        assertEquals(60_000L, gaps[2])
        assertEquals(120_000L, gaps[3])
        assertEquals(PlaceNameResolver.BACKOFF_MAX_MS, gaps.last())
    }

    @Test fun aSuccessResetsTheBackoff() {
        next = Geocode.Failed(); at(here)
        now += 31_000; next = Geocode.Place("A"); at(farther)             // recovers
        now += 2_000; next = Geocode.Failed(); at(14.62 to 120.99)        // fails again: back to a 30 s wait, not 60
        now += 31_000
        val before = calls
        resolver.resolve(14.64, 120.99)
        assertEquals(before + 1, calls)
    }

    @Test fun beingRefusedMeansAtLeastFiveMinutesOfSilence() {
        next = Geocode.Failed(refused = true)
        at(here)
        now += 299_000
        at(farther)
        assertEquals(1, calls)
        now += 2_000
        at(farther)
        assertEquals(2, calls)
    }

    @Test fun aFetcherThatThrowsIsTreatedAsAFailure() {
        val r = PlaceNameResolver(fetch = { _, _ -> throw IllegalStateException("boom") }, clock = { now })
        assertEquals(coordsHere, r.resolve(here.first, here.second))
    }

    @Test fun aGoodNameIsNotLostWhenALaterLookupFails() {
        at(here)
        now += 5_000; next = Geocode.Failed(); at(farther)
        now += 1_000
        assertEquals("Rizal Ave, Santa Cruz, Manila (14.59960, 120.98420)", resolver.resolve(14.5996, 120.9842))
    }

    // ── No address ──────────────────────────────────────────────────────────

    @Test fun anAnswerWithNoAddressGivesCoordinatesAndIsNotAskedAgainNearby() {
        next = Geocode.NoPlace
        assertEquals(coordsHere, at(here))
        now += 5_000
        resolver.resolve(14.59970, 120.9842)
        assertEquals(1, calls)
    }

    // ── lastKnown (offline texts) ───────────────────────────────────────────

    @Test fun lastKnownNeverMakesARequest() {
        resolver.lastKnown(14.5995, 120.9842)
        assertEquals(0, calls)
    }

    @Test fun lastKnownUsesTheNameWithinAKilometreOtherwiseCoordinates() {
        at(here)
        assertEquals("Rizal Ave, Santa Cruz, Manila (14.60050, 120.98420)", resolver.lastKnown(14.6005, 120.9842))
        assertEquals("14.70000, 120.98420", resolver.lastKnown(14.70, 120.9842))     // ~11 km away
    }

    @Test fun lastKnownWithNothingKnownIsJustCoordinates() {
        assertEquals(coordsHere, resolver.lastKnown(here.first, here.second))
    }

    // ── Reading Nominatim's answer ──────────────────────────────────────────

    @Test fun parsesRoadSuburbAndCity() {
        val json = """{"address":{"road":"Rizal Avenue","suburb":"Santa Cruz","city":"Manila","country":"Philippines"}}"""
        assertEquals("Rizal Avenue, Santa Cruz, Manila", SmsHelper.parsePlaceName(json))
    }

    @Test fun fallsBackThroughVillageNeighbourhoodTownAndMunicipality() {
        assertEquals("Main St, Barangay 5, Pateros",
            SmsHelper.parsePlaceName("""{"address":{"road":"Main St","neighbourhood":"Barangay 5","municipality":"Pateros"}}"""))
        assertEquals("Little Village, Smalltown",
            SmsHelper.parsePlaceName("""{"address":{"village":"Little Village","town":"Smalltown"}}"""))
    }

    @Test fun partialAddressesStillGiveWhatTheyHave() {
        assertEquals("Manila", SmsHelper.parsePlaceName("""{"address":{"city":"Manila"}}"""))
    }

    @Test fun noAddressOrAnErrorOrGarbageIsNull() {
        assertEquals(null, SmsHelper.parsePlaceName("""{"error":"Unable to geocode"}"""))
        assertEquals(null, SmsHelper.parsePlaceName("""{"address":{"country":"Philippines"}}"""))
        assertEquals(null, SmsHelper.parsePlaceName("""{"address":{"road":"  "}}"""))
        assertEquals(null, SmsHelper.parsePlaceName("not json"))
        assertEquals(null, SmsHelper.parsePlaceName(""))
    }
}
