package com.rescuecircle.ui

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.snackbar.Snackbar

/**
 * Brief message shown at the TOP of the screen, for user and admin screens alike. A Toast sits at the bottom, right on top of the
 * controls the responder is about to tap (route buttons, Respond Now, the bottom nav).
 * [anchor] is any view in the screen's layout; it is only used to find the window.
 */
fun Activity.showTopMessage(anchor: View, msg: String, long: Boolean = false) {
    val snack = Snackbar.make(anchor, msg, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
    snack.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text).maxLines = 6
    snack.setAction("OK") { snack.dismiss() }

    // Below the status bar, plus a small gap
    val top = (ViewCompat.getRootWindowInsets(anchor)
        ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0) +
        (8 * resources.displayMetrics.density).toInt()
    // The snackbar's parent is a CoordinatorLayout when the screen has one, else the window's content frame
    when (val lp = snack.view.layoutParams) {
        is CoordinatorLayout.LayoutParams -> { lp.gravity = Gravity.TOP; lp.topMargin = top }
        is FrameLayout.LayoutParams       -> { lp.gravity = Gravity.TOP; lp.topMargin = top }
    }
    snack.show()
}

/** [showTopMessage] for a screen with no particular view to anchor to: uses the window's content area. */
fun Activity.showTopMessage(msg: String, long: Boolean = false) =
    showTopMessage(findViewById<View>(android.R.id.content), msg, long)
