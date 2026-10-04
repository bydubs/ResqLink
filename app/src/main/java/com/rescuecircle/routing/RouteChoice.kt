package com.rescuecircle.routing

import com.rescuecircle.model.RouteResult

/** Which of the two road routes to follow. The direct line is a separate, explicit option. */
enum class RoadChoice { MAIN, ALT }

/** The recommended road route, and how much time it saves over the other one (0 if only one exists). */
data class RouteRecommendation(val best: RoadChoice, val savedSec: Double)

object RouteChoice {
    /** The alternative must beat the main route by at least this much, or by [MIN_GAIN_FRACTION]. */
    const val MIN_GAIN_SEC = 30.0
    const val MIN_GAIN_FRACTION = 0.05

    /**
     * Picks the quicker road route. The main route is what the router thinks is best, so the
     * alternative only wins when it is clearly faster — a few seconds' difference isn't worth
     * switching the responder to a route the router ranked second.
     *
     * A route with no usable duration can't be compared, so it never beats one that has one.
     */
    fun recommend(main: RouteResult?, alt: RouteResult?): RouteRecommendation? {
        val mainOk = main != null && main.durationSec > 0.0
        val altOk  = alt != null && alt.durationSec > 0.0
        return when {
            main == null && alt == null -> null
            main == null -> RouteRecommendation(RoadChoice.ALT, 0.0)
            alt == null || !altOk -> RouteRecommendation(RoadChoice.MAIN, 0.0)
            !mainOk -> RouteRecommendation(RoadChoice.ALT, 0.0)
            else -> {
                val saved = main.durationSec - alt.durationSec
                val needed = maxOf(MIN_GAIN_SEC, main.durationSec * MIN_GAIN_FRACTION)
                if (saved >= needed) RouteRecommendation(RoadChoice.ALT, saved)
                else RouteRecommendation(RoadChoice.MAIN, maxOf(0.0, -saved))
            }
        }
    }
}
