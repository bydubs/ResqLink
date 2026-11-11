package com.rescuecircle.ui.admin.navigation

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs

/** [from] moved [k] of the way to [to] by the shorter way round the circle (350 to 10 goes through 0, not 180). */
internal fun blendAngle(from: Double, to: Double, k: Double): Double =
    (from + (((to - from + 540.0) % 360.0) - 180.0) * k + 360.0) % 360.0

/**
 * The way the phone faces, in degrees clockwise from true north, read from the rotation-vector sensor so it
 * works while standing still (GPS has no bearing then). Held flat it uses the top edge, held upright the back camera.
 */
class Compass(context: Context, private val onFacing: (Float) -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotation = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private var declination = 0f
    private var facing = Double.NaN
    private val matrix = FloatArray(9)
    private val remapped = FloatArray(9)
    private val angles = FloatArray(3)

    /** Starts listening; false when the phone has no compass. [lat]/[lon] turn magnetic north into true north. */
    fun start(lat: Double, lon: Double): Boolean {
        rotation ?: return false
        declination = GeomagneticField(lat.toFloat(), lon.toFloat(), 0f, System.currentTimeMillis()).declination
        return sensors.registerListener(this, rotation, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() = sensors.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(matrix, e.values)
        // matrix[8] is how much the screen faces up or down: near 1 flat, near 0 upright
        val m = if (abs(matrix[8]) < 0.7f) {
            SensorManager.remapCoordinateSystem(matrix, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped); remapped
        } else matrix
        SensorManager.getOrientation(m, angles)
        val deg = (Math.toDegrees(angles[0].toDouble()) + declination + 360.0) % 360.0
        facing = if (facing.isNaN()) deg else blendAngle(facing, deg, 0.15)
        onFacing(facing.toFloat())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
