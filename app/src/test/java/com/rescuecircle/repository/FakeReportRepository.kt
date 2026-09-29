package com.rescuecircle.repository

import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus

/** In-memory [ReportRepository] for tests: no Firestore, same filter meaning via [ReportFilter.matches]. */
class FakeReportRepository(initial: List<Report> = emptyList()) : ReportRepository {
    val stored = initial.toMutableList()
    var failWith: Exception? = null

    override suspend fun getReports(filter: ReportFilter): List<Report> {
        failWith?.let { throw it }
        return stored.filter { filter.matches(it) }.newestFirst()
    }

    override suspend fun markCompleted(report: Report) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = stored[i].copy(status = ReportStatus.COMPLETED)
    }

    override suspend fun delete(report: Report) {
        failWith?.let { throw it }
        stored.removeAll { it.id == report.id && it.isSos == report.isSos }
    }
}
