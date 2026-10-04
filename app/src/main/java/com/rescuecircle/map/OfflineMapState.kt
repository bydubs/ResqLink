package com.rescuecircle.map

import android.content.Context

/**
 * What the offline download is doing, shared between [com.rescuecircle.service.TileDownloadService]
 * (which does it) and the screen that shows it; both live in the same process. The service also
 * sends [com.rescuecircle.service.TileDownloadService.ACTION_PROGRESS] when it changes.
 */
object OfflineMapState {
    enum class Phase { IDLE, DOWNLOADING, PAUSED_OFFLINE, STOPPED_REFUSED, DONE, CANCELLED }

    @Volatile var phase = Phase.IDLE
    @Volatile var progress = TileProgress(0, 0, 0, 0)
    @Volatile var detail = OfflineRegion.Detail.STANDARD

    val running: Boolean get() = phase == Phase.DOWNLOADING

    // ── Saved settings and the last finished download ───────────────────────

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("offline_map", Context.MODE_PRIVATE)

    fun wifiOnly(ctx: Context): Boolean = prefs(ctx).getBoolean("wifi_only", true)
    fun setWifiOnly(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("wifi_only", on).apply()

    fun preferredDetail(ctx: Context): OfflineRegion.Detail =
        OfflineRegion.Detail.values().firstOrNull { it.name == prefs(ctx).getString("detail", null) }
            ?: OfflineRegion.Detail.STANDARD
    fun setPreferredDetail(ctx: Context, d: OfflineRegion.Detail) = prefs(ctx).edit().putString("detail", d.name).apply()

    fun markCompleted(ctx: Context, d: OfflineRegion.Detail) =
        prefs(ctx).edit().putString("done_detail", d.name).putLong("done_at", System.currentTimeMillis()).apply()
    fun clearCompleted(ctx: Context) = prefs(ctx).edit().remove("done_detail").remove("done_at").apply()

    /** The detail level and time of the last fully finished download, or null. */
    fun lastCompleted(ctx: Context): Pair<OfflineRegion.Detail, Long>? {
        val name = prefs(ctx).getString("done_detail", null) ?: return null
        val d = OfflineRegion.Detail.values().firstOrNull { it.name == name } ?: return null
        return d to prefs(ctx).getLong("done_at", 0L)
    }
}
