package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ResponderOrderTest {

    private fun report(id: String, lat: Double?, ts: Long = 1, status: String = "pending") =
        Report.fromMap(id, false, buildMap {
            put("status", status); put("timestamp", ts)
            lat?.let { put("latitude", it); put("longitude", 121.0) }
        })

    private fun order(list: List<Report>, pinned: String? = null) =
        ResponderOrder.nearestFirst(list, 14.50, 121.0, pinned) { it }.map { it.id }

    @Test fun nearestOpenIncidentComesFirst() {
        val list = listOf(report("far", 14.60), report("near", 14.51), report("mid", 14.55))
        assertEquals(listOf("near", "mid", "far"), order(list))
    }

    @Test fun incidentsWithoutALocationGoLastAmongTheOpenOnes() {
        val list = listOf(report("none", null), report("far", 14.60), report("near", 14.51))
        assertEquals(listOf("near", "far", "none"), order(list))
    }

    @Test fun tiesKeepTheNewestFirst() {
        val list = listOf(report("old", 14.51, ts = 1), report("new", 14.51, ts = 9))
        assertEquals(listOf("new", "old"), order(list))
    }

    @Test fun finishedIncidentsStayBelowInTheirOriginalOrder() {
        val list = listOf(
            report("done1", 14.501, status = "completed"), report("far", 14.60),
            report("done2", 14.502, status = "acknowledged"), report("near", 14.51)
        )
        assertEquals(listOf("near", "far", "done1", "done2"), order(list))
    }

    @Test fun respondingCountsAsOpen() {
        val list = listOf(report("far", 14.60), report("busy", 14.51, status = "responding"))
        assertEquals(listOf("busy", "far"), order(list))
    }

    @Test fun aPinnedIncidentStaysFirst() {
        val list = listOf(report("near", 14.51), report("far", 14.60), report("mid", 14.55))
        assertEquals(listOf("far", "near", "mid"), order(list, pinned = "far"))
    }

    @Test fun aPinnedIdThatIsNotThereOrIsFinishedChangesNothing() {
        val list = listOf(report("far", 14.60), report("near", 14.51), report("done", 14.50, status = "completed"))
        assertEquals(listOf("near", "far", "done"), order(list, pinned = "missing"))
        assertEquals(listOf("near", "far", "done"), order(list, pinned = "done"))
    }

    @Test fun anEmptyListStaysEmpty() {
        assertEquals(emptyList<String>(), order(emptyList()))
    }
}
