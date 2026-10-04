package com.rescuecircle.routing

import android.content.Context
import android.util.Log
import com.rescuecircle.model.RouteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.bonuspack.routing.OSRMRoadManager
import org.osmdroid.bonuspack.routing.Road
import org.osmdroid.util.GeoPoint

/**
 * OSRM road routes via OSMBonusPack. [baseUrl] is the full route prefix (BuildConfig.OSRM_BASE_URL)
 * — the public FOSSGIS server by default, which is rate-limited and not meant for production;
 * point OSRM_BASE_URL (local.properties) at a self-hosted OSRM with the Philippines extract.
 */
class OsrmRouteProvider(
    private val context: Context,
    private val baseUrl: String
) : RouteProvider {

    override val name = "osrm"

    override suspend fun route(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? = withContext(Dispatchers.IO) {
        try {
            val roadManager = OSRMRoadManager(context, context.packageName)
            // OSMBonusPack requests <service><mean>; baseUrl is the full route prefix
            roadManager.setService(baseUrl)
            roadManager.setMean("")

            val road = roadManager.getRoad(arrayListOf(GeoPoint(fromLat, fromLon), GeoPoint(toLat, toLon)))
            if (road.mStatus != Road.STATUS_OK) {
                Log.w(TAG, "OSRM road status: ${road.mStatus}")
                return@withContext null
            }
            RouteResult(
                points      = road.mRouteHigh.map { it.latitude to it.longitude },
                distanceM   = road.mLength * 1000.0, // km → metres
                durationSec = road.mDuration,
                steps       = road.mNodes.mapNotNull { it.mInstructions }.filter { it.isNotBlank() }
            )
        } catch (e: Exception) {
            Log.e(TAG, "OSRM route failed: ${e.message}")
            null
        }
    }

    private companion object { const val TAG = "OSRM" }
}
