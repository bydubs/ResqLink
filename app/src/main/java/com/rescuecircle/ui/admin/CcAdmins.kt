package com.rescuecircle.ui.admin

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreCommandCenterRepository
import com.rescuecircle.utils.ErrorText
import kotlinx.coroutines.launch

/** The Command Center's admins list: approve a new admin, assign a barangay. Opens on top of whichever screen asks, so Monitor, Live map and Reports share it. */
class CcAdmins(private val activity: AppCompatActivity) {
    private val accounts by lazy { FirestoreAccountRepository() }

    private fun toast(text: String, long: Boolean = true) =
        Toast.makeText(activity, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

    /** Every admin, those waiting for approval first; tapping one offers what can be done to it. */
    fun show() {
        activity.lifecycleScope.launch {
            val admins = try { accounts.admins() } catch (e: Exception) { toast(ErrorText.of(e)); return@launch }
            NotificationSheet.show(activity, "Admins",
                admins.map { a -> Notice(if (a.approved) "ADMIN" else "NEW", a.name, a.status, "", !a.approved) { actions(a) } },
                subtitle = admins.count { !it.approved }.let { if (it == 0) "All approved" else "$it waiting for approval" }, emptyText = "No admins yet")
        }
    }

    /**
     * The pop-up for one admin, opened by tapping them: two buttons. A waiting admin gets Approve and Not approve; an
     * approved one gets Assign barangay and Remove. Back returns to [back] (the panel it was opened from); [then] runs once an action is done.
     */
    fun actions(a: AdminSummary, back: () -> Unit = { show() }, then: () -> Unit = back) {
        val buttons = if (!a.approved) listOf<Pair<String, () -> Unit>>("Approve" to { approve(a, then) }, "Not approve" to { confirmRemove(a, then) })
                      else listOf<Pair<String, () -> Unit>>("Assign barangay" to { pickBarangayFor(a) { actions(a, back, then) } }, "Remove" to { confirmRemove(a, then) })
        NotificationSheet.show(activity, a.name, listOf(Notice("ADMIN", a.email, a.status, "", !a.approved, actions = buttons) {}),
            subtitle = if (a.approved) "Approved admin" else "Waiting for approval", back = back)
    }

    /** Approves [a]; [then] runs afterwards (by default the admins list opens again). */
    fun approve(a: AdminSummary, then: () -> Unit = { show() }) {
        activity.lifecycleScope.launch {
            try {
                accounts.approveAdmin(a.id)
                toast("Approved ${a.name}", long = false)
                then()
            } catch (e: Exception) { toast(ErrorText.of(e)) }
        }
    }

    /** Asks first: removing an admin takes their admin access away. */
    fun confirmRemove(a: AdminSummary, then: () -> Unit = { show() }) {
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(if (a.approved) "Remove ${a.name}?" else "Not approve ${a.name}?")
            .setMessage("Their admin access is removed. They can sign up again.")
            .setPositiveButton("Remove") { _, _ -> remove(a, then) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun remove(a: AdminSummary, then: () -> Unit) {
        activity.lifecycleScope.launch {
            try {
                accounts.removeAdmin(a.id)
                try { FirestoreCommandCenterRepository().remove(a.id) } catch (_: Exception) { /* no station to remove */ }
                toast("Removed ${a.name}", long = false)
                then()
            } catch (e: Exception) { toast(ErrorText.of(e)) }
        }
    }

    /** One of the 10 barangays, or none (that admin then sees every report). */
    private fun pickBarangayFor(a: AdminSummary, back: () -> Unit) {
        val areas = CoverageArea.barangays(activity).sortedBy { it.name }
        if (areas.isEmpty()) { toast("Barangay map missing"); return }
        val names = listOf("No barangay (sees every report)") + areas.map { it.name }
        val picked = areas.indexOfFirst { it.name == a.barangay } + 1   // 0 = none
        NotificationSheet.show(activity, "Barangay for ${a.name}", names.mapIndexed { i, n ->
            Notice("", n, if (i == picked) "Current" else "", "", false) { assign(a, areas.getOrNull(i - 1)) }
        }, subtitle = "Pick the barangay this admin answers for", back = back)
    }

    /** Sets the barangay on the admin's account and keeps its station (used for "nearest station") in step. */
    private fun assign(a: AdminSummary, area: AreaBorder?) {
        activity.lifecycleScope.launch {
            try {
                accounts.assignBarangay(a.id, area?.name)
                val centers = FirestoreCommandCenterRepository()
                if (area == null) centers.remove(a.id)
                else Areas.centroid(area)?.let { (lat, lon) ->
                    centers.save(CommandCenter(a.id, CommandCenters.barangayCenterName(area.name), "", lat, lon, a.name))
                }
                toast("Saved for ${a.name}", long = false)
                show()
            } catch (e: Exception) { toast(ErrorText.of(e)) }
        }
    }
}
