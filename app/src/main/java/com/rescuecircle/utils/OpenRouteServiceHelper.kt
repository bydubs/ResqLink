package com.rescuecircle.utils

import android.content.Context
import android.util.Log
import com.google.gson.annotations.SerializedName
import com.rescuecircle.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.bonuspack.routing.OSRMRoadManager
import org.osmdroid.bonuspack.routing.Road
import org.osmdroid.util.GeoPoint
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * OpenRouteService — routing API for Admin tracking.
 * Used to draw a route from admin/dispatcher location to an incident.
 * API docs: https://openrouteservice.org/dev/#/api-docs
 *
 * Register at https://openrouteservice.org and put your key in BuildConfig.ORS_API_KEY
 */
object OpenRouteServiceHelper {

    private const val TAG      = "ORS"
    private const val BASE_URL = "https://api.openrouteservice.org/"

    // ── Retrofit models ────────────────────────────────────────────────────

    data class RouteOptions(
        @SerializedName("target_count") val targetCount: Int = 2,
        @SerializedName("weight_factor") val weightFactor: Double = 1.6
    )

    data class RouteRequest(
        val coordinates: List<List<Double>>,
        val instructions: Boolean = false,
        val units: String = "m",
        // -1 = unlimited snap radius; without this ORS returns error 2010
        // ("could not find routable point") whenever A or B is far from a mapped road.
        val radiuses: List<Double> = listOf(-1.0, -1.0),
        @SerializedName("alternative_routes") val alternativeRoutes: RouteOptions? = null
    )

    data class Summary(
        val distance: Double?,
        val duration: Double?
    )

    data class DirectionsResponse(
        val features: List<Feature>?
    )

    data class Feature(
        val geometry: Geometry?,
        val properties: Properties?
    )

    data class Geometry(
        val coordinates: List<List<Double>>?           // [[lon,lat], …]
    )

    data class Properties(
        val summary: Summary?,
        val segments: List<Segment>?
    )

    data class Segment(
        val distance: Double?,
        val duration: Double?,
        val steps: List<Step>?
    )

    data class Step(
        val instruction: String?,
        val distance: Double?,
        val duration: Double?
    )

    // ── Retrofit interface ─────────────────────────────────────────────────

    interface OrsApi {
        @POST("v2/directions/driving-car/geojson")
        suspend fun getRoute(
            @Header("Authorization") apiKey: String,
            @Body body: RouteRequest
        ): DirectionsResponse
    }

    private val api: OrsApi by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OrsApi::class.java)
    }

    // ── Public API ─────────────────────────────────────────────────────────

    /**
     * Result of a successful route calculation.
     * @param points  list of [lat, lon] pairs forming the polyline.
     * @param distanceM  total distance in metres.
     * @param durationSec  estimated travel time in seconds.
     * @param steps  human-readable turn-by-turn steps (may be empty).
     */
    data class RouteResult(
        val points: List<Pair<Double, Double>>,
        val distanceM: Double,
        val durationSec: Double,
        val steps: List<String>
    )

    // Assumed average speed for the emergency direct route: lights & sirens, no traffic
    // queueing, not bound to the road graph's speed limits or congestion.
    private const val EMERGENCY_SPEED_M_PER_SEC = 13.9 // ~50 km/h

    /**
     * A straight point-to-point line from [fromLat,fromLon] to [toLat,toLon], ignoring the
     * road network entirely — no ORS/OSRM call, so it's always available even offline.
     *
     * ORS/OSRM route "driving-car" against the real road graph, which bakes in one-way
     * streets and turn restrictions; there is no public flag on either service to disable
     * that. An emergency responder running lights & sirens is legally allowed to deviate
     * from some of those rules, so this offers the direct path as an explicit alternative —
     * the responder follows it using their own judgment/lights, not turn-by-turn guidance.
     */
    fun directRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult {
        val distanceM = haversineM(fromLat, fromLon, toLat, toLon)
        return RouteResult(
            points      = listOf(fromLat to fromLon, toLat to toLon),
            distanceM   = distanceM,
            durationSec = distanceM / EMERGENCY_SPEED_M_PER_SEC,
            steps       = listOf(
                "🚨 Direct path — not a road route. Deviate from normal traffic rules " +
                "(one-ways, turn restrictions) only where legally permitted for emergency " +
                "response with lights & sirens."
            )
        )
    }

    /**
     * ORS/OSRM snap both ends of a route to the nearest road, so the returned polyline
     * rarely touches the exact A (responder) and B (victim) points — it can start/end
     * tens of metres away. Prepend/append the real points so the drawn line is truly
     * point-to-point, skipping either end if the route already starts/ends there.
     */
    private fun connectEndpoints(
        result: RouteResult,
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult {
        if (result.points.isEmpty()) return result
        val pts = result.points.toMutableList()

        val first = pts.first()
        if (haversineM(fromLat, fromLon, first.first, first.second) > 1.0) {
            pts.add(0, fromLat to fromLon)
        }

        val last = pts.last()
        if (haversineM(toLat, toLon, last.first, last.second) > 1.0) {
            pts.add(toLat to toLon)
        }

        return result.copy(points = pts)
    }

    private fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2).let { it * it }
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }

    /**
     * Calculate a driving route from [fromLat,fromLon] to [toLat,toLon].
     * Tries ORS first; falls back to OSRM (free, no key) if ORS fails.
     * Returns null only if both fail.
     *
     * @param context  needed only for OSRM fallback (user-agent string); pass null to skip OSRM.
     */
    suspend fun getRoute(
        fromLat: Double, fromLon: Double,
        toLat:   Double, toLon:   Double,
        context: Context? = null
    ): RouteResult? = withContext(Dispatchers.IO) {
        // ── Guard: destination must be valid ────────────────────────────────────
        if (toLat == 0.0 && toLon == 0.0) {
            Log.w(TAG, "getRoute skipped — destination is 0,0 (no GPS fix yet)")
            return@withContext null
        }

        // ── 1. Try ORS ──────────────────────────────────────────────────────────
        val orsResult = tryOrsRoute(fromLat, fromLon, toLat, toLon)
        if (orsResult != null) return@withContext orsResult

        // ── 2. Fallback: OSRM (free public server, no key required) ─────────────
        if (context != null) {
            Log.i(TAG, "ORS failed — falling back to OSRM")
            val osrmResult = tryOsrmRoute(context, fromLat, fromLon, toLat, toLon)
            if (osrmResult != null) return@withContext osrmResult
        }

        Log.e(TAG, "Both ORS and OSRM routing failed")
        null
    }

    private suspend fun tryOrsRoute(
        fromLat: Double, fromLon: Double,
        toLat:   Double, toLon:   Double
    ): RouteResult? = withContext(Dispatchers.IO) {
        try {
            val key = BuildConfig.ORS_API_KEY.trim()
            if (key.isBlank() || key == "YOUR_OPENROUTESERVICE_API_KEY") {
                Log.w(TAG, "ORS API key not configured — skipping ORS")
                return@withContext null
            }

            val body = RouteRequest(
                coordinates = listOf(
                    listOf(fromLon, fromLat),
                    listOf(toLon,   toLat)
                ),
                instructions = true
            )

            val response = api.getRoute(key, body)
            val feature  = response.features?.firstOrNull() ?: return@withContext null
            val coords   = feature.geometry?.coordinates   ?: return@withContext null
            val summary  = feature.properties?.summary
            val steps    = feature.properties?.segments
                ?.flatMap { seg -> seg.steps?.mapNotNull { it.instruction } ?: emptyList() }
                ?: emptyList()

            val points = coords.map { c -> Pair(c[1], c[0]) }
            Log.i(TAG, "✅ ORS Route: ${points.size} pts, " +
                    "${summary?.distance?.toInt()}m, ${summary?.duration?.toInt()}s")

            connectEndpoints(
                RouteResult(
                    points      = points,
                    distanceM   = summary?.distance  ?: 0.0,
                    durationSec = summary?.duration  ?: 0.0,
                    steps       = steps
                ),
                fromLat, fromLon, toLat, toLon
            )
        } catch (e: Exception) {
            Log.e(TAG, "ORS route failed: ${e.message}")
            null
        }
    }

    /**
     * OSRM fallback via OSMBonusPack. Uses BuildConfig.OSRM_BASE_URL — the public FOSSGIS
     * server by default, which is rate-limited and not meant for production; point
     * OSRM_BASE_URL (local.properties) at a self-hosted OSRM with the Philippines extract.
     */
    fun tryOsrmRoute(
        context: Context,
        fromLat: Double, fromLon: Double,
        toLat:   Double, toLon:   Double
    ): RouteResult? {
        return try {
            val roadManager = OSRMRoadManager(context, context.packageName)
            // OSMBonusPack requests <service><mean>; OSRM_BASE_URL is the full route prefix
            roadManager.setService(BuildConfig.OSRM_BASE_URL)
            roadManager.setMean("")

            val waypoints = arrayListOf(
                GeoPoint(fromLat, fromLon),
                GeoPoint(toLat,   toLon)
            )
            val road = roadManager.getRoad(waypoints)

            if (road.mStatus != Road.STATUS_OK) {
                Log.w(TAG, "OSRM road status: ${road.mStatus}")
                return null
            }

            val points = road.mRouteHigh.map { it.latitude to it.longitude }
            val distM  = road.mLength * 1000.0   // km → metres
            val durSec = road.mDuration

            Log.i(TAG, "✅ OSRM Route: ${points.size} pts, ${distM.toInt()}m, ${durSec.toInt()}s")

            connectEndpoints(
                RouteResult(
                    points      = points,
                    distanceM   = distM,
                    durationSec = durSec,
                    steps       = road.mNodes.mapNotNull { it.mInstructions }.filter { it.isNotBlank() }
                ),
                fromLat, fromLon, toLat, toLon
            )
        } catch (e: Exception) {
            Log.e(TAG, "OSRM route failed: ${e.message}")
            null
        }
    }

    /**
     * Get the second (alternative) road-following route.
     * Uses ORS alternative_routes param. Falls back to null if unavailable.
     */
    suspend fun getAlternativeRoute(
        fromLat: Double, fromLon: Double,
        toLat:   Double, toLon:   Double
    ): RouteResult? = withContext(Dispatchers.IO) {
        if (toLat == 0.0 && toLon == 0.0) return@withContext null
        try {
            val key = BuildConfig.ORS_API_KEY.trim()
            if (key.isBlank() || key == "YOUR_OPENROUTESERVICE_API_KEY") {
                return@withContext null
            }

            val body = RouteRequest(
                coordinates = listOf(
                    listOf(fromLon, fromLat),
                    listOf(toLon,   toLat)
                ),
                instructions = true,
                alternativeRoutes = RouteOptions(targetCount = 2)
            )

            val response = api.getRoute(key, body)

            // Try to get second route first, fall back to first if only one returned
            val features = response.features ?: return@withContext null
            val feature  = if (features.size >= 2) features[1] else return@withContext null

            val coords  = feature.geometry?.coordinates ?: return@withContext null
            val summary = feature.properties?.summary
            val steps   = feature.properties?.segments
                ?.flatMap { seg -> seg.steps?.mapNotNull { it.instruction } ?: emptyList() }
                ?: emptyList()

            val points = coords.map { c -> Pair(c[1], c[0]) }

            Log.i(TAG, "✅ Alt Route: ${points.size} points, " +
                    "${summary?.distance?.toInt()}m, ${summary?.duration?.toInt()}s")

            connectEndpoints(
                RouteResult(
                    points      = points,
                    distanceM   = summary?.distance  ?: 0.0,
                    durationSec = summary?.duration  ?: 0.0,
                    steps       = steps
                ),
                fromLat, fromLon, toLat, toLon
            )
        } catch (e: Exception) {
            // Alternative routes may not be supported on free tier — silently return null
            Log.w(TAG, "Alt route not available: ${e.message}")
            null
        }
    }

    /** Format distance in a human-readable way. */
    fun formatDistance(metres: Double): String = when {
        metres >= 1000 -> "${"%.1f".format(metres / 1000)} km"
        else           -> "${metres.toInt()} m"
    }

    /** Format duration in a human-readable way. */
    fun formatDuration(seconds: Double): String {
        val mins = (seconds / 60).toInt()
        return if (mins < 60) "$mins min" else "${mins / 60}h ${mins % 60}m"
    }
}

