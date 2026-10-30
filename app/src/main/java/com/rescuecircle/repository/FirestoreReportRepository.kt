package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.FieldValue
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.LiveLocation
import com.rescuecircle.model.RelayedSos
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
                onChange((snap?.documents ?: emptyList()).map { Report.fromDocument(it, isSos = true) }.newestFirst())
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
                onChange((snap?.documents ?: emptyList()).map { Report.fromDocument(it, isSos = true) }.newestFirst())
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
    ) {
        db.collection(report.collection).document(report.id).update(mapOf(
            "status"        to ReportStatus.RESPONDING.raw,
            "responderName" to responderName,
            "responderLat"  to responderLat,
            "responderLon"  to responderLon
        )).await()
    }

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

    override suspend fun setVerification(report: Report, verification: Verification, note: String?, adminUid: String) {
        db.collection(report.collection).document(report.id).update(mapOf(
            "verification"     to verification.raw,
            "verificationNote" to (note?.trim()?.takeIf { it.isNotEmpty() } ?: FieldValue.delete()),
            "verifiedBy"       to adminUid,
            "verifiedAt"       to System.currentTimeMillis()
        )).await()
    }

    override suspend fun assignTo(report: Report, adminUid: String?, adminName: String?) {
        db.collection(report.collection).document(report.id).update(mapOf(
            "assignedTo" to (adminUid ?: FieldValue.delete()), "assignedName" to (adminName ?: FieldValue.delete()))).await()
    }

    override suspend fun sendTo(report: Report, barangays: List<String>) {
        db.collection(report.collection).document(report.id).update("sentTo", barangays).await()
    }

    override suspend fun setLabel(report: Report, label: String?) {
        db.collection(report.collection).document(report.id).update("label", label ?: FieldValue.delete()).await()
    }

    override suspend fun setBarangay(report: Report, barangay: String?) {
        db.collection(report.collection).document(report.id)
            .update("barangay", barangay ?: FieldValue.delete()).await()
    }

    override suspend fun getUserPhone(userId: String): String? =
        db.collection("users").document(userId).get().await()
            .let { it.getString("phone") ?: it.getString("contact") }
            ?.takeIf { it.isNotBlank() }

    override suspend fun markCompleted(report: Report) {
        // Repeats of one request (same sender and same reason, or same type and description for a report) are one
        // emergency: closing it closes the others too. The report may be only an id (Navigation), so it is read here.
        val doc = db.collection(report.collection).document(report.id).get().await()
        val uid = doc.getString("userId")
        if (uid != null) {
            fun same(d: com.google.firebase.firestore.DocumentSnapshot) =
                if (report.isSos) d.getString("reason") == doc.getString("reason")
                else d.getString("type") == doc.getString("type") && d.getString("description") == doc.getString("description")
            db.collection(report.collection).whereEqualTo("userId", uid).get().await().documents
                .filter { it.id != report.id && it.getString("status") != ReportStatus.COMPLETED.raw && same(it) }
                .forEach { complete(it.reference) }
        }
        complete(db.collection(report.collection).document(report.id))
    }

    private suspend fun complete(ref: com.google.firebase.firestore.DocumentReference) {
        ref.update(mapOf(
            "status"        to ReportStatus.COMPLETED.raw,
            "responderName" to FieldValue.delete(),
            "responderLat"  to FieldValue.delete(),
            "responderLon"  to FieldValue.delete()
        )).await()
    }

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

    private companion object {
        const val SERVER_WAIT_MS = 6_000L
        const val PAGE = 50L
        const val ACTIVE_PAGE = 20L
    }
}

internal fun List<Report>.newestFirst(): List<Report> = sortedByDescending { it.timestamp }
