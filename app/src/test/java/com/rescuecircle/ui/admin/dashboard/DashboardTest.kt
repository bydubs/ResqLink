package com.rescuecircle.ui.admin.dashboard

import com.rescuecircle.model.Report
import com.rescuecircle.utils.AgeText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardTest {

    private val now = 10_000_000_000L
    private val min = 60_000L

    private fun report(
        id: String, ageMin: Long = 5, status: String = "pending", isSos: Boolean = false,
        lat: Double? = 14.5995, lon: Double? = 120.9842, extra: Map<String, Any?> = emptyMap()
    ) = Report.fromMap(id, isSos, buildMap {
        put("status", status); put("timestamp", now - ageMin * min)
        lat?.let { put("latitude", it) }; lon?.let { put("longitude", it) }
        putAll(extra)
    })

    // ── AgeText ─────────────────────────────────────────────────────────────

    @Test fun ageTextSwitchesUnits() {
        assertEquals("45s", AgeText.short(45_000)); assertEquals("12m", AgeText.short(12 * min)); assertEquals("3h", AgeText.short(3 * 60 * min))
        assertEquals("45s ago", AgeText.ago(45_000)); assertEquals("1h ago", AgeText.ago(60 * min))
    }

    @Test fun ageTextUnitBoundaries() {
        assertEquals("59s", AgeText.short(59_999)); assertEquals("1m", AgeText.short(60_000))
        assertEquals("59m", AgeText.short(3_599_999)); assertEquals("1h", AgeText.short(3_600_000))
    }

    // ── SosRow ──────────────────────────────────────────────────────────────

    @Test fun sosRowShowsNameReasonCoordinatesSuffixAndAge() {
        val row = SosRow(report("s1", isSos = true, extra = mapOf("userName" to "Juan", "reason" to "CRASH DETECTED!")), " · 1.2 km · 4 min", now)
        assertEquals("Juan", row.userName)
        assertEquals("CRASH DETECTED!", row.reason)
        assertEquals(" 14.5995, 120.9842 · 1.2 km · 4 min", row.coordsText)
        assertEquals("5m ago", row.timeText)
        assertEquals(" SOS: Juan", row.pinTitle)
    }

    @Test fun sosRowFallsBackToUnknownNameAndPlainSos() {
        val row = SosRow(report("s1", isSos = true), "", now)
        assertEquals("Unknown", row.userName)
        assertEquals("SOS", row.reason)
    }

    @Test fun sosRowWithoutALocationSaysSoAndIgnoresTheSuffix() {
        val row = SosRow(report("s1", isSos = true, lat = null, lon = null), " · 1.2 km", now)
        assertEquals(" Location unavailable (no GPS fix)", row.coordsText)
        assertNull(row.lat)
    }

    @Test fun sosRowFromASenderWithNoGpsFixTreatsZeroZeroAsNoLocation() {
        val row = SosRow(report("s1", isSos = true, lat = 0.0, lon = 0.0), " · 1.2 km", now)
        assertEquals(" Location unavailable (no GPS fix)", row.coordsText)
        assertNull(row.lat)
        assertNull(row.lon)
    }

    // ── IncidentRow ─────────────────────────────────────────────────────────

    @Test fun incidentRowNameFallsBackToUserIdThenDocId() {
        assertEquals("Ana", IncidentRow(report("r1", extra = mapOf("userName" to "Ana")), "", now).userName)
        assertEquals("abcdefghi", IncidentRow(report("r1", extra = mapOf("userId" to "xxxxxabcdefghi")), "", now).userName)   // last 9
        assertEquals("report-12", IncidentRow(report("report-12345"), "", now).userName)                                   // first 9 of the id
        assertEquals("fallbk", IncidentRow(report("r1", extra = mapOf("userName" to "  ", "userId" to "fallbk")), "", now).userName)
    }

    @Test fun incidentRowShowsAgencyTagHeadingAndWhere() {
        assertEquals("BFP", IncidentRow(report("r1", extra = mapOf("department" to "Fire")), "", now).agency)
        assertEquals("—", IncidentRow(report("r1"), "", now).agency)
        val sos = IncidentRow(report("s1", isSos = true, extra = mapOf("userName" to "Juan")), "", now)
        assertEquals("SOS", sos.agency)
        assertEquals("SOS · Juan", sos.heading)
        assertEquals("Rizal Ave · 2.0 km", IncidentRow(report("r1", extra = mapOf("address" to "Rizal Ave")), " · 2.0 km", now).where)
    }

    @Test fun incidentRowAddressTimeAndPin() {
        val r = IncidentRow(report("r1", ageMin = 90, extra = mapOf("type" to "fire", "userName" to "Ana", "address" to "Rizal Ave")), "", now)
        assertEquals("Rizal Ave", r.address)
        assertEquals("1h", r.timeText)
        assertEquals(r.doc.typeLabel, r.pinTitle)                  // a report's pin is captioned with its type
        assertEquals("14.5995, 120.9842", IncidentRow(report("r2"), "", now).address)   // no address stored, map not loaded: the coordinates
        assertEquals("SOS: Juan", IncidentRow(report("s", isSos = true, extra = mapOf("userName" to "Juan")), "", now).pinTitle)
    }

    // ── DashboardEtas ───────────────────────────────────────────────────────

    private var clock = now
    private var calls = 0
    private var answer: List<Double?>? = null
    private val etas = DashboardEtas { clock }

    private fun refresh(list: List<Report>, lat: Double = 14.55, lon: Double = 121.0): Boolean = runBlocking {
        etas.refresh(list, lat, lon) { _, _, to -> calls++; answer ?: List(to.size) { 60.0 * (it + 1) } }
    }

    @Test fun firstRefreshFetchesAndStoresTimesByKey() {
        val a = report("a"); val b = report("b", lat = 14.60)
        assertTrue(refresh(listOf(a, b)))
        assertEquals(setOf(a.key, b.key), etas.etaByKey.keys)
        assertEquals(1, calls)
    }

    @Test fun etasAreMarkedApproximateWhenTheSourceSaysSo() {
        assertFalse(etas.approximate)
        runBlocking { etas.refresh(listOf(report("a")), 14.55, 121.0, { true }) { _, _, to -> List(to.size) { 60.0 } } }
        assertTrue(etas.approximate)
    }

    @Test fun nearestIncidentsComeFirstInTheRequest() {
        val near = report("near", lat = 14.551, lon = 121.0); val far = report("far", lat = 14.70, lon = 121.0)
        val seen = mutableListOf<List<Pair<Double, Double>>>()
        runBlocking { etas.refresh(listOf(far, near), 14.55, 121.0) { _, _, to -> seen += to; List(to.size) { 1.0 } } }
        assertEquals(14.551, seen.single().first().first, 0.0)
    }

    @Test fun nothingIsAskedWhenNothingChanged() {
        val list = listOf(report("a"))
        refresh(list)
        clock += 30_000
        assertFalse(refresh(list))
        assertEquals(1, calls)
    }

    @Test fun movingFarEnoughAsksAgain() {
        val list = listOf(report("a"))
        refresh(list)
        refresh(list, lat = 14.5505, lon = 121.0)                   // ~55 m: no
        assertEquals(1, calls)
        refresh(list, lat = 14.56, lon = 121.0)                     // ~1.1 km: yes
        assertEquals(2, calls)
    }

    @Test fun anOldAnswerIsRefreshed() {
        val list = listOf(report("a"))
        refresh(list)
        clock += DashboardEtas.MAX_AGE_MS + 1
        refresh(list)
        assertEquals(2, calls)
    }

    @Test fun aChangedSetOfIncidentsAsksAgain() {
        refresh(listOf(report("a")))
        refresh(listOf(report("a"), report("b")))
        assertEquals(2, calls)
    }

    @Test fun anUnavailableRouterKeepsThePreviousAnswer() {
        val list = listOf(report("a"))
        refresh(list)
        val before = etas.etaByKey
        clock += DashboardEtas.MAX_AGE_MS + 1
        val changed = runBlocking { etas.refresh(list, 14.55, 121.0) { _, _, _ -> null } }
        assertFalse(changed)
        assertEquals(before, etas.etaByKey)
    }

    @Test fun anUnreachableIncidentHasNoEntry() {
        val a = report("a"); val b = report("b")
        answer = listOf(120.0, null)
        refresh(listOf(a, b))
        assertEquals(setOf(a.key), etas.etaByKey.keys)
    }

    @Test fun onlyActiveUnexpiredLocatedIncidentsAreAskedAbout() {
        val ok = report("ok")
        val done = report("done", status = "completed")
        val old = report("old", ageMin = 120)                      // pending past 95 min: expired
        val noLoc = report("noloc", lat = null, lon = null)
        val responding = report("resp", ageMin = 300, status = "responding")   // never expires
        val keys = etas.candidates(listOf(ok, done, old, noLoc, responding), 14.55, 121.0, now).map { it.id }.toSet()
        assertEquals(setOf("ok", "resp"), keys)
    }

    @Test fun theSameIncidentSeenTwiceIsAskedOnce() {
        val a = report("a")
        assertEquals(1, etas.candidates(listOf(a, a), 14.55, 121.0, now).size)
    }

    @Test fun noMoreThanTheCandidateLimitIsRequested() {
        val many = (1..60).map { report("r$it", lat = 14.5 + it * 0.001) }
        assertEquals(DashboardEtas.CANDIDATES, etas.candidates(many, 14.5, 121.0, now).size)
        assertEquals("r1", etas.candidates(many, 14.5, 121.0, now).first().id)
    }

    @Test fun noIncidentsMeansNoRequest() {
        assertFalse(refresh(emptyList()))
        assertEquals(0, calls)
    }
}
