package com.rescuecircle.service

import android.util.Log
import com.rescuecircle.utils.RetryBackoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Where [QueueFlusher] reports a failed upload attempt so the screens can show it. */
interface FlushStatusSink {
    /** The last attempt failed while online; the next try is due at [retryAtMs]. */
    fun failed(retryAtMs: Long)
    /** Nothing is failing now. */
    fun cleared()
}

/**
 * Uploads the offline queue (SOS requests and reports waiting for the internet), and keeps trying.
 *
 * On failure while still online it retries on a growing delay (see [RetryBackoff]) instead of
 * waiting for the connection to change, which may never happen. Only one upload runs at a time; if
 * something is queued while one is running, another goes round when it ends — a plain "already
 * running" check would leave that item waiting for the next connection change.
 *
 * Everything the service supplies is passed in as functions (the upload, "is there anything queued",
 * "are we online", the main-thread handler), so the sequencing can be unit-tested.
 */
class QueueFlusher(
    private val scope: CoroutineScope,
    private val hasPending: () -> Boolean,
    /** Uploads everything queued; returns how many (SOS, reports) went. Throws on failure. */
    private val upload: suspend () -> Pair<Int, Int>,
    private val isOnline: () -> Boolean,
    /** Runs a block on the main thread. */
    private val post: (() -> Unit) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
    private val sink: FlushStatusSink,
    /** The queue or its upload state changed. */
    private val onChanged: () -> Unit,
    /** Something was uploaded: (SOS count, report count). */
    private val onSynced: (Int, Int) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val backoff: RetryBackoff = RetryBackoff()
) {
    @Volatile private var flushing = false
    /** Something was queued while a flush was already running; go round again when it ends. */
    @Volatile private var flushAgain = false
    private var retry: Runnable? = null

    /** Tries to upload now (e.g. the connection came back, or something was just queued). */
    fun requestFlush() {
        if (!hasPending()) {
            backoff.reset(); sink.cleared(); onChanged()
            return
        }
        if (flushing) { flushAgain = true; return }
        flushing = true
        cancelRetry()
        Log.d(TAG, "Flushing offline queue…")
        onChanged()
        scope.launch {
            var succeeded = false
            try {
                val (sos, reports) = upload()
                succeeded = true
                backoff.reset()
                sink.cleared()
                if (sos + reports > 0) post { onSynced(sos, reports) }
            } catch (e: Exception) {
                Log.e(TAG, "Offline queue flush failed: ${e.message}")
                post { scheduleRetry() }
            } finally {
                flushing = false
                onChanged()
                // Items queued during this flush weren't in it; send them now (on failure the retry timer handles it)
                if (flushAgain) {
                    flushAgain = false
                    if (succeeded) post { requestFlush() }
                }
            }
        }
    }

    /** The connection dropped: there is nothing to retry against, and the next "available" flushes straight away. */
    fun connectionLost() {
        cancelRetry()
        sink.cleared()
        onChanged()
    }

    /** Stops any pending retry (the service is going away). */
    fun cancel() = cancelRetry()

    private fun scheduleRetry() {
        if (!isOnline()) return   // offline: the connection coming back triggers the flush
        val delay = backoff.nextDelayMs()
        sink.failed(clock() + delay)
        Log.d(TAG, "Will retry the offline flush in ${delay / 1000}s")
        val r = Runnable { retry = null; if (isOnline()) requestFlush() }
        retry = r
        postDelayed(r, delay)
        onChanged()
    }

    private fun cancelRetry() {
        retry?.let { removeCallbacks(it) }
        retry = null
    }

    private companion object { const val TAG = "QueueFlusher" }
}
