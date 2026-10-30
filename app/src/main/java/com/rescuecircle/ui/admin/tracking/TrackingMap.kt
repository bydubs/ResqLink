package com.rescuecircle.ui.admin.tracking

import android.content.Context
import android.graphics.Color
import android.graphics.DashPathEffect
import androidx.core.content.ContextCompat
import com.rescuecircle.R
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/**
 * Everything drawn on the Tracking map: the responder's pin, the incident pin, and the three
 * routes. The screen decides *what* to show; this only puts it on the map.
 */
class TrackingMap(private val map: MapView, private val context: Context) {

    private var adminMarker: Marker? = null
    private var destMarker: Marker? = null
    private val polylines = mutableMapOf<RouteMode, Polyline>()

    /** Puts (or moves) the responder's own pin. */
    fun showAdmin(lat: Double, lon: Double) {
        val marker = adminMarker ?: Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "Admin (You)"
            map.overlays.add(this)
        }.also { adminMarker = it }
        marker.position = GeoPoint(lat, lon)
        marker.icon = ContextCompat.getDrawable(context, R.drawable.dot_map_me)
        map.invalidate()
    }

    /** Puts (or moves) the incident pin; [recenter] also centres and zooms the map on it. */
    fun setDestination(lat: Double, lon: Double, title: String, recenter: Boolean) {
        val marker = destMarker ?: Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = ContextCompat.getDrawable(context, R.drawable.ic_pin_incident)
            map.overlays.add(this)
        }.also { destMarker = it }
        marker.position = GeoPoint(lat, lon)
        marker.title = title
        if (recenter) {
            map.controller.animateTo(GeoPoint(lat, lon))
            map.controller.setZoom(15.0)
        }
        map.invalidate()
    }

    fun hideDestination() {
        destMarker?.let { map.overlays.remove(it) }
        destMarker = null
        map.invalidate()
    }

    /** Draws a route in its own colour and style; the main road route also zooms the map to fit it. */
    fun drawRoute(points: List<Pair<Double, Double>>, mode: RouteMode) {
        polylines.remove(mode)?.let { map.overlays.remove(it) }
        val geoPoints = points.map { GeoPoint(it.first, it.second) }
        val poly = Polyline(map).apply {
            setPoints(geoPoints)
            when (mode) {
                RouteMode.MAIN -> {
                    outlinePaint.color = Color.parseColor("#FF1744")
                    outlinePaint.strokeWidth = 10f
                    outlinePaint.alpha = 255
                }
                RouteMode.ALT -> {
                    outlinePaint.color = Color.parseColor("#2196F3")
                    outlinePaint.strokeWidth = 8f
                    outlinePaint.alpha = 128
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(20f, 10f), 0f)
                }
                RouteMode.EMERGENCY -> {
                    // Straight line, not a road route — dashed and distinctly coloured so it's
                    // never mistaken for a real drivable path.
                    outlinePaint.color = Color.parseColor("#FF6D00")
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.alpha = 128
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(24f, 14f), 0f)
                }
            }
        }
        polylines[mode] = poly
        map.overlays.add(poly)
        if (mode == RouteMode.MAIN) map.zoomToBoundingBox(BoundingBox.fromGeoPoints(geoPoints), true, 80)
        map.invalidate()
    }

    /** Brings the selected route forward and dims the others. */
    fun emphasise(selected: RouteMode) {
        fun alpha(mode: RouteMode, whenSelected: Int, otherRoadSelected: Int, directSelected: Int) = when (selected) {
            mode -> whenSelected
            RouteMode.EMERGENCY -> directSelected
            else -> otherRoadSelected
        }
        polylines[RouteMode.MAIN]?.outlinePaint?.alpha = alpha(RouteMode.MAIN, 255, 128, 60)
        polylines[RouteMode.ALT]?.outlinePaint?.alpha = alpha(RouteMode.ALT, 255, 128, 60)
        polylines[RouteMode.EMERGENCY]?.outlinePaint?.alpha =
            if (selected == RouteMode.EMERGENCY) 255 else 60
        map.invalidate()
    }

    /** Removes the road routes and leaves the direct line (the responder is right next to the incident). */
    fun hideRoadRoutes() {
        listOf(RouteMode.MAIN, RouteMode.ALT).forEach { polylines.remove(it)?.let { p -> map.overlays.remove(p) } }
        map.invalidate()
    }

    fun clearRoutes() {
        polylines.values.forEach { map.overlays.remove(it) }
        polylines.clear()
        map.invalidate()
    }
}
