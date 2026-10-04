package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class RetryBackoffTest {

    @Test fun startsAtTheBaseThenDoubles() {
        val b = RetryBackoff(baseMs = 5_000, maxMs = 300_000)
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L), List(4) { b.nextDelayMs() })
    }

    @Test fun neverExceedsTheCap() {
        val b = RetryBackoff(baseMs = 5_000, maxMs = 60_000)
        val delays = List(10) { b.nextDelayMs() }
        assertEquals(60_000L, delays.max())
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), delays.take(6))
    }

    @Test fun aSuccessStartsAgainFromTheBase() {
        val b = RetryBackoff()
        repeat(5) { b.nextDelayMs() }
        b.reset()
        assertEquals(5_000L, b.nextDelayMs())
    }

    @Test fun defaultsRetryQuicklyThenSettleAtFiveMinutes() {
        val b = RetryBackoff()
        assertEquals(5_000L, b.nextDelayMs())
        repeat(20) { b.nextDelayMs() }
        assertEquals(300_000L, b.nextDelayMs())
    }
}
