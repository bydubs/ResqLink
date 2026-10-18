package com.rescuecircle.utils

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.rescuecircle.R
import com.rescuecircle.ui.MainActivity
import com.rescuecircle.ui.SplashActivity

object NotificationHelper {

    const val CHANNEL_SERVICE  = "rescue_service"
    const val CHANNEL_SOS      = "rescue_sos"
    const val CHANNEL_DOWNLOAD = "rescue_download"
    const val NOTIF_SERVICE_ID = 1001
    const val NOTIF_SOS_ID     = 1002

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            // Silent persistent channel for foreground service
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_SERVICE, "Location Tracking", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Background GPS tracking" })
            // Offline map download progress
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_DOWNLOAD, "Offline Map Download", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Progress while saving the map for offline use" })
            // High-priority SOS alerts
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_SOS, "Emergency Alerts", NotificationManager.IMPORTANCE_HIGH
            ).apply { enableVibration(true) })
        }
    }

    fun buildServiceNotification(ctx: Context, text: String): Notification {
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_sos)
            .setContentTitle("ResQLink Active")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun updateServiceNotification(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_SERVICE_ID, buildServiceNotification(ctx, text))
    }

    @SuppressLint("MissingPermission")
    fun showSosNotification(ctx: Context, memberName: String, lat: Double, lon: Double) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Splash opens the dashboard for an admin and the user home otherwise, keeping the extras
        val tap = Intent(ctx, SplashActivity::class.java).apply {
            putExtra("focus_lat", lat)
            putExtra("focus_lon", lon)
        }
        val pi = PendingIntent.getActivity(
            ctx, 0, tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_SOS)
            .setSmallIcon(R.drawable.ic_sos)
            .setContentTitle("\uD83D\uDEA8 SOS from $memberName")
            .setContentText("Tap to view on map: $lat, $lon")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(NOTIF_SOS_ID, n)
    }
}
