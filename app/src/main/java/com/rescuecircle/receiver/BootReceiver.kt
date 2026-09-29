package com.rescuecircle.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.rescuecircle.service.LocationService
import com.rescuecircle.utils.PrefsManager

/**
 * Restarts the LocationService after device reboot
 * ONLY if emergency mode was active before shutdown.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (PrefsManager(ctx).isEmergencyMode()) {
            val svc = Intent(ctx, LocationService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc)
                else ctx.startService(svc)
            } catch (e: Exception) {
                // Android 14+: a location foreground service can't start from the background
                // unless "Allow all the time" location was granted
                Log.e("BootReceiver", "Could not restart LocationService: ${e.message}")
            }
        }
    }
}
