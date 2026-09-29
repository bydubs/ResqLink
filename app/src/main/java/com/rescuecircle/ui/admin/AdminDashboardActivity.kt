package com.rescuecircle.ui.admin

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminDashboardBinding
import com.rescuecircle.model.IncidentType
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.Calendar

class AdminDashboardActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminDashboardBinding
    private val db = FirebaseFirestore.getInstance()
    private var sosListener: ListenerRegistration? = null
    private var dashboardJob: Job? = null

    // The SOS pin (fixed at press point) and the breadcrumb trail the sender has left since,
    // keyed by sos_requests doc id so multiple active SOS signals can show at once.
    private val sosSignalMarkers = mutableMapOf<String, Marker>()
    private val sosSignalTracks  = mutableMapOf<String, Polyline>()
    // Guards against a slow, in-flight track fetch from a previous reload landing after a
    // newer reload already cleared/redrew the map — without this, a stale line for a resolved
    // or superseded SOS could get added and never cleaned up.
    private val sosTrackRequestSeq = mutableMapOf<String, Int>()

    // Row view triplets: (userId TextView, address TextView, dept badge, time badge, row root)
    private data class RowViews(
        val userId: TextView,
        val address: TextView,
        val dept: TextView,
        val time: TextView,
        val root: View
    )

    private data class PlaceholderIncident(
        val type: String,
        val address: String,
        val lat: Double,
        val lon: Double,
        val dept: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        b = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(b.root)

        setupGreeting()
        setupMap()
        loadDashboardData()
        startSosListener()

        b.tvSeeAll.setOnClickListener {
            startActivity(Intent(this, AdminReportsActivity::class.java))
        }
        b.tvExpandMap.setOnClickListener {
            startActivity(Intent(this, AdminTrackingActivity::class.java))
        }

        setupBottomNav()
    }

    override fun onResume() {
        super.onResume()
        b.adminMapView.onResume()
        loadDashboardData()
    }

    override fun onPause() { super.onPause(); b.adminMapView.onPause() }

    override fun onDestroy() {
        super.onDestroy()
        sosListener?.remove()
    }

    private fun startSosListener() {
        sosListener?.remove()
        sosListener = db.collection("sos_requests")
            .whereEqualTo("status", ReportStatus.PENDING.raw)
            .addSnapshotListener { snap, err ->
                if (err != null) { Log.e("AdminDashboard", "SOS listener error: ${err.message}"); return@addSnapshotListener }
                val docs = (snap?.documents ?: emptyList())
                    .sortedByDescending { it.getLong("timestamp") ?: 0L }

                // ── Keep the Immediate counter card in sync in real-time ──────────
                b.tvSosCount.text      = docs.size.toString()
                b.tvImmediateCount.text = docs.size.toString()

                // Reload full dashboard so row list + all counters refresh
                loadDashboardData()

                if (docs.isEmpty()) {
                    b.sosListContainer.visibility = View.GONE
                    b.tvNoSos.visibility = View.VISIBLE
                } else {
                    b.tvNoSos.visibility = View.GONE
                    b.sosListContainer.visibility = View.VISIBLE
                    b.sosListContainer.removeAllViews()

                    docs.take(5).forEach { doc ->
                        val userName  = doc.getString("userName") ?: "Unknown"
                        val reason    = doc.getString("reason")   ?: "SOS"
                        val lat       = doc.getDouble("latitude")
                        val lon       = doc.getDouble("longitude")
                        val ts        = doc.getLong("timestamp") ?: 0L
                        val ago       = System.currentTimeMillis() - ts
                        val timeText  = when {
                            ago < 60_000   -> "${ago / 1000}s ago"
                            ago < 3600_000 -> "${ago / 60_000}m ago"
                            else           -> "${ago / 3600_000}h ago"
                        }

                        // Build a row for each SOS
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, 12, 0, 12)
                        }

                        val infoLayout = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }

                        val tvName = TextView(this).apply {
                            text = " $userName"
                            textSize = 14f
                            setTextColor(Color.parseColor("#FF3B30"))
                            setTypeface(null, android.graphics.Typeface.BOLD)
                        }
                        val tvReason = TextView(this).apply {
                            text = reason
                            textSize = 12f
                            setTextColor(Color.WHITE)
                        }
                        val tvCoords = TextView(this).apply {
                            text = if (lat != null && lon != null) " ${"%.4f".format(lat)}, ${"%.4f".format(lon)}" else " Location unavailable"
                            textSize = 11f
                            setTextColor(Color.LTGRAY)
                        }

                        infoLayout.addView(tvName)
                        infoLayout.addView(tvReason)
                        infoLayout.addView(tvCoords)

                        val tvTime = TextView(this).apply {
                            text = timeText
                            textSize = 11f
                            setTextColor(Color.LTGRAY)
                            gravity = android.view.Gravity.END
                        }

                        row.addView(infoLayout)
                        row.addView(tvTime)

                        // Tap row → zoom map to SOS location + mark it + open tracking
                        if (lat != null && lon != null) {
                            row.setOnClickListener {
                                b.adminMapView.controller.animateTo(GeoPoint(lat, lon))
                                b.adminMapView.controller.setZoom(16.0)
                                addDotToMap(lat, lon, " SOS: $userName", docId = doc.id, isSos = true,
                                    userId = doc.getString("userId") ?: "", sinceTimestamp = ts)
                                b.adminMapView.invalidate()
                                // Open tracking for this SOS
                                startActivity(
                                    Intent(this, AdminTrackingActivity::class.java)
                                        .putExtra("report_id", doc.id)
                                        .putExtra("sos_lat",   lat)
                                        .putExtra("sos_lon",   lon)
                                        .putExtra("sos_name",  userName)
                                )
                            }
                        }

                        // Dismiss button
                        val btnDismiss = TextView(this).apply {
                            text = "✓"
                            textSize = 16f
                            setTextColor(Color.parseColor("#30D158"))
                            setPadding(16, 0, 0, 0)
                            setOnClickListener {
                                db.collection("sos_requests").document(doc.id)
                                    .update("status", ReportStatus.COMPLETED.raw)
                                    .addOnFailureListener { e -> Log.e("AdminDashboard", "Dismiss SOS error: ${e.message}") }
                            }
                        }
                        row.addView(btnDismiss)

                        // Divider
                        val divider = View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).also {
                                it.topMargin = 4
                            }
                            setBackgroundColor(Color.parseColor("#33FF3B30"))
                        }

                        b.sosListContainer.addView(row)
                        b.sosListContainer.addView(divider)
                    }
                }
            }
    }

    private fun setupGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when {
            hour < 12 -> "Good morning"
            hour < 18 -> "Good afternoon"
            else      -> "Good evening"
        }
        val name = FirebaseRepository.currentUser?.displayName
            ?: FirebaseRepository.currentUser?.email?.substringBefore("@")
            ?: "Admin"
        b.tvAdminGreeting.text = "$greeting, $name"

        val dept = getSharedPreferences("admin_prefs", MODE_PRIVATE).getString("department", "—")
        b.tvDeptBadge.text = dept
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMap() {
        b.adminMapView.setTileSource(TileSourceFactory.MAPNIK)
        b.adminMapView.setMultiTouchControls(true)
        b.adminMapView.controller.setZoom(13.0)
        b.adminMapView.controller.setCenter(GeoPoint(14.5580, 121.0650)) // Center near Taguig placeholders

        b.adminMapView.isTilesScaledToDpi = true
        
        b.adminMapView.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> b.adminScrollView.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP -> {
                    b.adminScrollView.requestDisallowInterceptTouchEvent(false)
                    view.performClick()
                }
            }
            false
        }
    }

    private fun loadDashboardData() {
        dashboardJob?.cancel()
        dashboardJob = lifecycleScope.launch {
            try {
                // ── Fetch both collections in parallel ───────────────────────────
                val reportsSnap = db.collection("reports")
                    .orderBy("timestamp", Query.Direction.DESCENDING)
                    .get().await()

                val sosSnap = db.collection("sos_requests")
                    .orderBy("timestamp", Query.Direction.DESCENDING)
                    .get().await()

                // ── Counters ────────────��────────────────────────────────────────
                // Immediate  = pending SOS requests
                // Responding = SOS or reports currently being responded to
                // Completed  = completed from both collections
                var immediate  = 0
                var responding = 0
                var completed  = 0

                for (doc in sosSnap) {
                    when (ReportStatus.fromRaw(doc.getString("status"))) {
                        ReportStatus.PENDING    -> immediate++
                        ReportStatus.RESPONDING -> responding++
                        ReportStatus.COMPLETED  -> completed++
                        else -> {}
                    }
                }
                for (doc in reportsSnap) {
                    when (ReportStatus.fromRaw(doc.getString("status"))) {
                        ReportStatus.RESPONDING -> responding++
                        ReportStatus.COMPLETED  -> completed++
                        ReportStatus.IMMEDIATE, ReportStatus.PENDING -> immediate++
                        else -> {}
                    }
                }

                b.tvImmediateCount.text  = immediate.toString()
                b.tvRespondingCount.text = responding.toString()
                b.tvCompletedCount.text  = completed.toString()
                b.tvAdminCurrentAddress.text = "${immediate + responding} active incidents"

                // ── "Requesting Help" rows — mix SOS + active reports ────────────
                // SOS pending first, then responding SOS, then active reports
                val activeSos = sosSnap.documents
                    .filter { ReportStatus.fromRaw(it.getString("status")) in listOf(ReportStatus.PENDING, ReportStatus.RESPONDING) }

                val activeReports = reportsSnap.documents
                    .filter { ReportStatus.fromRaw(it.getString("status")).let { s -> s != null && s != ReportStatus.COMPLETED } }

                // Merge: SOS first (more urgent), then reports; take up to 4
                val combined = (activeSos + activeReports).take(4)

                val rowViews = listOf(
                    RowViews(b.tvUserId1, b.tvAddress1, b.tvDept1, b.tvTime1, b.incidentRow1),
                    RowViews(b.tvUserId2, b.tvAddress2, b.tvDept2, b.tvTime2, b.incidentRow2),
                    RowViews(b.tvUserId3, b.tvAddress3, b.tvDept3, b.tvTime3, b.incidentRow3),
                    RowViews(b.tvUserId4, b.tvAddress4, b.tvDept4, b.tvTime4, b.incidentRow4)
                )

                b.adminMapView.overlays.clear()
                // overlays.clear() detached the underlying Marker/Polyline objects — forget
                // them too, so a still-active SOS gets a freshly re-added marker/track below
                // instead of silently reusing one that's no longer on the map.
                sosSignalMarkers.clear()
                sosSignalTracks.clear()

                if (combined.isEmpty()) {
                    rowViews.forEach { it.root.visibility = View.GONE }
                    showPlaceholdersOnMap()
                } else {
                    rowViews.forEachIndexed { i, row ->
                        val doc = combined.getOrNull(i)
                        if (doc != null) {
                            row.root.visibility = View.VISIBLE

                            val isSosDoc = doc.reference.parent.id == "sos_requests"
                            val status   = ReportStatus.fromRaw(doc.getString("status")) ?: ReportStatus.PENDING
                            val userName = doc.getString("userName")?.takeIf { it.isNotBlank() }
                                ?: doc.getString("userId")?.takeLast(9)
                                ?: doc.id.take(9)

                            // Prefix icon:  for SOS,  for active report responding
                            val icon = when {
                                isSosDoc && status == ReportStatus.PENDING    -> ""
                                isSosDoc && status == ReportStatus.RESPONDING -> ""
                                else                               -> ""
                            }
                            row.userId.text  = "$icon $userName"
                            row.address.text = doc.getString("address") ?: "Location unavailable"
                            row.dept.text    = when {
                                isSosDoc -> "SOS"
                                else     -> doc.getString("department") ?: "—"
                            }

                            val ts = doc.getLong("timestamp") ?: 0L
                            val ago = System.currentTimeMillis() - ts
                            row.time.text = when {
                                ago < 60_000   -> "${ago / 1000}s"
                                ago < 3600_000 -> "${ago / 60_000}m"
                                else           -> "${ago / 3600_000}h"
                            }

                            row.root.setOnClickListener {
                                startActivity(
                                    Intent(this@AdminDashboardActivity, AdminTrackingActivity::class.java)
                                        .putExtra("report_id", doc.id)
                                        .putExtra("is_sos", isSosDoc)
                                )
                            }

                            val lat = doc.getDouble("latitude")
                            val lon = doc.getDouble("longitude")
                            if (lat != null && lon != null) {
                                addDotToMap(lat, lon,
                                    title = if (isSosDoc) "SOS: $userName" else IncidentType.displayNameOf(doc.getString("type")),
                                    docId = doc.id, reportIdx = i, isSos = isSosDoc,
                                    userId = doc.getString("userId") ?: "", sinceTimestamp = ts,
                                    type = doc.getString("type") ?: "")
                            }
                        } else {
                            row.root.visibility = View.GONE
                        }
                    }
                }
                b.adminMapView.invalidate()

            } catch (e: Exception) {
                Log.e("AdminDashboard", "Error loading dashboard: ${e.message}")
                showPlaceholdersOnMap()
                b.adminMapView.invalidate()
            }
        }
    }

    private fun showPlaceholdersOnMap() {
        val placeholders = listOf(
            PlaceholderIncident("Fire",    "Aguho St.",  14.5560, 121.0610, "PNP"),
            PlaceholderIncident("Robbery", "Brembo St.", 14.5480, 121.0550, "BFP"),
            PlaceholderIncident("Medical", "Shemele St.",14.5620, 121.0700, "DOH")
        )
        placeholders.forEachIndexed { i, p ->
            addDotToMap(p.lat, p.lon, p.type, docId = "placeholder_$i", isSos = false, type = p.type)
        }
    }

    /**
     * Plain colored-dot signal on the Home map — no routing/navigation here (that's what
     * Tracking is for), just a quick-glance indicator of what's active and where: red for
     * SOS, orange for fire, gray for anything else.
     */
    private fun addDotToMap(
        lat: Double, lon: Double, title: String,
        docId: String = "", reportIdx: Int = -1, isSos: Boolean = false,
        userId: String = "", sinceTimestamp: Long = 0L, type: String = ""
    ) {
        if (docId.isBlank()) return

        val pt = GeoPoint(lat, lon)
        val marker = sosSignalMarkers.getOrPut(docId) {
            Marker(b.adminMapView).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                b.adminMapView.overlays.add(this)
            }
        }
        marker.position = pt
        marker.title = title
        marker.icon = ContextCompat.getDrawable(this, dotDrawableFor(type, isSos))

        // Only an SOS leaves a movement trail worth showing — a fire/crime report is a fixed
        // location, not something to track a live position for.
        if (isSos && userId.isNotBlank()) drawSosTrack(docId, userId, sinceTimestamp)
    }

    private fun dotDrawableFor(type: String, isSos: Boolean): Int = when {
        isSos -> R.drawable.dot_map_red
        IncidentType.fromRaw(type) == IncidentType.FIRE -> R.drawable.dot_map_orange
        else -> R.drawable.dot_map_gray
    }

    /**
     * Draws the breadcrumb trail the SOS sender has left since pressing SOS, from the
     * per-user location_history LocationService already records independent of SOS state —
     * the SOS pin itself stays fixed at the press point and never moves.
     */
    private fun drawSosTrack(docId: String, userId: String, sinceTimestamp: Long) {
        val mySeq = (sosTrackRequestSeq[docId] ?: 0) + 1
        sosTrackRequestSeq[docId] = mySeq

        db.collection("location_history").document(userId).collection("points")
            .whereGreaterThanOrEqualTo("timestamp", sinceTimestamp)
            .orderBy("timestamp")
            .get()
            .addOnSuccessListener { snap ->
                // A newer reload already superseded this fetch, or the SOS is no longer
                // active (resolved / scrolled out) — drawing now would leave an orphaned
                // line with no incident behind it, so skip it.
                if (sosTrackRequestSeq[docId] != mySeq || !sosSignalMarkers.containsKey(docId)) {
                    return@addOnSuccessListener
                }

                val pts = snap.documents.mapNotNull { d ->
                    val lat = d.getDouble("latitude")
                    val lon = d.getDouble("longitude")
                    if (lat != null && lon != null) GeoPoint(lat, lon) else null
                }
                if (pts.size < 2) return@addOnSuccessListener

                sosSignalTracks[docId]?.let { b.adminMapView.overlays.remove(it) }
                val line = Polyline(b.adminMapView).apply {
                    setPoints(pts)
                    outlinePaint.color       = Color.parseColor("#FFAB00")
                    outlinePaint.strokeWidth = 6f
                    outlinePaint.pathEffect  = android.graphics.DashPathEffect(floatArrayOf(12f, 10f), 0f)
                }
                sosSignalTracks[docId] = line
                b.adminMapView.overlays.add(0, line) // under the SOS pin
                b.adminMapView.invalidate()
            }
            .addOnFailureListener { e -> Log.w("AdminDashboard", "SOS track fetch failed: ${e.message}") }
    }

    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_home
        b.adminBottomNav.setOnItemSelectedListener {
            when (it.itemId) {
                R.id.admin_nav_home     -> true
                R.id.admin_nav_reports  -> { startActivity(Intent(this, AdminReportsActivity::class.java)); true }
                R.id.admin_nav_tracking -> { startActivity(Intent(this, AdminTrackingActivity::class.java)); true }
                R.id.admin_nav_settings -> { startActivity(Intent(this, AdminSettingsActivity::class.java)); true }
                else -> false
            }
        }
    }
}