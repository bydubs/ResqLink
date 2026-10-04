package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayGuardTest {

    private val min = 60_000L
    private fun guard() = RelayGuard(maxPerSender = 3, maxTotal = 5, windowMs = 10 * min)

    @Test fun firstRelayIsAllowed() {
        assertTrue(guard().tryRelay("+639171234567", "14.5000,121.0000", 0))
    }

    @Test fun sameMessageAgainIsDropped() {
        val g = guard()
        assertTrue(g.tryRelay("a", "14.5000,121.0000", 0))
        assertFalse(g.tryRelay("a", "14.5000,121.0000", 1 * min))
    }

    @Test fun sameSenderMovingIsAllowedUpToTheLimit() {
        val g = guard()
        assertTrue(g.tryRelay("a", "14.5000,121.0000", 0))
        assertTrue(g.tryRelay("a", "14.5010,121.0000", 1 * min))
        assertTrue(g.tryRelay("a", "14.5020,121.0000", 2 * min))
        assertFalse(g.tryRelay("a", "14.5030,121.0000", 3 * min))
    }

    @Test fun anotherSenderIsNotAffectedByOnesLimit() {
        val g = guard()
        repeat(3) { g.tryRelay("spammer", "14.50$it,121.0", it.toLong()) }
        assertFalse(g.tryRelay("spammer", "14.5099,121.0", 10))
        assertTrue(g.tryRelay("someone else", "14.5000,121.0000", 10))
    }

    @Test fun allowedAgainOnceTheWindowHasPassed() {
        val g = guard()
        repeat(3) { assertTrue(g.tryRelay("a", "14.500$it,121.0", it.toLong())) }
        assertFalse(g.tryRelay("a", "14.5099,121.0", 5 * min))
        assertTrue(g.tryRelay("a", "14.5099,121.0", 10 * min + 3))
    }

    @Test fun repeatIsAllowedAgainAfterTheWindow() {
        val g = guard()
        assertTrue(g.tryRelay("a", "14.5000,121.0000", 0))
        assertTrue(g.tryRelay("a", "14.5000,121.0000", 10 * min))
    }

    @Test fun overallCapAppliesAcrossSenders() {
        val g = guard()
        repeat(5) { assertTrue(g.tryRelay("sender$it", "14.5000,121.0000", it.toLong())) }
        assertFalse(g.tryRelay("one more", "14.5000,121.0000", 100))
        assertTrue(g.tryRelay("one more", "14.5000,121.0000", 10 * min + 100))
    }

    @Test fun refusedRelaysDoNotUseUpTheAllowance() {
        val g = guard()
        assertTrue(g.tryRelay("a", "p1", 0))
        repeat(10) { assertFalse(g.tryRelay("a", "p1", 1000L + it)) }   // repeats, all refused
        assertTrue(g.tryRelay("a", "p2", 2000))
        assertTrue(g.tryRelay("a", "p3", 3000))
    }

    @Test fun fingerprintIgnoresTinyGpsJitterBelowTheFourthDecimal() {
        assertEquals(RelayGuard.fingerprint(14.50001, 121.00001), RelayGuard.fingerprint(14.50002, 121.00004))
        assertFalse(RelayGuard.fingerprint(14.5000, 121.0) == RelayGuard.fingerprint(14.5010, 121.0))
    }
}
