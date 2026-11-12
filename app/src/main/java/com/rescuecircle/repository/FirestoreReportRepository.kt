package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.FieldValue
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.LiveLocation
import android.util.Log
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.SosSource
import com.rescuecircle.model.lateSosUpdate
import com.rescuecircle.model.lateSosTwin
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.rescuecircle.utils.AppScope
import com.rescuecircle.utils.SosCode
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.Verification
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Firestore-backed [ReportRepository]. Mirrors the queries the Reports screen used to run
 * inline: only "all" orders server-side; the others filter with `whereEqualTo` and sort on the
 * client, which avoids needing composite indexes.
 */
class FirestoreReportRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : ReportRepository {

    override suspend fun getReports(filter: ReportFilter): List<Report> = when (filter) {
        // Ordered in the query: a bare limit() returns the first 50 by document id, not the newest 50
        ReportFilter.SOS -> fetch(Report.SOS_COLLECTION, isSos = true, sortClientSide = false) {
            it.orderBy("timestamp", Query.Direction.DESCENDING).limit(PAGE)
        }
        ReportFilter.ALL -> fetch(Report.COLLECTION, isSos = false, sortClientSide = false) {
            it.orderBy("timestamp", Query.Direction.DESCENDING).limit(PAGE)
        }
        ReportFilter.COMPLETED -> fetch(Report.COLLECTION, isSos = false) {
            it.whereEqualTo("status", ReportStatus.COMPLETED.raw).limit(PAGE)
        }
        ReportFilter.ACTIVE -> ReportStatus.activeStatuses.flatMap { status ->
            fetch(Report.COLLECTION, isSos = false, sortClientSide = false) {
                it.whereEqualTo("status", status.raw).limit(ACTIVE_PAGE)
            }
        }.newestFirst()
        ReportFilter.FIRE -> byType(IncidentType.FIRE)
        ReportFilter.CRIME -> byType(IncidentType.CRIME)
    }

    override suspend fun getAllReports(): List<Report> =
        fetch(Report.COLLECTION, isSos = false, sortClientSide = false) {
            it.orderBy("timestamp", Query.Direction.DESCENDING)
        }

    override suspend fun getAllSos(): List<Report> =
        fetch(Report.SOS_COLLECTION, isSos = true, sortClientSide = false) {
            it.orderBy("timestamp", Query.Direction.DESCENDING)
        }

    override suspend fun getActiveReports(): List<Report> = fetchActive(Report.COLLECTION, isSos = false)

    override suspend fun getActiveSos(): List<Report> = fetchActive(Report.SOS_COLLECTION, isSos = true)

    // No orderBy: whereIn on status plus an order on timestamp would need a composite index
    private suspend fun fetchActive(collection: String, isSos: Boolean) =
        fetch(collection, isSos) { it.whereIn("status", ReportStatus.activeStatuses.map { s -> s.raw }) }

    override fun observePendingSos(
        onError: (Exception) -> Unit,
        onChange: (List<Report>) -> Unit
    ): Subscription {
        val registration = db.collection(Report.SOS_COLLECTION)
            .whereEqualTo("status", ReportStatus.PENDING.raw)
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                val list = (snap?.documents ?: emptyList()).map { Report.fromDocument(it, isSos = true) }.newestFirst()
                settleLateSos(list)
                onChange(list)
            }
        return Subscription { registration.remove() }
    }

    override fun observeActiveSos(
        onError: (Exception) -> Unit,
        onChange: (List<Report>) -> Unit
    ): Subscription {
        val registration = db.collection(Report.SOS_COLLECTION)
            .whereIn("status", ReportStatus.activeStatuses.map { it.raw })
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                val list = (snap?.documents ?: emptyList()).map { Report.fromDocument(it, isSos = true) }.newestFirst()
                settleLateSos(list)
                onChange(list)
            }
        return Subscription { registration.remove() }
    }

    override fun observeActiveReports(
        onError: (Exception) -> Unit,
        onChange: (List<Report>) -> Unit
    ): Subscription {
        val registration = db.collection(Report.COLLECTION)
            .whereIn("status", ReportStatus.activeStatuses.map { it.raw })
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                onChange((snap?.documents ?: emptyList()).map { Report.fromDocument(it, isSos = false) }.newestFirst())
            }
        return Subscription { registration.remove() }
    }

    override suspend fun getLocationTrack(userId: String, sinceTimestamp: Long): List<Pair<Double, Double>> =
        db.collection("location_history").document(userId).collection("points")
            .whereGreaterThanOrEqualTo("timestamp", sinceTimestamp)
            .orderBy("timestamp")
            .get().await().documents.mapNotNull { d ->
                val lat = d.getDouble("latitude")
                val lon = d.getDouble("longitude")
                if (lat != null && lon != null) lat to lon else null
            }

    override suspend fun getPendingSos(limit: Int): List<Report> =
        fetch(Report.SOS_COLLECTION, isSos = true, sortClientSide = false) {
            it.whereEqualTo("status", ReportStatus.PENDING.raw).limit(limit.toLong())
        }

    override suspend fun getReportsByStatus(status: ReportStatus, limit: Int): List<Report> =
        fetch(Report.COLLECTION, isSos = false, sortClientSide = false) {
            it.whereEqualTo("status", status.raw).limit(limit.toLong())
        }

    override suspend fun getReport(id: String, isSos: Boolean): Report? {
        val doc = db.collection(if (isSos) Report.SOS_COLLECTION else Report.COLLECTION)
            .document(id).get().await()
        return if (doc.exists()) Report.fromDocument(doc, isSos) else null
    }

    override suspend fun findReport(id: String): Report? =
        getReport(id, isSos = false) ?: getReport(id, isSos = true)

    override fun observeLiveLocation(
        userId: String,
        onError: (Exception) -> Unit,
        onChange: (LiveLocation) -> Unit
    ): Subscription {
        val registration = db.collection("live_locations").document(userId)
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                val data = snap?.data ?: return@addSnapshotListener
                LiveLocation.fromMap(data)?.let(onChange)
            }
        return Subscription { registration.remove() }
    }

    override suspend fun markResponding(
        report: Report, responderName: String, responderLat: Double, responderLon: Double
    ) = updateWithRepeats(report, mapOf(
        "status"        to ReportStatus.RESPONDING.raw,
        "responderName" to responderName,
        "responderLat"  to responderLat,
        "responderLon"  to responderLon
    ), reopen = false)

    override suspend fun updateResponderPosition(report: Report, lat: Double, lon: Double) {
        db.collection(report.collection).document(report.id)
            .update(mapOf("responderLat" to lat, "responderLon" to lon)).await()
    }

    override fun observeUserSos(
        userId: String,
        onError: (Exception) -> Unit,
        onChange: (List<Report>) -> Unit
    ): Subscription {
        val registration = db.collection(Report.SOS_COLLECTION)
            .whereEqualTo("userId", userId)
            .addSnapshotListener { snap, err ->
                if (err != null) { onError(err); return@addSnapshotListener }
                if (snap == null) return@addSnapshotListener
                onChange(snap.documents.map { Report.fromDocument(it, isSos = true) })
            }
        return Subscription { registration.remove() }
    }

    override suspend fun saveRelayedSos(sos: RelayedSos) {
        db.collection(Report.SOS_COLLECTION).add(sos.toMap()).await()
    }

    override suspend fun relayedSosExists(userId: String, timestamp: Long): Boolean =
        !db.collection(Report.SOS_COLLECTION)
            .whereEqualTo("userId", userId)
            .whereEqualTo("timestamp", timestamp)
            .get().await().isEmpty

    override suspend fun setVerification(report: Report, verification: Verification, note: String?, adminUid: String) = updateWithRepeats(report, mapOf(
        "verification"     to verification.raw,
        "verificationNote" to (note?.trim()?.takeIf { it.isNotEmpty() } ?: FieldValue.delete()),
        "verifiedBy"       to adminUid,
        "verifiedAt"       to System.currentTimeMillis()
    ))

    override suspend fun assignTo(report: Report, adminUid: String?, adminName: String?) = updateWithRepeats(report, mapOf(
        "assignedTo" to (adminUid ?: FieldValue.delete()), "assignedName" to (adminName ?: FieldValue.delete())))

    override suspend fun sendTo(report: Report, barangays: List<String>): Unit {
        val now = System.currentTimeMillis()
        // An overdue request restarts its clock when handed on, or the barangay's screens would drop it as expired
        updateWithRepeats(report, if (report.isExpired(now)) mapOf("sentTo" to barangays, "handedOnAt" to now) else mapOf("sentTo" to barangays))
    }

    override suspend fun setLabel(report: Report, label: String?) = updateWithRepeats(report, mapOf("label" to (label ?: FieldValue.delete())))

    override suspend fun setBarangay(report: Report, barangay: String?) = updateWithRepeats(report, mapOf("barangay" to (barangay ?: FieldValue.delete())))

    /**
     * Writes [fields] to [report] and to every other open request of the same sender and kind. The list shows one
     * row per sender, so what the Command Center does to it must hold for the repeats hidden behind it, newer or older. The
     * report may be only an id (Navigation), so the sender is read from its document. One batch, or a few for a very long list.
     * With [reopen] false (Respond), a report that is already completed is left alone and [RequestAlreadyCompleted] is thrown.
     */
    private suspend fun updateWithRepeats(report: Report, fields: Map<String, Any>, reopen: Boolean = true) {
        val self = db.collection(report.collection).document(report.id)
        // The three server reads run side by side, not one after the other: each is a round trip, and this is what the admin waits on
        val refs = coroutineScope {
            val doc = async { self.get().await() }
            val uid = report.userId ?: doc.await().getString("userId")   // an id-only report (Navigation) has no sender yet
            val older = async {
                if (uid == null) emptyList() else
                    db.collection(report.collection).whereEqualTo("userId", uid).get().await().documents
                        .filter { it.id != report.id && it.getString("status") != ReportStatus.COMPLETED.raw }.map { it.reference }
            }
            val late = async { lateOriginals(doc.await()) }
            // A stale Respond button must not turn a request that was just completed back into "responding": the sender's banner would stay on "Incoming Responder"
            if (!reopen && doc.await().getString("status") == ReportStatus.COMPLETED.raw) throw RequestAlreadyCompleted()
            older.await() + late.await() + self
        }
        refs.chunked(500).forEach { chunk ->
            db.batch().also { batch -> chunk.forEach { batch.update(it, fields) } }.commit().await()
        }
    }

    /**
     * The queued originals of an SMS copy ([lateSosTwin]): an SOS pressed offline reaches the server twice, so what an admin does
     * to the copy (respond, complete, ...) must reach the original too, and the sender's banner follows. Only originals whose
     * closest copy is this one, so two SOS pressed close together each follow their own.
     */
    private suspend fun lateOriginals(copy: DocumentSnapshot): List<DocumentReference> {
        if (copy.reference.parent.id != Report.SOS_COLLECTION || copy.getString("source") != SosSource.SMS.raw) return emptyList()
        val name = copy.getString("userName") ?: return emptyList()
        // The copy has the first name only, the original the full name, in whatever capitals the profile has: so match by first
        // name here, not by a Firestore name range. shortcut: reads every open SOS, fine for one command center's few; filter by area if they pile up.
        val open = db.collection(Report.SOS_COLLECTION).whereIn("status", ReportStatus.activeStatuses.map { it.raw }).get().await().documents
            .filter { SosCode.sameFirstName(it.getString("userName"), name) }
        val copies = (open.filter { it.getString("source") == SosSource.SMS.raw && it.id != copy.id } + copy).map { Report.fromDocument(it, isSos = true) }
        return open.filter { it.getString("source") == null }
            .filter { lateSosTwin(Report.fromDocument(it, isSos = true), copies)?.id == copy.id }
            .map { it.reference }
    }

    override suspend fun getUserPhone(userId: String): String? =
        db.collection("users").document(userId).get().await()
            .let { it.getString("phone") ?: it.getString("contact") }
            ?.takeIf { it.isNotBlank() }

    override suspend fun markCompleted(report: Report) = updateWithRepeats(report, mapOf(
        "status"        to ReportStatus.COMPLETED.raw,
        "responderName" to FieldValue.delete(),
        "responderLat"  to FieldValue.delete(),
        "responderLon"  to FieldValue.delete()
    ))

    override suspend fun delete(report: Report) {
        db.collection(report.collection).document(report.id).delete().await()
    }

    private suspend fun byType(type: IncidentType) = fetch(Report.COLLECTION, isSos = false) {
        it.whereEqualTo("type", type.raw).limit(PAGE)
    }

    private suspend fun fetch(
        collection: String,
        isSos: Boolean,
        sortClientSide: Boolean = true,
        query: (com.google.firebase.firestore.CollectionReference) -> Query
    ): List<Report> {
        val q = query(db.collection(collection))
        // On a weak signal the server read can hang for a long time; after a few seconds show what the phone already has
        val docs = withTimeoutOrNull(SERVER_WAIT_MS) { q.get().await().documents }
            ?: q.get(Source.CACHE).await().documents.also { if (it.isEmpty()) throw java.net.SocketTimeoutException() }
        val reports = docs.map { Report.fromDocument(it, isSos) }
        return if (sortClientSide) reports.newestFirst() else reports
    }

    /**
     * An SOS pressed offline is texted and also queued: an admin phone saves the text as an SMS copy that gets handled, and the
     * queued original reaches the server later as a second, pending request. A late SOS that matches an already-handled copy
     * (see [lateSosTwin]) takes its status, so it does not come back as new work, and when the copy is completed later the original is finished too. Each SOS is checked at most every [SETTLE_RECHECK_MS]; this one
     * document only, because the repeats rule would also close the sender's other open requests.
     */
    private fun dueForSettle(key: String): Boolean {
        val now = System.currentTimeMillis()
        var due = false
        settleChecked.compute(key) { _, last -> if (last == null || now - last >= SETTLE_RECHECK_MS) { due = true; now } else last }
        return due
    }

    private fun settleLateSos(list: List<Report>) {
        list.filter { it.source == null && it.hasLocation && !it.userName.isNullOrBlank() &&
                (it.statusOrPending == ReportStatus.PENDING || it.statusOrPending == ReportStatus.IMMEDIATE || it.statusOrPending == ReportStatus.RESPONDING) &&
                dueForSettle(it.key) }
            .forEach { sos ->
                AppScope.launch {
                    try {
                        val copies = db.collection(Report.SOS_COLLECTION)
                            .whereEqualTo("source", SosSource.SMS.raw)   // shortcut: all text copies, matched by first name here; index the first name if they pile up
                            .get().await().documents.map { Report.fromDocument(it, isSos = true) }
                            .filter { SosCode.sameFirstName(it.userName, sos.userName) }
                        val fields = lateSosTwin(sos, copies)?.let { lateSosUpdate(sos, it) } ?: return@launch
                        db.collection(Report.SOS_COLLECTION).document(sos.id).update(fields).await()
                    } catch (e: Exception) {
                        Log.w("LateSos", "Could not settle ${sos.key}: ${e.message}")
                    }
                }
            }
    }

    private companion object {
        /** When each late SOS was last checked by this process, so the many admin listeners do not each query for the same one at every update. */
        val settleChecked = java.util.concurrent.ConcurrentHashMap<String, Long>()
        /** A responding original is looked at again after this long, because its text copy may be completed in the meantime. */
        const val SETTLE_RECHECK_MS = 15_000L
        const val SERVER_WAIT_MS = 6_000L
        const val PAGE = 50L
        const val ACTIVE_PAGE = 20L
    }
}

internal fun List<Report>.newestFirst(): List<Report> = sortedByDescending { it.timestamp }
