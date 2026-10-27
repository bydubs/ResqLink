package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {

    @Test fun parsesAFullReportDocument() {
        val r = Report.fromMap("abc123", isSos = false, data = mapOf(
            "userId" to "u1", "userName" to "Ana", "type" to "fire", "status" to "responding",
            "latitude" to 14.5, "longitude" to 121.0, "address" to "Aguho St.",
            "description" to "Smoke seen", "responders" to listOf("BFP", "PNP"),
            "victimName" to "Ben", "victimContact" to "0917", "timestamp" to 1700000000000L
        ))
        assertEquals(IncidentType.FIRE, r.type)
        assertEquals(ReportStatus.RESPONDING, r.status)
        assertEquals("Smoke seen", r.description)
        assertEquals("BFP, PNP", r.respondersLabel())
        assertEquals("BFP/PNP", r.respondersLabel("/"))
        assertEquals(1700000000000L, r.timestamp)
        assertTrue(r.hasLocation)
    }

    @Test fun accuracyIsReadWhenStoredAndNullOtherwise() {
        assertEquals(35.0, Report.fromMap("r1", false, mapOf("accuracy" to 35)).accuracyM!!, 0.0)
        assertNull(Report.fromMap("r1", false, mapOf("type" to "fire")).accuracyM)
    }

    @Test fun sosUsesReasonAsDescriptionAndHasNoType() {
        val r = Report.fromMap("s1", isSos = true, data = mapOf("reason" to "Fell down", "status" to "pending"))
        assertEquals("Fell down", r.description)
        assertNull(r.type)
        assertEquals("Incident", r.typeLabel)
    }

    @Test fun reportFallsBackToReasonWhenDescriptionMissing() {
        val r = Report.fromMap("r1", isSos = false, data = mapOf("reason" to "legacy text"))
        assertEquals("legacy text", r.description)
    }

    @Test fun missingFieldsGetSafeDefaults() {
        val r = Report.fromMap("r2", isSos = false, data = emptyMap())
        assertNull(r.status)
        assertEquals(ReportStatus.PENDING, r.statusOrPending)
        assertFalse(r.hasLocation)
        assertEquals(0L, r.timestamp)
        assertEquals("—", r.respondersLabel())
        assertEquals("Incident", r.typeLabel)
    }

    @Test fun respondersLabelFallsBackToDepartment() {
        val r = Report.fromMap("r3", isSos = false, data = mapOf("department" to "Fire"))
        assertEquals("Fire", r.respondersLabel())
    }

    @Test fun numericFieldsAcceptAnyNumberType() {
        val r = Report.fromMap("r4", isSos = false, data = mapOf("latitude" to 14, "longitude" to 121, "timestamp" to 5))
        assertEquals(14.0, r.latitude!!, 0.0)
        assertEquals(5L, r.timestamp)
    }

    @Test fun aReportFiledWithoutAGpsFixHasNoLocation() {
        val zero = Report.fromMap("z", false, mapOf("latitude" to 0.0, "longitude" to 0.0))
        assertFalse(zero.hasLocation)
        val real = Report.fromMap("r", false, mapOf("latitude" to 14.5, "longitude" to 121.0))
        assertTrue(real.hasLocation)
        val equator = Report.fromMap("e", false, mapOf("latitude" to 0.0, "longitude" to 121.0))
        assertTrue(equator.hasLocation)
    }
}
