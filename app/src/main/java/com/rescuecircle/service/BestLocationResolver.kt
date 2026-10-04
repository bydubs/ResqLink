package com.rescuecircle.service

import android.util.Log
import com.rescuecircle.model.LocationModel

/**
 * Finds the best position to put in an SOS, trying sources from cheapest to most expensive and
 * taking the first that has one (null if none does):
 *  1. the freshest live GPS fix held in memory;
 *  2. the last fix saved on the phone (survives a restart);
 *  3. the OS's cached last location;
 *  4. an active request for a fix (can take several seconds; useful on a cold start).
 * A source that throws is skipped. How each is obtained, and its timeout, is up to the caller.
 */
class BestLocationResolver(
    private val inMemory: () -> LocationModel?,
    private val saved: () -> LocationModel?,
    private val osCached: suspend () -> LocationModel?,
    private val activeRequest: suspend () -> LocationModel?
) {
    suspend fun resolve(): LocationModel? {
        inMemory()?.let { return it }
        saved()?.let { return it }
        for ((name, source) in listOf<Pair<String, suspend () -> LocationModel?>>("lastLocation" to osCached, "getCurrentLocation" to activeRequest)) {
            try {
                source()?.let { Log.d(TAG, "used $name"); return it }
            } catch (e: Exception) {
                Log.w(TAG, "$name failed: ${e.message}")
            }
        }
        Log.e(TAG, "no location available")
        return null
    }

    private companion object { const val TAG = "BestLocation" }
}
