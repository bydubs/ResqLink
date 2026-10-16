package com.rescuecircle.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class QueueUploadTest {

    private fun sos(n: Int) = OfflineQueueManager.OfflineSos(userId = "u", userName = "Ana", timestamp = n.toLong())
    private fun report(n: Int) = OfflineQueueManager.OfflineReport(userId = "u", timestamp = n.toLong())

    /** A fake queue and server: every started batch can be answered by the test. */
    private class Harness(var queued: QueueUpload.Snapshot, timeoutMs: Long = 60) {
        val started = mutableListOf<CompletableDeferred<Unit>>()
        val delivered = mutableListOf<QueueUpload.Snapshot>()
        val upload = QueueUpload(
            timeoutMs = timeoutMs,
            snapshot = { queued },
            start = { _ -> CompletableDeferred<Unit>().also { started += it } as Deferred<Unit> },
            delivered = { delivered += it }
        )
    }

    private fun snapshot(vararg s: Int, r: Int = 0) =
        QueueUpload.Snapshot(s.map { sos(it) }, if (r > 0) listOf(report(r)) else emptyList())

    @Test fun nothingQueuedStartsNothing() = runBlocking {
        val h = Harness(QueueUpload.Snapshot(emptyList(), emptyList()))
        assertEquals(0 to 0, h.upload.flush())
        assertTrue(h.started.isEmpty())
    }

    @Test fun aConfirmedBatchIsRemovedFromTheQueueAndCounted() = runBlocking {
        val h = Harness(snapshot(1, 2, r = 3))
        val job = launch { assertEquals(2 to 1, h.upload.flush()) }
        while (h.started.isEmpty()) kotlinx.coroutines.yield()
        h.started.single().complete(Unit)
        job.join()
        assertEquals(1, h.delivered.size)
        assertFalse(h.upload.hasInFlight)
    }

    @Test fun aServerThatNeverAnswersTimesOutInsteadOfHangingForever() = runBlocking {
        val h = Harness(snapshot(1))
        try { h.upload.flush(); fail("should have timed out") } catch (e: IOException) { /* expected */ }
        assertTrue(h.delivered.isEmpty())        // not confirmed, so it stays queued
        assertTrue(h.upload.hasInFlight)
    }

    @Test fun aRetryWaitsForTheSameBatchInsteadOfSendingTheSosAgain() = runBlocking {
        val h = Harness(snapshot(1))
        repeat(3) { try { h.upload.flush(); fail() } catch (e: IOException) { } }
        assertEquals("one batch started, however many tries", 1, h.started.size)

        h.started.single().complete(Unit)        // the server finally confirms the original write
        assertEquals(1 to 0, h.upload.flush())
        assertEquals(1, h.delivered.size)
        assertEquals(1, h.started.size)
        assertFalse(h.upload.hasInFlight)
    }

    @Test fun theTimeoutDoesNotLeaveTheUploadLocked() = runBlocking {
        val h = Harness(snapshot(1))
        try { h.upload.flush() } catch (e: IOException) { }
        // A second caller gets its own timeout rather than waiting behind a stuck first one
        try { h.upload.flush(); fail() } catch (e: IOException) { }
    }

    @Test fun aRejectedBatchIsDroppedAndTheNextTryStartsFresh() = runBlocking {
        val h = Harness(snapshot(1), timeoutMs = 1_000)
        val first = launch {
            try { h.upload.flush(); fail() } catch (e: IllegalStateException) { assertEquals("denied", e.message) }
        }
        while (h.started.isEmpty()) kotlinx.coroutines.yield()
        h.started[0].completeExceptionally(IllegalStateException("denied"))
        first.join()
        assertFalse(h.upload.hasInFlight)
        assertTrue(h.delivered.isEmpty())

        val second = launch { h.upload.flush() }
        while (h.started.size < 2) kotlinx.coroutines.yield()
        assertEquals(2, h.started.size)
        h.started[1].complete(Unit)
        second.join()
        assertEquals(1, h.delivered.size)
    }

    @Test fun onlyTheItemsInTheStartedBatchAreRemovedWhenItIsConfirmed() = runBlocking {
        val h = Harness(snapshot(1))
        try { h.upload.flush() } catch (e: IOException) { }
        h.queued = snapshot(1, 2)                // another SOS was queued while the first was in flight
        h.started.single().complete(Unit)
        assertEquals(1 to 0, h.upload.flush())
        assertEquals(listOf(sos(1)), h.delivered.single().sos)   // the new one is still queued
    }

    @Test fun stoppingTheCallerKeepsTheBatchThatIsStillOut() = runBlocking {
        val h = Harness(snapshot(1), timeoutMs = 10_000)
        val job = launch { h.upload.flush() }
        while (h.started.isEmpty()) kotlinx.coroutines.yield()
        job.cancelAndJoin()
        assertTrue("a cancelled wait is not a rejection", h.upload.hasInFlight)

        val again = launch { assertEquals(1 to 0, h.upload.flush()) }
        h.started.single().complete(Unit)
        again.join()
        assertEquals(1, h.started.size)
        assertSame(h.delivered.single().sos[0], h.delivered.single().sos[0])
    }
}
