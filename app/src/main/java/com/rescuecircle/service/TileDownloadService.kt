package com.rescuecircle.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.rescuecircle.R
import com.rescuecircle.map.DownloadOutcome
import com.rescuecircle.map.MapConfig
import com.rescuecircle.map.NetworkRules
import com.rescuecircle.map.OfflineMapState
import com.rescuecircle.map.OfflineMapState.Phase
import com.rescuecircle.map.OfflineRegion
import com.rescuecircle.map.OsmTileFetcher
import com.rescuecircle.map.TileCache
import com.rescuecircle.map.TileDownloader
import com.rescuecircle.map.TileProgress
import com.rescuecircle.ui.OfflineMapActivity
import com.rescuecircle.utils.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Saves the offline map in the background, as a foreground service so Android doesn't stop it
 * partway. The work itself is [TileDownloader]; this only runs it, shows progress, and tells the
 * screen. Start with [start]; stop with [stop]. Tiles already saved are skipped, so starting
 * again resumes a stopped download.
 */
class TileDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            job?.cancel()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY   // already running

        val detail = OfflineRegion.Detail.values().firstOrNull { it.name == intent?.getStringExtra(EXTRA_DETAIL) }
            ?: OfflineRegion.Detail.STANDARD
        val wifiOnly = intent?.getBooleanExtra(EXTRA_WIFI_ONLY, true) ?: true

        NotificationHelper.createChannels(this)
        startForegroundCompat(notification("Starting…", 0, indeterminate = true))
        OfflineMapState.detail = detail
        OfflineMapState.phase = Phase.DOWNLOADING
        OfflineMapState.progress = TileProgress(OfflineRegion.tileCount(detail), 0, 0, 0)
        broadcast()

        job = scope.launch {
            MapConfig.apply(this@TileDownloadService)      // same cache the map screens read
            val cache = TileCache()
            val outcome = try {
                TileDownloader(
                    has = { cache.has(it) },
                    fetch = { OsmTileFetcher.fetch(it) },
                    save = { tile, bytes, expires -> cache.save(tile, bytes, expires) }
                ).run(
                    tiles = OfflineRegion.tiles(detail),
                    total = OfflineRegion.tileCount(detail),
                    isOnline = { NetworkRules.connectionAllowed(this@TileDownloadService, wifiOnly) },
                    onProgress = { p -> onProgress(p) }
                )
            } catch (e: CancellationException) {
                OfflineMapState.phase = Phase.CANCELLED
                null
            } catch (e: Exception) {
                Log.e(TAG, "Download failed: ${e.message}")
                DownloadOutcome.OFFLINE
            } finally {
                cache.close()
            }

            when (outcome) {
                DownloadOutcome.COMPLETED -> {
                    OfflineMapState.phase = Phase.DONE
                    OfflineMapState.markCompleted(this@TileDownloadService, detail)
                }
                DownloadOutcome.OFFLINE -> OfflineMapState.phase = Phase.PAUSED_OFFLINE
                DownloadOutcome.REFUSED -> OfflineMapState.phase = Phase.STOPPED_REFUSED
                null -> {}   // cancelled, phase already set
            }
            broadcast()
            stopForeground(STOP_FOREGROUND_DETACH)
            finalNotification()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun onProgress(p: TileProgress) {
        OfflineMapState.progress = p
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < 1_000 && p.done < p.total) return      // at most once a second
        lastNotifyAt = now
        broadcast()
        val pct = (p.fraction * 100).toInt()
        (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager)
            .notify(NOTIF_ID, notification("${p.done} of ${p.total} tiles · $pct%", pct, indeterminate = false))
    }

    private fun broadcast() = sendBroadcast(Intent(ACTION_PROGRESS).setPackage(packageName))

    private fun notification(text: String, pct: Int, indeterminate: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, OfflineMapActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, TileDownloadService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, NotificationHelper.CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_map)
            .setContentTitle("Saving ${OfflineRegion.NAME} for offline use")
            .setContentText(text)
            .setProgress(100, pct, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    /** A last, dismissable notification saying how it ended. */
    private fun finalNotification() {
        val text = when (OfflineMapState.phase) {
            Phase.DONE -> "Offline map saved"
            Phase.PAUSED_OFFLINE -> "Paused — no connection (open the app to resume)"
            Phase.STOPPED_REFUSED -> "Stopped — the map server asked us to stop"
            else -> "Stopped"
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, OfflineMapActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(
            NOTIF_ID,
            NotificationCompat.Builder(this, NotificationHelper.CHANNEL_DOWNLOAD)
                .setSmallIcon(R.drawable.ic_map)
                .setContentTitle("Offline map")
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
        )
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    companion object {
        private const val TAG = "TileDownload"
        private const val NOTIF_ID = 1003
        const val ACTION_PROGRESS = "com.rescuecircle.TILE_PROGRESS"
        private const val ACTION_STOP = "com.rescuecircle.TILE_STOP"
        private const val EXTRA_DETAIL = "detail"
        private const val EXTRA_WIFI_ONLY = "wifi_only"

        fun start(ctx: Context, detail: OfflineRegion.Detail, wifiOnly: Boolean) {
            val i = Intent(ctx, TileDownloadService::class.java)
                .putExtra(EXTRA_DETAIL, detail.name).putExtra(EXTRA_WIFI_ONLY, wifiOnly)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, TileDownloadService::class.java).setAction(ACTION_STOP))
        }
    }
}
