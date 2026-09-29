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

    suspend fun markCompleted(report: Report)

    suspend fun delete(report: Report)
}
