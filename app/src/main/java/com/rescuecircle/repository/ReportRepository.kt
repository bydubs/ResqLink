package com.rescuecircle.repository

import com.rescuecircle.model.LiveLocation
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.Verification

/**
 * Where the admin screens get reports from and change them. Screens depend on this interface,
 * not on Firestore, so query details live in one place and tests can substitute a fake.
 */
/** Respond was asked for a request someone has already completed; nothing was written. */
class RequestAlreadyCompleted : Exception("This request is already completed")

interface ReportRepository {
    /** Reports matching [filter], newest first. Throws if the data source can't be reached. */
    suspend fun getReports(filter: ReportFilter): List<Report>

    /** Every incident report, newest first (used for the dashboard counters). */
    suspend fun getAllReports(): List<Report>

    /** Every SOS request, newest first. */
    suspend fun getAllSos(): List<Report>

    /** Incident reports still active (see [ReportStatus.activeStatuses]), newest first. */
    suspend fun getActiveReports(): List<Report>

    /** SOS requests still active (pending or responding), newest first. */
    suspend fun getActiveSos(): List<Report>

    /**
     * Live list of SOS requests still `pending`, newest first: [onChange] runs now and after
     * every change until the returned [Subscription] is cancelled.
     */
    fun observePendingSos(onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription

    /** Like [observePendingSos] but also while `responding`, so a completion from either state is seen at once. */
    fun observeActiveSos(onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription =
        observePendingSos(onError, onChange)

    /**
     * Live list of incident reports that are still active (pending, immediate or responding):
     * [onChange] runs now and whenever a report is filed, taken, or completed, until the returned
     * [Subscription] is cancelled. Newest first.
     */
    fun observeActiveReports(onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription

    /** The (latitude, longitude) breadcrumb [userId] has left since [sinceTimestamp], oldest first. */
    suspend fun getLocationTrack(userId: String, sinceTimestamp: Long): List<Pair<Double, Double>>

    /** Up to [limit] SOS requests still `pending`, in no particular order. */
    suspend fun getPendingSos(limit: Int): List<Report>

    /** Up to [limit] incident reports with exactly [status], in no particular order. */
    suspend fun getReportsByStatus(status: ReportStatus, limit: Int): List<Report>

    /** One report or SOS by id from the collection [isSos] names, or null if it doesn't exist. */
    suspend fun getReport(id: String, isSos: Boolean): Report?

    /** Looks [id] up among reports first, then SOS requests; null if it's in neither. */
    suspend fun findReport(id: String): Report?

    /**
     * Live position of [userId] from `live_locations`: [onChange] runs whenever a usable
     * position arrives. Snapshots without a latitude/longitude are skipped.
     */
    fun observeLiveLocation(
        userId: String,
        onError: (Exception) -> Unit,
        onChange: (LiveLocation) -> Unit
    ): Subscription

    /** Marks [report] as being responded to, recording who is coming and where they are. */
    suspend fun markResponding(report: Report, responderName: String, responderLat: Double, responderLon: Double)

    /** Live position update from the responder so the reporter's app shows real movement. */
    suspend fun updateResponderPosition(report: Report, lat: Double, lon: Double)

    /**
     * Live list of every SOS request [userId] has made (any status): [onChange] runs now and
     * after every change until the returned [Subscription] is cancelled.
     */
    fun observeUserSos(userId: String, onError: (Exception) -> Unit, onChange: (List<Report>) -> Unit): Subscription

    /** Saves an SOS that arrived by SMS or link from someone else (see [RelayedSos]). */
    suspend fun saveRelayedSos(sos: RelayedSos)

    /** Whether an SOS from [userId] with exactly this [timestamp] is already saved. */
    suspend fun relayedSosExists(userId: String, timestamp: Long): Boolean

    /**
     * Records the result of calling the reporter back: [verification], an optional [note], who
     * ([adminUid]) and when. Does not change the report's status.
     */
    suspend fun setVerification(report: Report, verification: Verification, note: String?, adminUid: String)

    /**
     * Sets the barangay an admin confirmed for [report] (GPS can drift across a border), or
     * clears it when [barangay] is null so the GPS position decides again.
     */
    suspend fun setBarangay(report: Report, barangay: String?)

    /** The Command Center hands [report] to barangay admin [adminUid] ([adminName]) to verify; null clears it. */
    suspend fun assignTo(report: Report, adminUid: String?, adminName: String?)

    /** The Command Center sends [report] to these barangays for response ([barangays] may be empty). */
    suspend fun sendTo(report: Report, barangays: List<String>)

    /** The agency the verifier labels [report] for ([label] is an agency department name), or null to clear it. */
    suspend fun setLabel(report: Report, label: String?)

    /** The phone number on [userId]'s profile, or null when there is none (e.g. a relayed SOS). */
    suspend fun getUserPhone(userId: String): String?

    /** Marks [report] completed and clears the responder name/position fields. */
    suspend fun markCompleted(report: Report)

    suspend fun delete(report: Report)
}
