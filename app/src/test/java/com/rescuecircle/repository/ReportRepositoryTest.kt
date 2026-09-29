package com.rescuecircle.repository

import com.rescuecircle.model.LiveLocation
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.SosSource
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the [ReportRepository] contract through the in-memory fake. */
class ReportRepositoryTest {

    private fun report(id: String, ts: Long, status: String = "pending", isSos: Boolean = false) =
        Report.fromMap(id, isSos, mapOf("timestamp" to ts, "status" to status, "type" to "fire"))

    @Test fun getReportsReturnsNewestFirst() = runBlocking {
        val repo = FakeReportRepository(listOf(report("old", 1), report("new", 3), report("mid", 2)))
        assertEquals(listOf("new", "mid", "old"), repo.getReports(ReportFilter.ALL).map { it.id })
    }

    @Test fun getReportsAppliesTheFilter() = runBlocking {
        val repo = FakeReportRepository(listOf(
            report("a", 1, "pending"), report("b", 2, "completed"), report("s", 3, isSos = true)))
        assertEquals(listOf("b"), repo.getReports(ReportFilter.COMPLETED).map { it.id })
        assertEquals(listOf("s"), repo.getReports(ReportFilter.SOS).map { it.id })
    }

    @Test fun markCompletedChangesStatus() = runBlocking {
        val repo = FakeReportRepository(listOf(report("a", 1)))
        repo.markCompleted(repo.stored.first())
        assertEquals(ReportStatus.COMPLETED, repo.stored.first().status)
    }

    @Test fun deleteRemovesOnlyTheMatchingCollectionEntry() = runBlocking {
        val repo = FakeReportRepository(listOf(report("x", 1), report("x", 2, isSos = true)))
        repo.delete(repo.stored.first { !it.isSos })
        assertEquals(1, repo.stored.size)
        assertTrue(repo.stored.first().isSos)
    }

    @Test fun failuresPropagateToTheCaller() {
        val repo = FakeReportRepository().apply { failWith = IllegalStateException("offline") }
        val result = runCatching { runBlocking { repo.getReports(ReportFilter.ALL) } }
        assertEquals("offline", result.exceptionOrNull()?.message)
    }

    @Test fun observePendingSosEmitsNowAndAfterEveryChangeUntilCancelled() = runBlocking {
        val sos = report("s1", 5, "pending", isSos = true)
        val repo = FakeReportRepository(listOf(sos, report("s2", 6, "completed", isSos = true)))
        val emissions = mutableListOf<List<String>>()
        val sub = repo.observePendingSos(onError = {}) { emissions += it.map { r -> r.id } }

        repo.markCompleted(sos)
        sub.cancel()
        repo.delete(repo.stored.first())

        assertEquals(listOf(listOf("s1"), emptyList<String>()), emissions)
    }

    @Test fun observePendingSosReportsErrors() {
        val repo = FakeReportRepository().apply { failWith = IllegalStateException("denied") }
        var error: Exception? = null
        repo.observePendingSos(onError = { error = it }) {}
        assertEquals("denied", error?.message)
    }

    @Test fun getAllReportsAndGetAllSosAreSeparateAndNewestFirst() = runBlocking {
        val repo = FakeReportRepository(listOf(
            report("r1", 1), report("r2", 3), report("s1", 2, isSos = true), report("s2", 4, isSos = true)))
        assertEquals(listOf("r2", "r1"), repo.getAllReports().map { it.id })
        assertEquals(listOf("s2", "s1"), repo.getAllSos().map { it.id })
    }

    @Test fun getLocationTrackReturnsThePointsForTheUser() = runBlocking {
        val repo = FakeReportRepository().apply { tracks["u1"] = listOf(1.0 to 2.0, 3.0 to 4.0) }
        assertEquals(listOf(1.0 to 2.0, 3.0 to 4.0), repo.getLocationTrack("u1", 0L))
        assertTrue(repo.getLocationTrack("nobody", 0L).isEmpty())
    }

    @Test fun getPendingSosAndReportsByStatusHonorTheLimit() = runBlocking {
        val repo = FakeReportRepository(listOf(
            report("s1", 1, "pending", isSos = true), report("s2", 2, "pending", isSos = true),
            report("a", 3, "responding"), report("b", 4, "responding"), report("c", 5, "pending")))
        assertEquals(1, repo.getPendingSos(limit = 1).size)
        assertEquals(setOf("a", "b"), repo.getReportsByStatus(ReportStatus.RESPONDING, limit = 5).map { it.id }.toSet())
        assertEquals(1, repo.getReportsByStatus(ReportStatus.RESPONDING, limit = 1).size)
    }

    @Test fun getReportAndFindReportLookUpByCollection() = runBlocking {
        val repo = FakeReportRepository(listOf(report("x", 1), report("y", 2, isSos = true)))
        assertEquals("x", repo.getReport("x", isSos = false)?.id)
        assertEquals(null, repo.getReport("x", isSos = true))
        assertEquals(true, repo.findReport("y")?.isSos)
        assertEquals(null, repo.findReport("missing"))
    }

    @Test fun markRespondingRecordsTheResponderAndCompletingClearsIt() = runBlocking {
        val repo = FakeReportRepository(listOf(report("a", 1)))
        repo.markResponding(repo.stored.first(), "Fire Dept", 14.5, 121.0)
        assertEquals(ReportStatus.RESPONDING, repo.stored.first().status)
        assertEquals("Fire Dept", repo.responderNames["a"])
        repo.markCompleted(repo.stored.first())
        assertEquals(ReportStatus.COMPLETED, repo.stored.first().status)
        assertEquals(null, repo.responderNames["a"])
    }

    @Test fun observeLiveLocationDeliversUpdatesForThatUserUntilCancelled() {
        val repo = FakeReportRepository()
        val seen = mutableListOf<Double>()
        val sub = repo.observeLiveLocation("u1", onError = {}) { seen += it.latitude }
        repo.emitLiveLocation("u1", LiveLocation(1.0, 2.0, 5.0, "Ana"))
        repo.emitLiveLocation("u2", LiveLocation(9.0, 9.0, 5.0, "Other"))
        sub.cancel()
        repo.emitLiveLocation("u1", LiveLocation(3.0, 4.0, 5.0, "Ana"))
        assertEquals(listOf(1.0), seen)
    }

    @Test fun updateResponderPositionIsRecordedForTheReport() = runBlocking {
        val repo = FakeReportRepository(listOf(report("a", 1)))
        repo.updateResponderPosition(Report.reference("a", isSos = false), 14.5, 121.0)
        assertEquals(14.5 to 121.0, repo.responderPositions["a"])
    }

    @Test fun observeUserSosOnlyDeliversThatUsersRequests() {
        val mine = Report.fromMap("s1", true, mapOf("userId" to "me", "status" to "pending", "timestamp" to 1L))
        val theirs = Report.fromMap("s2", true, mapOf("userId" to "other", "status" to "pending", "timestamp" to 2L))
        val repo = FakeReportRepository(listOf(mine, theirs))
        var seen: List<String> = emptyList()
        repo.observeUserSos("me", onError = {}) { seen = it.map { r -> r.id } }
        assertEquals(listOf("s1"), seen)
    }

    @Test fun referenceReportCarriesOnlyIdentity() {
        val ref = Report.reference("x", isSos = true)
        assertEquals("sos_requests", ref.collection)
        assertEquals("x", ref.id)
    }

    @Test fun relayedSosIsSavedAndDetectedAsADuplicate() = runBlocking {
        val repo = FakeReportRepository()
        val sos = RelayedSos("+639171234567", "Ben", 14.5, 121.0, "SMS SOS", 1700000000000L, SosSource.SMS, "adminUid")
        assertEquals(false, repo.relayedSosExists(sos.userId, sos.timestamp))
        repo.saveRelayedSos(sos)
        assertEquals(true, repo.relayedSosExists(sos.userId, sos.timestamp))
        assertEquals(false, repo.relayedSosExists(sos.userId, sos.timestamp + 1))
    }

    @Test fun observeActiveReportsShowsNewReportsAsTheyAreFiledAndDropsCompletedOnes() {
        val repo = FakeReportRepository(listOf(report("old", 1, "completed")))
        val seen = mutableListOf<List<String>>()
        val sub = repo.observeActiveReports(onError = {}) { seen += it.map { r -> r.id } }

        repo.addReport(report("new", 5, "pending"))
        sub.cancel()
        repo.addReport(report("later", 9, "pending"))

        assertEquals(listOf(emptyList<String>(), listOf("new")), seen)
    }

    @Test fun observeActiveReportsReportsErrors() {
        val repo = FakeReportRepository().apply { failWith = IllegalStateException("denied") }
        var error: Exception? = null
        repo.observeActiveReports(onError = { error = it }) {}
        assertEquals("denied", error?.message)
    }
}
