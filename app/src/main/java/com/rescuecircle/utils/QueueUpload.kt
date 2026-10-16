package com.rescuecircle.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * Uploads the offline queue one batch at a time without ever hanging or sending anything twice.
 *
 * Firestore only reports a write as done once the server confirms it, so with a connection that
 * exists but doesn't work, the upload neither succeeds nor fails — it just never answers. Waiting
 * for it forever left the SOS card on "Sending SOS…" with the upload lock held for good. So each
 * wait is cut off after [timeoutMs] and reported as a failure (the caller then shows "couldn't reach
 * the server" and retries on a timer).
 *
 * The write itself can't be cancelled: Firestore keeps it and delivers it when it can. Starting a
 * new batch on every retry would therefore deliver the same SOS several times. Instead the batch
 * that was started is kept, and a retry just waits for *that* one again. A batch the server
 * rejected is dropped, so the next attempt builds a fresh one from whatever is queued then.
 */
class QueueUpload(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    /** What is waiting in the queue right now. */
    private val snapshot: () -> Snapshot,
    /** Starts writing [Snapshot]; the result completes when the server has confirmed it, or fails if rejected. */
    private val start: (Snapshot) -> Deferred<Unit>,
    /** Takes the confirmed items out of the queue. */
    private val delivered: (Snapshot) -> Unit
) {
    class Snapshot(
        val sos: List<OfflineQueueManager.OfflineSos>,
        val reports: List<OfflineQueueManager.OfflineReport>
    ) {
        val isEmpty: Boolean get() = sos.isEmpty() && reports.isEmpty()
    }

    private class InFlight(val snapshot: Snapshot, val result: Deferred<Unit>)

    private val lock = Mutex()
    private var inFlight: InFlight? = null

    /** True while a started batch has not been confirmed or rejected yet. */
    val hasInFlight: Boolean get() = inFlight != null

    /**
     * Uploads what is queued and returns how many (SOS, reports) the server confirmed. Throws if the
     * server rejects the batch or doesn't answer within the timeout.
     */
    suspend fun flush(): Pair<Int, Int> = lock.withLock {
        val flight = inFlight ?: run {
            val snap = snapshot()
            if (snap.isEmpty) return@withLock 0 to 0
            InFlight(snap, start(snap)).also { inFlight = it }
        }
        try {
            withTimeout(timeoutMs) { flight.result.await() }
        } catch (e: TimeoutCancellationException) {
            throw IOException("The server did not confirm the upload within ${timeoutMs / 1000} s")   // batch kept
        } catch (e: CancellationException) {
            throw e                                  // we were stopped, not rejected: the batch is still out there
        } catch (e: Exception) {
            inFlight = null                          // rejected: build a fresh batch next time
            throw e
        }
        inFlight = null
        delivered(flight.snapshot)
        flight.snapshot.sos.size to flight.snapshot.reports.size
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 20_000L
    }
}
