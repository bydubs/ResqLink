package com.rescuecircle.ui.admin.reports

import com.rescuecircle.model.Report
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportsScreenTest {

    private fun report(
        id: String, status: String = "pending", isSos: Boolean = false,
        extra: Map<String, Any?> = emptyMap(), located: Boolean = true
    ) = Report.fromMap(id, isSos, buildMap {
        put("status", status); put("timestamp", 1L); put("userId", "user-$id")
        if (located) { put("latitude", 14.5995); put("longitude", 120.9842) }
        putAll(extra)
    })

    // ── Selection ───────────────────────────────────────────────────────────

    @Test fun selectionStartsOffAndTurnsOnWithTheLongPressedItem() {
        val s = ReportSelection()
        assertFalse(s.active)
        s.enter("a")
        assertTrue(s.active); assertEquals(1, s.count); assertTrue(s.isSelected("a"))
    }

    @Test fun togglingPicksAndUnpicks() {
        val s = ReportSelection().apply { enter("a") }
        s.toggle("b")
        assertEquals(setOf("a", "b"), s.selected())
        s.toggle("a")
        assertEquals(setOf("b"), s.selected())
        assertTrue(s.active)
    }

    @Test fun selectionEndsWhenTheLastItemIsUnpicked() {
        val s = ReportSelection().apply { enter("a") }
        s.toggle("a")
        assertFalse(s.active); assertEquals(0, s.count)
    }

    @Test fun enteringAgainStartsFresh() {
        val s = ReportSelection().apply { enter("a"); toggle("b") }
        s.enter("c")
        assertEquals(setOf("c"), s.selected())
        s.exit()
        assertFalse(s.active); assertEquals(0, s.count)
    }

    // ── Card text ───────────────────────────────────────────────────────────

    @Test fun anOpenSosShowsAsRedSos() {
        val c = ReportCardFormat.card(report("s", isSos = true, extra = mapOf("userName" to "Ana")), "Oct 1, 2026", "BFP")
        assertEquals("SOS: Ana", c.title)
        assertEquals("SOS", c.badge); assertEquals(ReportCardFormat.RED, c.badgeColor)
        assertEquals("14.5995, 120.9842 · Oct 1, 2026 · SOS", c.subtitle)
        assertEquals("SOS Request", c.department)
        assertEquals("SOS Emergency", c.description)
    }

    @Test fun anAcknowledgedSosIsResolvedAndGreen() {
        val c = ReportCardFormat.card(report("s", "acknowledged", isSos = true), "d", "BFP")
        assertEquals("Resolved", c.badge); assertEquals(ReportCardFormat.GREEN, c.badgeColor)
    }

    @Test fun aReportWithoutAReporterNameUsesTheEndOfTheUserId() {
        val c = ReportCardFormat.card(report("r1"), "d", "PNP")
        assertEquals("User #ser-r1", c.title)   // last six characters of "user-r1"
    }

    @Test fun theVictimIsAppendedToTheTitle() {
        val c = ReportCardFormat.card(report("r", extra = mapOf("userName" to "Ana", "victimName" to "Ben")), "d", "PNP")
        assertEquals("Ana · Ben", c.title)
    }

    @Test fun reportBadgesFollowTheStatus() {
        fun badge(status: String) = ReportCardFormat.card(report("r", status, extra = mapOf("type" to "fire")), "d", "PNP")
        assertEquals(ReportCardFormat.GREEN, badge("completed").badgeColor)
        assertEquals(ReportCardFormat.ORANGE, badge("responding").badgeColor)
        assertEquals(ReportCardFormat.CORAL, badge("pending").badgeColor)
        assertEquals("Fire", badge("pending").badge.removePrefix("🔥 "))
    }

    @Test fun unknownAddressAndAdminDepartmentAppear() {
        val c = ReportCardFormat.card(report("r"), "Oct 1", "BFP")
        assertTrue(c.subtitle.startsWith("14.5995, 120.9842 · Oct 1"))   // no address stored: the coordinates
        assertTrue(c.department.endsWith("– BFP"))
        assertEquals("Emergency report filed.", c.description)
    }

    // ── Details card ────────────────────────────────────────────────────────

    @Test fun anSosCardShowsTheSenderLocationAndStatus() {
        val d = ReportCardFormat.detailCard(report("s", isSos = true, extra = mapOf("userName" to "Ana", "reason" to "Help")), "Oct 1, 10:00 am", "2 min ago")
        assertEquals("sos request", d.heading)
        assertEquals("SOS — Ana", d.title)
        assertEquals("Ana", d.victim); assertEquals("SOS", d.agency)
        assertEquals("GPS. 14.5995, 120.9842", d.gps)
        assertEquals("Help", d.description)
        assertEquals("Oct 1, 10:00 am", d.reported); assertEquals("2 min ago", d.elapsed)
    }

    @Test fun aReportCardNamesTheServiceVictimAndAgencies() {
        val d = ReportCardFormat.detailCard(
            report("r", extra = mapOf("userName" to "Ana", "type" to "medical", "victimName" to "Ben", "responders" to listOf("DOH"))), "t", "e")
        assertEquals("incident report", d.heading)
        assertEquals("Medical Services", d.title)
        assertEquals("Ben", d.victim)
        assertEquals("DOH / Medical", d.agency)
        assertEquals("Pending", d.status)
    }

    @Test fun missingLocationAndDetailsAreSaidSo() {
        val d = ReportCardFormat.detailCard(report("r", located = false), "t", "e")
        assertEquals("Location unavailable", d.place); assertEquals("", d.gps)
        assertEquals("—", d.victim); assertEquals("—", d.verified)
        assertEquals("Emergency report filed.", d.description)
    }

    @Test fun anAcknowledgedReportShowsItsRealStatus() {
        assertEquals("Acknowledged", ReportCardFormat.detailCard(report("r", "acknowledged"), "t", "e").status)
    }
}
