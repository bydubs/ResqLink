package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportFilterTest {

    private fun report(
        isSos: Boolean = false,
        type: String? = "fire",
        status: String? = "pending"
    ) = Report.fromMap("id", isSos, buildMap {
        type?.let { put("type", it) }
        status?.let { put("status", it) }
    })

    private fun matching(filter: ReportFilter, vararg reports: Report) =
        reports.filter { filter.matches(it) }

    @Test fun allMatchesEveryReportButNoSos() {
        val r = report(); val sos = report(isSos = true, type = null)
        assertEquals(listOf(r), matching(ReportFilter.ALL, r, sos))
    }

    @Test fun sosMatchesOnlySosRequests() {
        val r = report(); val sos = report(isSos = true, type = null)
        assertEquals(listOf(sos), matching(ReportFilter.SOS, r, sos))
    }

    @Test fun activeMatchesPendingImmediateAndResponding() {
        val pending = report(status = "pending"); val immediate = report(status = "immediate")
        val responding = report(status = "responding"); val done = report(status = "completed")
        val none = report(status = null)
        assertEquals(listOf(pending, immediate, responding),
            matching(ReportFilter.ACTIVE, pending, immediate, responding, done, none))
    }

    @Test fun completedMatchesOnlyCompleted() {
        val done = report(status = "completed"); val pending = report()
        assertEquals(listOf(done), matching(ReportFilter.COMPLETED, done, pending))
    }

    @Test fun fireAndCrimeMatchTheirTypeOnly() {
        val fire = report(type = "fire"); val crime = report(type = "crime"); val flood = report(type = "flood")
        assertEquals(listOf(fire), matching(ReportFilter.FIRE, fire, crime, flood))
        assertEquals(listOf(crime), matching(ReportFilter.CRIME, fire, crime, flood))
    }

    @Test fun typeFiltersIgnoreSosRequests() {
        val sos = report(isSos = true, type = "fire")
        assertEquals(emptyList<Report>(), matching(ReportFilter.FIRE, sos))
    }
}
