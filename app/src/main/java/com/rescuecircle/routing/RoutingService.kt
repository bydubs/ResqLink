package com.rescuecircle.routing

import android.content.Context
import android.util.Log
import com.rescuecircle.BuildConfig
import com.rescuecircle.model.RouteResult
import com.rescuecircle.routing.graph.BundledRoadGraph
import com.rescuecircle.routing.graph.LocalGraphRouteProvider
import com.rescuecircle.routing.graph.LocalGraphTravelTimeProvider
import com.rescuecircle.utils.AppScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * Single entry point for routing. Takes the first road route from the network [providers], the next one joining if the first is slow or fails (the offline map last),
 * and snaps the ends of whatever it gets onto the real A/B points.
 *
 * The direct line is separate from the chain: it never fails and is not a road route, so it is
 * always offered as an explicit extra rather than a silent fallback.
 */
class RoutingService(
    private val providers: List<RouteProvider>,
    private val alternativeProvider: AlternativeRouteProvider? = null,
    private val offlineAlternativeProvider: AlternativeRouteProvider? = null,
    private val direct: DirectLineRouteProvider = DirectLineRouteProvider(),
    private val travelTimes: TravelTimeProvider? = null,
    private val cache: RouteCache? = null,
    /** How long a network provider gets before the next one takes over; the offline map is never limited. */
    private val networkTimeoutMs: Long = NETWORK_TIMEOUT_MS,
    /** How long the first network provider is alone before the next one is also asked (sooner if it fails). */
    private val hedgeMs: Long = HEDGE_MS,
    private val ruleFree: LocalGraphRouteProvider? = null
) {

    /**
     * Runs [block] for at most [networkTimeoutMs]. A blocking HTTP call can't be cancelled, so it
     * runs in [AppScope] and is abandoned (finishing in the background) rather than waited for.
     */
    private suspend fun <T> withDeadline(block: suspend () -> T?): T? =
        withTimeoutOrNull(networkTimeoutMs) { AppScope.async { block() }.await() }

    /**
     * First road route any provider can produce. If every provider fails, the last good route to
     * this destination from the offline cache (flagged by [RouteResult.isCached]); null if there
     * is none or the destination is unset.
     */
    suspend fun getRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? {
        if (!hasDestination(toLat, toLon)) {
            Log.w(TAG, "getRoute skipped — destination is 0,0 (no GPS fix yet)")
            return null
        }
        // The first road route wins. The next provider is asked as soon as the one before fails, or after [hedgeMs] of silence, so a slow
        // or refused one costs little (one after the other, two stuck ones took 14 s). The offline map is the fallback.
        val network = providers.filter { it.name != LocalGraphRouteProvider.SOURCE }
        val local = providers.firstOrNull { it.name == LocalGraphRouteProvider.SOURCE }
        val won = if (network.isEmpty()) null else coroutineScope {
            val answers = Channel<Pair<RouteProvider, RouteResult?>>(network.size)
            val answered = List(network.size) { CompletableDeferred<Unit>() }
            network.forEachIndexed { i, p ->
                launch {
                    // Each provider starts when the one before it has failed, or is still silent after [hedgeMs]: a slow one costs
                    // little, and the quota-limited routers are not both hit on every request
                    if (i > 0) withTimeoutOrNull(hedgeMs) { answered[i - 1].await() }
                    val r = withDeadline { p.route(fromLat, fromLon, toLat, toLon) }
                    if (r == null) answered[i].complete(Unit)   // only a failure releases the next one early
                    answers.send(p to r)
                }
            }
            var first: Pair<RouteProvider, RouteResult>? = null
            repeat(network.size) {
                if (first == null) {
                    val (p, r) = answers.receive()
                    if (r != null) first = p to r else Log.i(TAG, "${p.name} had no route")
                }
            }
            coroutineContext.job.cancelChildren()   // the slower ones are not waited for
            first
        } ?: local?.route(fromLat, fromLon, toLat, toLon)?.let { local to it }
        if (won != null) {
            val (provider, result) = won
            val connected = result.connectedTo(fromLat, fromLon, toLat, toLon).copy(source = result.source ?: provider.name)
            cache?.put(toLat, toLon, connected)
            return connected
        }
        Log.e(TAG, "All routing providers failed")
        val saved = cache?.get(fromLat, fromLon, toLat, toLon)?.connectedTo(fromLat, fromLon, toLat, toLon)
        if (saved != null) Log.i(TAG, "Using the saved route from the offline cache")
        return saved
    }

    /**
     * A second, different road route, or null if unavailable. The offline alternative is only
     * used when the main route is itself offline ([mainSource] is [LocalGraphRouteProvider.SOURCE]):
     * its times use different assumed speeds from a live router's, so the two can't be compared.
     */
    suspend fun getAlternativeRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double,
        mainSource: String? = null
    ): RouteResult? {
        val online = getOnlineAlternative(fromLat, fromLon, toLat, toLon)
        if (online != null || mainSource != LocalGraphRouteProvider.SOURCE) return online
        return getOfflineAlternative(fromLat, fromLon, toLat, toLon)
    }

    /** The live router's alternative. It doesn't depend on the main route, so it can run beside it. */
    suspend fun getOnlineAlternative(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? {
        if (!hasDestination(toLat, toLon) || alternativeProvider == null) return null
        return withDeadline { alternativeProvider.alternativeRoute(fromLat, fromLon, toLat, toLon) }
            ?.connectedTo(fromLat, fromLon, toLat, toLon)
    }

    /** The bundled road map's alternative, for when the main route is itself offline. */
    suspend fun getOfflineAlternative(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? {
        if (!hasDestination(toLat, toLon)) return null
        return offlineAlternativeProvider?.alternativeRoute(fromLat, fromLon, toLat, toLon)
            ?.connectedTo(fromLat, fromLon, toLat, toLon)
    }

    /**
     * The bundled road map's route alone, with no network wait, or null when the trip is outside
     * the map. Used as a quick first answer while the live providers are still working.
     */
    suspend fun getOfflineRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult? {
        if (!hasDestination(toLat, toLon)) return null
        val local = providers.firstOrNull { it.name == LocalGraphRouteProvider.SOURCE } ?: return null
        return local.route(fromLat, fromLon, toLat, toLon)
            ?.connectedTo(fromLat, fromLon, toLat, toLon)
            ?.copy(source = LocalGraphRouteProvider.SOURCE)
    }

    /** Road seconds to each of [destinations], or null if unavailable (see [TravelTimeProvider]). */
    suspend fun travelTimesFrom(
        fromLat: Double, fromLon: Double,
        destinations: List<Pair<Double, Double>>
    ): List<Double?>? = travelTimes?.durationsFrom(fromLat, fromLon, destinations)

    /** True when the latest [travelTimesFrom] answer was an offline estimate. */
    val travelTimesApproximate: Boolean get() = travelTimes?.lastAnswerApproximate ?: false

    /**
     * The emergency route: the roads without their rules (one-ways, turns) from the bundled map,
     * or the straight line when the trip is outside it. Never null.
     */
    suspend fun emergencyRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult = ruleFree?.ruleFreeRoute(fromLat, fromLon, toLat, toLon)
        ?: directRoute(fromLat, fromLon, toLat, toLon)

    /** Straight line, no network. */
    fun directRoute(
        fromLat: Double, fromLon: Double,
        toLat: Double, toLon: Double
    ): RouteResult = direct.directRoute(fromLat, fromLon, toLat, toLon)

    private fun hasDestination(lat: Double, lon: Double) = !(lat == 0.0 && lon == 0.0)

    companion object {
        private const val TAG = "Routing"
        private const val NETWORK_TIMEOUT_MS = 7_000L
        private const val HEDGE_MS = 2_000L
        private const val ORS_BASE_URL = "https://api.openrouteservice.org/"

        /** The production chain: ORS (if keyed), then OSRM, then the bundled road map. */
        fun create(context: Context): RoutingService {
            val ors = OrsRouteProvider(
                api = Retrofit.Builder()
                    .baseUrl(ORS_BASE_URL)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                    .create(OrsApi::class.java),
                apiKey = BuildConfig.ORS_API_KEY
            )
            val osrm = OsrmRouteProvider(context.applicationContext, BuildConfig.OSRM_BASE_URL)
            // Last resort, no internet needed: A* on the road network bundled in the APK
            val local = LocalGraphRouteProvider { BundledRoadGraph.get(context) }
            return RoutingService(
                providers = listOf(ors, osrm, local),
                alternativeProvider = ors,
                offlineAlternativeProvider = local,
                ruleFree = local,
                // Road times to rank incidents: OSRM when online, otherwise the bundled road map
                travelTimes = ChainedTravelTimeProvider(listOf(
                    OsrmTableProvider(BuildConfig.OSRM_BASE_URL),
                    LocalGraphTravelTimeProvider { BundledRoadGraph.get(context) }
                )),
                cache = RouteCache(PrefsRouteCacheStore(context))
            )
        }
    }
}
