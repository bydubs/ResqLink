package com.rescuecircle.map

import android.content.Context
import android.graphics.Color
import android.util.Log
import com.rescuecircle.model.AreaBorder
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline

/**
 * The border of the cities the app is meant to be used in (Taguig and Pateros): a dashed line on
 * every map, so it is clear where routes, street names and the offline map are available. The
 * outlines are OpenStreetMap city boundaries, saved in `assets/coverage.json` (© OpenStreetMap
 * contributors, ODbL) as `{"areas":[{"name":..,"rings":[[[lat,lon],..],..]},..]}`.
 */
object CoverageArea {
    /** The Taguig barangays; every other one is Pateros's (an outline's middle can fall outside its own city's border). */
    val TAGUIG_BARANGAYS = setOf("Pembo", "Comembo", "Fort Bonifacio", "West Rembo", "East Rembo")

    private const val ASSET = "coverage.json"
    private const val COLOR = "#1E88E5"

    @Volatile private var rings: List<List<GeoPoint>>? = null

    /** The border rings; empty if the asset is missing or unreadable. Loaded once. */
    fun rings(context: Context): List<List<GeoPoint>> {
        rings?.let { return it }
        return synchronized(this) {
            rings ?: try {
                val areas = JSONObject(context.applicationContext.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) })
                    .getJSONArray("areas")
                buildList {
                    for (a in 0 until areas.length()) {
                        val rs = areas.getJSONObject(a).getJSONArray("rings")
                        for (r in 0 until rs.length()) {
                            val ring = rs.getJSONArray(r)
                            add(List(ring.length()) { i -> ring.getJSONArray(i).let { GeoPoint(it.getDouble(0), it.getDouble(1)) } })
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("CoverageArea", "Could not load $ASSET: ${e.message}")
                emptyList()
            }.also { rings = it }
        }
    }

    @Volatile private var areas: List<AreaBorder>? = null
    @Volatile private var barangays: List<AreaBorder>? = null

    /** The named areas (Taguig, Pateros); empty if the asset is missing or unreadable. Loaded once. */
    fun areas(context: Context): List<AreaBorder> =
        areas ?: synchronized(this) { areas ?: loadAreas(context, ASSET).also { areas = it } }

    /** The 10 barangays of Pateros; empty if the asset is missing or unreadable. Loaded once. */
    fun barangays(context: Context): List<AreaBorder> =
        barangays ?: synchronized(this) { barangays ?: loadAreas(context, "barangays.json").also { barangays = it } }

    private fun loadAreas(context: Context, asset: String): List<AreaBorder> = try {
        val arr = JSONObject(context.applicationContext.assets.open(asset).use { it.readBytes().toString(Charsets.UTF_8) })
            .getJSONArray("areas")
        List(arr.length()) { a ->
            val o = arr.getJSONObject(a); val rs = o.getJSONArray("rings")
            AreaBorder(o.getString("name"), List(rs.length()) { r ->
                val ring = rs.getJSONArray(r)
                List(ring.length()) { i -> ring.getJSONArray(i).let { it.getDouble(0) to it.getDouble(1) } }
            })
        }
    } catch (e: Exception) {
        Log.w("CoverageArea", "Could not load $asset: ${e.message}")
        emptyList()
    }

    /** Draws the dashed border under everything else on [map]. */
    fun addTo(map: MapView) {
        rings(map.context).forEach { ring ->
            val line = Polyline(map).apply {
                setPoints(ring)
                outlinePaint.color = Color.parseColor(COLOR)
                outlinePaint.strokeWidth = 5f
                outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(18f, 12f), 0f)
                isEnabled = true
            }
            map.overlays.add(0, line)
        }
    }
}
