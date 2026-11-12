package com.rescuecircle.service

import android.util.Log
import com.rescuecircle.model.LocationModel

/**
 * Finds the best position to put in an SOS. A position is *fresh* when it is at most [freshMs] old and within [MAX_FRESH_ACCURACY_M].
 * In order:
 *  1. a fresh fix held in memory or saved on the phone — instant, nothing to wait for;
 *  2. a fresh fix the OS has cached;
 *  3. an active request for a new fix (GPS works without any internet). Waits [quickWaitMs] when an
 *     older position exists to fall back on, [coldWaitMs] when there is nothing at all, so an SOS is
 *     never held up long for a better fix;
 *  4. otherwise the freshest older position from 1–2 (the SOS text says how old it is).
 * A source that throws is skipped. How each is obtained is up to the caller; null if none has one.
 */
class BestLocationResolver(
    private val inMemory: () -> LocationModel?,
    private val saved: () -> LocationModel?,
    private val osCached: suspend () -> LocationModel?,
    /** Asks for a new fix, giving up after the given milliseconds. */
    private val activeRequest: suspend (waitMs: Long) -> LocationModel?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val freshMs: Long = FRESH_MS,
    private val quickWaitMs: Long = QUICK_WAIT_MS,
    private val coldWaitMs: Long = COLD_WAIT_MS
) {
    suspend fun resolve(): LocationModel? {
        val now = clock()
        // A coarse fix (a network guess indoors can be hundreds of metres out) must not stand in for a real one: the SOS pin would land far from the sender
        fun fresh(f: LocationModel?) = f != null && now - f.timestamp <= freshMs && f.accuracy <= MAX_FRESH_ACCURACY_M

        val local = listOfNotNull(inMemory(), saved())
        local.filter { fresh(it) }.maxByOrNull { it.timestamp }?.let { return it }

        val os = attempt("lastLocation") { osCached() }
        if (fresh(os)) return os

        val older = (local + listOfNotNull(os)).maxByOrNull { it.timestamp }
        attempt("getCurrentLocation") { activeRequest(if (older != null) quickWaitMs else coldWaitMs) }?.let { return it }

        if (older == null) Log.e(TAG, "no location available") else Log.w(TAG, "using a position ${(now - older.timestamp) / 1000} s old")
        return older
    }

    private suspend fun attempt(name: String, source: suspend () -> LocationModel?): LocationModel? = try {
        source()?.also { Log.d(TAG, "got $name") }
    } catch (e: Exception) {
        Log.w(TAG, "$name failed: ${e.message}")
        null
    }

    companion object {
        private const val TAG = "BestLocation"
        const val FRESH_MS = 60_000L
        /** A recent fix less precise than this is only a fallback, after a new fix has been asked for. */
        const val MAX_FRESH_ACCURACY_M = 100f
        const val QUICK_WAIT_MS = 4_000L
        const val COLD_WAIT_MS = 10_000L
    }
}
