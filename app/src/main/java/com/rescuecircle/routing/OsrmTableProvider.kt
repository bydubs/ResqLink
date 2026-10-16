package com.rescuecircle.routing

import android.util.Log
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * OSRM `table` service: one request gives the road travel time from the responder to every
 * incident. [routeBaseUrl] is the same prefix the route provider uses
 * (e.g. https://host/route/v1/driving/); the table URL is derived from it.
 */
class OsrmTableProvider(
    private val routeBaseUrl: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
) : TravelTimeProvider {

    override suspend fun durationsFrom(
        fromLat: Double, fromLon: Double,
        destinations: List<Pair<Double, Double>>
    ): List<Double?>? {
        if (destinations.isEmpty()) return emptyList()
        if (destinations.size > MAX_DESTINATIONS) return null
        val url = buildUrl(routeBaseUrl, fromLat, fromLon, destinations) ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url).header("User-Agent", com.rescuecircle.utils.HttpIdentity.userAgent()).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "OSRM table HTTP ${response.code}")
                        return@use null
                    }
                    parseDurations(response.body?.string().orEmpty(), destinations.size)
                }
            } catch (e: Exception) {
                Log.w(TAG, "OSRM table failed: ${e.message}")
                null
            }
        }
    }

    companion object {
        private const val TAG = "OSRMTable"
        /** The public OSRM servers cap a request at about 100 coordinates. */
        const val MAX_DESTINATIONS = 90

        /**
         * `…/table/v1/driving/lon,lat;lon,lat…?sources=0&annotations=duration`, with the responder
         * as coordinate 0. Null if [routeBaseUrl] isn't a `/route/v1/` prefix this can convert.
         */
        internal fun buildUrl(
            routeBaseUrl: String,
            fromLat: Double, fromLon: Double,
            destinations: List<Pair<Double, Double>>
        ): String? {
            if (!routeBaseUrl.contains("/route/v1/")) return null
            val base = routeBaseUrl.replace("/route/v1/", "/table/v1/").let { if (it.endsWith("/")) it else "$it/" }
            fun c(lat: Double, lon: Double) = String.format(Locale.US, "%.6f,%.6f", lon, lat)
            val coords = (listOf(fromLat to fromLon) + destinations).joinToString(";") { c(it.first, it.second) }
            return "$base$coords?sources=0&annotations=duration"
        }

        /**
         * The first row of OSRM's `durations` matrix (responder → each destination), without the
         * responder's own column. Null when the response isn't `Ok` or isn't the expected shape.
         */
        internal fun parseDurations(json: String, expected: Int): List<Double?>? = try {
            val root = JsonParser.parseString(json).asJsonObject
            if (root.get("code")?.asString != "Ok") null
            else {
                val row = root.getAsJsonArray("durations").get(0).asJsonArray
                if (row.size() != expected + 1) null
                else (1..expected).map { i -> row.get(i).takeIf { !it.isJsonNull }?.asDouble }
            }
        } catch (e: Exception) {
            null
        }
    }
}
