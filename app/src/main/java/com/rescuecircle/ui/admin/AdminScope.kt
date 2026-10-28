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
    private const val KEY_MODE = "mode"
    private const val KEY_ADMIN = "is_admin"
    private const val KEY_NAME = "admin_name"
    private const val MODE_COMMAND = "command_center"

    private fun prefs(context: Context) = context.getSharedPreferences("admin_prefs", Context.MODE_PRIVATE)

    /** Keeps this admin's role and assigned barangay from [info] for the screens that filter. */
    fun remember(context: Context, info: AccountInfo) {
        prefs(context).edit().putBoolean(KEY_COMMAND, info.isCommandCenter).putString(KEY_BARANGAY, info.barangay)
            .putBoolean(KEY_ADMIN, info.isAdmin && !info.awaitingApproval).putString(KEY_NAME, info.displayName).apply()
    }

    private var lastRefresh = 0L

    /**
     * Reads this admin's role and assigned barangay again, so a change the Command Center just made applies without a
     * sign-in. At most once a minute unless [force]; offline it leaves what is saved.
     */
    suspend fun refresh(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefresh < 60_000) return
        val uid = com.rescuecircle.utils.FirebaseRepository.currentUser?.uid ?: return
        val info = try { com.rescuecircle.repository.FirestoreAccountRepository().getAccountInfo(uid) } catch (e: Exception) { return }
        lastRefresh = now
        remember(context, info)
    }

    /** On sign-out. */
    fun forget(context: Context) { prefs(context).edit().remove(KEY_COMMAND).remove(KEY_BARANGAY).remove(KEY_MODE).remove(KEY_ADMIN).remove(KEY_NAME).apply() }

    /** The admin's display name from their Firestore document, or null (not read yet, or none). */
    fun name(context: Context): String? = prefs(context).getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }

    /** This phone was last signed in as an approved admin; what the start screen trusts when the account cannot be read. */
    fun knownAdmin(context: Context): Boolean = prefs(context).getBoolean(KEY_ADMIN, false)

    /** The Command Center account picked the Command Center UI (not a department) when it last chose. */
    fun chooseCommandCenter(context: Context, on: Boolean) {
        prefs(context).edit().apply { if (on) putString(KEY_MODE, MODE_COMMAND).remove("department") else remove(KEY_MODE) }.apply()
    }

    /**
     * Where a signed-in admin lands: the Command Center screen if that is what they chose (and still are),
     * the dashboard once a department is picked, or null when they still have to pick.
     */
    fun home(context: Context): Class<*>? {
        val p = prefs(context)
        return when {
            p.getBoolean(KEY_COMMAND, false) && p.getString(KEY_MODE, null) == MODE_COMMAND -> CommandCenterActivity::class.java
            p.getString("department", null) != null -> AdminDashboardActivity::class.java
            else -> null
        }
    }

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
        val me = com.rescuecircle.utils.FirebaseRepository.currentUser?.uid
        // The Command Center gets every request first; a responder only sees what it assigned to them or sent to their barangay
        if (!isCommandCenter(context)) return { r -> (me != null && r.assignedTo == me) || (mine != null && r.sentTo.any { it.equals(mine, ignoreCase = true) }) }
        if (mine == null && agency == null) return { true }
        val areas = if (mine == null) emptyList() else CoverageArea.barangays(context)
        return { r -> sees(mine, areas, agency, r, me) }
    }

    fun filter(context: Context, reports: List<Report>): List<Report> = visible(context).let { ok -> reports.filter(ok) }
}
