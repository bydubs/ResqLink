package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SosStatusTest {

    private fun sos(status: String?, ts: Long, extra: Map<String, Any?> = emptyMap()) =
        Report.fromMap("s$ts", true, buildMap {
            status?.let { put("status", it) }
            put("timestamp", ts)
            putAll(extra)
        })

    @Test fun noRequestsMeansAllClear() {
        assertEquals(SosStatus.AllClear, SosStatus.from(emptyList()))
    }

    @Test fun onlyCompletedRequestsMeansAllClear() {
        assertEquals(SosStatus.AllClear, SosStatus.from(listOf(sos("completed", 1), sos("completed", 2))))
    }

    @Test fun pendingRequestMeansPending() {
        assertEquals(SosStatus.Pending, SosStatus.from(listOf(sos("completed", 1), sos("pending", 2))))
    }

    @Test fun respondingCarriesTheResponderAndPosition() {
        val status = SosStatus.from(listOf(sos("responding", 5,
            mapOf("responderName" to "BFP", "responderLat" to 14.5, "responderLon" to 121.0))))
        val responding = status as SosStatus.Responding
        assertEquals("BFP", responding.responderName)
        assertTrue(responding.hasPosition)
    }

    @Test fun respondingWithoutNameOrPositionUsesDefaults() {
        val responding = SosStatus.from(listOf(sos("responding", 5))) as SosStatus.Responding
        assertEquals("Responder", responding.responderName)
        assertEquals(false, responding.hasPosition)
    }

    @Test fun theMostRecentOpenRequestWinsUnlessAResponderIsAlreadyOnTheWay() {
        assertEquals(SosStatus.Pending, SosStatus.from(listOf(sos("pending", 1), sos("pending", 9))))
        // A newer repeat still waiting must not hide the responder already coming for the sender
        assertEquals(SosStatus.Responding("Responder", null, null), SosStatus.from(listOf(sos("responding", 1), sos("pending", 9))))
    }

    @Test fun acknowledgedOrUnknownStatusIsAllClear() {
        assertEquals(SosStatus.AllClear, SosStatus.from(listOf(sos("acknowledged", 3))))
        assertEquals(SosStatus.AllClear, SosStatus.from(listOf(sos(null, 3))))
    }

    @Test fun anUnansweredRequestOlderThanTheExpiryDoesNotKeepItRed() {
        val now = 10 * Report.EXPIRY_MS
        assertEquals(SosStatus.AllClear, SosStatus.from(listOf(sos("pending", now - Report.EXPIRY_MS - 1)), now))
        assertEquals(SosStatus.Pending, SosStatus.from(listOf(sos("pending", now - Report.EXPIRY_MS + 60_000L)), now))
    }

    @Test fun aBlankResponderNameShowsAsResponder() {
        val r = SosStatus.from(listOf(sos("responding", 5, mapOf("responderName" to "")))) as SosStatus.Responding
        assertEquals("Responder", r.responderName)
    }

    @Test fun aRespondingRequestNeverExpires() {
        val now = 10 * Report.EXPIRY_MS
        assertTrue(SosStatus.from(listOf(sos("responding", 5)), now) is SosStatus.Responding)
    }
}
