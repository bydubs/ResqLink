package com.rescuecircle.ui.admin.navigation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.rescuecircle.R
import android.view.MotionEvent
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.views.overlay.Overlay
import kotlin.math.pow
import android.graphics.DashPathEffect
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay

/** Everything drawn on the Navigation map: the two pins, the road route, and the live dashed line. */
class NavMap(private val map: MapView) {

    private var adminMarker: FacingMarker? = null
    private var destMarker: Marker? = null
    private var routeLine: Polyline? = null
    private var directLine: Polyline? = null

    private var heading = Double.NaN

    private var lastGestureAt = 0L

    /** True while the responder is turning or tilting the map by hand; the GPS heading then waits. */
    private val freeLook get() = System.currentTimeMillis() - lastGestureAt < FREE_LOOK_MS

    /** Two-finger twist turns the map a full 360 degrees; the GPS heading waits 10 seconds after. */
    fun enableGestures() {
        map.overlays.add(RotationGestureOverlay(map).apply { isEnabled = true })
        map.overlays.add(object : Overlay() {
            override fun onTouchEvent(e: MotionEvent, mapView: MapView): Boolean {
                if (e.pointerCount == 2) lastGestureAt = System.currentTimeMillis()
                return false
            }
        })
    }

    /** The unscaled pin images; [scalePins] resizes each from its own, so one pin never takes the other's look. */
    private var adminBase: Bitmap? = null
    private var destBase: Bitmap? = null

    /** Resizes the pins with the zoom level so they stay small when zoomed out and clear when zoomed in. */
    fun scalePins() {
        val res = map.resources
        val f = (2.0.pow(map.zoomLevelDouble - 17.0)).coerceIn(0.35, 1.2).toFloat() / TILT_SCALE * 1.2f
        fun scaled(bmp: Bitmap?) = bmp?.let {
            BitmapDrawable(res, Bitmap.createScaledBitmap(it, (it.width * f).toInt().coerceAtLeast(8), (it.height * f).toInt().coerceAtLeast(8), true))
        }
        scaled(adminBase)?.let { adminMarker?.icon = it }
        scaled(destBase)?.let { destMarker?.icon = it }
        map.invalidate()
    }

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
        if (freeLook) return
        heading = if (heading.isNaN()) bearingDeg else {
            val diff = ((bearingDeg - heading + 540.0) % 360.0) - 180.0
            (heading + diff * 0.4 + 360.0) % 360.0
        }
        map.mapOrientation = (-heading).toFloat()
    }

    /** Points the responder's arrow [deg] degrees clockwise from north. */
    fun setFacing(deg: Float) {
        adminMarker?.facing = deg
        map.invalidate()
    }

    /** Initial zoom and centre, and the incident and responder pins. */
    fun setup(startLat: Double, startLon: Double, destLat: Double, destLon: Double) {
        map.controller.setZoom(17.0)
        map.controller.setCenter(GeoPoint(startLat, startLon))

        destMarker = Marker(map).apply {
            position = GeoPoint(destLat, destLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = "Incident"
            icon = ContextCompat.getDrawable(map.context, R.drawable.ic_pin_incident)
        }
        map.overlays.add(destMarker)

        adminMarker = FacingMarker(map).apply {
            position = GeoPoint(startLat, startLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "You"
        }
        map.overlays.add(adminMarker)
        destBase = (destMarker?.icon as? BitmapDrawable)?.bitmap
        adminBase = ContextCompat.getDrawable(map.context, R.drawable.ic_me_arrow)?.toBitmap()

        map.addMapListener(object : MapListener {
            override fun onScroll(event: ScrollEvent?) = false
            override fun onZoom(event: ZoomEvent?): Boolean { scalePins(); return false }
        })
        scalePins()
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

    /** [points] plus the pin's own position when the road ends short of it, so the line never dead-ends away from the pin. */
    private fun reachingPin(points: List<Pair<Double, Double>>): List<GeoPoint> {
        val geo = points.map { GeoPoint(it.first, it.second) }
        val pin = destMarker?.position ?: return geo
        val last = geo.lastOrNull() ?: return geo
        return if (last.distanceToAsDouble(pin) > 5.0) geo + pin else geo
    }

    /** Draws (replacing any earlier one) the road route, under the pins. */
    fun drawRoute(points: List<Pair<Double, Double>>) {
        routeLine?.let { map.overlays.remove(it) }
        if (points.isEmpty()) return
        val line = Polyline(map).apply {
            setPoints(reachingPin(points))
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
        line.setPoints(reachingPin(remaining))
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
        map.overlays.add(0, line)   // under the pins, so it never covers the incident pin
        map.invalidate()
    }

    /** Removes the road route and the dashed line: the responder is at the incident, nothing is left to follow. */
    fun clearLines() {
        routeLine?.let { map.overlays.remove(it) }
        routeLine = null
        clearDirectLine()
    }

    fun clearDirectLine() {
        directLine?.let { map.overlays.remove(it) }
        directLine = null
        map.invalidate()
    }

    /** The responder's arrow: turns against the map's rotation so it points the way the responder faces, even in a free-look twist. */
    private class FacingMarker(map: MapView) : Marker(map) {
        var facing: Float? = null
        override fun draw(canvas: Canvas, pj: Projection) {
            val f = facing
            rotation = if (f == null) 0f else -pj.orientation - f
            super.draw(canvas, pj)
        }
    }

    private companion object {
        const val TILT_DEG = 0f
        const val TILT_SCALE = 1f
        const val FREE_LOOK_MS = 10_000L
    }
}
