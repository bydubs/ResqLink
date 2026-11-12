package com.rescuecircle.utils

/**
 * The decision logic of the crash and shake detectors, with no Android types and the clock passed
 * in, so it can be unit-tested with made-up accelerometer readings instead of a phone being dropped.
 * [CrashDetector] and [ShakeDetector] only read the sensor and feed these.
 */

/**
 * Free-fall followed by an impact is a crash. Feed it the acceleration magnitude (m/s²) of each
 * sample; it returns the impact force when a crash is detected, otherwise null.
 *
 *   1. Free-fall: magnitude below [FREE_FALL_THRESHOLD] (gravity mostly absent).
 *   2. Impact: magnitude above [IMPACT_THRESHOLD] while still in free-fall.
 *
 * A reading between the two thresholds cancels the free-fall (an ordinary movement, not a drop
 * straight into an impact), and a crash is reported at most once per [COOLDOWN_MS].
 */
class CrashAlgorithm {
    private var inFreeFall = false
    private var lastCrashTime = 0L

    /** The impact force if this sample completes a crash, else null. */
    fun onSample(magnitude: Float, nowMs: Long): Float? {
        if (magnitude < FREE_FALL_THRESHOLD) inFreeFall = true

        var crash: Float? = null
        if (inFreeFall && magnitude > IMPACT_THRESHOLD) {
            inFreeFall = false
            if (nowMs - lastCrashTime > COOLDOWN_MS) {
                lastCrashTime = nowMs
                crash = magnitude
            }
        }
        if (magnitude in FREE_FALL_THRESHOLD..IMPACT_THRESHOLD) inFreeFall = false
        return crash
    }

    companion object {
        const val FREE_FALL_THRESHOLD = 3.0f    // m/s² — near-zero g
        const val IMPACT_THRESHOLD = 25.0f      // m/s² — ~2.5g spike
        const val COOLDOWN_MS = 30_000L
    }
}

/**
 * A vigorous shake, repeated: [MIN_SHAKES] hard readings, each at least [SLOP_TIME_MS] after the
 * last counted one, with no gap of more than [COUNT_RESET_TIME_MS] between them. Feed it the
 * total g-force of each sample (1.0 = just gravity); it returns true when the last shake completes
 * the gesture.
 */
class ShakeAlgorithm {
    private var lastShakeTimestamp = 0L
    private var shakeCount = 0

    fun onSample(gForce: Float, nowMs: Long): Boolean {
        if (gForce <= SHAKE_THRESHOLD_G) return false

        // Too close to the previous shake: part of the same movement, not a new shake
        if (lastShakeTimestamp + SLOP_TIME_MS > nowMs) return false
        // Too long since the previous shake: start counting again
        if (lastShakeTimestamp + COUNT_RESET_TIME_MS < nowMs) shakeCount = 0

        lastShakeTimestamp = nowMs
        shakeCount++
        if (shakeCount >= MIN_SHAKES) {
            shakeCount = 0
            return true
        }
        return false
    }

    companion object {
        // Raised from 12 m/s² (~1.22 g), then from 16 (~1.63 g): walking, a bumpy ride, pocketing the phone or
        // swinging it up and down like a door could repeat seven times; a deliberate shake still passes easily
        const val SHAKE_THRESHOLD_G = 20.0f / 9.8f   // ~2.04 g
        const val SLOP_TIME_MS = 500L
        const val COUNT_RESET_TIME_MS = 1000L   // a real shake counts every 0.5-0.7 s; a slow swing is slower than that
        const val MIN_SHAKES = 7
    }
}
