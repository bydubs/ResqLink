package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards against drift between what the app writes and what `firestore.rules` `validLocation` accepts. */
class LocationUpdateTest {

    private val update = LocationUpdate("uid1", "Ana", 14.5, 121.0, 8.0, "Rizal Ave", 1700000000000L)

    // Mirrors validLocation in firestore.rules
    private val allowedKeys = setOf("userId", "userName", "latitude", "longitude", "accuracy", "address", "timestamp")
    private val requiredKeys = setOf("userId", "latitude", "longitude", "timestamp")

    @Test fun mapUsesOnlyKeysTheRulesAllow() {
        assertTrue(update.toMap().keys.all { it in allowedKeys })
    }

    @Test fun mapHasEveryKeyTheRulesRequire() {
        assertTrue(update.toMap().keys.containsAll(requiredKeys))
    }

    @Test fun mapCarriesTheValues() {
        val map = update.toMap()
        assertEquals("uid1", map["userId"])
        assertEquals(14.5, map["latitude"])
        assertEquals(8.0, map["accuracy"])
    }
}
