package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the walking-mode enter/exit hysteresis that AdminNavigationActivity can't verify
 * without a physical device walking through the 15m/30m boundary — these are RescueCircle's
 * actual production thresholds (WALKING_MODE_ENTER_M / WALKING_MODE_EXIT_M).
 */
class ProximityModeTest {

    private val enter = 15.0
    private val exit = 30.0

    // ── Far away: always road route, regardless of prior state ────────────────

    @Test fun farAwayStaysOnRoadRoute() {
        assertEquals(ProximityMode.ROAD_ROUTE,
            nextProximityMode(ProximityMode.ROAD_ROUTE, 500.0, enter, exit))
    }

    @Test fun farAwayExitsWalkingIfSomehowStillSet() {
        // Defensive: even if previous state was WALKING, a huge jump back out (e.g. a
        // teleporting GPS fix) should not get stuck in walking mode forever.
        assertEquals(ProximityMode.ROAD_ROUTE,
            nextProximityMode(ProximityMode.WALKING, 500.0, enter, exit))
    }

    // ── Entering walking mode ───────────────────────────────────────────────

    @Test fun enterThresholdExactlyEntersWalking() {
        assertEquals(ProximityMode.WALKING,
            nextProximityMode(ProximityMode.ROAD_ROUTE, enter, enter, exit))
    }

    @Test fun justInsideEnterThresholdEntersWalking() {
        assertEquals(ProximityMode.WALKING,
            nextProximityMode(ProximityMode.ROAD_ROUTE, 14.9, enter, exit))
    }

    @Test fun justOutsideEnterThresholdStaysOnRoadRouteWhenNotAlreadyWalking() {
        assertEquals(ProximityMode.ROAD_ROUTE,
            nextProximityMode(ProximityMode.ROAD_ROUTE, 15.1, enter, exit))
    }

    // ── Hysteresis band: already walking, distance grew past enter but not past exit ──

    @Test fun staysWalkingJustPastEnterThresholdIfAlreadyWalking() {
        // This is the exact case that would flap without hysteresis: 16m is past ENTER (15m)
        // but well short of EXIT (30m) — should hold in WALKING.
        assertEquals(ProximityMode.WALKING,
            nextProximityMode(ProximityMode.WALKING, 16.0, enter, exit))
    }

    @Test fun staysWalkingAtExactExitThreshold() {
        assertEquals(ProximityMode.WALKING,
            nextProximityMode(ProximityMode.WALKING, exit, enter, exit))
    }

    @Test fun exitsWalkingJustPastExitThreshold() {
        assertEquals(ProximityMode.ROAD_ROUTE,
            nextProximityMode(ProximityMode.WALKING, 30.1, enter, exit))
    }

    // ── No flapping right at the enter boundary while already walking ──────────

    @Test fun oscillatingAroundEnterThresholdWhileWalkingNeverExits() {
        // GPS jitter bouncing the distance reading between 14m and 16m should never leave
        // WALKING, since both are well inside the exit threshold.
        var mode = ProximityMode.WALKING
        val jitterReadings = listOf(14.0, 16.0, 14.5, 15.8, 14.2, 16.3)
        jitterReadings.forEach { d ->
            mode = nextProximityMode(mode, d, enter, exit)
            assertEquals("distance=$d should stay WALKING", ProximityMode.WALKING, mode)
        }
    }

    // ── Full approach simulation: a responder driving up to and past the incident ──

    @Test fun fullApproachSequenceTransitionsAtExpectedPoints() {
        var mode = ProximityMode.ROAD_ROUTE
        val distances = listOf(500.0, 200.0, 50.0, 20.0, 16.0, 14.0, 25.0, 35.0, 12.0, 5.0)
        val expected = listOf(
            ProximityMode.ROAD_ROUTE,  // 500m
            ProximityMode.ROAD_ROUTE,  // 200m
            ProximityMode.ROAD_ROUTE,  // 50m
            ProximityMode.ROAD_ROUTE,  // 20m — still outside 15m enter threshold
            ProximityMode.ROAD_ROUTE,  // 16m — still outside
            ProximityMode.WALKING,     // 14m — crosses into walking (<=15m enter)
            ProximityMode.WALKING,     // 25m — hysteresis holds it (was walking, <=30m exit)
            ProximityMode.ROAD_ROUTE,  // 35m — finally past the 30m exit threshold
            ProximityMode.WALKING,     // 12m — <=15m enter always forces walking, regardless of prior state
            ProximityMode.WALKING      // 5m — still well inside both thresholds
        )
        distances.forEachIndexed { i, d ->
            mode = nextProximityMode(mode, d, enter, exit)
            assertEquals("step $i (distance=$d)", expected[i], mode)
        }
    }

    @Test fun walkModeIsSuggestedOnlyUnderFifteenMetres() {
        assertTrue(shouldSuggestWalkMode(0.0))
        assertTrue(shouldSuggestWalkMode(14.9))
        assertFalse(shouldSuggestWalkMode(15.0))
        assertFalse(shouldSuggestWalkMode(120.0))
    }

    @Test fun theSuggestionThresholdIsTheSameAsWhereNavigationEntersWalkMode() {
        assertEquals(15.0, WALK_MODE_ENTER_M, 0.0)
        assertEquals(ProximityMode.WALKING,
            nextProximityMode(ProximityMode.ROAD_ROUTE, WALK_MODE_ENTER_M, WALK_MODE_ENTER_M, 30.0))
    }
}
