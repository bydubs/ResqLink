package com.rescuecircle.service

import android.util.Log
import com.rescuecircle.model.LocationModel
import com.rescuecircle.model.LocationUpdate
import com.rescuecircle.repository.LocationRepository
import com.rescuecircle.utils.GeoUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Publishes this phone's position for responders: the live pin (overwritten) and a history trail
 * (appended). Both are throttled so a GPS fix every few seconds doesn't mean a Firestore write
 * every few seconds (battery, data, cost): the live pin after moving [LIVE_MIN_MOVE_M] or every
 * [LIVE_MAX_INTERVAL_MS]; the trail only for GPS-quality fixes, after moving [HISTORY_MIN_MOVE_M]
 * or every [HISTORY_MAX_INTERVAL_MS].
 */
class LocationUploader(
    private val repository: LocationRepository,
    private val scope: CoroutineScope,
    /** The signed-in user, or null (nothing is written then; the rules reject it). */
    private val userId: () -> String?,
    private val userName: () -> String,
    /** Place text for a position (cached and rate-limited elsewhere). */
    private val placeName: (Double, Double) -> String
) {
    private var lastLive: LocationModel? = null
    private var lastHistory: LocationModel? = null

    // Synchronized: fixes are processed one at a time, which also keeps place lookups from
    // overlapping (Nominatim allows 1 request per second).
    @Synchronized
    fun onFix(fix: LocationModel) {
        val (lat, lon) = fix.latitude to fix.longitude
        val address = placeName(lat, lon)

        val uid = userId() ?: return
        val update = LocationUpdate(
            userId    = uid,
            userName  = userName(),
            latitude  = lat,
            longitude = lon,
            accuracy  = fix.accuracy.toDouble(),
            address   = address,
            timestamp = fix.timestamp
        )

        // 1. Live position (overwrite — admin sees current pin)
        val live = lastLive
        if (GeoUtils.shouldWrite(live?.latitude, live?.longitude, live?.timestamp ?: 0L,
                lat, lon, fix.timestamp, LIVE_MIN_MOVE_M, LIVE_MAX_INTERVAL_MS)) {
            lastLive = fix
            scope.launch {
                try { repository.saveLiveLocation(update) }
                catch (e: Exception) { Log.e(TAG, "live_locations write failed: ${e.message}") }
            }
        }

        // 2. Location history (append — only GPS-quality fixes, only when moved)
        val hist = lastHistory
        if (fix.accuracy <= HISTORY_MAX_ACCURACY_M &&
            GeoUtils.shouldWrite(hist?.latitude, hist?.longitude, hist?.timestamp ?: 0L,
                lat, lon, fix.timestamp, HISTORY_MIN_MOVE_M, HISTORY_MAX_INTERVAL_MS)) {
            lastHistory = fix
            scope.launch {
                try { repository.appendHistory(update) }
                catch (e: Exception) { Log.e(TAG, "location_history write failed: ${e.message}") }
            }
        }
    }

    companion object {
        private const val TAG = "LocationUploader"
        const val LIVE_MIN_MOVE_M = 10.0
        const val LIVE_MAX_INTERVAL_MS = 15_000L
        const val HISTORY_MIN_MOVE_M = 25.0
        const val HISTORY_MAX_INTERVAL_MS = 5 * 60_000L
        const val HISTORY_MAX_ACCURACY_M = 50f
    }
}
