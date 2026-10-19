package com.rescuecircle.routing.graph

/**
 * A place name for a position, from the road map in the APK: "Lawton Avenue, Taguig". It needs no
 * internet, which is the point: an SOS or a report is often sent when there is none.
 */
object PlaceLabel {
    /** A road farther than this from the position says nothing useful about where it is. */
    const val MAX_DISTANCE_M = 150.0

    /** "Street, City", just the city when the road has no name, or null when no mapped road is near. */
    fun of(graph: RoadGraph, lat: Double, lon: Double): String? {
        val edge = graph.nearestEdge(lat, lon, MAX_DISTANCE_M)?.edge ?: return null
        val parts = listOfNotNull(graph.nameOf(edge), graph.cityOf(edge))
        return parts.joinToString(", ").takeIf { it.isNotEmpty() }
    }

    /**
     * The label for a position using the bundled map if it is already loaded, else null. Callers
     * fall back to coordinates, so a screen that draws before the map has loaded never waits for it.
     */
    fun ofBundled(lat: Double, lon: Double): String? {
        val graph = BundledRoadGraph.peek() ?: return null
        return of(graph, lat, lon)
    }

    /** Starts loading the bundled map in the background, so labels are ready by the time a screen needs them. */
    fun preload(context: android.content.Context) {
        if (BundledRoadGraph.peek() != null) return
        val app = context.applicationContext
        Thread { BundledRoadGraph.get(app) }.start()
    }

    private val COORDINATES = Regex("""^-?\d+(\.\d+)?,\s*-?\d+(\.\d+)?$""")

    /**
     * What to show for a stored [address] at ([lat], [lon]): the address if it is a real one, else
     * the place name for the position, else the coordinates. Reports made by older versions of the
     * app stored their coordinates as the address, so those are replaced too.
     */
    fun forAddress(address: String?, lat: Double?, lon: Double?, decimals: Int = 4): String {
        val text = address?.trim().orEmpty()
        if (text.isNotEmpty() && !COORDINATES.matches(text)) return text
        if (lat == null || lon == null || (lat == 0.0 && lon == 0.0)) return text.ifEmpty { "Location unavailable" }
        return ofBundledOrCoordinates(lat, lon, decimals)
    }

    /** [lat], [lon] as "14.5995, 120.9842". */
    fun coordinates(lat: Double, lon: Double, decimals: Int = 4): String =
        "%.${decimals}f, %.${decimals}f".format(java.util.Locale.US, lat, lon)

    /** The place name for a position, or its coordinates when no name is known. */
    fun ofBundledOrCoordinates(lat: Double, lon: Double, decimals: Int = 4): String =
        ofBundled(lat, lon) ?: coordinates(lat, lon, decimals)
}
