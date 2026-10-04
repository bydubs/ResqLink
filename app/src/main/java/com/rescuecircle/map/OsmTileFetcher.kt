package com.rescuecircle.map

import android.util.Log
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.util.MapTileIndex
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads one tile from the OpenStreetMap tile server. */
object OsmTileFetcher {

    private const val TAG = "OsmTileFetcher"
    /** Names the app, as the tile server requires; says why there is a burst of requests. */
    private const val USER_AGENT = "RescueCircle/1.0 (Android emergency app; offline map download, 2 tiles/s)"

    fun fetch(tile: TileId): TileFetch {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL("https://tile.openstreetmap.org/${tile.z}/${tile.x}/${tile.y}.png")
                .openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            when (val code = conn.responseCode) {
                200 -> TileFetch.Ok(conn.inputStream.readBytes(), expiryOf(conn))
                404 -> TileFetch.Missing
                429, 403 -> { Log.w(TAG, "Tile server refused (HTTP $code) — stopping"); TileFetch.Refused }
                else -> { Log.w(TAG, "Tile HTTP $code"); TileFetch.Retry }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tile fetch failed: ${e.message}")
            TileFetch.Retry
        } finally {
            conn?.disconnect()
        }
    }

    /** The server's own expiry (Cache-Control max-age, else Expires), if it gave one. */
    private fun expiryOf(conn: HttpURLConnection): Long? {
        val maxAge = conn.getHeaderField("Cache-Control")
            ?.split(',')?.map { it.trim() }?.firstOrNull { it.startsWith("max-age=") }
            ?.removePrefix("max-age=")?.toLongOrNull()
        if (maxAge != null) return System.currentTimeMillis() + maxAge * 1000
        return conn.expiration.takeIf { it > 0 }
    }
}

/**
 * The tile cache osmdroid's maps read from, so a saved tile shows up on every map screen.
 * Call [MapConfig.apply] first: osmdroid fixes the cache location the first time it is used.
 */
class TileCache {
    private val writer = SqlTileWriter()
    private val source = MapConfig.tileSource

    private fun index(t: TileId) = MapTileIndex.getTileIndex(t.z, t.x, t.y)

    fun has(t: TileId): Boolean = writer.exists(source, index(t))

    fun save(t: TileId, bytes: ByteArray, expiresAtMs: Long) {
        writer.saveFile(source, index(t), ByteArrayInputStream(bytes), expiresAtMs)
    }

    /** Tiles and bytes currently cached for the map. */
    fun stats(): Pair<Long, Long> = writer.getRowCount(source.name()) to writer.getSize()

    /** Removes every cached tile (downloaded or just viewed). The bundled offline pack is separate and stays. */
    fun clear(): Boolean = writer.purgeCache(source.name())

    fun close() = writer.onDetach()
}
