package com.rescuecircle.routing

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.rescuecircle.model.RouteResult
import com.rescuecircle.utils.GeoUtils

/** Where [RouteCache] keeps its serialized entries. Separate so tests can use memory. */
interface RouteCacheStore {
    fun load(): String?
    fun save(json: String)
}

class PrefsRouteCacheStore(context: Context) : RouteCacheStore {
    private val prefs = context.applicationContext.getSharedPreferences("route_cache", Context.MODE_PRIVATE)
    override fun load(): String? = prefs.getString("entries", null)
    override fun save(json: String) { prefs.edit().putString("entries", json).apply() }
}

/**
 * Remembers the last good road routes so that when no router can be reached (offline, rate-limited)
 * the responder still gets a road route instead of only the direct line.
 *
 * A saved route is reused only if it is still relevant: it was made for (about) the same
 * destination, the responder is still near its path, and it isn't too old. It is then trimmed to
 * start from the responder's current position along the path, with distance and time scaled to
 * what is left. Turn-by-turn [RouteResult.steps] are kept as saved (they are not trimmed).
 */
class RouteCache(
    private val store: RouteCacheStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = MAX_ENTRIES
) {
    private data class Entry(
        val destLat: Double, val destLon: Double, val savedAt: Long,
        val points: List<List<Double>>,
        val distanceM: Double, val durationSec: Double, val steps: List<String>
    )

    private val gson = Gson()
    private val listType = object : TypeToken<List<Entry>>() {}.type

    /** Saves [route] (a fresh one) for the destination, replacing an earlier one for the same place. */
    fun put(toLat: Double, toLon: Double, route: RouteResult) {
        if (route.isCached || route.points.size < 2) return
        val entry = Entry(toLat, toLon, clock(), route.points.map { listOf(it.first, it.second) },
            route.distanceM, route.durationSec, route.steps)
        val kept = read().filterNot { sameDestination(it, toLat, toLon) }
        write((listOf(entry) + kept).take(maxEntries))
    }

    /**
     * A saved route for this trip, trimmed to start at the responder, or null if none is usable.
     * The result has [RouteResult.cachedAtMs] set.
     */
    fun get(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? {
        val now = clock()
        val entry = read()
            .filter { sameDestination(it, toLat, toLon) && now - it.savedAt <= MAX_AGE_MS }
            .firstOrNull() ?: return null
        val pts = entry.points.map { it[0] to it[1] }
        if (pts.size < 2) return null

        // Closest point on the saved path to the responder
        var bestIdx = 0
        var bestDist = Double.MAX_VALUE
        for (i in 0 until pts.size - 1) {
            val d = GeoUtils.pointToSegmentDistanceMeters(
                fromLat, fromLon, pts[i].first, pts[i].second, pts[i + 1].first, pts[i + 1].second)
            if (d < bestDist) { bestDist = d; bestIdx = i }
        }
        if (bestDist > ON_ROUTE_TOLERANCE_M) return null

        // Responder's position, then the rest of the path after the segment they are on
        val remaining = listOf(fromLat to fromLon) + pts.subList(bestIdx + 1, pts.size)
        val remainingM = pathLength(remaining)
        val fraction = if (entry.distanceM > 0.0) (remainingM / entry.distanceM).coerceIn(0.0, 1.0) else 1.0
        return RouteResult(
            points = remaining,
            distanceM = remainingM,
            durationSec = entry.durationSec * fraction,
            steps = entry.steps,
            cachedAtMs = entry.savedAt
        )
    }

    private fun sameDestination(e: Entry, lat: Double, lon: Double) =
        GeoUtils.distanceMeters(e.destLat, e.destLon, lat, lon) <= DESTINATION_TOLERANCE_M

    private fun pathLength(pts: List<Pair<Double, Double>>): Double =
        pts.zipWithNext().sumOf { (a, b) -> GeoUtils.distanceMeters(a.first, a.second, b.first, b.second) }

    private fun read(): List<Entry> = try {
        store.load()?.let { gson.fromJson<List<Entry>>(it, listType) } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun write(entries: List<Entry>) {
        try { store.save(gson.toJson(entries)) } catch (_: Exception) { /* a cache write failing is harmless */ }
    }

    companion object {
        const val MAX_ENTRIES = 3
        /** A saved route older than this is not trusted (an SOS is hidden after 95 minutes anyway). */
        const val MAX_AGE_MS = 2 * 60 * 60_000L
        /** The victim's live position drifts; a route to within this of the new spot is still the route. */
        const val DESTINATION_TOLERANCE_M = 100.0
        /** The responder must still be near the saved path, or it's no use as guidance. */
        const val ON_ROUTE_TOLERANCE_M = 150.0
    }
}
