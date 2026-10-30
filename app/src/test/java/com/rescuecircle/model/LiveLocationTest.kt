package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLocationTest {

    @Test fun parsesAFullDocument() {
        val loc = LiveLocation.fromMap(mapOf("latitude" to 14.5, "longitude" to 121.0, "accuracy" to 8.0, "userName" to "Ana"))!!
        assertEquals(14.5, loc.latitude, 0.0)
        assertEquals(8.0, loc.accuracy, 0.0)
        assertEquals("Ana", loc.userName)
    }

    @Test fun missingAccuracyAndNameGetDefaults() {
        val loc = LiveLocation.fromMap(mapOf("latitude" to 1.0, "longitude" to 2.0))!!
        assertEquals(LiveLocation.UNKNOWN_ACCURACY, loc.accuracy, 0.0)
        assertEquals("User", loc.userName)
    }

    @Test fun missingLatitudeOrLongitudeGivesNull() {
        assertNull(LiveLocation.fromMap(mapOf("longitude" to 2.0)))
        assertNull(LiveLocation.fromMap(mapOf("latitude" to 1.0)))
        assertNull(LiveLocation.fromMap(emptyMap()))
    }

    @Test fun integerCoordinatesAreAccepted() {
        assertEquals(14.0, LiveLocation.fromMap(mapOf("latitude" to 14, "longitude" to 121))!!.latitude, 0.0)
    }

    @Test fun aPositionFromBeforeTheSosIsStaleButOneWithoutATimeIsKept() {
        val at = { t: Any? -> LiveLocation.fromMap(mapOf("latitude" to 14.0, "longitude" to 121.0) + (t?.let { mapOf("timestamp" to it) } ?: emptyMap()))!! }
        assertEquals(false, at(900L).notOlderThan(1_000L))
        assertEquals(true, at(1_000L).notOlderThan(1_000L))
        assertEquals(true, at(null).notOlderThan(1_000L))
    }
}
