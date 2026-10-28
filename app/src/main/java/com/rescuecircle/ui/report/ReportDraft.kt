package com.rescuecircle.ui.report

import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.model.Agency
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.utils.OfflineQueueManager
import com.rescuecircle.utils.SmsHelper

/**
 * What the user has entered so far in the incident report, and the rules that go with
 * it (what is needed, what gets submitted). Plain Kotlin so it can be
 * tested without the screen.
 */
class ReportDraft {
    var type = ""
    var department = ""
    val responders = mutableSetOf<String>()
    var victimName = ""
    var victimContact = ""
    var description = ""
    var photo: String? = null

    var lat = 0.0
    var lon = 0.0
    var locationAcquired = false
    var accuracyM: Float? = null

    /** The agency the user asked for: it sets the incident type, and is the one department sent to. */
    fun pick(agency: Agency) {
        type = (agency.types.firstOrNull() ?: IncidentType.OTHER).raw
        department = agency.code
        responders.clear(); responders.add(agency.code)
    }

    fun setLocation(latitude: Double, longitude: Double, accuracy: Float? = null) {
        lat = latitude; lon = longitude; accuracyM = accuracy; locationAcquired = true
    }

    /** What is still missing before the report can be sent, or null if it can go. */
    fun problem(): String? = if (type.isEmpty()) "Please choose what you need" else null

    /** The location line on the form. */
    fun locationLabel(): String =
        if (locationAcquired) PlaceLabel.ofBundled(lat, lon) ?: "Lat: ${"%.5f".format(lat)}, Lon: ${"%.5f".format(lon)}" else "Acquiring GPS…"

    /**
     * The report to submit. With no fresh GPS fix, [lastKnown] (latitude, longitude) stands in so the
     * report can still be shown on the admin map instead of landing at 0,0. Text is cut to the limits
     * in firestore.rules.
     */
    fun toReport(userId: String, userName: String, lastKnown: Pair<Double, Double>?, nowMs: Long): OfflineQueueManager.OfflineReport {
        val fallback = if (locationAcquired) null else lastKnown
        val reportLat = fallback?.first ?: lat
        val reportLon = fallback?.second ?: lon
        val hasPosition = locationAcquired || fallback != null
        return OfflineQueueManager.OfflineReport(
            userId        = userId,
            userName      = userName.take(100),
            type          = type,
            department    = department.take(100),
            responders    = responders.toList().take(10),
            victimName    = victimName.take(100),
            victimContact = victimContact.take(50),
            description   = description.take(1000),
            latitude      = reportLat,
            longitude     = reportLon,
            accuracy      = accuracyM.takeIf { locationAcquired },   // a last-known fallback has no known accuracy
            address       = if (hasPosition) (PlaceLabel.ofBundled(reportLat, reportLon) ?: SmsHelper.formatCoords(reportLat, reportLon)).take(200) else "Unknown",
            photo         = photo,
            status        = ReportStatus.PENDING.raw,
            timestamp     = nowMs
        )
    }
}
