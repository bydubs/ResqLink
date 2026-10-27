package com.rescuecircle.ui.admin

import android.content.Context
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.model.Report

/**
 * What an admin who picked a barangay in Settings gets to see: that barangay's reports and the ones outside
 * every barangay. An admin with no barangay sees everything. The pick is kept on the phone as "Brgy. X".
 */
object AdminScope {
    /** The barangay this admin answers for, or null. */
    fun barangay(context: Context): String? =
        context.getSharedPreferences("admin_prefs", Context.MODE_PRIVATE).getString("command_center", null)
            ?.removePrefix(CommandCenters.barangayCenterName(""))?.takeIf { it.isNotBlank() }

    /** Whether this admin sees a report; the barangay map is read once per call of this function. */
    fun visible(context: Context): (Report) -> Boolean {
        val mine = barangay(context) ?: return { true }
        val areas = CoverageArea.barangays(context)
        return { r -> Areas.visibleTo(mine, areas, r) }
    }

    fun filter(context: Context, reports: List<Report>): List<Report> = visible(context).let { ok -> reports.filter(ok) }
}
