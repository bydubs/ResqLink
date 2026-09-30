package com.rescuecircle.ui.admin

import android.app.Activity
import android.content.Intent
import android.os.Build
import androidx.annotation.IdRes
import com.rescuecircle.R

/**
 * The four admin bottom-navigation tabs, in the order they appear left to right. The order
 * decides the slide direction: going to a tab on the right slides the new screen in from the
 * right, going to one on the left slides it in from the left.
 */
enum class AdminTab(@IdRes val menuId: Int, val screen: Class<out Activity>) {
    HOME(R.id.admin_nav_home, AdminDashboardActivity::class.java),
    REPORTS(R.id.admin_nav_reports, AdminReportsActivity::class.java),
    TRACKING(R.id.admin_nav_tracking, AdminTrackingActivity::class.java),
    SETTINGS(R.id.admin_nav_settings, AdminSettingsActivity::class.java);

    companion object {
        fun fromMenuId(@IdRes id: Int): AdminTab? = entries.firstOrNull { it.menuId == id }

        /** True when [to] is to the right of [from] in the bottom bar. */
        fun isForward(from: AdminTab, to: AdminTab): Boolean = to.ordinal > from.ordinal
    }
}

/** Opens another admin tab with a slide that follows the direction of the tab bar. */
object AdminTabNavigator {

    /**
     * Handles a bottom-nav tap on [current]'s screen. Returns true if the tap was for a known
     * tab (so the bar accepts it), false otherwise; tapping the current tab does nothing.
     */
    fun switchTo(from: Activity, current: AdminTab, @IdRes menuId: Int): Boolean {
        val target = AdminTab.fromMenuId(menuId) ?: return false
        if (target == current) return true
        // Bring the tab's existing screen back to the front when there is one, so switching
        // doesn't rebuild the whole screen (map included) and the slide starts at once.
        from.startActivity(Intent(from, target.screen).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        slide(from, forward = AdminTab.isForward(current, target))
        return true
    }

    private fun slide(activity: Activity, forward: Boolean) {
        val enter = if (forward) R.anim.slide_in_right else R.anim.slide_in_left
        val exit  = if (forward) R.anim.slide_out_left else R.anim.slide_out_right
        if (Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, enter, exit)
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(enter, exit)
        }
    }
}
