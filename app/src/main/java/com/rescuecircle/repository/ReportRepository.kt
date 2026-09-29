package com.rescuecircle.repository

import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter

/**
 * Where the admin screens get reports from and change them. Screens depend on this interface,
 * not on Firestore, so query details live in one place and tests can substitute a fake.
 */
interface ReportRepository {
    /** Reports matching [filter], newest first. Throws if the data source can't be reached. */
    suspend fun getReports(filter: ReportFilter): List<Report>

    /** Every incident report, newest first (used for the dashboard counters). */
    suspend fun getAllReports(): List<Report>

    /** Every SOS request, newest first. */
    suspend fun getAllSos(): List<Report>

    /**
     * Live list of SOS requests still `pending`, newest first: [onChange] runs now and after
     * every change until the returned [Subscription] is cancelled.
     */
    fun observePendingSos(onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription

    /** The (latitude, longitude) breadcrumb [userId] has left since [sinceTimestamp], oldest first. */
    suspend fun getLocationTrack(userId: String, sinceTimestamp: Long): List<Pair<Double, Double>>

    suspend fun markCompleted(report: Report)

    suspend fun delete(report: Report)
}
