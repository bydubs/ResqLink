package com.rescuecircle.ui.admin

import android.app.Activity
import android.content.Intent
import androidx.annotation.IdRes
import com.rescuecircle.R

/**
 * The four admin bottom-navigation tabs, in the order they appear left to right.
 */
enum class AdminTab(@IdRes val menuId: Int, val screen: Class<out Activity>) {
    HOME(R.id.admin_nav_home, AdminDashboardActivity::class.java),
    REPORTS(R.id.admin_nav_reports, AdminReportsActivity::class.java),
    TRACKING(R.id.admin_nav_tracking, AdminTrackingActivity::class.java),
    SETTINGS(R.id.admin_nav_settings, AdminSettingsActivity::class.java);

    companion object {
        fun fromMenuId(@IdRes id: Int): AdminTab? = entries.firstOrNull { it.menuId == id }
    }
}

/** Opens another admin tab from the bottom bar. */
object AdminTabNavigator {

    /**
     * Handles a bottom-nav tap on [current]'s screen. Returns true if the tap was for a known
     * tab (so the bar accepts it), false otherwise; tapping the current tab does nothing.
     */
    fun switchTo(from: Activity, current: AdminTab, @IdRes menuId: Int): Boolean {
        val target = AdminTab.fromMenuId(menuId) ?: return false
        if (target == current) return true
        // Exactly what the user screens do (SettingsActivity, ProfileActivity, ...): start the
        // next screen plainly and finish this one, so the system's default screen transition
        // plays and screens don't pile up behind each other.
        val intent = Intent(from, target.screen)
        // Home is also where the header menu, the lists and "View all" start other screens from, so a
        // dashboard is often still open underneath: go back to that one instead of stacking a second.
        if (target == AdminTab.HOME) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        from.startActivity(intent)
        from.finish()
        return true
    }
}

/**
 * The admin's bottom bar, the Command Center's [CcNav] twin: Live tracking on the left, Home in the middle, Reports on the right.
 * [bind] colours the [selected] tab #ff6b6b and the rest #aab0bb, paints the bar [background], and wires the tabs. Home is the
 * root: going back to it clears what is above; the others replace the screen they are opened from.
 */
object AdminNav {
    fun bind(activity: Activity, nav: com.rescuecircle.databinding.ViewAdminNavBinding, selected: AdminTab, background: Int) {
        nav.root.setBackgroundColor(background)
        activity.paintNavigationBar(background)
        listOf(
            Triple(AdminTab.TRACKING, nav.navTracking, nav.navTrackingIcon to nav.navTrackingLabel),
            Triple(AdminTab.HOME, nav.navHome, nav.navHomeIcon to nav.navHomeLabel),
            Triple(AdminTab.REPORTS, nav.navReports, nav.navReportsIcon to nav.navReportsLabel)
        ).forEach { (tab, view, parts) ->
            val color = if (tab == selected) 0xFFFF6B6B.toInt() else 0xFFAAB0BB.toInt()
            androidx.core.widget.ImageViewCompat.setImageTintList(parts.first, android.content.res.ColorStateList.valueOf(color))
            parts.second.setTextColor(color)
            view.setOnClickListener { if (tab != selected) open(activity, tab) }
        }
    }

    private fun open(activity: Activity, tab: AdminTab) {
        activity.startActivity(Intent(activity, tab.screen).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        if (activity !is AdminDashboardActivity && tab != AdminTab.HOME) activity.finish()
    }
}
