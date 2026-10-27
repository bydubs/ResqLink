package com.rescuecircle.ui.admin

import android.content.Context
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.Areas
import com.rescuecircle.model.AccountInfo
import com.rescuecircle.model.Agency
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Report

/**
 * What an admin the Command Center assigned a barangay to gets to see: that barangay's reports and the ones
 * outside every barangay. An admin with no barangay, and the Command Center itself, see everything. The role
 * and barangay live on the admin's Firestore document; [remember] keeps a copy on the phone.
 */
object AdminScope {
    private const val KEY_COMMAND = "is_command_center"
    private const val KEY_BARANGAY = "assigned_barangay"

    private fun prefs(context: Context) = context.getSharedPreferences("admin_prefs", Context.MODE_PRIVATE)

    /** Keeps this admin's role and assigned barangay from [info] for the screens that filter. */
    fun remember(context: Context, info: AccountInfo) {
        prefs(context).edit().putBoolean(KEY_COMMAND, info.isCommandCenter).putString(KEY_BARANGAY, info.barangay).apply()
    }

    /** On sign-out. */
    fun forget(context: Context) { prefs(context).edit().remove(KEY_COMMAND).remove(KEY_BARANGAY).apply() }

    fun isCommandCenter(context: Context): Boolean = prefs(context).getBoolean(KEY_COMMAND, false)

    /** The barangay this admin answers for, or null (none assigned, or the Command Center). */
    fun barangay(context: Context): String? =
        if (isCommandCenter(context)) null else prefs(context).getString(KEY_BARANGAY, null)?.takeIf { it.isNotBlank() }

    /** The agency the admin picked at sign-in (Fire, Crime, Disaster...), or null; the Command Center has none. */
    fun agency(context: Context): Agency? =
        if (isCommandCenter(context)) null
        else prefs(context).getString("department", null)?.let { d -> Agency.entries.firstOrNull { it.department.equals(d, ignoreCase = true) } }

    /**
     * The rule: an admin sees reports in their barangay (and outside every barangay) that are for their agency.
     * An SOS has no type until it is labelled, so it goes to every admin of the barangay; what the Command Center
     * assigned to an admin or sent to a barangay is visible to them wherever it happened. A null barangay or agency does not narrow.
     */
    fun sees(barangay: String?, areas: List<AreaBorder>, agency: Agency?, report: Report, myUid: String? = null): Boolean {
        // What the Command Center handed to this admin or sent to their barangay is theirs, wherever it happened
        if (myUid != null && report.assignedTo == myUid) return true
        if (barangay != null && report.sentTo.any { it.equals(barangay, ignoreCase = true) }) return true
        // An SOS has no type of its own until a verifier labels it
        return Areas.visibleTo(barangay, areas, report) && (agency == null || (report.isSos && report.label == null) || agency.covers(report))
    }

    /** Whether this admin sees a report; the barangay map is read once per call of this function. */
    fun visible(context: Context): (Report) -> Boolean {
        val mine = barangay(context); val agency = agency(context)
        if (mine == null && agency == null) return { true }
        val areas = if (mine == null) emptyList() else CoverageArea.barangays(context)
        val me = com.rescuecircle.utils.FirebaseRepository.currentUser?.uid
        return { r -> sees(mine, areas, agency, r, me) }
    }

    fun filter(context: Context, reports: List<Report>): List<Report> = visible(context).let { ok -> reports.filter(ok) }
}
