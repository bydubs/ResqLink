package com.rescuecircle.ui.report

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.core.app.ActivityCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Finds where the user is for a report. Updates come every few seconds (up to 10); a reading is
 * taken if it is accurate to 30 m or it is the first one, and updates stop once one is within 15 m.
 * Does nothing without location permission.
 */
class ReportLocationFetcher(private val context: Context) {

    private val client = LocationServices.getFusedLocationProviderClient(context)
    private var callback: LocationCallback? = null

    /** [onLocation] gets each position that is taken. */
    @Suppress("MissingPermission")
    fun start(onLocation: (lat: Double, lon: Double, accuracyM: Float) -> Unit) {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3_000L)
            .setMaxUpdates(10)
            .build()
        var acquired = false
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                if (loc.accuracy <= 30f || !acquired) {
                    acquired = true
                    onLocation(loc.latitude, loc.longitude, loc.accuracy)
                }
                if (loc.accuracy <= 15f) client.removeLocationUpdates(this)
            }
        }
        callback = cb
        client.requestLocationUpdates(req, cb, Looper.getMainLooper())
    }

    fun stop() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
    }
}
