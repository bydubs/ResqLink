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
