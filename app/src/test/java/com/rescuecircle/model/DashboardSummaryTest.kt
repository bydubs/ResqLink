package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardSummaryTest {

    private fun r(id: String, status: String?, isSos: Boolean = false) =
        Report.fromMap(id, isSos, buildMap { status?.let { put("status", it) } })

    @Test fun countersFollowTheDashboardRules() {
        val sos = listOf(r("s1", "pending", true), r("s2", "responding", true), r("s3", "completed", true))
        val reports = listOf(r("a", "pending"), r("b", "immediate"), r("c", "responding"), r("d", "completed"), r("e", null))
        val summary = DashboardSummary.from(sos, reports)
        assertEquals(3, summary.immediate)   // pending SOS + pending report + immediate report
        assertEquals(2, summary.responding)
        assertEquals(2, summary.completed)
        assertEquals(5, summary.activeCount)
    }

    @Test fun sosSortsBeforeReportsAndOnlyActiveOnesAreListed() {
        val sos = listOf(r("s1", "pending", true), r("s2", "completed", true), r("s3", "acknowledged", true))
        val reports = listOf(r("a", "responding"), r("b", "completed"), r("c", null), r("d", "pending"))
        assertEquals(listOf("s1", "a", "d"), DashboardSummary.from(sos, reports).incidents.map { it.id })
    }

    @Test fun incidentListIsCappedAtMax() {
        val sos = (1..6).map { r("s$it", "pending", true) }
        assertEquals(4, DashboardSummary.from(sos, emptyList()).incidents.size)
        assertEquals(2, DashboardSummary.from(sos, emptyList(), maxIncidents = 2).incidents.size)
    }

    @Test fun emptyInputGivesZeroes() {
        val summary = DashboardSummary.from(emptyList(), emptyList())
        assertEquals(0, summary.activeCount)
        assertEquals(emptyList<Report>(), summary.incidents)
    }
}
