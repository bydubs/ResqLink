package com.rescuecircle.ui.admin

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import androidx.core.widget.ImageViewCompat
import android.content.res.ColorStateList
import com.rescuecircle.databinding.ViewCcNavBinding

/**
 * The Command Center's bottom bar: Monitor (the dashboard), Live map and Reports. [bind] colours the
 * [selected] tab #ff6b6b and the rest #aab0bb, paints the bar [background], and wires the tabs.
 */
object CcNav {
    enum class Tab { MONITOR, LIVE_MAP, REPORTS }

    fun bind(activity: Activity, nav: ViewCcNavBinding, selected: Tab, background: Int) {
        nav.root.setBackgroundColor(background)
        listOf(
            Triple(Tab.MONITOR, nav.navMonitor, nav.navMonitorIcon to nav.navMonitorLabel),
            Triple(Tab.LIVE_MAP, nav.navMap, nav.navMapIcon to nav.navMapLabel),
            Triple(Tab.REPORTS, nav.navReports, nav.navReportsIcon to nav.navReportsLabel)
        ).forEach { (tab, view, parts) ->
            val color = if (tab == selected) 0xFFFF6B6B.toInt() else 0xFFAAB0BB.toInt()
            ImageViewCompat.setImageTintList(parts.first, ColorStateList.valueOf(color))
            parts.second.setTextColor(color)
            view.setOnClickListener { if (tab != selected) open(activity, tab) }
        }
    }

    private fun open(activity: Activity, tab: Tab) {
        val target = when (tab) {
            Tab.MONITOR -> CommandCenterActivity::class.java
            Tab.LIVE_MAP -> CcMonitorActivity::class.java
            Tab.REPORTS -> CcReportsActivity::class.java
        }
        // The dashboard is the root: going back to it clears what is above; the others replace this screen
        activity.startActivity(Intent(activity, target).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        if (activity !is CommandCenterActivity && tab != Tab.MONITOR) activity.finish()
    }
}
