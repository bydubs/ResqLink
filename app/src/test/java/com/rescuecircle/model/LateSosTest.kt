package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LateSosTest {
    private val t0 = 10_000_000_000L
    private val lat = 14.5547
    private val lon = 121.0198

    private fun sos(id: String, at: Long, status: String = "pending", source: String? = null, la: Double = lat, lo: Double = lon) =
        Report.fromMap(id, true, buildMap {
            put("userName", "Byron"); put("latitude", la); put("longitude", lo); put("timestamp", at); put("status", status)
            source?.let { put("source", it) }
        })

    @Test fun aCompletedTextCopyReceivedSecondsAfterThePressIsTheTwin() {
        val late = sos("own", t0)
        val copy = sos("copy", t0 + 5_000, "completed", source = "sms_received")
        assertEquals("copy", lateSosTwin(late, listOf(copy))?.id)
    }

    @Test fun aCopyFarAwayIsNotTheTwin() {
        val copy = sos("copy", t0 + 5_000, source = "sms_received", la = lat + 0.002)   // about 220 m
        assertNull(lateSosTwin(sos("own", t0), listOf(copy)))
    }

    @Test fun aCopyReceivedLongAfterOrBeforeThePressIsNotTheTwin() {
        val late = sos("own", t0)
        assertNull(lateSosTwin(late, listOf(sos("a", t0 + 61 * 60_000L, source = "sms_received"))))
        assertNull(lateSosTwin(late, listOf(sos("b", t0 - 2 * 60_000L, source = "sms_received"))))
    }

    @Test fun aSecondSosPairsWithItsOwnTextNotTheFirstOnes() {
        val first = sos("copy1", t0 + 5_000, "completed", source = "sms_received")
        val second = sos("copy2", t0 + 65_000, source = "sms_received")
        val late2 = sos("own2", t0 + 60_000)
        assertEquals("copy2", lateSosTwin(late2, listOf(first, second))?.id)   // so it is not completed with the first
    }

    @Test fun anOrdinaryReportIsNeverACopy() {
        assertNull(lateSosTwin(sos("own", t0), listOf(sos("other", t0 + 5_000, "completed"))))
    }
}
