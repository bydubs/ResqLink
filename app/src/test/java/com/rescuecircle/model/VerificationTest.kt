package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationTest {
    @Test fun missingOrUnknownReadsAsUnverified() {
        assertEquals(Verification.UNVERIFIED, Verification.fromRaw(null))
        assertEquals(Verification.UNVERIFIED, Verification.fromRaw("???"))
    }

    @Test fun rawValuesRoundTrip() {
        Verification.entries.forEach { assertEquals(it, Verification.fromRaw(it.raw)) }
    }

    @Test fun outcomesExcludeUnverified() {
        assertFalse(Verification.UNVERIFIED in Verification.outcomes)
        assertTrue(Verification.outcomes.all { it.isVerified })
    }

    @Test fun reportParsesVerificationFields() {
        val r = Report.fromMap("a", true, mapOf(
            "verification" to "false_alarm", "verificationNote" to "prank",
            "verifiedBy" to "admin1", "verifiedAt" to 5L))
        assertEquals(Verification.FALSE_ALARM, r.verification)
        assertEquals("prank", r.verificationNote)
        assertEquals(5L, r.verifiedAt)
        assertEquals(Verification.UNVERIFIED, Report.fromMap("b", false, emptyMap()).verification)
    }
}
