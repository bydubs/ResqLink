package com.rescuecircle.ui.admin.tracking

import android.util.Log
import com.rescuecircle.model.LiveLocation
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Follows the live position of whoever raised the selected incident.
 *
 * The incident being followed can change while a lookup or a position update is still on its way;
 * every callback checks it is still the current one, so a stale update from a previously selected
 * incident can never overwrite the destination of the current one.
 */
class LiveIncidentLocation(
    private val repository: ReportRepository,
    private val scope: CoroutineScope
) {
    private var currentDocId: String? = null
    private var subscription: Subscription? = null

    /** The reporter being followed, known once the incident's document has been read. */
    var userId: String? = null
        private set

    /** Starts following the person behind incident [docId]; [onLocation] gets each new position. */
    fun start(docId: String, isSos: Boolean, onLocation: (LiveLocation) -> Unit) {
        subscription?.cancel()
        userId = null
        currentDocId = docId

        // For reports, userId is stored in the doc; for SOS we track the report doc itself
        scope.launch {
            val report = try { repository.getReport(docId, isSos) } catch (e: Exception) { null }
            val uid = report?.userId ?: return@launch
            val since = report.timestamp
            // Selection may have changed while this lookup was in flight — bail out.
            if (currentDocId != docId) return@launch
            userId = uid
            subscription = repository.observeLiveLocation(
                uid,
                onError = { e -> Log.w("AdminTracking", "Live location error: ${e.message}") }
            ) { loc ->
                // Ignore a callback that arrives after another incident was picked
                if (currentDocId == docId && loc.notOlderThan(since)) onLocation(loc)
            }
        }
    }

    /** Stops following (nothing selected, or the screen is closing). */
    fun stop() {
        currentDocId = null
        subscription?.cancel()
        subscription = null
    }
}
