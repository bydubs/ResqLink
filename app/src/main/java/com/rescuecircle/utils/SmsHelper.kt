package com.rescuecircle.utils

import android.content.Context
import android.telephony.SmsManager
import android.util.Log
import com.rescuecircle.model.CircleMember

/**
 * Handles composing, sending, and parsing RESCUE-protocol SMS.
 *
 * Protocol line (machine-parseable):
 *   RESCUE|displayName|latitude|longitude
 *
 * Full SMS also includes a human-readable OpenStreetMap link.
 * OSM link = https://www.openstreetmap.org/?mlat={lat}&mlon={lon}
 */
object SmsHelper {

    private const val TAG    = "SmsHelper"
    const val RESCUE_PREFIX  = "RESCUE|"

    // ── Send SOS to entire circle ──────────────────────────────
    fun sendSOS(
        context: Context,
        displayName: String,
        lat: Double,
        lon: Double,
        members: List<CircleMember>
    ) {
        val machineLine = "$RESCUE_PREFIX$displayName|$lat|$lon"
        val osmLink     = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon&zoom=16"
        val fullMsg     = "$machineLine\n\uD83D\uDEA8 SOS from $displayName!\n" +
                          "Map: $osmLink\nCoords: $lat, $lon"

        members.filter { it.phone.isNotBlank() }.forEach { m ->
            sendSms(context, m.phone, fullMsg)
        }
        Log.d(TAG, "SOS sent to ${members.size} members.")
    }

    // ── Send a single SMS (auto-splits if > 160 chars) ────────
    fun sendSms(context: Context, phone: String, message: String) {
        try {
            val sm    = SmsManager.getDefault()
            val parts = sm.divideMessage(message)
            if (parts.size == 1) sm.sendTextMessage(phone, null, message, null, null)
            else sm.sendMultipartTextMessage(phone, null, parts, null, null)
            Log.d(TAG, "SMS → $phone")
        } catch (e: Exception) {
            Log.e(TAG, "SMS failed: ${e.message}")
        }
    }

    // ── Parse incoming SMS body ────────────────────────────────
    /**
     * Returns [prefix, name, lat, lon] array or null if not a RESCUE message.
     */
    fun parseRescueSms(body: String?): Array<String>? {
        if (body == null || !body.contains(RESCUE_PREFIX)) return null
        body.lines().forEach { line ->
            if (line.startsWith(RESCUE_PREFIX)) {
                val parts = line.split("|")
                if (parts.size >= 4) return parts.toTypedArray()
            }
        }
        return null
    }
}
