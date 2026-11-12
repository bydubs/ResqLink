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

    private fun copyWith(status: String, name: String? = null, la: Double? = null) = Report.fromMap("c", true, buildMap {
        put("userName", "Byron"); put("latitude", lat); put("longitude", lon); put("timestamp", t0); put("status", status); put("source", "sms_received")
        name?.let { put("responderName", it) }; la?.let { put("responderLat", it); put("responderLon", lon) }
    })

    @Test fun aFinishedCopyGivesItsStatusAndARespondingOneGivesTheResponder() {
        assertEquals(mapOf("status" to "completed"), lateSosCatchUp(copyWith("completed")))
        assertEquals(mapOf("status" to "responding", "responderName" to "Rina", "responderLat" to 14.55, "responderLon" to lon),
            lateSosCatchUp(copyWith("responding", "Rina", 14.55)))
        assertEquals(mapOf("status" to "responding", "responderName" to "Responder"), lateSosCatchUp(copyWith("responding")))
    }

    @Test fun aCopyStillWaitingGivesNothing() {
        assertNull(lateSosCatchUp(copyWith("pending")))
    }

    // ── Listed once ─────────────────────────────────────────────────────────

    private fun row(id: String, at: Long, userId: String, source: String? = null, status: String = "pending") =
        Report.fromMap(id, true, buildMap {
            put("userId", userId); put("userName", "Byron"); put("latitude", lat); put("longitude", lon)
            put("timestamp", at); put("status", status); source?.let { put("source", it) }
        })

    @Test fun anOfflineSosIsListedOnceAsItsCopy() {
        val rows = listOf(row("own", t0, "uid1"), row("copy", t0 + 5_000, "+639498444257", "sms_received")).latestOpenPerSender()
        assertEquals(listOf("copy"), rows.map { it.id })
    }

    @Test fun anOriginalWhoseCopyIsNotListedStays() {
        assertEquals(listOf("own"), listOf(row("own", t0, "uid1")).latestOpenPerSender().map { it.id })
    }

    @Test fun twoOfflineSosPressedCloseTogetherAreListedAsTheirTwoCopies() {
        val rows = listOf(
            row("own1", t0, "uid1"), row("copy1", t0 + 5_000, "+639498444257", "sms_received"),
            row("own2", t0 + 60_000, "uid1"), row("copy2", t0 + 65_000, "+639498444257", "sms_received")
        ).latestOpenPerSender()
        assertEquals(listOf("copy2"), rows.map { it.id })   // the same phone: the sender rule keeps its newest open one
    }

    @Test fun aLaterSosFromTheSamePlaceIsNotHiddenByAnEarlierCopy() {
        val rows = listOf(row("copy", t0, "+639498444257", "sms_received", "completed"), row("own", t0 + 10 * 60_000, "uid1")).latestOpenPerSender()
        assertEquals(setOf("copy", "own"), rows.map { it.id }.toSet())   // pressed 10 minutes after the text: a new SOS
    }

    @Test fun anOrdinaryReportIsNeverACopy() {
        assertNull(lateSosTwin(sos("own", t0), listOf(sos("other", t0 + 5_000, "completed"))))
    }

    @Test fun aRespondingOriginalIsFinishedWhenItsCopyIsCompletedLater() {
        val responding = sos("own", t0, "responding")
        assertEquals(mapOf("status" to "completed"), lateSosUpdate(responding, copyWith("completed")))
    }

    @Test fun aRespondingOriginalIsNotRewrittenWhileItsCopyIsStillResponding() {
        assertNull(lateSosUpdate(sos("own", t0, "responding"), copyWith("responding", name = "Byron")))
        assertEquals("responding", lateSosUpdate(sos("own", t0), copyWith("responding", name = "Byron"))!!["status"])   // a pending one does take it
    }

    @Test fun aBlankResponderNameBecomesResponder() {
        assertEquals("Responder", lateSosCatchUp(copyWith("responding", name = ""))!!["responderName"])
    }
}
