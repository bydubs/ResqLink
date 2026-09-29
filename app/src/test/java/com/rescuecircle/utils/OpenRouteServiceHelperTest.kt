package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the pure, network-free parts of OpenRouteServiceHelper. The ORS/OSRM network calls
 * themselves (tryOrsRoute, tryOsrmRoute, getRoute, getAlternativeRoute) aren't covered here —
 * they'd need a mocked Retrofit/OSMBonusPack layer, which is a bigger lift than this pass.
 */
class OpenRouteServiceHelperTest {

    // ── directRoute ─────────────────────────────────────────────────────────

    @Test fun directRouteIsExactlyTwoPoints() {
        val r = OpenRouteServiceHelper.directRoute(14.5547, 121.0198, 14.5578, 121.0244)
        assertEquals(2, r.points.size)
        assertEquals(14.5547 to 121.0198, r.points.first())
        assertEquals(14.5578 to 121.0244, r.points.last())
    }

    @Test fun directRouteDistanceMatchesHaversine() {
        val r = OpenRouteServiceHelper.directRoute(14.5547, 121.0198, 14.5578, 121.0244)
        val expected = GeoUtils.distanceMeters(14.5547, 121.0198, 14.5578, 121.0244)
        assertEquals(expected, r.distanceM, 0.5)
    }

    @Test fun directRouteDurationImpliesAboutFiftyKmh() {
        val r = OpenRouteServiceHelper.directRoute(14.5547, 121.0198, 14.5578, 121.0244)
        val impliedSpeedKmh = (r.distanceM / r.durationSec) * 3.6
        assertEquals(50.0, impliedSpeedKmh, 1.0)
    }

    @Test fun directRouteToSamePointHasZeroDistanceAndDuration() {
        val r = OpenRouteServiceHelper.directRoute(14.5547, 121.0198, 14.5547, 121.0198)
        assertEquals(0.0, r.distanceM, 1e-6)
        assertEquals(0.0, r.durationSec, 1e-6)
    }

    @Test fun directRouteIncludesAWarningStep() {
        val r = OpenRouteServiceHelper.directRoute(14.5547, 121.0198, 14.5578, 121.0244)
        assertTrue(r.steps.isNotEmpty())
        assertTrue(r.steps.first().contains("Direct path"))
    }

    // ── connectEndpoints ────────────────────────────────────────────────────

    @Test fun connectEndpointsPrependsAndAppendsWhenFarFromRoute() {
        // Simulates an ORS/OSRM result that snapped to a road well away from A and B.
        val snapped = OpenRouteServiceHelper.RouteResult(
            points = listOf(14.5560 to 121.0210, 14.5570 to 121.0230),
            distanceM = 500.0, durationSec = 60.0, steps = emptyList()
        )
        val connected = OpenRouteServiceHelper.connectEndpoints(
            snapped, fromLat = 14.5547, fromLon = 121.0198, toLat = 14.5578, toLon = 121.0244
        )
        assertEquals(4, connected.points.size)
        assertEquals(14.5547 to 121.0198, connected.points.first())
        assertEquals(14.5578 to 121.0244, connected.points.last())
        // Original road-snapped points are preserved in the middle, untouched.
        assertEquals(snapped.points, connected.points.subList(1, 3))
    }

    @Test fun connectEndpointsSkipsEndAlreadyOnPoint() {
        // Route already starts exactly at A — should not add a duplicate leading point.
        val snapped = OpenRouteServiceHelper.RouteResult(
            points = listOf(14.5547 to 121.0198, 14.5570 to 121.0230, 14.5578 to 121.0244),
            distanceM = 500.0, durationSec = 60.0, steps = emptyList()
        )
        val connected = OpenRouteServiceHelper.connectEndpoints(
            snapped, fromLat = 14.5547, fromLon = 121.0198, toLat = 14.5578, toLon = 121.0244
        )
        assertEquals(3, connected.points.size)
    }

    @Test fun connectEndpointsOnEmptyPointsReturnsUnchanged() {
        val empty = OpenRouteServiceHelper.RouteResult(
            points = emptyList(), distanceM = 0.0, durationSec = 0.0, steps = emptyList()
        )
        val connected = OpenRouteServiceHelper.connectEndpoints(
            empty, fromLat = 14.5547, fromLon = 121.0198, toLat = 14.5578, toLon = 121.0244
        )
        assertTrue(connected.points.isEmpty())
    }

    @Test fun formatDistanceSwitchesToKilometresAtOneThousandMetres() {
        assertEquals("500 m", OpenRouteServiceHelper.formatDistance(500.0))
        assertEquals("1.0 km", OpenRouteServiceHelper.formatDistance(1000.0))
        assertEquals("2.5 km", OpenRouteServiceHelper.formatDistance(2500.0))
    }

    @Test fun formatDurationSwitchesToHoursAtSixtyMinutes() {
        assertEquals("30 min", OpenRouteServiceHelper.formatDuration(1800.0))
        assertEquals("1h 5m", OpenRouteServiceHelper.formatDuration(3900.0))
    }
}
