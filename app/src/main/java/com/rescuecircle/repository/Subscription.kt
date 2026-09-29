package com.rescuecircle.repository

/** Handle for a live data subscription; call [cancel] when the screen no longer needs updates. */
fun interface Subscription {
    fun cancel()
}
