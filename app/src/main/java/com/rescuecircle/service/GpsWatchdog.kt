package com.rescuecircle.service

/**
 * Decides when the service should listen to the phone's GPS chip directly. Normally positions come
 * from Google's fused provider, which can go quiet without a connection (no Wi-Fi or mobile data to
 * help it, or Play services struggling). While GPS is on and the fused provider has been silent for
 * [silentAfterMs], the raw GPS provider is used alongside it, so the position keeps updating from
 * satellites alone; it is dropped again once the fused provider is delivering.
 */
object GpsWatchdog {
    const val SILENT_AFTER_MS = 30_000L
    const val CHECK_EVERY_MS = 15_000L

    /**
     * True if the direct GPS listener should be running. [lastFusedFixAtMs] is when the fused
     * provider last delivered (0 = never since the service started at [startedAtMs]).
     */
    fun needsDirectGps(
        nowMs: Long, startedAtMs: Long, lastFusedFixAtMs: Long, gpsEnabled: Boolean,
        silentAfterMs: Long = SILENT_AFTER_MS
    ): Boolean {
        if (!gpsEnabled) return false
        val lastSign = maxOf(lastFusedFixAtMs, startedAtMs)
        return nowMs - lastSign >= silentAfterMs
    }
}
