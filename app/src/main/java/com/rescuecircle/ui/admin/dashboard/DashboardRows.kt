package com.rescuecircle.ui.admin.dashboard

import com.rescuecircle.model.Report
import com.rescuecircle.utils.AgeText

/** What one row of the red SOS list says, worked out from the request. */
class SosRow(val doc: Report, suffix: String, nowMs: Long) {
    val userName: String = doc.userName ?: "Unknown"
    val reason: String = doc.description ?: "SOS"
    /** Null when the sender had no GPS fix: the request then carries 0,0, which is not a place. */
    val lat: Double? = doc.latitude.takeIf { doc.hasLocation }
    val lon: Double? = doc.longitude.takeIf { doc.hasLocation }
    val timestamp: Long = doc.timestamp
    val timeText: String = AgeText.ago(nowMs - timestamp)
    /** "14.5995, 120.9842 · 1.2 km · 4 min", or that there is no location. */
    val coordsText: String =
        if (lat != null && lon != null) " ${"%.4f".format(lat)}, ${"%.4f".format(lon)}$suffix" else " Location unavailable (no GPS fix)"
    /** Pin caption when the row is tapped. */
    val pinTitle: String get() = " SOS: $userName"
}

/** What one row of the "requesting help" list says. */
class IncidentRow(val doc: Report, suffix: String, nowMs: Long) {
    val userName: String = doc.userName?.takeIf { it.isNotBlank() }
        ?: doc.userId?.takeLast(9)
        ?: doc.id.take(9)
    val title: String = " $userName"
    val address: String = doc.address ?: "Location unavailable"
    val department: String = (if (doc.isSos) "SOS" else doc.department ?: "—") + suffix
    val timeText: String = AgeText.short(nowMs - doc.timestamp)
    /** Map pin caption. */
    val pinTitle: String = if (doc.isSos) "SOS: $userName" else doc.typeLabel
}
