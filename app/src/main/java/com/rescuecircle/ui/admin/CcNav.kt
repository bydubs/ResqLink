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
        activity.paintNavigationBar(background)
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

/**
 * The Command Center's side menu (Statistics, Admins, Settings), opened by the header button on Monitor, Live map and
 * Reports; [onAdmins] opens the admins list in place (see [CcAdmins]).
 */
object CcMenu {
    fun bind(
        activity: androidx.activity.ComponentActivity, drawer: androidx.drawerlayout.widget.DrawerLayout, button: android.view.View,
        panel: com.rescuecircle.databinding.ViewCcMenuPanelBinding,
        onAdmins: () -> Unit
    ) {
        val end = androidx.core.view.GravityCompat.END
        fun closeThen(action: () -> Unit) { drawer.closeDrawer(end); action() }
        button.setOnClickListener { drawer.openDrawer(end) }
        panel.itemStats.setOnClickListener { closeThen { activity.startActivity(Intent(activity, AdminStatisticsActivity::class.java)) } }
        panel.itemAdmins.setOnClickListener { closeThen(onAdmins) }
        panel.itemSettings.setOnClickListener { closeThen { activity.startActivity(Intent(activity, AdminSettingsActivity::class.java)) } }
        // Back closes the panel first
        activity.onBackPressedDispatcher.addCallback(activity, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawer.isDrawerOpen(end)) drawer.closeDrawer(end)
                else { isEnabled = false; activity.onBackPressedDispatcher.onBackPressed() }
            }
        })
    }
}

/** Paints the phone's own navigation bar (the three buttons) the bottom bar's colour, with light icons, so no white strip shows under the bar. */
internal fun Activity.paintNavigationBar(color: Int) {
    @Suppress("DEPRECATION")
    window.navigationBarColor = color
    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
}

/** Paints the phone's own top bar (clock, battery) the header's colour, with light icons, so it matches the dark header below it. */
internal fun Activity.paintStatusBar(color: Int) {
    @Suppress("DEPRECATION")
    window.statusBarColor = color
    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
}
