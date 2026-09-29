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
 * Algorithm:
 *   1. Free-fall phase  → |g| drops below FREE_FALL_THRESHOLD (~near zero gravity)
 *   2. Impact phase     → |g| spikes above IMPACT_THRESHOLD   (~2.5× gravity)
 *   Free-fall followed by impact within cooldown = crash event.
 */
class CrashDetector(
    context: Context,
    private val onCrash: (force: Float) -> Unit
) : SensorEventListener {

    companion object {
        private const val TAG                = "CrashDetector"
        private const val FREE_FALL_THRESHOLD = 3.0f   // m/s² — near-zero g
        private const val IMPACT_THRESHOLD    = 25.0f  // m/s² — ~2.5g spike
        private const val COOLDOWN_MS         = 30_000L
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var inFreeFall    = false
    private var lastCrashTime = 0L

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

        // Phase 1 — free-fall (gravity mostly absent)
        if (mag < FREE_FALL_THRESHOLD) inFreeFall = true

        // Phase 2 — sudden impact after free-fall
        if (inFreeFall && mag > IMPACT_THRESHOLD) {
            inFreeFall = false
            val now = System.currentTimeMillis()
            if (now - lastCrashTime > COOLDOWN_MS) {
                lastCrashTime = now
                Log.w(TAG, "CRASH DETECTED! force=$mag m/s²")
                onCrash(mag)
            }
        }
        // Reset if magnitude returned to normal range without impact
        if (mag in FREE_FALL_THRESHOLD..IMPACT_THRESHOLD) inFreeFall = false
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
