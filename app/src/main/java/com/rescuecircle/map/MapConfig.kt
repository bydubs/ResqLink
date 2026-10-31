package com.rescuecircle.map

import android.content.Context
import com.rescuecircle.utils.AssetUtils
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import java.io.File

/**
 * One map setup for every screen that shows a map, and for the offline download.
 *
 * It matters that they agree: osmdroid keeps its tile cache in a database inside one folder and
 * keys each tile by the tile source's *name*, and it finds the bundled offline pack in the same
 * folder. If one screen used a different folder or source name, tiles saved by the download (or
 * cached from another screen) would be invisible to it.
 */
object MapConfig {

    /**
     * OpenStreetMap tiles. The odd name is the one the bundled offline pack (`assets/osm_tiles`)
     * was exported under, so the pack's tiles match; every screen and the download share it.
     */
    val tileSource = XYTileSource(
        "OpenStreetMap Public Transport",
        0, 18, 256, ".png",
        arrayOf("https://tile.openstreetmap.org/"),
        "© OpenStreetMap contributors"
    )

    /** Puts the "© OpenStreetMap contributors" credit (required by the ODbL) and the coverage border on [map]. */
    fun addAttribution(map: MapView) {
        map.overlays.add(CopyrightOverlay(map.context).apply { setTextSize(9) })   // smaller than the default 12 so it does not crowd small maps
        CoverageArea.addTo(map)   // the dashed border of where the app is meant to be used
    }

    /** Where the tile cache database and the bundled pack live. */
    fun tileDir(context: Context): File = File(context.getExternalFilesDir(null), "osm_tiles")

    /**
     * Points osmdroid at the shared folder and identifies the app to the tile server. Call before
     * creating a MapView (or the tile cache). [copyBundledPack] copies the bundled pack out of the
     * APK the first time, which takes a moment, so screens that already do that elsewhere skip it.
     */
    fun apply(context: Context, copyBundledPack: Boolean = true) {
        if (copyBundledPack) AssetUtils.copyMapAssetsToInternal(context)
        val dir = tileDir(context).also { it.mkdirs() }
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            osmdroidBasePath = dir
            osmdroidTileCache = dir
        }
    }
}
