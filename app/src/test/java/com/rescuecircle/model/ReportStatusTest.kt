package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportStatusTest {

    @Test fun fromRawMatchesKnownValuesCaseInsensitively() {
        assertEquals(ReportStatus.PENDING, ReportStatus.fromRaw("pending"))
        assertEquals(ReportStatus.RESPONDING, ReportStatus.fromRaw("Responding"))
        assertEquals(ReportStatus.COMPLETED, ReportStatus.fromRaw("COMPLETED"))
    }

    @Test fun fromRawReturnsNullForMissingOrUnknown() {
        assertNull(ReportStatus.fromRaw(null))
        assertNull(ReportStatus.fromRaw(""))
        assertNull(ReportStatus.fromRaw("archived"))
    }

    @Test fun everyEntryRoundTripsThroughItsOwnRawValue() {
        ReportStatus.entries.forEach { assertEquals(it, ReportStatus.fromRaw(it.raw)) }
    }

    @Test fun activeStatusesAreExactlyPendingImmediateResponding() {
        assertEquals(
            setOf(ReportStatus.PENDING, ReportStatus.IMMEDIATE, ReportStatus.RESPONDING),
            ReportStatus.activeStatuses.toSet()
        )
    }

    @Test fun resolvedMeansAcknowledgedOrCompleted() {
        assertTrue(ReportStatus.COMPLETED.isResolved)
        assertTrue(ReportStatus.ACKNOWLEDGED.isResolved)
        assertFalse(ReportStatus.PENDING.isResolved)
        assertFalse(ReportStatus.RESPONDING.isResolved)
    }
}
