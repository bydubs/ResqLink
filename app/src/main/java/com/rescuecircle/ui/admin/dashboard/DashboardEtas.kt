package com.rescuecircle.ui.admin.dashboard

import com.rescuecircle.model.Report
import com.rescuecircle.utils.GeoUtils

/**
 * Road travel time from the responder to the nearest incidents, so the dashboard can rank by time
 * to reach instead of straight-line distance. Holds the latest answer and decides when a new
 * request is worth making; the request itself is passed in, so this is testable without a router.
 *
 * It asks for at most [CANDIDATES] incidents (the nearest ones), and only when the set of incidents
 * changed, the responder moved [REFETCH_DISTANCE_M] or more, or the answer is older than
 * [MAX_AGE_MS]. On failure the previous answer is kept (ranking then falls back to straight-line
 * estimates for anything missing).
 */
class DashboardEtas(private val clock: () -> Long = System::currentTimeMillis) {

    /** Seconds by road to each incident, keyed by [Report.key]. Empty until a request succeeds. */
    var etaByKey: Map<String, Double> = emptyMap()
        private set

    /** True when the stored ETAs are offline estimates (no live traffic), so they should be shown as approximate. */
    var approximate: Boolean = false
        private set

    private var keys: Set<String> = emptySet()
    private var origin: Pair<Double, Double>? = null
    private var fetchedAt = 0L

    /**
     * Fetches and stores fresh ETAs if needed, using [fetch] (responder position and destinations in,
     * seconds or null per destination out, or null overall if unavailable). Returns true when the
     * stored ETAs changed, so the screen should redraw.
     */
    suspend fun refresh(
        incidents: List<Report>,
        lat: Double, lon: Double,
        isApproximate: () -> Boolean = { false },
        fetch: suspend (Double, Double, List<Pair<Double, Double>>) -> List<Double?>?
    ): Boolean {
        val now = clock()
        val candidates = candidates(incidents, lat, lon, now)
        if (candidates.isEmpty() || !due(candidates, lat, lon, now)) return false

        val durations = fetch(lat, lon, candidates.map { it.latitude!! to it.longitude!! }) ?: return false
        etaByKey = candidates.zip(durations).mapNotNull { (r, d) -> d?.let { r.key to it } }.toMap()
        approximate = isApproximate()
        keys = candidates.map { it.key }.toSet()
        origin = lat to lon
        fetchedAt = clock()
        return true
    }

    /** The active, unexpired, located incidents nearest to the responder, at most [CANDIDATES]. */
    fun candidates(incidents: List<Report>, lat: Double, lon: Double, now: Long): List<Report> =
        incidents
            .filter { it.statusOrPending.isActive && !it.isExpired(now) && it.hasLocation }
            .distinctBy { it.key }
            .sortedBy { it.distanceFromM(lat, lon) ?: Double.MAX_VALUE }
            .take(CANDIDATES)

    private fun due(candidates: List<Report>, lat: Double, lon: Double, now: Long): Boolean {
        val o = origin ?: return true
        val unchanged = candidates.map { it.key }.toSet() == keys &&
            GeoUtils.distanceMeters(o.first, o.second, lat, lon) < REFETCH_DISTANCE_M &&
            now - fetchedAt < MAX_AGE_MS
        return !unchanged
    }

    companion object {
        const val CANDIDATES = 25
        const val REFETCH_DISTANCE_M = 250.0
        const val MAX_AGE_MS = 120_000L
    }
}
