package com.rescuecircle.ui.admin.tracking

import com.rescuecircle.model.LiveLocation
import com.rescuecircle.model.Report
import com.rescuecircle.model.RouteResult
import com.rescuecircle.repository.FakeReportRepository
import com.rescuecircle.routing.RoadChoice
import com.rescuecircle.routing.RouteRecommendation
import com.rescuecircle.routing.graph.LocalGraphRouteProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingTest {

    private fun report(
        id: String, ts: Long, status: String = "pending", isSos: Boolean = false,
        lat: Double? = 14.5995, lon: Double? = 120.9842, userId: String = "u-$id",
        extra: Map<String, Any?> = emptyMap()
    ) = Report.fromMap(id, isSos, buildMap {
        put("status", status); put("timestamp", ts); put("userId", userId)
        lat?.let { put("latitude", it) }; lon?.let { put("longitude", it) }
        putAll(extra)
    })

    // ── TrackingIncident ────────────────────────────────────────────────────

    @Test fun anSosGetsItsOwnTypeAndFallbackName() {
        val i = TrackingIncident.from(report("s", 1, isSos = true))
        assertEquals("🚨 SOS", i.type)
        assertEquals("SOS Alert", i.userName)
        assertEquals("🚨 SOS — SOS Alert", i.title)
        assertEquals("🚨 SOS: SOS Alert", i.pinTitle)
        assertTrue(i.isSos)
    }

    @Test fun aReportShowsItsTypeNameAndAddress() {
        val i = TrackingIncident.from(report("r", 1, extra = mapOf("type" to "fire", "userName" to "Ana Reyes", "address" to "Rizal Ave")))
        assertEquals("Ana Reyes", i.title)
        assertEquals("Rizal Ave", i.address)
        assertEquals("📍 Ana Reyes", i.pinTitle)
        assertTrue(i.pickerSubtitle.endsWith("· Rizal Ave"))
    }

    @Test fun missingAddressFallsBackToCoordinatesOrUnknown() {
        assertEquals("14.5995, 120.9842", TrackingIncident.from(report("a", 1)).address)
        assertEquals("Location unknown", TrackingIncident.from(report("b", 1, lat = null, lon = null)).address)
    }

    @Test fun metaTextCombinesVictimContactDescriptionAndAge() {
        val i = TrackingIncident.from(report("r", 1_000_000, extra = mapOf(
            "victimName" to "Ben", "victimContact" to "0917", "description" to "Smoke from the second floor")))
        val meta = i.metaText(nowMs = 1_000_000 + 5 * 60_000)
        assertEquals("Victim: Ben · 0917\nSmoke from the second floor · 5m ago", meta)
    }

    @Test fun metaTextWithNoDetailsIsTypeAndAge() {
        val i = TrackingIncident.from(report("r", 0, extra = mapOf("type" to "fire")))
        assertTrue(i.metaText(nowMs = 30_000).endsWith("· 30s ago"))
    }

    @Test fun descriptionIsTrimmedToSixtyCharacters() {
        val i = TrackingIncident.from(report("r", 0, extra = mapOf("description" to "x".repeat(100))))
        assertEquals(60, i.metaText(0).lines()[1].substringBefore(" · ").length)
    }

    @Test fun ageTextSwitchesUnits() {
        assertEquals("45s ago", TrackingIncident.ageText(45_000))
        assertEquals("12m ago", TrackingIncident.ageText(12 * 60_000))
        assertEquals("3h ago", TrackingIncident.ageText(3 * 3_600_000))
    }

    @Test fun selectedLabelIsUppercasedAndShortened() {
        val i = TrackingIncident.from(report("r", 0, extra = mapOf("userName" to "Maria Clara de los Santos")))
        assertEquals("SELECTED: MARIA CLARA DE LOS S", i.selectedLabel())
    }

    // ── IncidentList ────────────────────────────────────────────────────────

    @Test fun listIsNewestFirstAndCapped() {
        val sos = listOf(report("s1", 10, isSos = true))
        val reports = listOf(report("r1", 30), report("r2", 20))
        assertEquals(listOf("r1", "r2", "s1"), IncidentList.assemble(sos, reports, 10).map { it.docId })
        assertEquals(listOf("r1", "r2"), IncidentList.assemble(sos, reports, 2).map { it.docId })
    }

    @Test fun aReportReturnedByTwoQueriesAppearsOnce() {
        val r = report("r1", 30)
        assertEquals(1, IncidentList.assemble(emptyList(), listOf(r, r), 10).size)
    }

    @Test fun movedToFrontReordersAndKeepsTheRest() {
        val list = IncidentList.assemble(emptyList(), listOf(report("a", 3), report("b", 2), report("c", 1)), 10)
        assertEquals(listOf("c", "a", "b"), IncidentList.movedToFront(list, "c")!!.map { it.docId })
        assertEquals(listOf("a", "b", "c"), IncidentList.movedToFront(list, "a")!!.map { it.docId })
        assertNull(IncidentList.movedToFront(list, "zzz"))
    }

    @Test fun dashboardCoordinatesFillAFirstRowThatHasNone() {
        val list = IncidentList.assemble(listOf(report("s", 5, isSos = true, lat = null, lon = null)), emptyList(), 10)
        val fixed = IncidentList.withDashboardCoordinates(list, 14.51, 121.01)
        assertEquals(14.51, fixed[0].lat, 0.0)
        assertEquals("14.5100, 121.0100", fixed[0].address)
    }

    @Test fun dashboardCoordinatesNeverOverwriteARealPosition() {
        val list = IncidentList.assemble(listOf(report("s", 5, isSos = true)), emptyList(), 10)
        assertEquals(14.5995, IncidentList.withDashboardCoordinates(list, 14.0, 121.0)[0].lat, 0.0)
        assertEquals(list, IncidentList.withDashboardCoordinates(list, 0.0, 0.0))
        assertEquals(emptyList<TrackingIncident>(), IncidentList.withDashboardCoordinates(emptyList(), 14.0, 121.0))
    }

    @Test fun nothingIsSelectedUnlessOpenedFromAnIncidentOrAlreadyPicked() {
        val list = IncidentList.assemble(emptyList(), listOf(report("a", 3), report("b", 2)), 10)
        assertEquals(-1, IncidentList.initialSelection(list, null, null))
        assertEquals(0, IncidentList.initialSelection(list, "a", null))            // opened from "a", which is first
        assertEquals(-1, IncidentList.initialSelection(list, "b", null))           // forced id that isn't first isn't selected
        assertEquals(1, IncidentList.initialSelection(list, null, "b"))            // keeps the one already picked
        assertEquals(-1, IncidentList.initialSelection(list, null, "gone"))        // picked one disappeared
    }

    // ── IncidentLoader ──────────────────────────────────────────────────────

    private fun load(repo: FakeReportRepository, forced: String? = null, lat: Double = 0.0, lon: Double = 0.0) =
        runBlocking { IncidentLoader(repo, clock = { 100L }).load(forced, lat, lon) }

    @Test fun loaderCombinesPendingSosAndActiveReports() {
        val repo = FakeReportRepository(listOf(
            report("s1", 50, isSos = true), report("r1", 40, "pending"),
            report("r2", 30, "responding"), report("r3", 20, "completed"), report("s2", 10, "completed", isSos = true)
        ))
        assertEquals(listOf("s1", "r1", "r2"), load(repo).map { it.docId })
    }

    @Test fun loaderSurvivesAFailingQuery() {
        val repo = object : com.rescuecircle.repository.ReportRepository by FakeReportRepository(listOf(report("r1", 40))) {
            override suspend fun getPendingSos(limit: Int): List<Report> = throw RuntimeException("index missing")
        }
        assertEquals(listOf("r1"), runBlocking { IncidentLoader(repo, clock = { 100L }).load(null, 0.0, 0.0) }.map { it.docId })
    }

    @Test fun anIncidentOpenedFromTheDashboardGoesFirst() {
        val repo = FakeReportRepository(listOf(report("r1", 40), report("r2", 30), report("r3", 20)))
        assertEquals("r3", load(repo, forced = "r3").first().docId)
    }

    @Test fun anIncidentNotInTheListIsLookedUpDirectly() {
        val repo = FakeReportRepository(listOf(report("r1", 40), report("old", 1, "acknowledged")))
        val list = load(repo, forced = "old")
        assertEquals(listOf("old", "r1"), list.map { it.docId })
    }

    @Test fun aCompletedIncidentIsNeverBroughtBack() {
        val repo = FakeReportRepository(listOf(report("r1", 40), report("done", 1, "completed")))
        assertEquals(listOf("r1"), load(repo, forced = "done").map { it.docId })
    }

    @Test fun anUnknownIdLeavesTheListAlone() {
        val repo = FakeReportRepository(listOf(report("r1", 40)))
        assertEquals(listOf("r1"), load(repo, forced = "nope").map { it.docId })
    }

    private val expiry = Report.EXPIRY_MS

    @Test fun loaderDropsUnattendedIncidentsPastTheirExpiry() {
        val now = 10 * expiry
        val repo = FakeReportRepository(listOf(
            report("fresh", now - 60_000), report("stale", now - expiry - 1),
            report("staleSos", now - expiry - 1, isSos = true), report("onIt", now - 2 * expiry, "responding")
        ))
        val ids = runBlocking { IncidentLoader(repo, clock = { now }).load(null, 0.0, 0.0) }.map { it.docId }
        assertEquals(listOf("fresh", "onIt"), ids)   // a responding request never expires
    }

    @Test fun expiredIncidentsDoNotTakeUpTheListCap() {
        val now = 10 * expiry
        val repo = FakeReportRepository(
            (1..5).map { report("stale$it", now - expiry - it) } + report("fresh", now - 1_000)
        )
        val ids = runBlocking { IncidentLoader(repo, queryLimit = 20, maxListed = 2, clock = { now }).load(null, 0.0, 0.0) }.map { it.docId }
        assertEquals(listOf("fresh"), ids)
    }

    @Test fun anExpiredIncidentOpenedFromTheDashboardIsNotBroughtBack() {
        val now = 10 * expiry
        val repo = FakeReportRepository(listOf(report("r1", now - 1_000), report("old", now - expiry - 1, "pending")))
        val ids = runBlocking { IncidentLoader(repo, clock = { now }).load("old", 0.0, 0.0) }.map { it.docId }
        assertEquals(listOf("r1"), ids)
    }

    @Test fun withoutExpiredKeepsHandledAndRecentIncidents() {
        val now = 10 * expiry
        val list = listOf(
            TrackingIncident.from(report("fresh", now - 1_000)),
            TrackingIncident.from(report("stale", now - expiry - 1)),
            TrackingIncident.from(report("handled", now - 3 * expiry, "responding"))
        )
        assertEquals(listOf("fresh", "handled"), IncidentList.withoutExpired(list, now).map { it.docId })
    }

    @Test fun dashboardCoordinatesReachTheFirstRow() {
        val repo = FakeReportRepository(listOf(report("s1", 40, isSos = true, lat = null, lon = null)))
        assertEquals(14.55, load(repo, lat = 14.55, lon = 121.05).first().lat, 0.0)
    }

    // ── RouteSelection ──────────────────────────────────────────────────────

    private fun selection(main: Boolean = true, alt: Boolean = true, direct: Boolean = true, rec: RoadChoice? = null) =
        RouteSelection().also { it.routesLoaded(main, alt, direct, rec) }

    private fun RouteSelection.Result.ok() = this is RouteSelection.Result.Selected
    private fun RouteSelection.Result.message() = (this as RouteSelection.Result.Unavailable).message

    @Test fun startsOnTheMainRoad() {
        val s = selection()
        assertEquals(RouteMode.MAIN, s.mode)
        assertEquals(RouteMode.MAIN, s.roadShown)
    }

    @Test fun roadButtonFlipsBetweenMainAndAlt() {
        val s = selection()
        assertTrue(s.toggleRoad().ok()); assertEquals(RouteMode.ALT, s.mode)
        assertTrue(s.toggleRoad().ok()); assertEquals(RouteMode.MAIN, s.mode)
    }

    @Test fun roadButtonWithNoAlternativeSaysSo() {
        val s = selection(alt = false)
        assertEquals("No alternate route", s.toggleRoad().message())
        assertEquals(RouteMode.MAIN, s.mode)
    }

    @Test fun directLineOnThenOffReturnsToTheRoadYouHad() {
        val s = selection()
        s.selectAlt()
        assertTrue(s.toggleDirect().ok()); assertEquals(RouteMode.EMERGENCY, s.mode)
        assertEquals(RouteMode.ALT, s.roadShown)                  // the road button still names the alt route
        assertTrue(s.toggleDirect().ok()); assertEquals(RouteMode.ALT, s.mode)
    }

    @Test fun roadButtonFromTheDirectLineAlsoReturnsToTheRoad() {
        val s = selection()
        s.selectDirect()
        assertTrue(s.toggleRoad().ok()); assertEquals(RouteMode.MAIN, s.mode)
    }

    @Test fun leavingTheDirectLineWithOnlyTheDirectLineAvailableSaysSo() {
        val s = selection(main = false, alt = false)
        s.selectDirect()
        assertEquals("No road route available", s.toggleDirect().message())
        assertEquals(RouteMode.EMERGENCY, s.mode)
    }

    @Test fun anAltRouteThatVanishedFallsBackToMain() {
        val s = selection(alt = false)
        s.selectDirect()
        assertTrue(s.toggleDirect().ok()); assertEquals(RouteMode.MAIN, s.mode)
    }

    @Test fun selectingARouteThatDoesNotExistChangesNothing() {
        val s = selection(main = false, alt = false, direct = false)
        assertEquals("No road route available", s.selectMain().message())
        assertEquals("No alternate route", s.selectAlt().message())
        assertEquals("The route is still loading", s.selectDirect().message())
        assertEquals(RouteMode.MAIN, s.mode)
    }

    @Test fun resetForgetsEverything() {
        val s = selection(rec = RoadChoice.ALT)
        s.selectAlt(); s.reset()
        assertEquals(RouteMode.MAIN, s.mode)
        assertNull(s.recommended)
        assertEquals("No road route available", s.selectMain().message())
    }

    @Test fun theStarMarksTheRoadButtonOnlyWhileItNamesTheRecommendedRoute() {
        val s = selection(rec = RoadChoice.ALT)
        assertFalse(s.roadButtonRecommended)                       // showing main, alt is recommended
        s.selectAlt(); assertTrue(s.roadButtonRecommended)
        s.selectDirect(); assertTrue(s.roadButtonRecommended)      // still names the alt route
        val m = selection(rec = RoadChoice.MAIN)
        assertTrue(m.roadButtonRecommended)
        assertFalse(selection(rec = null).roadButtonRecommended)
    }

    // ── RoutePlan (what the info line says) ─────────────────────────────────

    private fun route(m: Double, s: Double, cachedAt: Long? = null, source: String? = null) =
        RouteResult(listOf(14.5 to 121.0, 14.6 to 121.0), m, s, emptyList(), cachedAt, source)

    private fun plan(main: RouteResult?, alt: RouteResult?, rec: RouteRecommendation? = null,
                     direct: RouteResult = route(2_100.0, 150.0)) = RoutePlan(main, alt, direct, rec)

    @Test fun infoLineShowsMainAltAndDirectDistances() {
        val p = plan(route(3_200.0, 540.0), route(3_600.0, 600.0), RouteRecommendation(RoadChoice.MAIN, 60.0))
        assertEquals("🚗 3.2 km • 9 min | Alt: 3.6 km | 🚨 Emergency: 2.1 km\n★ Main route is the fastest", p.infoText(0))
    }

    @Test fun aClearlyFasterAltLeadsTheInfoLine() {
        val p = plan(route(3_200.0, 900.0), route(3_600.0, 600.0), RouteRecommendation(RoadChoice.ALT, 300.0))
        assertTrue(p.preferAlt)
        assertEquals(RoadChoice.ALT, p.recommendedRoad)
        val t = p.infoText(0)!!
        assertTrue(t, t.startsWith("🚗 3.6 km • 10 min | Main: 3.2 km"))
        assertTrue(t, "★ Alt route is faster — saves 5 min" in t)
    }

    @Test fun withNoAltThereIsNoStarAndNoOtherDistance() {
        val p = plan(route(3_200.0, 540.0), null, RouteRecommendation(RoadChoice.MAIN, 0.0))
        assertNull(p.recommendedRoad)
        assertEquals("🚗 3.2 km • 9 min | 🚨 Emergency: 2.1 km", p.infoText(0))
    }

    @Test fun aSavedRouteSaysHowOldItIs() {
        val p = plan(route(3_200.0, 540.0, cachedAt = 1_000_000L), null)
        assertTrue(p.infoText(nowMs = 1_000_000L + 12 * 60_000)!!.endsWith("📴 Offline — showing the saved route from 12 min ago"))
    }

    @Test fun aBuiltInMapRouteSaysSo() {
        val p = plan(route(3_200.0, 540.0, source = LocalGraphRouteProvider.SOURCE), null)
        assertTrue(p.infoText(0)!!.contains("route from the built-in road map"))
    }

    @Test fun noRoadRouteMeansNoInfoLine() {
        assertNull(plan(null, null).infoText(0))
    }

    @Test fun savedAgoWording() {
        assertEquals("just now", RoutePlan.savedAgo(1_000L, 1_030L))
        assertEquals("earlier", RoutePlan.savedAgo(null, 5L))
        assertEquals("1h 5m ago", RoutePlan.savedAgo(0L, 65 * 60_000L))
    }

    // ── LiveIncidentLocation ────────────────────────────────────────────────

    private fun loc(lat: Double) = LiveLocation(lat, 121.0, 5.0, "Ana")
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test fun followsTheReporterOfTheStartedIncident() {
        val repo = FakeReportRepository(listOf(report("r1", 1, userId = "reporter-1")))
        val live = LiveIncidentLocation(repo, scope)
        val seen = mutableListOf<Double>()
        live.start("r1", isSos = false) { seen += it.latitude }
        assertEquals("reporter-1", live.userId)
        repo.emitLiveLocation("reporter-1", loc(14.51))
        repo.emitLiveLocation("reporter-1", loc(14.52))
        assertEquals(listOf(14.51, 14.52), seen)
    }

    @Test fun anUpdateForAPreviouslySelectedIncidentIsIgnored() {
        val repo = FakeReportRepository(listOf(report("r1", 1, userId = "one"), report("r2", 1, userId = "two")))
        val live = LiveIncidentLocation(repo, scope)
        val seen = mutableListOf<String>()
        live.start("r1", false) { seen += "one" }
        live.start("r2", false) { seen += "two" }
        repo.emitLiveLocation("one", loc(14.5))        // the old incident's reporter moves
        repo.emitLiveLocation("two", loc(14.6))
        assertEquals(listOf("two"), seen)
    }

    @Test fun stoppingStopsTheUpdates() {
        val repo = FakeReportRepository(listOf(report("r1", 1, userId = "one")))
        val live = LiveIncidentLocation(repo, scope)
        val seen = mutableListOf<Double>()
        live.start("r1", false) { seen += it.latitude }
        live.stop()
        repo.emitLiveLocation("one", loc(14.5))
        assertTrue(seen.isEmpty())
    }

    @Test fun anUnknownIncidentFollowsNobody() {
        val live = LiveIncidentLocation(FakeReportRepository(), scope)
        live.start("missing", false) { }
        assertNull(live.userId)
    }

    @Test fun aFailingLookupIsQuietlyIgnored() {
        val repo = FakeReportRepository(listOf(report("r1", 1))).also { it.failWith = RuntimeException("offline") }
        val live = LiveIncidentLocation(repo, scope)
        live.start("r1", false) { }
        assertNull(live.userId)
        assertNotNull(live)
    }
}
