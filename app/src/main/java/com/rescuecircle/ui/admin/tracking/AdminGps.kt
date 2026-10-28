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

    private var accuracy = Float.MAX_VALUE
    private var callback: LocationCallback? = null

    /** A coarse (Wi-Fi/cell) fix can be a kilometre out, so it only stands in until a first fix; a good one replaces it. */
    private fun accept(loc: android.location.Location): Boolean {
        // indoors nothing may reach MAX_ACCURACY_M, so a reading no worse than the current one still counts
        if (hasFix && loc.accuracy > MAX_ACCURACY_M && loc.accuracy > accuracy) return false
        lat = loc.latitude; lon = loc.longitude; accuracy = loc.accuracy; hasFix = true
        return true
    }

    /** Seeds the position from the last known fix so routing isn't blocked on a cold GPS start. */
    @SuppressLint("MissingPermission")
    fun seedLastKnown(onFix: () -> Unit) {
        try {
            fused.lastLocation.addOnSuccessListener { loc ->
                // shortcut: a cached fix is trusted only if recent and tight, else wait for live GPS; no map position until then
                val fresh = loc != null && System.currentTimeMillis() - loc.time < 120_000L && loc.accuracy <= MAX_ACCURACY_M
                if (fresh && accept(loc!!)) onFix()
            }
        } catch (_: Exception) {}
    }

    /** Live updates every few seconds until [stop]. */
    @SuppressLint("MissingPermission")
    fun start(onFix: () -> Unit) {
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                if (accept(loc)) onFix()
            }
        }
        callback = cb
        fused.requestLocationUpdates(
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
                .setMinUpdateIntervalMillis(3_000L).setWaitForAccurateLocation(true).build(),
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
            if (loc != null) accept(loc)
        } catch (_: Exception) {
            // Keep whatever fix we already have (from lastLocation / location updates), if any.
        }
    }

    fun stop() {
        callback?.let { fused.removeLocationUpdates(it) }
        callback = null
    }

    private companion object { const val MAX_ACCURACY_M = 100f }
}
