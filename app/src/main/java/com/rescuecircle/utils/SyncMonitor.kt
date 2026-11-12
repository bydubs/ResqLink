package com.rescuecircle.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.rescuecircle.model.SyncStatus

/**
 * What the offline-queue upload is doing right now, shared between LocationService (which does the
 * uploading and retrying) and the screens that show it. They run in the same process, so plain
 * fields are enough; the service also sends [com.rescuecircle.service.LocationService.ACTION_SYNC_CHANGED]
 * whenever they change so open screens redraw.
 */
object SyncMonitor {
    @Volatile var lastAttemptFailed = false
    /** When the next automatic retry is due (epoch ms), or 0 if none is scheduled. */
    @Volatile var retryAtMs = 0L

    fun clearFailure() { lastAttemptFailed = false; retryAtMs = 0L }

    fun status(ctx: Context, nowMs: Long = System.currentTimeMillis()): SyncStatus {
        val retryIn = if (retryAtMs > nowMs) (retryAtMs - nowMs + 999) / 1000 else null
        return SyncStatus(
            pendingSos = OfflineQueueManager.getPendingSos(ctx).size,
            pendingReports = OfflineQueueManager.getPendingReports(ctx).size,
            online = isOnline(ctx),
            lastAttemptFailed = lastAttemptFailed,
            retryInSec = retryIn,
            sosTexted = PrefsManager(ctx).isSosTexted()
        )
    }

    fun isOnline(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
               caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}
