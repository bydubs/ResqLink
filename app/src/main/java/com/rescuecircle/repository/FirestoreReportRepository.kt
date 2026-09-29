package com.rescuecircle.repository

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.Report
import com.rescuecircle.model.ReportFilter
import com.rescuecircle.model.ReportStatus
import kotlinx.coroutines.tasks.await

/**
 * Firestore-backed [ReportRepository]. Mirrors the queries the Reports screen used to run
 * inline: only "all" orders server-side; the others filter with `whereEqualTo` and sort on the
 * client, which avoids needing composite indexes.
 */
class FirestoreReportRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) : ReportRepository {

    override suspend fun getReports(filter: ReportFilter): List<Report> = when (filter) {
        ReportFilter.SOS -> fetch(Report.SOS_COLLECTION, isSos = true) { it.limit(PAGE) }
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

    override suspend fun getLocationTrack(userId: String, sinceTimestamp: Long): List<Pair<Double, Double>> =
        db.collection("location_history").document(userId).collection("points")
            .whereGreaterThanOrEqualTo("timestamp", sinceTimestamp)
            .orderBy("timestamp")
            .get().await().documents.mapNotNull { d ->
                val lat = d.getDouble("latitude")
                val lon = d.getDouble("longitude")
                if (lat != null && lon != null) lat to lon else null
            }

    override suspend fun markCompleted(report: Report) {
        db.collection(report.collection).document(report.id)
            .update("status", ReportStatus.COMPLETED.raw).await()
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
        val reports = query(db.collection(collection)).get().await().documents
            .map { Report.fromDocument(it, isSos) }
        return if (sortClientSide) reports.newestFirst() else reports
    }

    private companion object {
        const val PAGE = 50L
        const val ACTIVE_PAGE = 20L
    }
}

internal fun List<Report>.newestFirst(): List<Report> = sortedByDescending { it.timestamp }
