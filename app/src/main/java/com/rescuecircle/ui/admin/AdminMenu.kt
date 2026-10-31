package com.rescuecircle.ui.admin

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.rescuecircle.databinding.ViewAdminMenuPanelBinding

/**
 * The admin's side menu: the same sliding panel as the Command Center's, with the admin's own entries.
 * Live tracking and Reports are in the bottom bar ([AdminNav]), so they are not here. Each screen hides the entry for itself
 * and says what the others do through [onPick].
 */
object AdminMenu {
    enum class Item { HOME, STATS, SETTINGS, PASTE, COMMAND }

    fun bind(
        activity: ComponentActivity, drawer: DrawerLayout, button: View, panel: ViewAdminMenuPanelBinding,
        hide: Set<Item>, onPick: (Item) -> Unit
    ) {
        val end = GravityCompat.END
        mapOf(Item.HOME to panel.itemHome,
            Item.STATS to panel.itemStats, Item.SETTINGS to panel.itemSettings, Item.PASTE to panel.itemPaste,
            Item.COMMAND to panel.itemCommand).forEach { (item, row) ->
            // The Command Center entry is only for a Command Center account
            val shown = item !in hide && (item != Item.COMMAND || AdminScope.isCommandCenter(activity))
            row.visibility = if (shown) View.VISIBLE else View.GONE
            row.setOnClickListener { drawer.closeDrawer(end); onPick(item) }
        }
        button.setOnClickListener { drawer.openDrawer(end) }
        // Back closes the panel first
        activity.onBackPressedDispatcher.addCallback(activity, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawer.isDrawerOpen(end)) drawer.closeDrawer(end)
                else { isEnabled = false; activity.onBackPressedDispatcher.onBackPressed() }
            }
        })
    }
}
