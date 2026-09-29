package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Test

class IncidentTypeTest {

    @Test fun fromRawMatchesKnownValueCaseInsensitively() {
        assertEquals(IncidentType.FIRE, IncidentType.fromRaw("fire"))
        assertEquals(IncidentType.FIRE, IncidentType.fromRaw("Fire"))
        assertEquals(IncidentType.FIRE, IncidentType.fromRaw("FIRE"))
    }

    @Test fun fromRawFallsBackToOtherForUnknownOrBlank() {
        assertEquals(IncidentType.OTHER, IncidentType.fromRaw("skydiving-mishap"))
        assertEquals(IncidentType.OTHER, IncidentType.fromRaw(""))
        assertEquals(IncidentType.OTHER, IncidentType.fromRaw(null))
    }

    @Test fun everyEntryRoundTripsThroughItsOwnRawValue() {
        IncidentType.entries.forEach { type ->
            assertEquals(type, IncidentType.fromRaw(type.raw))
        }
    }

    @Test fun displayNameOfUsesEnumNameAndFallsBackToIncidentWhenMissing() {
        assertEquals("Road Accident", IncidentType.displayNameOf("accident"))
        assertEquals("Fire", IncidentType.displayNameOf("FIRE"))
        assertEquals("Incident", IncidentType.displayNameOf(null))
        assertEquals("Incident", IncidentType.displayNameOf(""))
    }

    @Test fun buttonLabelCombinesEmojiAndDisplayName() {
        assertEquals("🔥 Fire", IncidentType.FIRE.buttonLabel)
        assertEquals("🚗 Road Accident", IncidentType.ACCIDENT.buttonLabel)
    }
}
