package com.rescuecircle.utils

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import kotlin.math.sqrt

/**
 * Detects sudden impacts (falls/crashes) using the accelerometer.
 *
 * The decision logic (free-fall then impact, with a cooldown) is [CrashAlgorithm]; this class only
 * reads the sensor.
 */
class CrashDetector(
    context: Context,
    private val onCrash: (force: Float) -> Unit
) : SensorEventListener {

    companion object {
        private const val TAG = "CrashDetector"
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val algorithm = CrashAlgorithm()

    fun start() {
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            Log.d(TAG, "Crash detector started.")
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        Log.d(TAG, "Crash detector stopped.")
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val (x, y, z) = event.values
        val mag = sqrt(x * x + y * y + z * z)

        algorithm.onSample(mag, System.currentTimeMillis())?.let { force ->
            Log.w(TAG, "CRASH DETECTED! force=$force m/s²")
            onCrash(force)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
