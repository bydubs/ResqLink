package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SosRateLimiterTest {

    @Test fun allowsUpToLimitThenBlocksAutomaticSos() {
        val limiter = SosRateLimiter(limit = 5, cooldownMs = 600_000L)
        repeat(5) { assertTrue(limiter.tryAcquire(now = 1_000L + it, manual = false)) }
        assertEquals("(5/5)", limiter.countLabel())
        assertFalse(limiter.tryAcquire(now = 2_000L, manual = false))
    }

    @Test fun manualSosIsNeverBlockedAndDoesNotUseTheLimit() {
        val limiter = SosRateLimiter(limit = 5, cooldownMs = 600_000L)
        repeat(5) { limiter.tryAcquire(now = 1_000L, manual = false) }
        assertTrue(limiter.tryAcquire(now = 2_000L, manual = true))
        assertTrue(limiter.tryAcquire(now = 3_000L, manual = true))
        assertEquals(5, limiter.autoCount)
    }

    @Test fun resetsAfterCooldownFromFirstAutomaticSos() {
        val limiter = SosRateLimiter(limit = 2, cooldownMs = 10_000L)
        assertTrue(limiter.tryAcquire(now = 0L, manual = false))
        assertTrue(limiter.tryAcquire(now = 5_000L, manual = false))
        assertFalse(limiter.tryAcquire(now = 9_999L, manual = false))
        assertTrue(limiter.tryAcquire(now = 10_000L, manual = false))
        assertEquals("(1/2)", limiter.countLabel())
    }
}
