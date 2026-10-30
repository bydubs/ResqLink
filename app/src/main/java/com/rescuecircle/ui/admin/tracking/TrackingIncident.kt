package com.rescuecircle.ui.admin.tracking

import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.latestOpenPerSender
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.utils.AgeText
import android.util.Log

/** One incident (report or SOS) as the Tracking screen shows it, with its display text worked out. */
data class TrackingIncident(
    val docId: String,
    val userName: String,
    val address: String,
    val type: String,
    val unit: String,
    val victimName: String,
    val victimContact: String,
    val description: String,
    val lat: Double,
    val lon: Double,
    val timestamp: Long,
    val isSos: Boolean = false,
    /** The report this row was built from, for repository calls. */
    val report: Report
) {
    /** The picker's second line, e.g. "SOS · Rizal Ave". */
    val pickerSubtitle: String get() = "$type · $address"

    /** Title of the detail card. */
    val title: String get() = if (isSos) "SOS — $userName" + (if (report.repeats > 1) " ×${report.repeats}" else "") else userName + (if (report.repeats > 1) " ×${report.repeats}" else "")

    /** Short name for the "SELECTED: …" label. */
    fun selectedLabel(): String = "SELECTED: ${userName.uppercase(java.util.Locale.getDefault()).take(20)}"

    /** Map pin caption. */
    val pinTitle: String get() = if (isSos) "SOS: $userName" else "$userName"

    /** Victim, contact, a trimmed description and how long ago, e.g. "Victim: Ana · 0917… · 5m ago". */
    fun metaText(nowMs: Long): String {
        val ago = ageText(nowMs - timestamp)
        return buildString {
            if (victimName.isNotBlank())    append("Victim: $victimName")
            if (victimContact.isNotBlank()) append(" · $victimContact")
            if (description.isNotBlank())   append("\n${description.take(60)}")
            if (isEmpty()) append("$type · $ago") else append(" · $ago")
        }
    }

    companion object {
        fun from(r: Report): TrackingIncident {
            val isSos = r.isSos
            val lat = r.latitude ?: 0.0
            val lon = r.longitude ?: 0.0
            val userName = r.userName?.takeIf { it.isNotBlank() }
                ?: if (isSos) "SOS Alert" else "Unknown User"
            val address = if (lat != 0.0) PlaceLabel.forAddress(r.address, lat, lon)
                else r.address?.takeIf { it.isNotBlank() } ?: "Location unknown"
            return TrackingIncident(
                docId = r.id,
                userName = userName,
                address = address,
                type = if (isSos) "SOS" else r.typeLabel,
                unit = r.respondersLabel("/"),
                victimName = r.victimName ?: "",
                victimContact = r.victimContact ?: "",
                description = r.description ?: "",
                lat = lat, lon = lon,
                timestamp = r.timestamp,
                isSos = isSos,
                report = r
            )
        }

        /** "45s ago", "12m ago", "3h ago". */
        fun ageText(agoMs: Long): String = AgeText.ago(agoMs)
    }
}

/** Ordering and selection rules for the Tracking incident list, free of Android so they can be tested. */
object IncidentList {

    /**
     * SOS first in the data, then reports from the per-status queries (a report matched by two
     * queries appears once), then newest first, capped at [max].
     */
    fun assemble(sos: List<Report>, reports: List<Report>, max: Int): List<TrackingIncident> {
        val list = mutableListOf<TrackingIncident>()
        sos.latestOpenPerSender().forEach { list.add(TrackingIncident.from(it)) }
        reports.latestOpenPerSender().forEach { r -> if (list.none { it.docId == r.id }) list.add(TrackingIncident.from(r)) }
        list.sortByDescending { it.timestamp }
        return list.take(max)
    }

    /** [list] without unattended incidents older than [Report.EXPIRY_MS] (see [Report.isExpired]). */
    fun withoutExpired(list: List<TrackingIncident>, now: Long): List<TrackingIncident> =
        list.filterNot { it.report.isExpired(now) }

    /** [list] with the incident [docId] moved to the front, or null if it isn't in the list. */
    fun movedToFront(list: List<TrackingIncident>, docId: String): List<TrackingIncident>? {
        val idx = list.indexOfFirst { it.docId == docId }
        if (idx < 0) return null
        if (idx == 0) return list
        return listOf(list[idx]) + list.filterIndexed { i, _ -> i != idx }
    }

    /**
     * An incident opened from the dashboard arrives with its coordinates; if the first row has none
     * yet, use them (and show them as its address).
     */
    fun withDashboardCoordinates(list: List<TrackingIncident>, lat: Double, lon: Double): List<TrackingIncident> {
        if (lat == 0.0 || lon == 0.0 || list.isEmpty() || list[0].lat != 0.0) return list
        val first = list[0].copy(lat = lat, lon = lon, address = PlaceLabel.ofBundledOrCoordinates(lat, lon))
        return listOf(first) + list.drop(1)
    }

    /**
     * Which row to select after the list loads, or -1 for none. Nothing is selected on the admin's
     * behalf except: the incident they opened Tracking from (at the front), or the one they had
     * already picked, if it is still listed.
     */
    fun initialSelection(list: List<TrackingIncident>, forcedId: String?, keepDocId: String?): Int = when {
        forcedId != null && list.firstOrNull()?.docId == forcedId -> 0
        keepDocId != null -> list.indexOfFirst { it.docId == keepDocId }
        else -> -1
    }
}

/** Reads the incident list for Tracking from the repository. */
class IncidentLoader(
    private val repository: ReportRepository,
    private val queryLimit: Int = 20,
    private val maxListed: Int = 30,
    /** Read on every load: which reports this admin answers for (the others, in another barangay, are left out). */
    private val visibleNow: () -> (Report) -> Boolean = { { true } },
    private val clock: () -> Long = System::currentTimeMillis
) {
    /**
     * Pending SOS plus active reports, newest first, without unattended ones older than
     * [Report.EXPIRY_MS]. A failing query only drops its own part.
     * [forcedId] (an incident opened from the dashboard) is put first, looked up directly if it
     * isn't in the list — except an incident that is already completed or has expired.
     */
    suspend fun load(forcedId: String?, dashboardLat: Double, dashboardLon: Double): List<TrackingIncident> {
        val visible = visibleNow()
        // 1. SOS first — no orderBy to avoid a composite-index requirement
        val sos = try {
            repository.getPendingSos(limit = queryLimit)
        } catch (e: Exception) {
            Log.w(TAG, "SOS query failed: ${e.message}"); emptyList()
        }

        // 2. Active reports — a separate query per status, again to avoid an index
        val reports = mutableListOf<Report>()
        for (status in ReportStatus.activeStatuses) {
            try {
                reports += repository.getReportsByStatus(status, limit = queryLimit)
            } catch (e: Exception) {
                Log.w(TAG, "Reports[$status] query failed: ${e.message}")
            }
        }

        // Expired ones are dropped before the cap, so they can't crowd live incidents out of the list
        val now = clock()
        var list = IncidentList.assemble(sos.filter(visible).filterNot { it.isExpired(now) }, reports.filter(visible).filterNot { it.isExpired(now) }, maxListed)

        if (forcedId != null) {
            val moved = IncidentList.movedToFront(list, forcedId)
            list = moved ?: run {
                // Not among the loaded incidents: look it up directly (a failure here fails the load)
                val found = repository.findReport(forcedId)?.takeIf { it.status != ReportStatus.COMPLETED && !it.isExpired(now) }
                if (found != null) listOf(TrackingIncident.from(found)) + list else list
            }
        }
        return IncidentList.withDashboardCoordinates(list, dashboardLat, dashboardLon)
    }

    private companion object { const val TAG = "AdminTracking" }
}
