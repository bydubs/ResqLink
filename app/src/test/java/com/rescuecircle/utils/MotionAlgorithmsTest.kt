package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionAlgorithmsTest {

    private val rest = 9.8f      // phone lying still
    private val drop = 0.5f      // free-fall: well under 3 m/s²
    private val hit  = 40f       // impact: well over 25 m/s²

    // ── Crash: free-fall then impact ────────────────────────────────────────

    @Test fun lyingStillNeverTriggers() {
        val c = CrashAlgorithm()
        repeat(100) { assertNull(c.onSample(rest, it * 20L)) }
    }

    @Test fun freeFallThenImpactIsACrashWithTheImpactForce() {
        val c = CrashAlgorithm()
        assertNull(c.onSample(drop, 100_000))
        assertEquals(40f, c.onSample(hit, 100_020)!!, 0f)
    }

    @Test fun anImpactWithoutFreeFallIsNotACrash() {
        // Slamming the phone on a table, a hard bump: a spike but no fall before it
        assertNull(CrashAlgorithm().onSample(hit, 100_000))
    }

    @Test fun aNormalReadingBetweenFallAndImpactCancelsIt() {
        val c = CrashAlgorithm()
        c.onSample(drop, 100_000)
        c.onSample(rest, 100_020)               // back to ordinary movement
        assertNull(c.onSample(hit, 100_040))
    }

    @Test fun severalFreeFallSamplesInARowStillCount() {
        val c = CrashAlgorithm()
        repeat(5) { assertNull(c.onSample(drop, 100_000L + it * 20)) }
        assertNotNull(c.onSample(hit, 100_100))
    }

    @Test fun thresholdsAreStrict() {
        // exactly 3.0 is not free-fall; exactly 25.0 is not an impact
        val atFreeFall = CrashAlgorithm()
        atFreeFall.onSample(CrashAlgorithm.FREE_FALL_THRESHOLD, 100_000)
        assertNull(atFreeFall.onSample(hit, 100_020))

        val atImpact = CrashAlgorithm()
        atImpact.onSample(drop, 100_000)
        assertNull(atImpact.onSample(CrashAlgorithm.IMPACT_THRESHOLD, 100_020))
        // …and just past them is
        val past = CrashAlgorithm()
        past.onSample(CrashAlgorithm.FREE_FALL_THRESHOLD - 0.01f, 100_000)
        assertNotNull(past.onSample(CrashAlgorithm.IMPACT_THRESHOLD + 0.01f, 100_020))
    }

    @Test fun aSecondCrashWithinTheCooldownIsSuppressed() {
        val c = CrashAlgorithm()
        c.onSample(drop, 100_000); assertNotNull(c.onSample(hit, 100_020))
        c.onSample(drop, 110_000); assertNull(c.onSample(hit, 110_020))     // 10 s later
    }

    @Test fun aCrashAfterTheCooldownIsReportedAgain() {
        val c = CrashAlgorithm()
        c.onSample(drop, 100_000); assertNotNull(c.onSample(hit, 100_020))
        val later = 100_020 + CrashAlgorithm.COOLDOWN_MS + 1
        c.onSample(drop, later); assertNotNull(c.onSample(hit, later + 20))
    }

    @Test fun aSuppressedImpactDoesNotLeaveItArmed() {
        val c = CrashAlgorithm()
        c.onSample(drop, 100_000); c.onSample(hit, 100_020)
        c.onSample(drop, 105_000); c.onSample(hit, 105_020)                  // suppressed by the cooldown
        assertNull(c.onSample(hit, 140_000))                                 // a lone spike later: still no fall before it
    }

    // ── Shake ───────────────────────────────────────────────────────────────

    private val hard = 2.5f     // g, clearly above the ~2.04 g threshold
    private val calm = 1.0f

    private fun shakes(s: ShakeAlgorithm, count: Int, start: Long, gap: Long): Boolean {
        var done = false
        repeat(count) { done = s.onSample(hard, start + it * gap) }
        return done
    }

    @Test fun sevenHardShakesInRhythmTrigger() {
        val s = ShakeAlgorithm()
        for (i in 0 until 6) assertFalse(s.onSample(hard, 10_000L + i * 600))
        assertTrue(s.onSample(hard, 10_000L + 6 * 600))
    }

    @Test fun sixShakesAreNotEnough() {
        assertFalse(shakes(ShakeAlgorithm(), 6, 10_000, 600))
    }

    @Test fun gentleMovementNeverCounts() {
        val s = ShakeAlgorithm()
        repeat(50) { assertFalse(s.onSample(calm, 10_000L + it * 600)) }
        repeat(50) { assertFalse(s.onSample(ShakeAlgorithm.SHAKE_THRESHOLD_G, 40_000L + it * 600)) }   // exactly at it: not above
    }

    @Test fun aRoughRideOrBriskWalkDoesNotTrigger() {
        val s = ShakeAlgorithm()
        // Repeated jolts of 1.4 g every 600 ms: enough to set off the old, touchier threshold
        repeat(40) { assertFalse(s.onSample(1.4f, 10_000L + it * 600)) }
    }

    @Test fun aSlowUpAndDownSwingDoesNotTrigger() {
        val s = ShakeAlgorithm()
        // Phone flat, swung like a door: a hard peak only every 1.2 s, slower than a shake
        repeat(40) { assertFalse(s.onSample(hard, 10_000L + it * 1_200)) }
    }

    @Test fun readingsCloserThanTheSlopAreOneShake() {
        val s = ShakeAlgorithm()
        // A rattle of 50 samples 20 ms apart is a single shake, nowhere near 7
        repeat(50) { assertFalse(s.onSample(hard, 10_000L + it * 20)) }
    }

    @Test fun aLongPauseStartsTheCountAgain() {
        val s = ShakeAlgorithm()
        for (i in 0 until 5) s.onSample(hard, 10_000L + i * 600)             // five shakes, the last at 12_400…
        assertFalse(s.onSample(hard, 13_900))                                // …1.5 s of nothing, then this is shake 1 of a new count
        assertFalse(s.onSample(hard, 14_500))                                // shake 2
        for (i in 0 until 4) assertFalse(s.onSample(hard, 15_100L + i * 600))   // shakes 3 to 6
        assertTrue(s.onSample(hard, 15_100L + 4 * 600))                      // shake 7: five more after the pause were needed
    }

    @Test fun theCountResetsAfterATrigger() {
        val s = ShakeAlgorithm()
        assertTrue(shakes(s, 7, 10_000, 600))
        // The very next shake starts from zero
        assertFalse(s.onSample(hard, 10_000L + 7 * 600))
    }

    @Test fun aGapJustUnderTheResetTimeKeepsCounting() {
        val s = ShakeAlgorithm()
        for (i in 0 until 3) s.onSample(hard, 10_000L + i * 600)             // last at 11_200
        for (i in 0 until 3) assertFalse(s.onSample(hard, 11_200L + 900 + i * 600))   // 0.9 s pause, then 3 more: 6 total
        assertTrue(s.onSample(hard, 11_200L + 900 + 3 * 600))              // the 7th
    }
}
