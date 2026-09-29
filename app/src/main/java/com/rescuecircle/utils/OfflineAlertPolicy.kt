package com.rescuecircle.utils

/**
 * Decides when losing the internet (mobile data and Wi-Fi both off) should trigger an automatic
 * SOS text. Pure logic with an injected clock so it can be unit-tested.
 *
 * A short outage (tunnel, lift, a network handover) must not raise a false alarm, so the alert
 * fires only after the phone has stayed offline for [graceMs], and only once per offline
 * episode: it re-arms when the connection comes back.
 */
class OfflineAlertPolicy(private val graceMs: Long = DEFAULT_GRACE_MS) {

    private var offlineSince: Long? = null
    private var alerted = false

    /** Report the current connectivity. Going offline starts the clock; coming back online resets it. */
    fun onConnectivity(online: Boolean, now: Long) {
        if (online) {
            offlineSince = null
            alerted = false
        } else if (offlineSince == null) {
            offlineSince = now
        }
    }

    /** True exactly once per offline episode, after the phone has been offline for the grace period. */
    fun shouldAlert(now: Long): Boolean {
        val since = offlineSince ?: return false
        if (alerted || now - since < graceMs) return false
        alerted = true
        return true
    }

    companion object {
        const val DEFAULT_GRACE_MS = 60_000L
    }
}
