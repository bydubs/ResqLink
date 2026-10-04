package com.rescuecircle.ui.admin.tracking

import com.rescuecircle.routing.RoadChoice

enum class RouteMode { MAIN, ALT, EMERGENCY }

/**
 * Which of the three routes (main road, alternate road, direct line) the Tracking screen is
 * showing, and how the two buttons move between them: one flips main ⇄ alternate, the other turns
 * the direct line on and off, and turning it off returns to the road route you had.
 *
 * Only the state and the rules; drawing and button styling are the screen's job. Each selection
 * returns whether it happened, or the message to show if that route isn't available.
 */
class RouteSelection {

    sealed class Result {
        object Selected : Result()
        class Unavailable(val message: String) : Result()
    }

    var mode = RouteMode.MAIN
        private set
    /** The road route (main or alt) to return to when the direct line is switched off. */
    var lastRoadMode = RouteMode.MAIN
        private set

    private var hasMain = false
    private var hasAlt = false
    private var hasDirect = false

    /** The faster of main/alt when both exist, marked with ★ on the route button. */
    var recommended: RoadChoice? = null
        private set

    /** Says which routes now exist (after a fetch). Selection starts from the main road again. */
    fun routesLoaded(main: Boolean, alt: Boolean, direct: Boolean, recommended: RoadChoice?) {
        hasMain = main; hasAlt = alt; hasDirect = direct
        this.recommended = recommended
        mode = RouteMode.MAIN
        lastRoadMode = RouteMode.MAIN
    }

    fun reset() = routesLoaded(main = false, alt = false, direct = false, recommended = null)

    /** The road route the button shows: the current one, or the one you'd return to from the direct line. */
    val roadShown: RouteMode get() = if (mode == RouteMode.EMERGENCY) lastRoadMode else mode

    /** Whether the road-route button carries the ★ for the route it currently names. */
    val roadButtonRecommended: Boolean get() =
        recommended != null && (recommended == RoadChoice.ALT) == (roadShown == RouteMode.ALT)

    fun selectMain(): Result {
        if (!hasMain) return Result.Unavailable("No road route available")
        mode = RouteMode.MAIN; lastRoadMode = RouteMode.MAIN
        return Result.Selected
    }

    fun selectAlt(): Result {
        if (!hasAlt) return Result.Unavailable("No alternate route")
        mode = RouteMode.ALT; lastRoadMode = RouteMode.ALT
        return Result.Selected
    }

    fun selectDirect(): Result {
        if (!hasDirect) return Result.Unavailable("The route is still loading")
        mode = RouteMode.EMERGENCY
        return Result.Selected
    }

    /** Main ⇄ alternate. From the direct line it returns to the road route you last had. */
    fun toggleRoad(): Result = when (mode) {
        RouteMode.MAIN -> if (hasAlt) selectAlt() else Result.Unavailable("No alternate route")
        RouteMode.ALT -> selectMain()
        RouteMode.EMERGENCY -> returnToRoad()
    }

    /** Direct line on/off: pressing it again returns to the road route. */
    fun toggleDirect(): Result = if (mode != RouteMode.EMERGENCY) selectDirect() else returnToRoad()

    private fun returnToRoad(): Result = when {
        lastRoadMode == RouteMode.ALT && hasAlt -> selectAlt()
        hasMain -> selectMain()
        else -> Result.Unavailable("No road route available")
    }
}
