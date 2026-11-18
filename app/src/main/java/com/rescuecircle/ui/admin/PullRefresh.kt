package com.rescuecircle.ui.admin

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** Pull down to reload: runs [reload], shows the standard loading circle, and hides it again once the data had time to arrive. */
fun SwipeRefreshLayout.onPull(reload: () -> Unit) {
    setColorSchemeColors(0xFFB80F0A.toInt())
    setOnRefreshListener { reload(); postDelayed({ isRefreshing = false }, 900) }
}
