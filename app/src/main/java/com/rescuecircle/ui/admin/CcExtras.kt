package com.rescuecircle.ui.admin

import com.rescuecircle.model.ReportStatus
import android.content.Context
import android.content.Intent
import com.rescuecircle.model.Report
import com.rescuecircle.repository.FirestoreReportRepository

/**
 * How the Command Center screens hand one report to each other: only its id and kind travel in the Intent,
 * and the receiving screen loads the current document. Shared by every Cc* screen.
 */
object CcExtras {
    const val ID = "report_id"
    const val IS_SOS = "is_sos"

    fun intent(context: Context, screen: Class<*>, report: Report): Intent =
        Intent(context, screen).putExtra(ID, report.id).putExtra(IS_SOS, report.isSos)

    /** The report this screen was opened for, freshly read (null if it is gone). */
    suspend fun load(intent: Intent): Report? {
        val id = intent.getStringExtra(ID) ?: return null
        return FirestoreReportRepository().getReport(id, intent.getBooleanExtra(IS_SOS, false))
    }

    /**
     * Which screen a tapped request opens: the assigned admin verifies it, a verified one is distributed,
     * everything else is the Command Center's request page (details and assign).
     */
    fun screenFor(report: Report, myUid: String?): Class<*> = when {
        report.statusOrPending == ReportStatus.COMPLETED -> CcRequestActivity::class.java   // a closed request is only shown
        report.assignedTo != null && report.assignedTo == myUid && !report.verification.isVerified -> CcVerifyActivity::class.java
        report.verification.isVerified && report.sentTo.isEmpty() -> CcDistributeActivity::class.java
        else -> CcRequestActivity::class.java
    }
}

/** The request listeners of one screen all fire as it opens; it waits this long and loads once. */
internal const val RELOAD_DEBOUNCE_MS = 250L
