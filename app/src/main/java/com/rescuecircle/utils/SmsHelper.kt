package com.rescuecircle.utils

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.rescuecircle.receiver.SmsSentReceiver
import android.util.Log
import com.rescuecircle.BuildConfig
import kotlinx.coroutines.launch
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

object SmsHelper {

    private const val TAG = "SmsHelper"
    const val RESCUE_PREFIX = "RESCUE|"

    /** A fix older than this is labelled "last known" in SOS texts. */
    const val STALE_LOCATION_MS = 5 * 60_000L

    // Always use '.' as decimal separator — a device locale like fil/de/es would
    // otherwise produce "14,59950", breaking URLs and parseRescueSms().
    private fun fmt(value: Double, decimals: Int) = String.format(Locale.US, "%.${decimals}f", value)

    // ── Format coordinates as plain text fallback ─────────────────────────────
    fun formatCoords(lat: Double, lon: Double): String = "${fmt(lat, 5)}, ${fmt(lon, 5)}"

    /**
     * Location line for an SOS text.
     * @param place  resolved place/coords text, or null when there is no fix at all.
     * @param ageMs  how old the fix is.
     */
    fun formatSosLocation(place: String?, ageMs: Long): String = when {
        place == null                  -> "Location unavailable (no GPS fix)"
        ageMs >= STALE_LOCATION_MS     -> "$place (last known, ${formatAge(ageMs)} ago)"
        else                           -> place
    }

    fun formatAge(ageMs: Long): String {
        val mins = ageMs / 60_000
        return when {
            mins < 60      -> "$mins min"
            mins < 48 * 60 -> "${mins / 60} h"
            else           -> "${mins / (24 * 60)} days"
        }
    }

    // ── Reverse geocode lat/lon → human-readable place + exact coords ──────────
    /**
     * "Place (lat, lon)", or just "lat, lon" when no place name is available. Goes through the
     * shared [PlaceNames] resolver, which caches and rate-limits the Nominatim requests, so it is
     * cheap to call and never waits on the network for a position it has seen recently.
     */
    fun getLocationName(lat: Double, lon: Double): String = PlaceNames.resolver.resolve(lat, lon)

    /** One Nominatim reverse-geocoding request. Use [getLocationName]; this does no caching or rate limiting. */
    fun fetchPlace(lat: Double, lon: Double): Geocode {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(
                "https://nominatim.openstreetmap.org/reverse" +
                "?lat=${fmt(lat, 5)}&lon=${fmt(lon, 5)}&format=json&addressdetails=1"
            ).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept-Language", "en")
            conn.connectTimeout = 4000
            conn.readTimeout    = 4000
            when (val code = conn.responseCode) {
                200 -> parsePlaceName(conn.inputStream.bufferedReader().readText())
                    ?.let { Geocode.Place(it) } ?: Geocode.NoPlace
                429, 403 -> { Log.w(TAG, "Nominatim refused the request (HTTP $code) — backing off"); Geocode.Failed(refused = true) }
                else -> { Log.w(TAG, "Nominatim HTTP $code"); Geocode.Failed() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Reverse geocode failed: ${e.message}")
            Geocode.Failed()
        } finally {
            conn?.disconnect()
        }
    }

    /** Identifies the app to Nominatim, as its usage policy requires (a stock library agent is not allowed). */
    private val USER_AGENT = HttpIdentity.userAgent()

    /** "Road, Suburb, City" from a Nominatim reverse-geocoding response, or null if it has no usable address. */
    fun parsePlaceName(json: String): String? = try {
        val addr = JsonParser.parseString(json).asJsonObject.getAsJsonObject("address")
        fun field(vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
            addr?.get(k)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
        }
        listOfNotNull(
            field("road"),
            field("suburb", "village", "neighbourhood"),
            field("city", "town", "municipality")
        ).joinToString(", ").takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    // ── 3 rotating message templates (coordinates only, no links) ──────────────
    private val MESSAGE_TEMPLATES = listOf<(String, String, String, String) -> String>(
        // template 0
        { recipient, name, coords, reason ->
            "$recipient, $name needs help. $reason. $coords"
        },
        // template 1
        { recipient, name, coords, reason ->
            "Hi $recipient. $name sent an emergency. $reason. $coords"
        },
        // template 2
        { recipient, name, coords, reason ->
            "$recipient please respond. $name triggered $reason. $coords"
        }
    )

    // ── Build SOS message ──────────────────────────────────────────────────────
    fun buildSosMessage(
        name: String,
        lat: Double,
        lon: Double,
        reason: String = "SOS",
        recipientName: String = "",
        locationLink: String? = null,   // kept for API compatibility, ignored in SMS
        templateIndex: Int = 0
    ): String {
        val location       = locationLink?.takeIf { it.isNotBlank() } ?: getLocationName(lat, lon)
        val reasonText     = reason.lowercase().replaceFirstChar { it.uppercase() }.trimEnd('!')
        val recipientFirst = recipientName.trim().split(" ").firstOrNull() ?: recipientName.trim()
        return if (recipientFirst.isNotBlank()) {
            MESSAGE_TEMPLATES[templateIndex % MESSAGE_TEMPLATES.size](recipientFirst, name, location, reasonText)
        } else {
            MESSAGE_TEMPLATES[0]("", name, location, reasonText)
        }
    }

    /** Automatic "the phone went dark" alerts, as opposed to a help request. */
    enum class DeviceAlert {
        /** Mobile data and Wi-Fi are both off (GPS still on). */
        NO_INTERNET,
        /** GPS is off as well as mobile data and Wi-Fi. */
        NO_GPS_NO_INTERNET
    }

    /**
     * Text sent to an emergency contact when the phone loses its connection. [location] is the
     * last tracked position (see [formatSosLocation]) so the contact knows where to look.
     */
    fun buildDeviceAlertMessage(alert: DeviceAlert, name: String, location: String, recipientName: String = ""): String {
        val first  = recipientName.trim().split(" ").firstOrNull().orEmpty()
        val prefix = if (first.isNotBlank()) "$first, " else ""
        val what = when (alert) {
            DeviceAlert.NO_INTERNET        -> "$name has no internet (mobile data and Wi-Fi are off)."
            DeviceAlert.NO_GPS_NO_INTERNET -> "$name's GPS and internet are both off (no GPS, mobile data or Wi-Fi)."
        }
        return "$prefix$what Last tracked location: $location"
    }

    // ── Build full OSM URL (used outside SMS — maps, Firestore, etc.) ─────────
    fun buildOsmUrl(lat: Double, lon: Double): String {
        val latStr = fmt(lat, 6)
        val lonStr = fmt(lon, 6)
        return "https://www.openstreetmap.org/?mlat=$latStr&mlon=$lonStr&zoom=16"
    }

    // ── Get SmsManager ────────────────────────────────────────────────────────
    /**
     * The SmsManager to send with. On a dual-SIM phone whose default SMS SIM is "ask every
     * time" there is no default subscription, and sending with the default manager can fail
     * silently, so fall back to the first active SIM.
     */
    @Suppress("DEPRECATION")
    private fun getSmsManager(context: Context): SmsManager {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val defaultSub = SubscriptionManager.getDefaultSmsSubscriptionId()
            if (defaultSub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                return SmsManager.getSmsManagerForSubscriptionId(defaultSub)
            }
            firstActiveSubscriptionId(context)?.let {
                Log.w(TAG, "No default SMS SIM — sending with active SIM (subscription $it)")
                return SmsManager.getSmsManagerForSubscriptionId(it)
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
        } else {
            SmsManager.getDefault()
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun firstActiveSubscriptionId(context: Context): Int? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED) return null
        return try {
            context.getSystemService(SubscriptionManager::class.java)
                ?.activeSubscriptionInfoList?.firstOrNull()?.subscriptionId
        } catch (e: Exception) { null }
    }

    /** One broadcast per message part, so [SmsSentReceiver] reports each part's result. */
    private fun sentIntents(context: Context, phone: String, count: Int): ArrayList<PendingIntent> =
        ArrayList((0 until count).map { part ->
            PendingIntent.getBroadcast(
                context,
                (phone.hashCode() * 31 + part) and 0x7fffffff,
                Intent(context, SmsSentReceiver::class.java)
                    .setAction(SmsSentReceiver.ACTION_SMS_SENT)
                    .putExtra(SmsSentReceiver.EXTRA_PHONE, phone),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        })

    // ── Send SMS (auto-splits if > 160 chars) ─────────────────────────────────
    /** True when the system accepted the text for sending; false when it threw (a send failing later is not seen here). */
    fun sendSms(context: Context, phone: String, message: String): Boolean {
        try {
            val sm    = getSmsManager(context)
            val parts = sm.divideMessage(message)
            val sent  = sentIntents(context, phone, parts.size)
            if (parts.size == 1) sm.sendTextMessage(phone, null, message, sent[0], null)
            else sm.sendMultipartTextMessage(phone, null, parts, sent, null)
            if (BuildConfig.DEBUG) Log.d(TAG, "SMS -> $phone (${parts.size} part(s)): $message")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "SMS failed: ${e.message}")
            return false
        }
    }

    // ── Send offline incident report via SMS ──────────────────────────────────
    fun sendReportSms(
        context: Context,
        phone: String,
        displayName: String,
        type: String,
        description: String,
        lat: Double,
        lon: Double,
        victimName: String = ""
    ) {
        AppScope.launch {
            val victim   = if (victimName.isNotBlank()) " Victim: $victimName." else ""
            val typeCap  = type.replaceFirstChar { it.uppercase() }
            val location = getLocationName(lat, lon)
            val msg      = "$displayName reported $typeCap.$victim $description. $location"
            sendSms(context, phone, msg)
            if (BuildConfig.DEBUG) Log.d(TAG, "Offline report SMS -> $phone")
        }
    }

    // ── Parse incoming SMS body ───────────────────────────────────────────────
    fun parseRescueSms(body: String?): Array<String>? {
        if (body == null) return null

        // New format: "...14.59950, 120.98420"
        val coordMatch = Regex("""(-?\d{1,3}\.\d{4,}),\s*(-?\d{1,3}\.\d{4,})""").find(body)
        if (coordMatch != null) {
            // Try to extract sender name from message
            val nameMatch = Regex("""^(?:\w*,\s*|Hi \w*\.\s+|\w+ please respond\.\s+)?(.+?)\s+(?:needs help|sent an emergency|triggered)""")
                .find(body)
            val name = nameMatch?.groupValues?.getOrNull(1)?.trim() ?: ""
            return arrayOf("RC", name, coordMatch.groupValues[1], coordMatch.groupValues[2])
        }

        // OSM URL fallback
        val osmCoord = Regex("""mlat=(-?\d+\.\d+)&mlon=(-?\d+\.\d+)""").find(body)
        if (osmCoord != null) {
            return arrayOf("RC", "", osmCoord.groupValues[1], osmCoord.groupValues[2])
        }

        // geo: fallback
        val geoMatch = Regex("""geo:(-?\d+\.\d+),(-?\d+\.\d+)""").find(body)
        if (geoMatch != null) {
            return arrayOf("RC", "", geoMatch.groupValues[1], geoMatch.groupValues[2])
        }

        // Legacy: RESCUE|name|lat|lon
        body.lines().forEach { line ->
            if (line.startsWith(RESCUE_PREFIX)) {
                val parts = line.split("|")
                if (parts.size >= 4) return parts.toTypedArray()
            }
        }
        return null
    }
}
