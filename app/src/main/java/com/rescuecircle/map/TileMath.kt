package com.rescuecircle.map

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** One 256 px web-mercator map tile (the "slippy map" scheme OpenStreetMap uses). */
data class TileId(val z: Int, val x: Int, val y: Int)

/** A rectangle on the map: latitude [south, north], longitude [west, east]. */
data class GeoBounds(val south: Double, val north: Double, val west: Double, val east: Double) {
    init { require(south < north && west < east) { "empty bounds" } }
}

/** Which tiles cover an area, without touching the network or Android. */
object TileMath {

    private const val MAX_LAT = 85.05112878   // web mercator stops here

    fun tileX(lon: Double, z: Int): Int =
        floor((lon + 180.0) / 360.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

    fun tileY(lat: Double, z: Int): Int {
        val rad = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        val y = (1.0 - ln(tan(rad) + 1.0 / Math.cos(rad)) / PI) / 2.0 * (1 shl z)
        return floor(y).toInt().coerceIn(0, (1 shl z) - 1)
    }

    /** Inclusive tile ranges covering [b] at zoom [z]: (xMin..xMax, yMin..yMax). */
    fun range(b: GeoBounds, z: Int): Pair<IntRange, IntRange> =
        tileX(b.west, z)..tileX(b.east, z) to tileY(b.north, z)..tileY(b.south, z)   // north has the smaller y

    fun count(b: GeoBounds, z: Int): Int {
        val (xs, ys) = range(b, z)
        return xs.count() * ys.count()
    }

    fun count(b: GeoBounds, zMin: Int, zMax: Int): Int = (zMin..zMax).sumOf { count(b, it) }

    /** Every tile covering [b] from [zMin] to [zMax]: low zooms first, so a partial download still gives a usable overview. */
    fun tiles(b: GeoBounds, zMin: Int, zMax: Int): Sequence<TileId> = sequence {
        for (z in zMin..zMax) {
            val (xs, ys) = range(b, z)
            for (x in xs) for (y in ys) yield(TileId(z, x, y))
        }
    }
}
