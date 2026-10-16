package com.rescuecircle.ui.main

/**
 * Decides when the home map should move to the user's position by itself: once, on the first real
 * position. The map starts on the last saved position or central Manila, so without this a first run
 * (or cleared app data) leaves the map on the default spot with the user's pin off-screen. After that
 * the user is in charge of the view, so later positions only move the pin.
 */
class FirstFix {
    private var centered = false

    /** True the first time it is given a real position; a 0,0 "no fix" reading never counts. */
    fun shouldCenter(lat: Double, lon: Double): Boolean {
        if (centered || (lat == 0.0 && lon == 0.0)) return false
        centered = true
        return true
    }
}
