package com.rescuecircle.utils

import java.util.concurrent.atomic.AtomicBoolean

/** The outcome of asking the geocoding service about one position. */
sealed class Geocode {
    /** A usable place name, e.g. "Rizal Ave, Santa Cruz, Manila". */
    data class Place(val name: String) : Geocode()
    /** The service answered but has no address there (open water, a field). Not worth asking again nearby. */
    object NoPlace : Geocode()
    /**
     * No answer: offline, timeout, or the service refused us. [refused] is true for HTTP 429/403,
     * where hammering on would risk the app being blocked, so we back off much longer.
     */
    data class Failed(val refused: Boolean = false) : Geocode()
}

/**
 * Turns a position into text for SOS messages and the live-location record, while staying well
 * inside the Nominatim usage policy (max 1 request a second, cache results, don't hammer on errors).
 * Network access is injected as [fetch], so the rules below are unit-tested with a fake.
 *
 *  - A name found within [REUSE_RADIUS_M] of the last lookup is reused: no request.
 *  - Recently seen spots (rounded to ~11 m) come from a small cache: no request.
 *  - At most one request is in flight, and requests are at least [MIN_INTERVAL_MS] apart; a caller
 *    that arrives sooner gets the coordinates immediately instead of waiting.
 *  - After a failure no request is made for [BACKOFF_BASE_MS], doubling to [BACKOFF_MAX_MS];
 *    after the service refuses us, at least [REFUSED_BACKOFF_MS].
 *  - The place name is cached, not the finished text: each answer carries the caller's own,
 *    exact coordinates.
 *
 * Without a place name the answer is just the coordinates, which is always enough to find someone.
 */
class PlaceNameResolver(
    private val fetch: (lat: Double, lon: Double) -> Geocode,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private class Known(val lat: Double, val lon: Double, val name: String?)

    private val lock = Any()
    private var last: Known? = null
    private var lastRequestAt = Long.MIN_VALUE / 2
    private var blockedUntil = 0L
    private var failures = 0
    private val inFlight = AtomicBoolean(false)

    // Small LRU of ~11 m cells -> place name (null name = "no address here")
    private val cells = object : LinkedHashMap<Long, Known>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Known>?) = size > CELL_CACHE_SIZE
    }

    /** "Place (lat, lon)" when a place name is known for here, otherwise just "lat, lon". */
    fun resolve(lat: Double, lon: Double): String {
        val coords = SmsHelper.formatCoords(lat, lon)
        synchronized(lock) {
            last?.takeIf { near(it, lat, lon, REUSE_RADIUS_M) }?.let { return compose(it.name, coords) }
            cells[cellKey(lat, lon)]?.let { return compose(it.name, coords) }
            val now = clock()
            if (now < blockedUntil || now - lastRequestAt < MIN_INTERVAL_MS) return coords
        }
        // Only one request at a time; anyone else gets the coordinates straight away
        if (!inFlight.compareAndSet(false, true)) return coords
        try {
            synchronized(lock) { lastRequestAt = clock() }
            val result = try { fetch(lat, lon) } catch (e: Exception) { Geocode.Failed() }
            synchronized(lock) {
                when (result) {
                    is Geocode.Place -> {
                        failures = 0
                        val known = Known(lat, lon, result.name)
                        last = known; cells[cellKey(lat, lon)] = known
                        return compose(result.name, coords)
                    }
                    Geocode.NoPlace -> {
                        failures = 0
                        val known = Known(lat, lon, null)
                        last = known; cells[cellKey(lat, lon)] = known
                        return coords
                    }
                    is Geocode.Failed -> {
                        failures++
                        var wait = minOf(BACKOFF_BASE_MS shl (failures - 1).coerceAtMost(10), BACKOFF_MAX_MS)
                        if (result.refused) wait = maxOf(wait, REFUSED_BACKOFF_MS)
                        blockedUntil = clock() + wait
                        return coords
                    }
                }
            }
        } finally {
            inFlight.set(false)
        }
    }

    /**
     * The last place name we found, if it was for somewhere within [maxM] of ([lat], [lon]); never
     * makes a request. For texts sent while offline, where a slightly old name beats nothing.
     */
    fun lastKnown(lat: Double, lon: Double, maxM: Double = LAST_KNOWN_RADIUS_M): String {
        val coords = SmsHelper.formatCoords(lat, lon)
        synchronized(lock) {
            val k = last
            return if (k != null && near(k, lat, lon, maxM)) compose(k.name, coords) else coords
        }
    }

    private fun compose(name: String?, coords: String) = if (name != null) "$name ($coords)" else coords

    private fun near(k: Known, lat: Double, lon: Double, radiusM: Double) =
        GeoUtils.distanceMeters(k.lat, k.lon, lat, lon) <= radiusM

    private fun cellKey(lat: Double, lon: Double): Long =
        (Math.round(lat * 10_000).toLong() shl 32) xor (Math.round(lon * 10_000).toLong() and 0xffffffffL)

    companion object {
        const val REUSE_RADIUS_M = 50.0
        const val MIN_INTERVAL_MS = 1_100L          // the policy allows 1 request per second
        const val BACKOFF_BASE_MS = 30_000L
        const val BACKOFF_MAX_MS = 300_000L
        const val REFUSED_BACKOFF_MS = 300_000L
        const val LAST_KNOWN_RADIUS_M = 1_000.0
        const val CELL_CACHE_SIZE = 200
    }
}

/** The geocoder the whole app shares, so every caller benefits from one cache and one rate limit. */
object PlaceNames {
    val resolver = PlaceNameResolver(fetch = { lat, lon -> SmsHelper.fetchPlace(lat, lon) })
}
