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
}
