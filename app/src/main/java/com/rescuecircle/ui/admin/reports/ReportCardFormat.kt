package com.rescuecircle.ui.admin.reports

import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.NearestCenter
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

/** What the tap-for-details dialog shows. */
data class DetailText(val title: String, val message: String)

/** The wording of the Reports screen, free of Android views so it can be tested. */
object ReportCardFormat {
    const val GREEN = 0xFF4CAF50.toInt()
    const val RED = 0xFFFF3B30.toInt()
    const val ORANGE = 0xFFFF9800.toInt()
    const val CORAL = 0xFFEE5533.toInt()
    const val GREY = 0xFF888888.toInt()

    /** "User #abc123" for a report whose reporter left no name. */
    private fun reporterName(r: Report): String =
        r.userName?.takeIf { it.isNotBlank() } ?: "User #${(r.userId ?: r.id).takeLast(6)}"

    /** " · Confirmed real" once an admin has called the reporter, otherwise nothing. */
    private fun verifiedSuffix(r: Report): String =
        if (r.verification.isVerified) " · ${r.verification.displayName}" else ""

    /** "Verified: …" line for the details dialog, with the admin's note when there is one. */
    private fun verifiedLine(r: Report): String {
        if (!r.verification.isVerified) return ""
        val note = r.verificationNote?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return "Verified: ${r.verification.displayName}$note\n"
    }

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

    /** "Nearest station: Fire Station 1 · 1.2 km (Ana, Ben)" for the details dialog, or nothing. */
    private fun centerLine(c: NearestCenter?): String =
        if (c == null) "" else "Nearest station: ${c.label}" +
            (if (c.responders.isEmpty()) "" else " (${c.responders.joinToString()})") + "\n"

    /**
     * "Barangay: X" for the details dialog. An admin-set barangay is stated as such; otherwise it is
     * the GPS one, with a warning when a neighbour's border is close enough that GPS drift could
     * have put the report on the wrong side. Nothing when the barangay map is unavailable.
     */
    private fun barangayLine(r: Report, areas: List<AreaBorder>): String {
        if (areas.isEmpty()) return ""
        if (!r.barangay.isNullOrBlank()) return "Barangay: ${r.barangay} (set by admin)\n"
        val lat = r.latitude; val lon = r.longitude
        if (!r.hasLocation || lat == null || lon == null) return ""
        val near = Areas.nearBorder(areas, lat, lon, maxOf(Areas.NEAR_BORDER_M, r.accuracyM ?: 0.0))
            ?.let { (other, m) -> "⚠ ${m.toInt()} m from $other: GPS may be off, confirm by call\n" }.orEmpty()
        return "Barangay: ${Areas.nameOf(areas, lat, lon)}\n$near"
    }

    /**
     * The details dialog for [r]; [dateText] is its full date and time, [nearest] the closest command
     * center if known, [barangays] the barangay borders (empty to leave the barangay line out).
     */
    fun detail(r: Report, dateText: String, nearest: NearestCenter? = null, barangays: List<AreaBorder> = emptyList()): DetailText {
        val locLine = if (r.hasLocation) "Loc: ${PlaceLabel.forAddress(r.address, r.latitude, r.longitude, decimals = 5)}" else "Location unavailable"
        if (r.isSos) {
            return DetailText(
                title = "SOS — ${r.userName ?: "Unknown"}",
                message = "$locLine\n${barangayLine(r, barangays)}${centerLine(nearest)}Time: $dateText\nStatus: ${r.statusOrPending.raw}\n${verifiedLine(r)}\n${r.description ?: "SOS Emergency"}"
            )
        }
        // ACKNOWLEDGED is SOS-only; a report that somehow has it reads as Pending, as before.
        val statusLabel = r.statusOrPending.takeIf { it != ReportStatus.ACKNOWLEDGED }?.displayName ?: ReportStatus.PENDING.displayName
        return DetailText(
            title = "${reporterName(r)} — ${r.typeLabel}",
            message = "$locLine\n${barangayLine(r, barangays)}${centerLine(nearest)}Type: ${r.typeLabel}\nResponders: ${r.respondersLabel()}\nStatus: $statusLabel\n${verifiedLine(r)}Time: $dateText\n" +
                "Victim: ${r.victimName ?: "—"}\nContact: ${r.victimContact ?: "—"}\n\n${r.description ?: "Emergency report filed."}"
        )
    }
}
