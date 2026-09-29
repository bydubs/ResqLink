package com.rescuecircle.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoUtilsTest {

    @Test fun distanceBetweenIdenticalPointsIsZero() {
        assertEquals(0.0, GeoUtils.distanceMeters(14.5995, 120.9842, 14.5995, 120.9842), 1e-6)
    }

    @Test fun oneThousandthDegreeLatitudeIsAbout111m() {
        assertEquals(111.2, GeoUtils.distanceMeters(14.5995, 120.9842, 14.6005, 120.9842), 0.5)
    }

    @Test fun manilaToQuezonCityIsAbout11km() {
        // Rizal Park → Quezon Memorial Circle
        val d = GeoUtils.distanceMeters(14.5831, 120.9794, 14.6516, 121.0497)
        assertEquals(10_750.0, d, 250.0)
    }

    @Test fun shouldWriteWhenNothingWrittenYet() {
        assertTrue(GeoUtils.shouldWrite(null, null, 0L, 14.5, 121.0, 1_000L, 10.0, 60_000L))
    }

    @Test fun shouldNotWriteWhenStationaryWithinInterval() {
        assertFalse(GeoUtils.shouldWrite(14.5995, 120.9842, 0L, 14.59951, 120.98421, 30_000L, 10.0, 60_000L))
    }

    @Test fun shouldWriteAfterMovingOrAfterInterval() {
        // moved ~111 m
        assertTrue(GeoUtils.shouldWrite(14.5995, 120.9842, 0L, 14.6005, 120.9842, 5_000L, 10.0, 60_000L))
        // stationary but interval elapsed
        assertTrue(GeoUtils.shouldWrite(14.5995, 120.9842, 0L, 14.5995, 120.9842, 60_000L, 10.0, 60_000L))
    }

    // ── bearingDegrees / compassDirection ──────────────────────────────────

    @Test fun bearingDueNorthIsZero() {
        assertEquals(0.0, GeoUtils.bearingDegrees(14.0, 121.0, 15.0, 121.0), 0.5)
    }

    @Test fun bearingDueEastIsNinety() {
        assertEquals(90.0, GeoUtils.bearingDegrees(14.0, 121.0, 14.0, 122.0), 0.5)
    }

    @Test fun bearingDueSouthIs180() {
        assertEquals(180.0, GeoUtils.bearingDegrees(14.0, 121.0, 13.0, 121.0), 0.5)
    }

    @Test fun bearingDueWestIs270() {
        assertEquals(270.0, GeoUtils.bearingDegrees(14.0, 121.0, 14.0, 120.0), 0.5)
    }

    @Test fun bearingIsAlwaysInZeroTo360Range() {
        val b = GeoUtils.bearingDegrees(14.0, 121.0, 13.9, 120.9)
        assertTrue(b >= 0.0 && b < 360.0)
    }

    @Test fun compassDirectionBoundariesMapToExpectedOctant() {
        assertEquals("Head North",     GeoUtils.compassDirection(0.0))
        assertEquals("Head North",     GeoUtils.compassDirection(359.9))
        assertEquals("Head Northeast", GeoUtils.compassDirection(45.0))
        assertEquals("Head East",      GeoUtils.compassDirection(90.0))
        assertEquals("Head Southeast", GeoUtils.compassDirection(135.0))
        assertEquals("Head South",     GeoUtils.compassDirection(180.0))
        assertEquals("Head Southwest", GeoUtils.compassDirection(225.0))
        assertEquals("Head West",      GeoUtils.compassDirection(270.0))
        assertEquals("Head Northwest", GeoUtils.compassDirection(315.0))
    }

    // ── pointToSegmentDistanceMeters ───────────────────────────────────────

    @Test fun pointOnSegmentHasZeroDistance() {
        // Midpoint of a segment lies exactly on it.
        val d = GeoUtils.pointToSegmentDistanceMeters(
            14.55, 121.00,
            14.50, 121.00,
            14.60, 121.00
        )
        assertEquals(0.0, d, 1.0)
    }

    @Test fun pointBeyondSegmentEndClampsToNearestEndpoint() {
        // Point sits on the segment's own line but past endpoint B — the projection (t>1)
        // must clamp to B, not extrapolate beyond the segment.
        val d = GeoUtils.pointToSegmentDistanceMeters(
            14.50, 121.02,
            14.50, 121.00,
            14.50, 121.01
        )
        val expected = GeoUtils.distanceMeters(14.50, 121.02, 14.50, 121.01)
        assertEquals(expected, d, 1.0)
    }

    @Test fun degenerateZeroLengthSegmentFallsBackToPointDistance() {
        val d = GeoUtils.pointToSegmentDistanceMeters(
            14.55, 121.00,
            14.50, 121.00,
            14.50, 121.00
        )
        val expected = GeoUtils.distanceMeters(14.55, 121.00, 14.50, 121.00)
        assertEquals(expected, d, 1e-6)
    }
}
