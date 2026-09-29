package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards against drift between what the app writes and what `firestore.rules` `validSos` accepts. */
class RelayedSosTest {

    private val sos = RelayedSos("+639171234567", "Ben", 14.5, 121.0, "SMS SOS", 1700000000000L,
        SosSource.DEEP_LINK, "adminUid")

    // Mirrors validSos in firestore.rules
    private val allowedKeys = setOf("userId", "userName", "latitude", "longitude", "reason",
        "timestamp", "status", "locationKnown", "source", "relayedBy")
    private val requiredKeys = setOf("userId", "userName", "latitude", "longitude", "status", "timestamp")

    @Test fun mapUsesOnlyKeysTheRulesAllow() {
        assertTrue(sos.toMap().keys.all { it in allowedKeys })
    }

    @Test fun mapHasEveryKeyTheRulesRequire() {
        assertTrue(sos.toMap().keys.containsAll(requiredKeys))
    }

    @Test fun mapIsPendingAndTagsSourceAndRelayer() {
        val map = sos.toMap()
        assertEquals("pending", map["status"])
        assertEquals("sms_deeplink", map["source"])
        assertEquals("adminUid", map["relayedBy"])
    }

    @Test fun sourcesUseTheRawValuesTheRulesAccept() {
        assertEquals("sms_received", SosSource.SMS.raw)
        assertEquals("sms_deeplink", SosSource.DEEP_LINK.raw)
    }
}
