package com.rescuecircle.ui.admin.navigation

import android.graphics.Color
import android.graphics.DashPathEffect
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/** Everything drawn on the Navigation map: the two pins, the road route, and the live dashed line. */
class NavMap(private val map: MapView) {

    private var adminMarker: Marker? = null
    private var destMarker: Marker? = null
    private var routeLine: Polyline? = null
    private var directLine: Polyline? = null

    private var heading = Double.NaN

    /**
     * Google-style driving view: the map turns so the way you face is up, and leans back [TILT_DEG]
     * degrees. osmdroid has no 3D camera, so the lean is the view's own X rotation, scaled up so the
     * tilted map still fills the screen.
     */
    fun enableDrivingView() {
        map.cameraDistance = 12000f * map.resources.displayMetrics.density
        map.post {
            map.pivotX = map.width / 2f
            map.pivotY = map.height * 0.62f
            map.scaleX = TILT_SCALE
            map.scaleY = TILT_SCALE
            map.rotationX = TILT_DEG
        }
    }

    /** Turns the map so [bearingDeg] (compass, degrees clockwise from north) points up, smoothly. */
    fun faceHeading(bearingDeg: Double) {
        heading = if (heading.isNaN()) bearingDeg else {
            val diff = ((bearingDeg - heading + 540.0) % 360.0) - 180.0
            (heading + diff * 0.4 + 360.0) % 360.0
        }
        map.mapOrientation = (-heading).toFloat()
    }

    /** Initial zoom and centre, and the incident and responder pins. */
    fun setup(startLat: Double, startLon: Double, destLat: Double, destLon: Double) {
        map.controller.setZoom(17.0)
        map.controller.setCenter(GeoPoint(startLat, startLon))

        destMarker = Marker(map).apply {
            position = GeoPoint(destLat, destLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = "Incident"
        }
        map.overlays.add(destMarker)

        adminMarker = Marker(map).apply {
            position = GeoPoint(startLat, startLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "You"
        }
        map.overlays.add(adminMarker)
    }

    /** Moves the responder's pin, and the camera follows. */
    fun moveAdmin(lat: Double, lon: Double) {
        val p = GeoPoint(lat, lon)
        adminMarker?.position = p
        map.controller.animateTo(p)
        map.invalidate()
    }

    fun moveDestination(lat: Double, lon: Double) {
        destMarker?.position = GeoPoint(lat, lon)
        map.invalidate()
    }

    /** Draws (replacing any earlier one) the road route, under the pins. */
    fun drawRoute(points: List<Pair<Double, Double>>) {
        routeLine?.let { map.overlays.remove(it) }
        if (points.isEmpty()) return
        val line = Polyline(map).apply {
            setPoints(points.map { GeoPoint(it.first, it.second) })
            outlinePaint.color       = Color.parseColor("#FF1744")
            outlinePaint.strokeWidth = 12f
            outlinePaint.alpha       = 220
        }
        routeLine = line
        map.overlays.add(0, line)
        map.invalidate()
    }

    /** Shortens the drawn road route to the part still ahead, so the stretch already driven disappears. */
    fun trimRoute(remaining: List<Pair<Double, Double>>) {
        val line = routeLine ?: return
        if (remaining.size < 2) return
        line.setPoints(remaining.map { GeoPoint(it.first, it.second) })
        map.invalidate()
    }

    /** Fades the road route (while following the dashed line) or brings it back. */
    fun dimRoute(dim: Boolean) {
        routeLine?.outlinePaint?.alpha = if (dim) 70 else 220
        map.invalidate()
    }

    /** Draws (replacing any earlier one) a live dashed line from the responder straight to the destination. */
    fun showDirectLine(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, colorHex: String, dash: FloatArray) {
        directLine?.let { map.overlays.remove(it) }
        val line = Polyline(map).apply {
            setPoints(listOf(GeoPoint(fromLat, fromLon), GeoPoint(toLat, toLon)))
            outlinePaint.color = Color.parseColor(colorHex)
            outlinePaint.strokeWidth = 9f
            outlinePaint.pathEffect = DashPathEffect(dash, 0f)
        }
        directLine = line
        map.overlays.add(line)
        map.invalidate()
    }

    fun clearDirectLine() {
        directLine?.let { map.overlays.remove(it) }
        directLine = null
        map.invalidate()
    }

    private companion object {
        const val TILT_DEG = 45f
        const val TILT_SCALE = 1.7f
    }
}
