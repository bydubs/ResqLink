package com.rescuecircle.ui.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportDraftTest {

    private fun filled() = ReportDraft().apply {
        type = "fire"; setResponder("BFP", true); setResponder("PNP", true)
        victimName = "Ana"; victimContact = "0917"; description = "Kitchen fire"
    }

    @Test fun eachStepNamesWhatIsMissing() {
        val d = ReportDraft()
        assertEquals("Please select an incident type", d.problemWithStep(1))
        assertEquals("Please select at least one department", d.problemWithStep(2))
        assertEquals("Please provide a description", d.problemWithStep(3))
        assertNull(d.problemWithStep(4))
        assertTrue((1..4).all { filled().problemWithStep(it) == null })
    }

    @Test fun departmentFollowsTheFirstTickedOne() {
        val d = ReportDraft()
        d.setResponder("BFP", true); d.setResponder("PNP", true)
        assertEquals("BFP", d.department)
        d.setResponder("BFP", false)
        assertEquals("PNP", d.department)
        d.setResponder("PNP", false)
        assertEquals("PNP", d.department)   // nothing ticked: the last choice is kept, as before
        assertTrue(d.responders.isEmpty())
    }

    @Test fun locationLabelWaitsForAFix() {
        val d = ReportDraft()
        assertEquals("Acquiring GPS…", d.locationLabel())
        d.setLocation(14.55, 121.05)
        assertEquals("Lat: 14.55000, Lon: 121.05000", d.locationLabel())
    }

    @Test fun summaryShowsDashesForBlanksAndUnknownLocation() {
        val rows = ReportDraft().apply { type = "fire" }.summaryRows("now").toMap()
        assertEquals("Fire", rows["Type"])
        assertEquals("—", rows["Victim"])
        assertEquals("—", rows["Responders"])
        assertEquals("Unknown", rows["Location"])
        assertEquals("now", rows["Time"])
    }

    @Test fun reportUsesTheFreshFix() {
        val d = filled().apply { setLocation(14.55, 121.05) }
        val r = d.toReport("uid", "Ana R", lastKnown = 1.0 to 2.0, nowMs = 123L)
        assertEquals(14.55, r.latitude, 0.0)
        assertEquals(121.05, r.longitude, 0.0)
        assertEquals(listOf("BFP", "PNP"), r.responders)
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

    @Test fun atMostTenDepartmentsAreSent() {
        val d = filled().apply { (1..15).forEach { setResponder("D$it", true) } }
        assertEquals(10, d.toReport("uid", "u", null, 1L).responders.size)
    }
}
