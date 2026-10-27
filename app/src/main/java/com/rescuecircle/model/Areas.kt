package com.rescuecircle.model

import kotlin.math.cos
import kotlin.math.hypot

/** A named coverage area (a city) as polygon rings of (latitude, longitude) points. */
data class AreaBorder(val name: String, val rings: List<List<Pair<Double, Double>>>)

object Areas {
    /** Shown for a location inside none of the areas. */
    const val OUTSIDE = "Outside coverage"

    /** The area [lat],[lon] falls in, or [OUTSIDE]. */
    fun nameOf(areas: List<AreaBorder>, lat: Double, lon: Double): String =
        areas.firstOrNull { a -> a.rings.any { contains(it, lat, lon) } }?.name ?: OUTSIDE

    /**
     * Whether [report] passes an area filter. A null [area] passes everything; a report with no
     * location only passes then.
     */
    fun matches(areas: List<AreaBorder>, area: String?, report: Report): Boolean {
        if (area == null) return true
        return barangayOf(areas, report) == area
    }

    /**
     * The area [report] counts under: the one an admin set (GPS can drift across a border), else
     * the one its position falls in. Null when it has neither.
     */
    fun barangayOf(areas: List<AreaBorder>, report: Report): String? {
        report.barangay?.takeIf { it.isNotBlank() }?.let { return it }
        val lat = report.latitude; val lon = report.longitude
        return if (report.hasLocation && lat != null && lon != null) nameOf(areas, lat, lon) else null
    }

    /**
     * Whether an admin assigned to [adminBarangay] should see [report]: the ones in that barangay, and the
     * ones outside every barangay (nobody else answers for those). No assignment, no barangay map, or a
     * report with no location, shows everything.
     */
    fun visibleTo(adminBarangay: String?, areas: List<AreaBorder>, report: Report): Boolean {
        if (adminBarangay.isNullOrBlank() || areas.isEmpty()) return true
        val b = barangayOf(areas, report) ?: return true
        return b == OUTSIDE || b.equals(adminBarangay, ignoreCase = true)
    }

    /** A GPS fix this close to another area's border could really be on the other side of it. */
    const val NEAR_BORDER_M = 50.0

    /**
     * The closest other area whose border is within [thresholdM] metres of [lat],[lon], with the
     * distance; null when the point is clear of every border it could have drifted across.
     */
    fun nearBorder(areas: List<AreaBorder>, lat: Double, lon: Double, thresholdM: Double = NEAR_BORDER_M): Pair<String, Double>? {
        val here = nameOf(areas, lat, lon)
        return areas.filter { it.name != here }
            .mapNotNull { a -> a.rings.minOfOrNull { edgeDistanceM(it, lat, lon) }?.let { a.name to it } }
            .filter { it.second <= thresholdM }
            .minByOrNull { it.second }
    }

    /** Metres from [lat],[lon] to the nearest edge of [ring] (flat-earth projection, fine at this scale). */
    private fun edgeDistanceM(ring: List<Pair<Double, Double>>, lat: Double, lon: Double): Double {
        val mLat = 110_574.0; val mLon = 111_320.0 * cos(Math.toRadians(lat))
        var best = Double.MAX_VALUE
        var j = ring.lastIndex
        for (i in ring.indices) {
            val x1 = (ring[j].second - lon) * mLon; val y1 = (ring[j].first - lat) * mLat
            val dx = (ring[i].second - lon) * mLon - x1; val dy = (ring[i].first - lat) * mLat - y1
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-x1 * dx - y1 * dy) / len2).coerceIn(0.0, 1.0)
            best = minOf(best, hypot(x1 + t * dx, y1 + t * dy))
            j = i
        }
        return best
    }

    /** Ray-casting point-in-polygon. */
    fun contains(ring: List<Pair<Double, Double>>, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val (yi, xi) = ring[i]; val (yj, xj) = ring[j]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** The middle of an area's biggest ring (vertex average), used as the spot a barangay answers from. */
    fun centroid(area: AreaBorder): Pair<Double, Double>? {
        val ring = area.rings.maxByOrNull { it.size } ?: return null
        return ring.sumOf { it.first } / ring.size to ring.sumOf { it.second } / ring.size
    }
}
