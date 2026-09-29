package com.rescuecircle.repository

import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus

/** In-memory [ReportRepository] for tests: no Firestore, same filter meaning via [ReportFilter.matches]. */
class FakeReportRepository(initial: List<Report> = emptyList()) : ReportRepository {
    val stored = initial.toMutableList()
    var failWith: Exception? = null
    val tracks = mutableMapOf<String, List<Pair<Double, Double>>>()
    private val subscribers = mutableListOf<(List<Report>) -> Unit>()

    override suspend fun getReports(filter: ReportFilter): List<Report> {
        failWith?.let { throw it }
        return stored.filter { filter.matches(it) }.newestFirst()
    }

    override suspend fun getAllReports(): List<Report> {
        failWith?.let { throw it }
        return stored.filter { !it.isSos }.newestFirst()
    }

    override suspend fun getAllSos(): List<Report> {
        failWith?.let { throw it }
        return stored.filter { it.isSos }.newestFirst()
    }

    override fun observePendingSos(onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription {
        failWith?.let { onError(it); return Subscription {} }
        subscribers += onChange
        onChange(pendingSos())
        return Subscription { subscribers -= onChange }
    }

    override suspend fun getLocationTrack(userId: String, sinceTimestamp: Long): List<Pair<Double, Double>> {
        failWith?.let { throw it }
        return tracks[userId] ?: emptyList()
    }

    override suspend fun markCompleted(report: Report) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = stored[i].copy(status = ReportStatus.COMPLETED)
        notifySubscribers()
    }

    override suspend fun delete(report: Report) {
        failWith?.let { throw it }
        stored.removeAll { it.id == report.id && it.isSos == report.isSos }
        notifySubscribers()
    }

    private fun pendingSos() = stored.filter { it.isSos && it.status == ReportStatus.PENDING }.newestFirst()
    private fun notifySubscribers() = subscribers.toList().forEach { it(pendingSos()) }
}
