package com.rescuecircle.map

/**
 * The area the app can save for offline use, and how much detail to save.
 *
 * Metro Manila, from Las Piñas in the south to Caloocan / Quezon City in the north, Manila Bay
 * to Rizal. Higher zoom means more detail and many more tiles (about 4× per level).
 */
object OfflineRegion {

    const val NAME = "Metro Manila"
    val BOUNDS = GeoBounds(south = 14.35, north = 14.80, west = 120.90, east = 121.18)

    /** Overview levels are always included so the whole area shows something, however far in you start. */
    const val MIN_ZOOM = 12

    enum class Detail(val label: String, val maxZoom: Int) {
        /** Main roads and neighbourhoods; enough to follow a route. */
        STANDARD("Standard", 15),
        /** Down to individual streets. */
        DETAILED("Detailed", 16)
    }

    /** Rough average size of one downloaded tile, for the "about N MB" estimate. */
    const val AVG_TILE_BYTES = 15_000L

    fun tileCount(detail: Detail): Int = TileMath.count(BOUNDS, MIN_ZOOM, detail.maxZoom)

    fun estimatedBytes(detail: Detail): Long = tileCount(detail) * AVG_TILE_BYTES

    fun tiles(detail: Detail): Sequence<TileId> = TileMath.tiles(BOUNDS, MIN_ZOOM, detail.maxZoom)
}
