package com.rescuecircle.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReroutePolicyTest {

    private val t0 = 1_000_000L
    private fun policy() = ReroutePolicy()   // 10 m, 3 fixes, 3x (30 m) immediate, 40 m drift, 15 s cooldown

    // ── Off route needs confirming ──────────────────────────────────────────

    @Test fun onRouteNeverReroutes() {
        val p = policy()
        repeat(10) { assertFalse(p.checkOffRoute(10.0, 5f, t0)) }
    }

    @Test fun singleNoisyFixDoesNotReroute() {
        val p = policy()
        assertFalse(p.checkOffRoute(20.0, 5f, t0))
        assertFalse(p.checkOffRoute(5.0, 5f, t0 + 3_000))     // back on the road
        assertFalse(p.checkOffRoute(20.0, 5f, t0 + 6_000))    // the earlier miss was forgotten
    }

    @Test fun threeOffRouteFixesInARowReroute() {
        val p = policy()
        assertFalse(p.checkOffRoute(20.0, 5f, t0))
        assertFalse(p.checkOffRoute(22.0, 5f, t0 + 3_000))
        assertTrue(p.checkOffRoute(25.0, 5f, t0 + 6_000))
    }

    @Test fun veryFarOffRouteReroutesImmediately() {
        assertTrue(policy().checkOffRoute(160.0, 5f, t0))   // > 3 x 10 m
    }

    @Test fun poorAccuracyWidensTheThreshold() {
        val p = policy()
        // 80 m from the road with a ±45 m fix: threshold is 90 m, so this is just noise
        repeat(5) { assertFalse(p.checkOffRoute(80.0, 45f, t0 + it * 3_000L)) }
    }

    @Test fun unknownAccuracyUsesTheBaseThreshold() {
        val p = policy()
        assertFalse(p.checkOffRoute(20.0, null, t0))
        assertFalse(p.checkOffRoute(20.0, null, t0 + 1))
        assertTrue(p.checkOffRoute(20.0, null, t0 + 2))
    }

    // ── Cooldown and backoff ────────────────────────────────────────────────

    @Test fun noSecondRerouteDuringTheCooldown() {
        val p = policy()
        p.started(t0)
        p.finished(success = true, nowMs = t0 + 2_000)
        // Still far off route, even immediately-far, but within 15 s of the last reroute
        assertFalse(p.checkOffRoute(300.0, 5f, t0 + 5_000))
        assertTrue(p.checkOffRoute(300.0, 5f, t0 + 2_000 + 15_000))
    }

    @Test fun failuresBackOffAndSuccessResets() {
        val p = policy()
        p.started(t0); p.finished(false, t0)                    // next try in 30 s
        assertFalse(p.checkOffRoute(300.0, 5f, t0 + 29_000))
        assertTrue(p.checkOffRoute(300.0, 5f, t0 + 30_000))
        p.started(t0 + 30_000); p.finished(false, t0 + 30_000)  // next try in 60 s
        assertFalse(p.checkOffRoute(300.0, 5f, t0 + 30_000 + 59_000))
        assertTrue(p.checkOffRoute(300.0, 5f, t0 + 30_000 + 60_000))
        p.started(t0 + 90_000); p.finished(true, t0 + 90_000)   // success: back to the base 15 s
        assertTrue(p.checkOffRoute(300.0, 5f, t0 + 90_000 + 15_000))
    }

    @Test fun backoffIsCapped() {
        val p = policy()
        var now = t0
        repeat(10) { p.started(now); p.finished(false, now); now += 1 }
        assertTrue(p.waitSeconds(now) <= 120)
    }

    @Test fun waitSecondsCountsDownToZero() {
        val p = policy()
        p.started(t0); p.finished(true, t0)
        assertEquals(15L, p.waitSeconds(t0))
        assertEquals(5L, p.waitSeconds(t0 + 10_000))
        assertEquals(0L, p.waitSeconds(t0 + 20_000))
    }

    // ── Destination drift ───────────────────────────────────────────────────

    @Test fun smallDriftDoesNotReroute() {
        assertFalse(policy().checkDestinationDrift(25.0, t0))
    }

    @Test fun driftPastThresholdReroutes() {
        assertTrue(policy().checkDestinationDrift(60.0, t0))
    }

    @Test fun driftRerouteRespectsTheCooldown() {
        val p = policy()
        p.started(t0); p.finished(true, t0)
        assertFalse(p.checkDestinationDrift(200.0, t0 + 5_000))
        assertTrue(p.checkDestinationDrift(200.0, t0 + 15_000))
    }

    @Test fun startingARerouteForgetsEarlierOffRouteFixes() {
        val p = policy()
        p.checkOffRoute(20.0, 5f, t0)
        p.checkOffRoute(20.0, 5f, t0 + 1)
        p.started(t0 + 2); p.finished(true, t0 + 2)
        // After the cooldown the count starts again from zero: two fixes aren't enough
        assertFalse(p.checkOffRoute(20.0, 5f, t0 + 20_000))
        assertFalse(p.checkOffRoute(20.0, 5f, t0 + 20_001))
        assertTrue(p.checkOffRoute(20.0, 5f, t0 + 20_002))
    }
}
