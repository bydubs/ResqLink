package com.rescuecircle.ui.admin.tracking

import android.annotation.SuppressLint
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The responder's own position on the Tracking screen. [lat]/[lon] of 0,0 with [hasFix] false mean
 * "no fix yet" — never route from that.
 */
class AdminGps(private val fused: FusedLocationProviderClient) {

    var lat = 0.0
        private set
    var lon = 0.0
        private set
    var hasFix = false
        private set

    private var callback: LocationCallback? = null

    private fun set(latitude: Double, longitude: Double) {
        lat = latitude; lon = longitude; hasFix = true
    }

    /** Seeds the position from the last known fix so routing isn't blocked on a cold GPS start. */
    @SuppressLint("MissingPermission")
    fun seedLastKnown(onFix: () -> Unit) {
        try {
            fused.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) { set(loc.latitude, loc.longitude); onFix() }
            }
        } catch (_: Exception) {}
    }

    /** Live updates every few seconds until [stop]. */
    @SuppressLint("MissingPermission")
    fun start(onFix: () -> Unit) {
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                set(loc.latitude, loc.longitude)
                onFix()
            }
        }
        callback = cb
        fused.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
                .setMinUpdateIntervalMillis(3_000L).build(),
            cb, Looper.getMainLooper()
        )
    }

    /** Waits for a fresh fix (or failure/timeout), so a route never starts from a stale position. */
    @SuppressLint("MissingPermission")
    suspend fun refresh() {
        try {
            val loc = suspendCancellableCoroutine<android.location.Location?> { cont ->
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }
                fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
            if (loc != null) set(loc.latitude, loc.longitude)
        } catch (_: Exception) {
            // Keep whatever fix we already have (from lastLocation / location updates), if any.
        }
    }

    fun stop() {
        callback?.let { fused.removeLocationUpdates(it) }
        callback = null
    }
}
