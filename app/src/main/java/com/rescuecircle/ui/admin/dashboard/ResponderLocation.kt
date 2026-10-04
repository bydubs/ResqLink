package com.rescuecircle.ui.admin.dashboard

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.rescuecircle.utils.GeoUtils

/**
 * This responder's position for the dashboard, used to rank incidents by distance. Skipped quietly
 * without location permission (the dashboard doesn't ask for it; Tracking does), in which case
 * [lat]/[lon] stay null and the lists stay newest-first.
 */
class ResponderLocation(private val context: Context) {

    var lat: Double? = null
        private set
    var lon: Double? = null
        private set

    private var client: FusedLocationProviderClient? = null
    private var callback: LocationCallback? = null

    /**
     * Starts updates; [onMoved] runs on the first fix and then each time the responder has moved
     * at least [RERANK_DISTANCE_M], not on every small jitter.
     */
    @SuppressLint("MissingPermission")
    fun start(onMoved: () -> Unit) {
        if (callback != null) return
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val fused = client ?: LocationServices.getFusedLocationProviderClient(context).also { client = it }
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                val moved = lat?.let { la -> lon?.let { lo ->
                    GeoUtils.distanceMeters(la, lo, loc.latitude, loc.longitude) } }
                lat = loc.latitude; lon = loc.longitude
                if (moved == null || moved >= RERANK_DISTANCE_M) onMoved()
            }
        }
        callback = cb
        fused.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 15_000L)
                .setMinUpdateDistanceMeters(RERANK_DISTANCE_M.toFloat()).build(),
            cb, Looper.getMainLooper()
        )
    }

    fun stop() {
        callback?.let { client?.removeLocationUpdates(it) }
        callback = null
    }

    companion object {
        /** Redraw/re-rank only after the responder has moved this far since the last time. */
        const val RERANK_DISTANCE_M = 25.0
    }
}
