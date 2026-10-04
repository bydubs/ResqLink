package com.rescuecircle.service

import com.rescuecircle.utils.OfflineAlertPolicy
import com.rescuecircle.utils.SmsHelper

/**
 * When the phone going dark (no data/Wi-Fi, GPS switched off) should text the emergency contacts.
 * The state and rules only — the service reports what it observes and does what this says.
 *
 *  - Losing the connection starts a grace period (a tunnel isn't an emergency); if the phone is
 *    still offline when it ends, one alert goes out per outage ([OfflineAlertPolicy]).
 *  - Switching GPS off while online triggers a "GPS turned off" SMS and SOS; while already offline it
 *    is the "everything is off" case and sends one combined alert, not repeated until GPS or the
 *    connection comes back.
 */
class DeviceAlertLogic(private val policy: OfflineAlertPolicy = OfflineAlertPolicy()) {

    private var bothOffAlerted = false

    enum class GpsAction {
        NONE,
        /** GPS went off while online: text the contacts and raise an SOS. */
        GPS_OFF_SMS_AND_SOS,
        /** GPS went off while already offline: send the combined "GPS and internet are off" alert. */
        NO_GPS_NO_INTERNET_ALERT
    }

    /** A network with internet came up. */
    fun networkAvailable(nowMs: Long) {
        policy.onConnectivity(true, nowMs)
        bothOffAlerted = false
    }

    /**
     * A network was lost. Returns true if the phone is now completely offline, meaning the grace
     * period has started and [graceElapsed] should be asked once it ends. Losing just one of
     * Wi-Fi/data while the other still works does nothing.
     */
    fun networkLost(nowMs: Long, offline: Boolean): Boolean {
        if (!offline) return false
        policy.onConnectivity(false, nowMs)
        return true
    }

    /** The grace period ended: the alert to send now, or null if there is none to send. */
    fun graceElapsed(nowMs: Long, offline: Boolean, gpsOn: Boolean): SmsHelper.DeviceAlert? {
        if (offline && policy.shouldAlert(nowMs) && !bothOffAlerted) {
            if (!gpsOn) bothOffAlerted = true
            return if (gpsOn) SmsHelper.DeviceAlert.NO_INTERNET else SmsHelper.DeviceAlert.NO_GPS_NO_INTERNET
        }
        return null
    }

    /** The GPS provider was switched [wasOn] → [isOn]; [offline] is whether the phone has no internet. */
    fun gpsChanged(wasOn: Boolean, isOn: Boolean, offline: Boolean): GpsAction {
        var action = GpsAction.NONE
        if (wasOn && !isOn) {
            if (offline) {
                // Already without internet, so this is the "everything is off" case
                if (!bothOffAlerted) {
                    bothOffAlerted = true
                    action = GpsAction.NO_GPS_NO_INTERNET_ALERT
                }
            } else {
                action = GpsAction.GPS_OFF_SMS_AND_SOS
            }
        }
        if (isOn) bothOffAlerted = false
        return action
    }
}

/** The text of the foreground-service notification. */
object ServiceStatusText {
    fun of(gpsOn: Boolean, networkOn: Boolean, accuracyM: Float?, unsent: Int): String {
        val mode = when {
            gpsOn && networkOn -> "A-GPS Mode: ${accuracyM?.toInt() ?: "---"}m"
            gpsOn && !networkOn -> "GPS Mode: ${accuracyM?.toInt() ?: "---"}m"
            !gpsOn && !networkOn -> "SMS Fallback Mode Activated"
            else -> "GPS Disabled - Network Only"
        }
        // Say so in the notification too when something hasn't reached the server yet
        return if (unsent > 0) "$mode · $unsent unsent" else mode
    }
}
