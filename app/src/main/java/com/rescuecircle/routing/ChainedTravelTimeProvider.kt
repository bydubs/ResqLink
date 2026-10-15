package com.rescuecircle.routing

/**
 * Tries each provider in order and uses the first that answers (a non-null result), the way
 * RoutingService chains route providers: e.g. OSRM when online, the bundled road map when not.
 * Entries a provider reports as unreachable (null in its list) are not retried elsewhere — the
 * two sources would not agree on what's reachable, and mixing them would muddle the ranking.
 */
class ChainedTravelTimeProvider(
    private val providers: List<TravelTimeProvider>
) : TravelTimeProvider {

    @Volatile override var lastAnswerApproximate: Boolean = false
        private set

    override suspend fun durationsFrom(
        fromLat: Double, fromLon: Double,
        destinations: List<Pair<Double, Double>>
    ): List<Double?>? {
        for (provider in providers) {
            val result = provider.durationsFrom(fromLat, fromLon, destinations)
            if (result != null) {
                lastAnswerApproximate = provider.lastAnswerApproximate
                return result
            }
        }
        return null
    }
}
