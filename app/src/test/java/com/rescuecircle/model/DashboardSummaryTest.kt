package com.rescuecircle.model

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardSummaryTest {

    private fun r(id: String, status: String?, isSos: Boolean = false) =
        Report.fromMap(id, isSos, buildMap { status?.let { put("status", it) } })

    @Test fun countersFollowTheDashboardRules() {
        val sos = listOf(r("s1", "pending", true), r("s2", "responding", true), r("s3", "completed", true))
        val reports = listOf(r("a", "pending"), r("b", "immediate"), r("c", "responding"), r("d", "completed"), r("e", null))
        val summary = DashboardSummary.from(sos, reports)
        assertEquals(3, summary.immediate)   // pending SOS + pending report + immediate report
        assertEquals(2, summary.responding)
        assertEquals(2, summary.completed)
        assertEquals(5, summary.activeCount)
    }

    @Test fun sosSortsBeforeReportsAndOnlyActiveOnesAreListed() {
        val sos = listOf(r("s1", "pending", true), r("s2", "completed", true), r("s3", "acknowledged", true))
        val reports = listOf(r("a", "responding"), r("b", "completed"), r("c", null), r("d", "pending"))
        assertEquals(listOf("s1", "a", "d"), DashboardSummary.from(sos, reports).incidents.map { it.id })
    }

    @Test fun incidentListIsCappedAtMax() {
        val sos = (1..6).map { r("s$it", "pending", true) }
        assertEquals(4, DashboardSummary.from(sos, emptyList()).incidents.size)
        assertEquals(2, DashboardSummary.from(sos, emptyList(), maxIncidents = 2).incidents.size)
    }

    @Test fun emptyInputGivesZeroes() {
        val summary = DashboardSummary.from(emptyList(), emptyList())
        assertEquals(0, summary.activeCount)
        assertEquals(emptyList<Report>(), summary.incidents)
    }

    // ── Expiry (95 minutes) ─────────────────────────────────────────────────

    private val now = 10_000_000_000L
    private val min = 60_000L

    private fun at(id: String, status: String, ageMin: Long, isSos: Boolean = true,
                   lat: Double? = null, lon: Double? = null) =
        Report.fromMap(id, isSos, buildMap {
            put("status", status); put("timestamp", now - ageMin * min)
            lat?.let { put("latitude", it) }; lon?.let { put("longitude", it) }
        })

    @Test fun unattendedRequestExpiresAfter95Minutes() {
        assertEquals(false, at("a", "pending", 95).isExpired(now))   // exactly 95 is still live
        assertEquals(true,  at("b", "pending", 96).isExpired(now))
        assertEquals(true,  at("c", "immediate", 200, isSos = false).isExpired(now))
    }

    @Test fun handingAnOverdueRequestOnRestartsTheClockButKeepsTheReportedTime() {
        val old = at("a", "pending", 200)
        val handed = Report.fromMap("a", true, mapOf("status" to "pending", "timestamp" to old.timestamp, "handedOnAt" to now - 10 * min))
        assertEquals(true, old.isExpired(now))
        assertEquals(false, handed.isExpired(now))
        assertEquals(old.timestamp, handed.timestamp)
        assertEquals(true, handed.isExpired(now + 90 * min))   // and it can lapse again
    }

    @Test fun respondingAndCompletedNeverExpire() {
        assertEquals(false, at("a", "responding", 500).isExpired(now))
        assertEquals(false, at("b", "completed", 500).isExpired(now))
    }

    @Test fun requestWithNoTimestampDoesNotExpire() {
        assertEquals(false, r("x", "pending", true).isExpired(now))
    }

    @Test fun expiredRequestsAreNotCountedOrListed() {
        val sos = listOf(at("old", "pending", 120), at("new", "pending", 5))
        val reports = listOf(at("oldr", "pending", 300, isSos = false), at("resp", "responding", 300, isSos = false))
        val s = DashboardSummary.from(sos, reports, now = now)
        assertEquals(1, s.immediate)
        assertEquals(1, s.responding)
        assertEquals(setOf("new", "resp"), s.incidents.map { it.id }.toSet())
    }

    // ── Nearest first ───────────────────────────────────────────────────────

    @Test fun incidentsAreOrderedNearestToResponderFirst() {
        // Responder at 14.5547, 121.0198; roughly 0.3 km, 1.5 km and 5 km away
        val near = at("near", "pending", 10, lat = 14.5574, lon = 121.0198)
        val mid  = at("mid", "pending", 1, isSos = false, lat = 14.5682, lon = 121.0198)
        val far  = at("far", "pending", 2, lat = 14.5997, lon = 121.0198)
        val s = DashboardSummary.from(listOf(far, near), listOf(mid), now = now,
            responderLat = 14.5547, responderLon = 121.0198)
        assertEquals(listOf("near", "mid", "far"), s.incidents.map { it.id })
    }

    @Test fun incidentsWithoutLocationGoLastAndTiesKeepNewestFirst() {
        val noLoc = at("noloc", "pending", 1)
        val a = at("older", "pending", 10, lat = 14.56, lon = 121.02)
        val b = at("newer", "pending", 2, lat = 14.56, lon = 121.02)
        val s = DashboardSummary.from(listOf(noLoc, a, b), emptyList(), now = now,
            responderLat = 14.5547, responderLon = 121.0198)
        assertEquals(listOf("newer", "older", "noloc"), s.incidents.map { it.id })
    }

    @Test fun withoutResponderPositionOrderIsUnchanged() {
        val sos = listOf(at("s1", "pending", 5, lat = 14.9, lon = 121.0), at("s2", "pending", 6, lat = 14.5, lon = 121.0))
        assertEquals(listOf("s1", "s2"), DashboardSummary.from(sos, emptyList(), now = now).incidents.map { it.id })
    }

    // ── Ranking by road ETA ─────────────────────────────────────────────────

    @Test fun roadEtaOverridesStraightLineDistance() {
        // "close" is nearer as the crow flies but 20 min by road; "far" is 3 km away but 5 min by road
        val close = at("close", "pending", 5, lat = 14.5574, lon = 121.0198)
        val far   = at("far", "pending", 5, lat = 14.5817, lon = 121.0198)
        val etas = mapOf(close.key to 1200.0, far.key to 300.0)
        val s = DashboardSummary.from(listOf(close, far), emptyList(), now = now,
            responderLat = 14.5547, responderLon = 121.0198, etaSecByKey = etas)
        assertEquals(listOf("far", "close"), s.incidents.map { it.id })
    }

    @Test fun incidentWithoutEtaFallsBackToDistanceEstimate() {
        val withEta = at("a", "pending", 5, lat = 14.5574, lon = 121.0198)   // ~300 m
        val noEta   = at("b", "pending", 5, lat = 14.5600, lon = 121.0198)   // ~590 m, no ETA known
        val s = DashboardSummary.from(listOf(noEta, withEta), emptyList(), now = now,
            responderLat = 14.5547, responderLon = 121.0198, etaSecByKey = mapOf(withEta.key to 600.0))
        // a: 600 s road ETA; b: 590 m / 8.3 m/s ≈ 71 s estimate, so b comes first
        assertEquals(listOf("b", "a"), s.incidents.map { it.id })
    }

    @Test fun reportAndSosWithTheSameIdHaveDifferentKeys() {
        assertEquals(false, at("same", "pending", 1, isSos = true).key == at("same", "pending", 1, isSos = false).key)
    }
}
