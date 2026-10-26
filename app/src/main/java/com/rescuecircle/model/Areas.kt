package com.rescuecircle.model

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
        val lat = report.latitude; val lon = report.longitude
        if (!report.hasLocation || lat == null || lon == null) return false
        return nameOf(areas, lat, lon) == area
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
