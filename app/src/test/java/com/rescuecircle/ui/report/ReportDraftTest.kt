package com.rescuecircle.ui.report

import com.rescuecircle.model.Agency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportDraftTest {

    private fun filled() = ReportDraft().apply {
        pick(Agency.FIRE)
        victimName = "Ana"; victimContact = "0917"; description = "Kitchen fire"
    }

    @Test fun nothingIsSentUntilAnAgencyIsChosen() {
        assertEquals("Please choose what you need", ReportDraft().problem())
        assertNull(filled().problem())
    }

    @Test fun theChosenAgencySetsTheTypeAndTheOneDepartment() {
        val d = ReportDraft()
        d.pick(Agency.DISASTER)
        assertEquals("flood", d.type); assertEquals("MDRRMO", d.department)
        d.pick(Agency.LGU)                                    // an agency with no incident type of its own
        assertEquals("other", d.type); assertEquals(setOf("LGU"), d.responders)
        d.pick(Agency.ACCIDENT)
        assertEquals("accident", d.type); assertEquals(setOf("Accident"), d.responders)   // the earlier pick is replaced
    }

    @Test fun locationLabelWaitsForAFix() {
        val d = ReportDraft()
        assertEquals("Acquiring GPS…", d.locationLabel())
        d.setLocation(14.55, 121.05)
        assertEquals("Lat: 14.55000, Lon: 121.05000", d.locationLabel())
    }

    @Test fun reportUsesTheFreshFix() {
        val d = filled().apply { setLocation(14.55, 121.05) }
        val r = d.toReport("uid", "Ana R", lastKnown = 1.0 to 2.0, nowMs = 123L)
        assertEquals(14.55, r.latitude, 0.0)
        assertEquals(121.05, r.longitude, 0.0)
        assertEquals(listOf("BFP"), r.responders)
        assertEquals("BFP", r.department)
        assertEquals("pending", r.status)
        assertEquals(123L, r.timestamp)
        assertEquals("uid", r.userId)
    }

    @Test fun reportFallsBackToTheLastKnownPositionWithoutAFix() {
        val r = filled().toReport("uid", "Ana", lastKnown = 14.6 to 121.1, nowMs = 1L)
        assertEquals(14.6, r.latitude, 0.0)
        assertEquals(121.1, r.longitude, 0.0)
        assertTrue(r.address != "Unknown")
    }

    @Test fun reportCarriesTheFixAccuracyOnlyForAFreshFix() {
        val fresh = filled().apply { setLocation(14.55, 121.05, 42f) }.toReport("uid", "Ana", lastKnown = null, nowMs = 1L)
        assertEquals(42f, fresh.accuracy)
        assertEquals(42f, fresh.toMap()["accuracy"])
        val fallback = filled().toReport("uid", "Ana", lastKnown = 14.6 to 121.1, nowMs = 1L)
        assertNull(fallback.accuracy)
        assertFalse(fallback.toMap().containsKey("accuracy"))   // the rules reject a null accuracy
    }

    @Test fun reportWithNoPositionAtAllSaysUnknown() {
        val r = filled().toReport("uid", "Ana", lastKnown = null, nowMs = 1L)
        assertEquals(0.0, r.latitude, 0.0)
        assertEquals("Unknown", r.address)
    }

    @Test fun textIsCutToTheLimitsInTheFirestoreRules() {
        val d = filled().apply {
            description = "x".repeat(1500); victimName = "n".repeat(300); victimContact = "c".repeat(80)
        }
        val r = d.toReport("uid", "u".repeat(200), null, 1L)
        assertEquals(1000, r.description.length)
        assertEquals(100, r.victimName.length)
        assertEquals(50, r.victimContact.length)
        assertEquals(100, r.userName.length)
    }
}
