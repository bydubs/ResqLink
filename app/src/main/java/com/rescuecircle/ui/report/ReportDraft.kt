package com.rescuecircle.ui.report

import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.utils.OfflineQueueManager
import com.rescuecircle.utils.SmsHelper

/**
 * What the user has entered so far in the four-step incident report, and the rules that go with
 * it (what each step needs, what the review shows, what gets submitted). Plain Kotlin so it can be
 * tested without the screen.
 */
class ReportDraft {
    var type = ""
    var department = ""
    val responders = mutableSetOf<String>()
    var victimName = ""
    var victimContact = ""
    var description = ""

    var lat = 0.0
    var lon = 0.0
    var locationAcquired = false
    var accuracyM: Float? = null

    /** Ticks or unticks a department; [department] follows the first one still ticked. */
    fun setResponder(value: String, checked: Boolean) {
        if (checked) responders.add(value) else responders.remove(value)
        if (responders.isNotEmpty()) department = responders.first()
    }

    fun setLocation(latitude: Double, longitude: Double, accuracy: Float? = null) {
        lat = latitude; lon = longitude; accuracyM = accuracy; locationAcquired = true
    }

    /** What step [step] still needs before the user can go on, or null if it is complete. */
    fun problemWithStep(step: Int): String? = when {
        step == 1 && type.isEmpty() -> "Please select an incident type"
        step == 2 && responders.isEmpty() -> "Please select at least one department"
        step == 3 && description.isEmpty() -> "Please provide a description"
        else -> null
    }

    /** The location line on the details step. */
    fun locationLabel(): String =
        if (locationAcquired) PlaceLabel.ofBundled(lat, lon) ?: "Lat: ${"%.5f".format(lat)}, Lon: ${"%.5f".format(lon)}" else "Acquiring GPS…"

    /** Label/value pairs for the review step; [dateText] is the time shown. */
    fun summaryRows(dateText: String): List<Pair<String, String>> = listOf(
        "Type"        to IncidentType.displayNameOf(type),
        "Responders"  to responders.joinToString(", ").ifEmpty { "—" },
        "Victim"      to victimName.ifEmpty { "—" },
        "Contact"     to victimContact.ifEmpty { "—" },
        "Description" to description.ifEmpty { "—" },
        "Location"    to if (locationAcquired) PlaceLabel.ofBundled(lat, lon) ?: "${"%.5f".format(lat)}, ${"%.5f".format(lon)}" else "Unknown",
        "Time"        to dateText
    )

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
            status        = ReportStatus.PENDING.raw,
            timestamp     = nowMs
        )
    }
}
