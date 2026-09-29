package com.rescuecircle.repository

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
}
