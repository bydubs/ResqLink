package com.rescuecircle.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc)
            else ctx.startService(svc)
        }
    }
}
