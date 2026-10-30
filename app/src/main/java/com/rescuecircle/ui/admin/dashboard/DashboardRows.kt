package com.rescuecircle.ui.admin.dashboard

import com.rescuecircle.model.Agency
import com.rescuecircle.model.Report
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.AgeText

/** What one row of the red SOS list says, worked out from the request. */
class SosRow(val doc: Report, suffix: String, nowMs: Long) {
    val userName: String = doc.userName ?: "Unknown"
    val reason: String = (doc.description ?: "SOS") + if (doc.repeats > 1) " ×${doc.repeats}" else ""
    /** Null when the sender had no GPS fix: the request then carries 0,0, which is not a place. */
    val lat: Double? = doc.latitude.takeIf { doc.hasLocation }
    val lon: Double? = doc.longitude.takeIf { doc.hasLocation }
    val timestamp: Long = doc.timestamp
    val timeText: String = AgeText.ago(nowMs - timestamp)
    /** "Lawton Avenue, Taguig · 1.2 km · 4 min" (coordinates where the map has no road), or that there is no location. */
    val coordsText: String =
        if (lat != null && lon != null) " ${PlaceLabel.ofBundledOrCoordinates(lat, lon)}$suffix" else " Location unavailable (no GPS fix)"
    /** Pin caption when the row is tapped. */
    val pinTitle: String get() = " SOS: $userName"
}

/** What one row of the "requesting help" list says. */
class IncidentRow(val doc: Report, suffix: String, nowMs: Long) {
    val userName: String = doc.userName?.takeIf { it.isNotBlank() }
        ?: doc.userId?.takeLast(9)
        ?: doc.id.take(9)
    val address: String = PlaceLabel.forAddress(doc.address, doc.latitude.takeIf { doc.hasLocation }, doc.longitude.takeIf { doc.hasLocation })
    /** The owning agency's tag ("BFP", "SOS", "—"). */
    val agency: String = if (doc.isSos) "SOS" else Agency.codeOf(doc.department)
    /** What it is: "Fire · Ana", or "SOS · Ana". */
    val heading: String = (if (doc.isSos) "SOS" else doc.typeLabel) + " · " + userName + if (doc.repeats > 1) " ×${doc.repeats}" else ""
    /** The address, then " · 1.2 km · 4 min" when the responder's position is known. */
    val where: String = address + suffix
    val timeText: String = AgeText.short(nowMs - doc.timestamp)
    /** Map pin caption. */
    val pinTitle: String = if (doc.isSos) "SOS: $userName" else doc.typeLabel
}
