package com.rescuecircle.utils

import com.rescuecircle.utils.OfflineQueueManager.OfflineReport
import com.rescuecircle.utils.OfflineQueueManager.OfflineSos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class OfflineQueueTest {

    private class MemoryStore : QueueStore {
        val data = HashMap<String, String>()
        @Synchronized override fun getString(key: String) = data[key]
        @Synchronized override fun putString(key: String, value: String) { data[key] = value }
    }

    private val store = MemoryStore()
    private val queue = OfflineQueue(store)

    private fun sos(ts: Long, reason: String = "SOS", known: Boolean = true) =
        OfflineSos(userId = "u1", userName = "Juan", latitude = 14.5995, longitude = 120.9842,
            reason = reason, timestamp = ts, locationKnown = known)

    private fun report(ts: Long, type: String = "fire") =
        OfflineReport(userId = "u1", userName = "Juan", type = type, latitude = 14.5, longitude = 121.0,
            description = "smoke", timestamp = ts, responders = listOf("BFP", "PNP"))

    // ── Basics ──────────────────────────────────────────────────────────────

    @Test fun startsEmpty() {
        assertTrue(queue.getPendingSos().isEmpty())
        assertTrue(queue.getPendingReports().isEmpty())
        assertFalse(queue.hasPending())
    }

    @Test fun queuedItemsComeBackInOrder() {
        queue.queueSos(sos(1)); queue.queueSos(sos(2)); queue.queueSos(sos(3))
        assertEquals(listOf(1L, 2L, 3L), queue.getPendingSos().map { it.timestamp })
    }

    @Test fun everyFieldSurvivesTheRoundTrip() {
        val s = sos(5, reason = "CRASH DETECTED!", known = false).copy(latitude = 0.0, longitude = 0.0)
        val r = report(6)
        queue.queueSos(s); queue.queueReport(r)
        assertEquals(s, queue.getPendingSos().single())
        assertEquals(r, queue.getPendingReports().single())
    }

    @Test fun anotherInstanceOnTheSameStoreSeesTheQueue() {
        queue.queueSos(sos(1))
        assertEquals(1, OfflineQueue(store).getPendingSos().size)
    }

    @Test fun reportsAndSosAreKeptApart() {
        queue.queueSos(sos(1))
        assertTrue(queue.getPendingReports().isEmpty())
        queue.queueReport(report(2))
        assertEquals(1, queue.getPendingSos().size)
        assertEquals(1, queue.getPendingReports().size)
    }

    @Test fun hasPendingIsTrueForEitherKind() {
        queue.queueReport(report(1))
        assertTrue(queue.hasPending())
        queue.removeReports(queue.getPendingReports())
        assertFalse(queue.hasPending())
        queue.queueSos(sos(2))
        assertTrue(queue.hasPending())
    }

    // ── Flushing ────────────────────────────────────────────────────────────

    @Test fun removingFlushedItemsLeavesTheRest() {
        queue.queueSos(sos(1)); queue.queueSos(sos(2)); queue.queueSos(sos(3))
        queue.removeSos(listOf(sos(1), sos(3)))
        assertEquals(listOf(2L), queue.getPendingSos().map { it.timestamp })
    }

    @Test fun anItemQueuedDuringAFlushIsKept() {
        queue.queueSos(sos(1))
        val beingFlushed = queue.getPendingSos()     // the flush takes its snapshot…
        queue.queueSos(sos(2))                       // …a new SOS arrives while it uploads…
        queue.removeSos(beingFlushed)                // …and only the uploaded one is removed
        assertEquals(listOf(2L), queue.getPendingSos().map { it.timestamp })
    }

    @Test fun anIdenticalItemQueuedDuringAFlushIsKeptToo() {
        queue.queueSos(sos(7))
        val beingFlushed = queue.getPendingSos()
        queue.queueSos(sos(7))                       // looks exactly the same (same millisecond, same place)
        queue.removeSos(beingFlushed)
        assertEquals(1, queue.getPendingSos().size)  // one uploaded, one still waiting — not both dropped
    }

    @Test fun removingSomethingNotInTheQueueChangesNothing() {
        queue.queueSos(sos(1))
        queue.removeSos(listOf(sos(99)))
        assertEquals(1, queue.getPendingSos().size)
    }

    @Test fun reportsAreRemovedLikeSos() {
        queue.queueReport(report(1)); queue.queueReport(report(2))
        queue.removeReports(listOf(report(1)))
        assertEquals(listOf(2L), queue.getPendingReports().map { it.timestamp })
    }

    // ── Damage and defaults ─────────────────────────────────────────────────

    @Test fun corruptStoredDataReadsAsEmptyAndTheQueueRecovers() {
        store.data["offline_sos_v2"] = "{this is not json"
        assertTrue(queue.getPendingSos().isEmpty())
        queue.queueSos(sos(1))
        assertEquals(1, queue.getPendingSos().size)
    }

    @Test fun anSosQueuedByAnOlderVersionWithMissingFieldsStillLoads() {
        store.data["offline_sos_v2"] = """[{"userId":"u1","latitude":14.5,"longitude":121.0,"timestamp":42}]"""
        val loaded = queue.getPendingSos().single()
        assertEquals("pending", loaded.status)
        assertEquals(42L, loaded.timestamp)
        assertEquals("", loaded.userName)
    }

    @Test fun newItemsStartPending() {
        assertEquals("pending", OfflineSos().status)
        assertEquals("pending", OfflineReport().status)
    }

    // ── What is uploaded must pass firestore.rules ──────────────────────────

    @Test fun sosFieldsAreExactlyTheOnesTheRulesAllow() {
        val allowed = setOf("userId", "userName", "latitude", "longitude", "reason", "timestamp",
            "status", "locationKnown", "source", "relayedBy")
        val required = setOf("userId", "userName", "latitude", "longitude", "status", "timestamp")
        val keys = sos(1).toMap().keys
        assertTrue("extra fields: ${keys - allowed}", allowed.containsAll(keys))
        assertTrue("missing fields: ${required - keys}", keys.containsAll(required))
    }

    @Test fun reportFieldsAreOnesTheRulesAllow() {
        val allowed = setOf("userId", "userName", "type", "department", "responders", "victimName",
            "victimContact", "description", "latitude", "longitude", "address", "status", "timestamp")
        val required = setOf("userId", "type", "latitude", "longitude", "status", "timestamp")
        val keys = report(1).toMap().keys
        assertTrue("extra fields: ${keys - allowed}", allowed.containsAll(keys))
        assertTrue("missing fields: ${required - keys}", keys.containsAll(required))
    }

    // ── Several threads at once ─────────────────────────────────────────────

    @Test fun simultaneousQueueingLosesNothing() {
        val threads = 8
        val perThread = 25
        val start = CountDownLatch(1)
        val workers = (0 until threads).map { t ->
            thread {
                start.await()
                // A fresh instance per call, as OfflineQueueManager does
                repeat(perThread) { i -> OfflineQueue(store).queueSos(sos(t * 1000L + i)) }
            }
        }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(threads * perThread, queue.getPendingSos().size)
        assertEquals(threads * perThread, queue.getPendingSos().map { it.timestamp }.toSet().size)
    }
}
