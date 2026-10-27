package com.rescuecircle.repository

import com.rescuecircle.model.LiveLocation
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.Verification

/** In-memory [ReportRepository] for tests: no Firestore, same filter meaning via [ReportFilter.matches]. */
class FakeReportRepository(initial: List<Report> = emptyList()) : ReportRepository {
    val stored = initial.toMutableList()
    var failWith: Exception? = null
    val tracks = mutableMapOf<String, List<Pair<Double, Double>>>()
    val liveLocations = mutableMapOf<String, LiveLocation>()
    /** Responder recorded by [markResponding], keyed by report id. */
    val responderNames = mutableMapOf<String, String>()
    private val liveSubscribers = mutableListOf<Pair<String, (LiveLocation) -> Unit>>()
    private val userSosSubscribers = mutableListOf<Pair<(List<Report>) -> Unit, () -> List<Report>>>()
    private val subscribers = mutableListOf<(List<Report>) -> Unit>()

    override suspend fun getReports(filter: ReportFilter): List<Report> {
        failWith?.let { throw it }
        return stored.filter { filter.matches(it) }.newestFirst()
    }

    override suspend fun getAllReports(): List<Report> {
        failWith?.let { throw it }
        return stored.filter { !it.isSos }.newestFirst()
    }

    override suspend fun getActiveReports(): List<Report> = getAllReports().filter { it.status?.isActive == true }

    override suspend fun getActiveSos(): List<Report> = getAllSos().filter { it.status?.isActive == true }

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

    private val reportSubscribers = mutableListOf<(List<Report>) -> Unit>()

    private fun activeReports() =
        stored.filter { !it.isSos && it.status?.isActive == true }.newestFirst()

    override fun observeActiveReports(onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription {
        failWith?.let { onError(it); return Subscription {} }
        reportSubscribers += onChange
        onChange(activeReports())
        return Subscription { reportSubscribers -= onChange }
    }

    /** Test helper: files a report and notifies watchers, like a user submitting one. */
    fun addReport(report: Report) {
        stored += report
        reportSubscribers.toList().forEach { it(activeReports()) }
    }

    override suspend fun getPendingSos(limit: Int): List<Report> {
        failWith?.let { throw it }
        return pendingSos().take(limit)
    }

    override suspend fun getReportsByStatus(status: ReportStatus, limit: Int): List<Report> {
        failWith?.let { throw it }
        return stored.filter { !it.isSos && it.status == status }.take(limit)
    }

    override suspend fun getReport(id: String, isSos: Boolean): Report? {
        failWith?.let { throw it }
        return stored.firstOrNull { it.id == id && it.isSos == isSos }
    }

    override suspend fun findReport(id: String): Report? =
        getReport(id, isSos = false) ?: getReport(id, isSos = true)

    override fun observeLiveLocation(
        userId: String, onError: (Exception) -> Unit, onChange: (LiveLocation) -> Unit
    ): Subscription {
        failWith?.let { onError(it); return Subscription {} }
        val entry = userId to onChange
        liveSubscribers += entry
        liveLocations[userId]?.let(onChange)
        return Subscription { liveSubscribers -= entry }
    }

    /** Test helper: pushes a new position to everyone watching [userId]. */
    fun emitLiveLocation(userId: String, location: LiveLocation) {
        liveLocations[userId] = location
        liveSubscribers.filter { it.first == userId }.forEach { it.second(location) }
    }

    override suspend fun markResponding(report: Report, responderName: String, responderLat: Double, responderLon: Double) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = stored[i].copy(status = ReportStatus.RESPONDING)
        responderNames[report.id] = responderName
        notifySubscribers()
    }

    /** Last responder position written by [updateResponderPosition], keyed by report id. */
    val responderPositions = mutableMapOf<String, Pair<Double, Double>>()

    override suspend fun updateResponderPosition(report: Report, lat: Double, lon: Double) {
        failWith?.let { throw it }
        responderPositions[report.id] = lat to lon
    }

    override fun observeUserSos(userId: String, onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription {
        failWith?.let { onError(it); return Subscription {} }
        val mine = { stored.filter { it.isSos && it.userId == userId } }
        userSosSubscribers += onChange to mine
        onChange(mine())
        return Subscription { userSosSubscribers.removeAll { it.first === onChange } }
    }

    val relayedSos = mutableListOf<RelayedSos>()

    override suspend fun saveRelayedSos(sos: RelayedSos) {
        failWith?.let { throw it }
        relayedSos += sos
    }

    override suspend fun relayedSosExists(userId: String, timestamp: Long): Boolean {
        failWith?.let { throw it }
        return relayedSos.any { it.userId == userId && it.timestamp == timestamp }
    }

    val phones = mutableMapOf<String, String>()

    override suspend fun setVerification(report: Report, verification: Verification, note: String?, adminUid: String) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = stored[i].copy(
            verification = verification, verificationNote = note?.trim()?.takeIf { it.isNotEmpty() },
            verifiedBy = adminUid, verifiedAt = 1L
        )
        notifySubscribers()
    }

    private fun change(report: Report, f: (Report) -> Report) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = f(stored[i])
        notifySubscribers()
    }

    override suspend fun assignTo(report: Report, adminUid: String?, adminName: String?) = change(report) { it.copy(assignedTo = adminUid, assignedName = adminName) }
    override suspend fun sendTo(report: Report, barangays: List<String>) = change(report) { it.copy(sentTo = barangays) }
    override suspend fun setLabel(report: Report, label: String?) = change(report) { it.copy(label = label) }

    override suspend fun setBarangay(report: Report, barangay: String?) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = stored[i].copy(barangay = barangay)
        notifySubscribers()
    }

    override suspend fun getUserPhone(userId: String): String? {
        failWith?.let { throw it }
        return phones[userId]
    }

    override suspend fun markCompleted(report: Report) {
        failWith?.let { throw it }
        val i = stored.indexOfFirst { it.id == report.id && it.isSos == report.isSos }
        if (i >= 0) stored[i] = stored[i].copy(status = ReportStatus.COMPLETED)
        responderNames.remove(report.id)
        notifySubscribers()
    }

    override suspend fun delete(report: Report) {
        failWith?.let { throw it }
        stored.removeAll { it.id == report.id && it.isSos == report.isSos }
        notifySubscribers()
    }

    private fun pendingSos() = stored.filter { it.isSos && it.status == ReportStatus.PENDING }.newestFirst()
    private fun notifySubscribers() {
        subscribers.toList().forEach { it(pendingSos()) }
        userSosSubscribers.toList().forEach { (callback, current) -> callback(current()) }
        reportSubscribers.toList().forEach { it(activeReports()) }
    }
}
