package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandCenterSummaryTest {
    private fun req(id: String, user: String, status: String = "pending", t: Long = 1_000, sos: Boolean = true, routed: Boolean = false) =
        Report.fromMap(id, sos, buildMap {
            put("userId", user); put("status", status); put("timestamp", t)
            if (routed) put("sentTo", listOf("San Pedro"))
        })

    @Test fun oneSenderWithManyOpenRequestsCountsOnceAndKeepsTheNewest() {
        val s = CommandCenterSummary(listOf(req("a", "u1", t = 1_000), req("b", "u1", t = 2_000), req("c", "u2")), emptyList(), 0)
        assertEquals(2, s.urgent)
        assertEquals(listOf("b", "c").toSet(), s.openList(true).map { it.id }.toSet())
    }

    @Test fun tilesCountOnlyToday() {
        val s = CommandCenterSummary(listOf(req("old", "u1", t = 500), req("new", "u2", t = 5_000)), emptyList(), startOfToday = 1_000)
        assertEquals(1, s.urgent); assertEquals(1, s.active)
    }

    @Test fun assignedAndClosedAreCountedApart() {
        val s = CommandCenterSummary(listOf(req("a", "u1", routed = true), req("b", "u2", status = "completed"), req("c", "u3")), emptyList(), 0)
        assertEquals(2, s.active); assertEquals(1, s.assigned); assertEquals(1, s.closed)
    }

    @Test fun theListShowsWaitingRequestsFirstAndTheHeadingSaysWhatIsInIt() {
        val s = CommandCenterSummary(listOf(req("sent", "u1", t = 9_000, routed = true), req("wait", "u2", t = 1_000)), emptyList(), 0)
        assertEquals(listOf("wait", "sent"), s.openList(true).map { it.id })
        assertEquals("2 open requests · 1 unassigned", s.heading(true))
        assertEquals("0 unassigned requests", s.heading(false))
    }

    @Test fun theBellDotFollowsUnassignedRequestsOfEitherKind() {
        assertFalse(CommandCenterSummary(listOf(req("a", "u1", routed = true)), emptyList(), 0).hasUnassigned)
        assertTrue(CommandCenterSummary(emptyList(), listOf(req("r", "u1", sos = false)), 0).hasUnassigned)
    }
}
