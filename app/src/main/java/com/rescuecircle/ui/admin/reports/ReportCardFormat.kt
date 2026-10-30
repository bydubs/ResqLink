package com.rescuecircle.ui.admin.reports

import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.model.Agency
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportStatus

/** What one row of the Reports list shows. Colours are ARGB ints. */
data class CardText(
    val title: String,
    val subtitle: String,
    val description: String,
    val department: String,
    val badge: String,
    val badgeColor: Int
)

/** What the floating details card shows for one report (see [ReportCardFormat.detailCard]). */
data class DetailCard(
    val heading: String,
    val title: String,
    val victim: String,
    val agency: String,
    val reported: String,
    val elapsed: String,
    val status: String,
    val verified: String,
    val place: String,
    val gps: String,
    val description: String
)

/** The wording of the Reports screen, free of Android views so it can be tested. */
object ReportCardFormat {
    const val GREEN = 0xFF4CAF50.toInt()
    const val RED = 0xFFFF3B30.toInt()
    const val ORANGE = 0xFFFF9800.toInt()
    const val CORAL = 0xFFEE5533.toInt()
    const val GREY = 0xFF888888.toInt()

    /** Where the report is from: its barangay if one was set, otherwise the place its position falls in (the Command Center shows this when nobody gave a name). */
    fun whereFrom(r: Report): String =
        r.barangay?.let { "Brgy. $it" } ?: PlaceLabel.forAddress(r.address, r.latitude.takeIf { r.hasLocation }, r.longitude.takeIf { r.hasLocation })

    /** "User #abc123" for a report whose reporter left no name. */
    private fun reporterName(r: Report): String =
        r.userName?.takeIf { it.isNotBlank() } ?: "User #${(r.userId ?: r.id).takeLast(6)}"

    /** " · Confirmed real" once an admin has called the reporter, otherwise nothing. */
    private fun verifiedSuffix(r: Report): String =
        if (r.verification.isVerified) " · ${r.verification.displayName}" else ""

    /** "Verified: …" line for the details dialog, with the admin's note when there is one. */

    /** The list row for [r]; [dateText] is its short date and [adminDepartment] the signed-in admin's unit. */
    fun card(r: Report, dateText: String, adminDepartment: String): CardText {
        if (r.isSos) {
            val (badge, color) = if (r.statusOrPending.isResolved) "Resolved" to GREEN else "SOS" to RED
            return CardText(
                title = "SOS: ${r.userName ?: "Unknown"}",
                subtitle = (if (r.hasLocation) "${PlaceLabel.forAddress(null, r.latitude, r.longitude)} · " else "") + "$dateText · SOS" + verifiedSuffix(r),
                description = r.description?.takeIf { it.isNotBlank() } ?: "SOS Emergency",
                department = "SOS Request",
                badge = badge, badgeColor = color
            )
        }
        val userName = reporterName(r)
        val status = r.statusOrPending
        val (badge, color) = when (status) {
            ReportStatus.COMPLETED  -> status.displayName to GREEN
            ReportStatus.RESPONDING -> status.displayName to ORANGE
            ReportStatus.IMMEDIATE, ReportStatus.PENDING -> r.typeLabel to CORAL
            else -> status.displayName to GREY
        }
        return CardText(
            title = r.victimName?.takeIf { it.isNotBlank() }?.let { "$userName · $it" } ?: userName,
            subtitle = "${if (r.hasLocation) PlaceLabel.forAddress(r.address, r.latitude, r.longitude) else r.address ?: "Unknown location"} · $dateText · ${r.typeLabel}" + verifiedSuffix(r),
            description = r.description?.takeIf { it.isNotBlank() } ?: "Emergency report filed.",
            department = "${r.respondersLabel()} – $adminDepartment",
            badge = badge, badgeColor = color
        )
    }

    /**
     * "Barangay: X" for the details dialog. An admin-set barangay is stated as such; otherwise it is
     * the GPS one, with a warning when a neighbour's border is close enough that GPS drift could
     * have put the report on the wrong side. Nothing when the barangay map is unavailable.
     */
    fun barangayLine(r: Report, areas: List<AreaBorder>): String {
        if (areas.isEmpty()) return ""
        if (!r.barangay.isNullOrBlank()) return "Barangay: ${r.barangay} (set by admin)\n"
        val lat = r.latitude; val lon = r.longitude
        if (!r.hasLocation || lat == null || lon == null) return ""
        val near = Areas.nearBorder(areas, lat, lon, maxOf(Areas.NEAR_BORDER_M, r.accuracyM ?: 0.0))
            ?.let { (other, m) -> "⚠ ${m.toInt()} m from $other: GPS may be off, confirm by call\n" }.orEmpty()
        return "Barangay: ${Areas.nameOf(areas, lat, lon)}\n$near"
    }

    /**
     * The floating details card for [r]; [dateText] is its full date and time and [elapsedText] how long
     * ago that was ("2 minutes ago"). An SOS has no victim, agency or type of its own.
     */
    /** What has happened to [r] so far, oldest first; [time] formats a millisecond timestamp. The admin side only reads this. */
    fun history(r: Report, time: (Long) -> String): List<String> = buildList {
        add("${time(r.timestamp)} · Reported")
        r.assignedName?.takeIf { it.isNotBlank() }?.let { add("Handed to $it to verify") }
        if (r.verification.isVerified) add(listOfNotNull(r.verifiedAt?.let(time), "Verified: " + r.verification.displayName + (r.verificationNote?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")).joinToString(" · "))
        r.label?.let { add("Labelled for $it") }
        if (r.sentTo.isNotEmpty()) add("Sent to ${r.sentTo.joinToString(", ")}")
        r.responderName?.takeIf { it.isNotBlank() }?.let { add("$it is responding") }
        if (r.statusOrPending == com.rescuecircle.model.ReportStatus.COMPLETED) add("Completed")
    }

    fun detailCard(r: Report, dateText: String, elapsedText: String): DetailCard {
        val agency = Agency.entries.firstOrNull { r.type in it.types }
        val codes = r.responders.map { Agency.codeOf(it) }.distinct().ifEmpty { listOf(Agency.codeOf(r.department)) }
        val verified = if (r.verification.isVerified)
            r.verification.displayName + (r.verificationNote?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") else "—"
        return DetailCard(
            heading = if (r.isSos) "sos request" else "incident report",
            title = if (r.isSos) "SOS — ${r.userName ?: "Unknown"}" else agency?.blurb ?: r.typeLabel,
            victim = if (r.isSos) r.userName?.takeIf { it.isNotBlank() } ?: "Unknown" else r.victimName?.takeIf { it.isNotBlank() } ?: "—",
            agency = if (r.isSos) "SOS" else codes.joinToString(" · ") + " / " + r.typeLabel,
            reported = dateText,
            elapsed = elapsedText,
            status = r.statusOrPending.displayName,
            verified = verified,
            place = if (r.hasLocation) PlaceLabel.forAddress(r.address, r.latitude, r.longitude, decimals = 5) else "Location unavailable",
            gps = if (r.hasLocation) "GPS. ${"%.4f".format(java.util.Locale.US, r.latitude)}, ${"%.4f".format(java.util.Locale.US, r.longitude)}" else "",
            description = r.description?.takeIf { it.isNotBlank() } ?: if (r.isSos) "SOS Emergency" else "Emergency report filed."
        )
    }
}
