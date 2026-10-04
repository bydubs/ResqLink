package com.rescuecircle.ui

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.os.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityMainBinding
import com.rescuecircle.databinding.DialogSosConfirmBinding
import com.rescuecircle.model.SosStatus
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.receiver.SmsReceiver
import com.rescuecircle.service.LocationService
import com.rescuecircle.utils.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PERM_CODE            = 200
        private const val PERM_BACKGROUND_CODE = 201
    }

    private lateinit var b:       ActivityMainBinding
    private lateinit var prefs:   PrefsManager

    private var myMarker:  Marker? = null
    private var sosMarker: Marker? = null

    // The SOS pin stays fixed where it was pressed — it does not follow the live position.
    // Movement afterward is recorded as a breadcrumb trail instead, so responders can see
    // where the user has been without the pin itself jumping around.
    private val sosTrackPoints = mutableListOf<GeoPoint>()
    private var sosTrackLine: Polyline? = null
    private val SOS_TRACK_MIN_MOVE_M = 10.0

    /** Places the SOS pin at the exact point SOS was pressed. Called once, at press time. */
    private fun showSosOnMap(lat: Double, lon: Double) {
        val pt = GeoPoint(lat, lon)

        // Fresh SOS — clear any leftover trail from a previous one.
        sosTrackLine?.let { b.mapView.overlays.remove(it) }
        sosTrackLine = null
        sosTrackPoints.clear()
        sosTrackPoints.add(pt)

        if (sosMarker == null) {
            sosMarker = Marker(b.mapView).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                b.mapView.overlays.add(this)
            }
        }
        sosMarker!!.position = pt
        sosMarker!!.title    = "🚨 SOS Sent — ${prefs.getDisplayName()}"
        sosMarker!!.icon     = androidx.core.content.ContextCompat.getDrawable(
            this, android.R.drawable.ic_dialog_alert)

        // Zoom map to SOS location
        b.mapView.controller.animateTo(pt)
        b.mapView.controller.setZoom(17.0)
        b.mapView.invalidate()

        // Scroll so the map section is visible
        b.mainScrollView.post {
            b.mainScrollView.smoothScrollTo(0, b.cardLiveLocation.top)
        }
    }

    /** Appends a breadcrumb point for the trail left since SOS was pressed (min-move filtered). */
    private fun addSosTrackPoint(lat: Double, lon: Double) {
        val last = sosTrackPoints.lastOrNull() ?: return
        val d = FloatArray(1)
        Location.distanceBetween(last.latitude, last.longitude, lat, lon, d)
        if (d[0] < SOS_TRACK_MIN_MOVE_M) return

        sosTrackPoints.add(GeoPoint(lat, lon))

        sosTrackLine?.let { b.mapView.overlays.remove(it) }
        sosTrackLine = Polyline(b.mapView).apply {
            setPoints(sosTrackPoints)
            outlinePaint.color       = Color.parseColor("#FFAB00")
            outlinePaint.strokeWidth = 6f
            outlinePaint.pathEffect  = android.graphics.DashPathEffect(floatArrayOf(12f, 10f), 0f)
        }
        // Under the SOS pin/marker overlays so the pin stays on top.
        b.mapView.overlays.add(0, sosTrackLine!!)
        b.mapView.invalidate()
    }

    /** Clears the fixed SOS pin and its breadcrumb trail once the emergency is resolved. */
    private fun clearSosTrack() {
        sosMarker?.let { b.mapView.overlays.remove(it) }
        sosMarker = null
        sosTrackLine?.let { b.mapView.overlays.remove(it) }
        sosTrackLine = null
        sosTrackPoints.clear()
        b.mapView.invalidate()
    }
    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var sosStatusSubscription: Subscription? = null

    private lateinit var gpsReceiver: BroadcastReceiver
    private var rotationOverlay: RotationGestureOverlay? = null


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().userAgentValue = packageName

        b     = ActivityMainBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        if (FirebaseRepository.currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java)); finish(); return
        }

        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                AssetUtils.copyMapAssetsToInternal(this@MainActivity)
            }
            setupMap()
        }

        NotificationHelper.createChannels(this)

        setupSosButton()
        setupReportButton()
        setupHotlinesButton()
        setupBottomNav()
        setupGpsReceiver()
        checkPermissions()
        handleNavigationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        b.mapView.onResume()
        startSosStatusListener()
        updateStatusCard()
        refreshSyncState()
    }

    override fun onPause() {
        super.onPause()
        b.mapView.onPause()
        syncHandler.removeCallbacks(syncTicker)
    }

    override fun onDestroy() {
        super.onDestroy()
        b.mapView.onDetach()
        sosStatusSubscription?.cancel()
        try { unregisterReceiver(gpsReceiver) } catch (_: Exception) {}
    }

    private fun setupBottomNav() {
        b.bottomNavigation.selectedItemId = R.id.nav_home
        b.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home     -> true
                R.id.nav_settings -> { startActivity(Intent(this, SettingsActivity::class.java)); true }
                R.id.nav_profile  -> { startActivity(Intent(this, ProfileActivity::class.java)); true }
                else -> false
            }
        }
    }

    private fun setupMap() {
        val tileDir = File(getExternalFilesDir(null), "osm_tiles")
        if (tileDir.exists()) {
            Configuration.getInstance().osmdroidTileCache = tileDir
            Configuration.getInstance().osmdroidBasePath = tileDir
        }

        val offlineSource = XYTileSource(
            "OpenStreetMap Public Transport", 
            0, 18, 256, ".png", 
            arrayOf("https://tile.openstreetmap.org/")
        )

        b.mapView.apply {
            setTileSource(offlineSource)
            setMultiTouchControls(true)
            setBuiltInZoomControls(false)
            controller.setZoom(15.0)

            rotationOverlay = RotationGestureOverlay(this)
            rotationOverlay?.isEnabled = true
            overlays.add(rotationOverlay)

            // Fix snappy/stolen touch — disallow ScrollView from intercepting map gestures
            setOnTouchListener { v, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN,
                    android.view.MotionEvent.ACTION_MOVE ->
                        b.mainScrollView.requestDisallowInterceptTouchEvent(true)
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL ->
                        b.mainScrollView.requestDisallowInterceptTouchEvent(false)
                }
                v.onTouchEvent(event)
            }
        }

        val last   = prefs.getLastLocation()
        val center = if (last != null) GeoPoint(last.latitude, last.longitude)
                     else GeoPoint(14.5995, 120.9842)
        b.mapView.controller.setCenter(center)
        last?.let { addOrUpdateMyMarker(it.latitude, it.longitude) }
    }

    private fun addOrUpdateMyMarker(lat: Double, lon: Double) {
        val pt = GeoPoint(lat, lon)
        if (myMarker == null) {
            myMarker = Marker(b.mapView).apply {
                title = "You — ${prefs.getDisplayName()}"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                b.mapView.overlays.add(this)
            }
        }
        myMarker!!.position = pt
        b.mapView.invalidate()
    }

    // ── Listen to user's own SOS status in Firestore ─────────────────────────
    private fun startSosStatusListener() {
        sosStatusSubscription?.cancel()
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        sosStatusSubscription = repository.observeUserSos(uid, onError = {}) { requests ->
            responderShown = false
            when (val status = SosStatus.from(requests)) {
                is SosStatus.Responding -> {
                    val locText = if (status.hasPosition)
                        "${"%.4f".format(status.responderLat)}, ${"%.4f".format(status.responderLon)}" else ""
                    showResponderStatus(status.responderName, locText)
                }
                SosStatus.Pending -> {
                    prefs.setEmergencyMode(true)
                    updateStatusCard()
                }
                SosStatus.AllClear -> {
                    // An SOS still in the offline queue isn't on the server yet, so the server
                    // saying "no open requests" must not flip the card back to All Clear
                    if (SyncMonitor.status(this).hasPendingSos) {
                        updateStatusCard()
                    } else {
                        prefs.setEmergencyMode(false)
                        updateStatusCard()
                        clearSosTrack()
                    }
                }
            }
        }
    }

    /** True while the card shows a responder on the way, which takes priority over sync messages. */
    private var responderShown = false

    private fun showResponderStatus(responderName: String, location: String) {
        responderShown = true
        b.statusCard.setCardBackgroundColor(0xFF1976D2.toInt())   // blue
        b.tvStatusValue.text = "Incoming Responder"
        b.imgStatusIcon.setImageResource(android.R.drawable.ic_menu_directions)
        val sub = if (location.isNotBlank()) "$responderName · $location" else responderName
        b.tvStatusLastUpdated.text = sub
    }

    private fun updateStatusCard() {
        val sync = SyncMonitor.status(this)
        if (sync.hasPendingSos) {
            // Not on the server yet: say so, rather than showing the same card as a delivered SOS
            b.statusCard.setCardBackgroundColor(0xFFE65100.toInt())   // amber
            b.tvStatusValue.text = sync.sosHeadline()
            b.imgStatusIcon.setImageResource(android.R.drawable.ic_dialog_alert)
            b.tvStatusLastUpdated.text = sync.detail()
            return
        }
        val inEmergency = prefs.isEmergencyMode()
        if (inEmergency) {
            b.statusCard.setCardBackgroundColor(0xFFB71C1C.toInt())   // deep red
            b.tvStatusValue.text = "SOS Active"
            b.imgStatusIcon.setImageResource(android.R.drawable.ic_dialog_alert)
            b.tvStatusLastUpdated.text = "Emergency mode is ON — stay safe"
        } else {
            b.statusCard.setCardBackgroundColor(0xFF1B5E20.toInt())   // deep green
            b.tvStatusValue.text = "All Clear"
            b.imgStatusIcon.setImageResource(R.drawable.ic_check_circle)
            // Reports waiting to send don't change the SOS state, but must not go unmentioned
            b.tvStatusLastUpdated.text =
                if (sync.hasPending) sync.detail() else "Last updated: just now"
        }
    }

    // ── Sync state: redraw now, and once a second while something is waiting (retry countdown) ──
    private val syncHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val syncTicker = object : Runnable {
        override fun run() {
            if (SyncMonitor.status(this@MainActivity).hasPending) {
                if (!responderShown) updateStatusCard()
                syncHandler.postDelayed(this, 1_000L)
            }
        }
    }

    /** The queue or its upload state changed (or the screen came back). */
    private fun refreshSyncState() {
        if (!responderShown) updateStatusCard()
        syncHandler.removeCallbacks(syncTicker)
        if (SyncMonitor.status(this).hasPending) syncHandler.postDelayed(syncTicker, 1_000L)
    }

    private fun setupSosButton() {
        b.cardSos.setOnClickListener { showSosDialog() }
    }

    private fun setupReportButton() {
        b.cardReport.setOnClickListener {
            startActivity(Intent(this, ReportIncidentActivity::class.java))
        }
    }

    private fun setupHotlinesButton() {
        b.cardHotlines.setOnClickListener {
            startActivity(Intent(this, HotlinesActivity::class.java))
        }
    }

    private fun showSosDialog() {
        val dialogView = DialogSosConfirmBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this, R.style.SosDialogTheme)
            .setView(dialogView.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.white)
        dialogView.btnCancelSOS.setOnClickListener  { dialog.dismiss() }
        dialogView.btnConfirmSOS.setOnClickListener {
            dialog.dismiss()
            sendSos()
        }
        dialog.show()
    }

    private fun sendSos() {
        val svcIntent = Intent(this, LocationService::class.java).apply {
            putExtra("trigger_sos_button", true)
        }
        startService(svcIntent)

        Toast.makeText(this, "🚨 Manual SOS Activated! Sending messages...", Toast.LENGTH_LONG).show()

        val last = prefs.getLastLocation()
        if (last != null) showSosOnMap(last.latitude, last.longitude)

        // Reflect SOS state instantly on the status card
        updateStatusCard()
    }


    private fun setupGpsReceiver() {
        gpsReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    LocationService.ACTION_LOCATION_UPDATE -> {
                        val lat = intent.getDoubleExtra("latitude",  0.0)
                        val lon = intent.getDoubleExtra("longitude", 0.0)
                        val accuracy = intent.getFloatExtra("accuracy", 0f)
                        val source = intent.getStringExtra("source") ?: ""

                        android.util.Log.d("MainActivity", "📍 $source (±${accuracy.toInt()}m)")

                        // Update marker position
                        addOrUpdateMyMarker(lat, lon)

                        // SOS pin stays put where it was pressed — don't follow the live
                        // position. Record movement since then as a breadcrumb trail instead.
                        if (sosMarker != null) {
                            addSosTrackPoint(lat, lon)
                        }

                        // Set marker appearance based on source type
                        myMarker?.apply {
                            when (source) {
                                "GPS+Network" -> {
                                    alpha = 1.0f  // Full opacity - BEST mode
                                    title = "You ⭐ GPS+Network (±${accuracy.toInt()}m) — ${prefs.getDisplayName()}"
                                }
                                "GPS-Offline" -> {
                                    alpha = 0.95f  // Very high opacity - GPS offline
                                    title = "You 🛰️ GPS Offline (±${accuracy.toInt()}m) — ${prefs.getDisplayName()}"
                                }
                                "Network" -> {
                                    alpha = 0.8f  // Wi-Fi / cell towers — GPS is off
                                    title = "You 📶 Network (±${accuracy.toInt()}m) — ${prefs.getDisplayName()}"
                                }
                                else -> {
                                    alpha = 0.6f
                                    title = "You (±${accuracy.toInt()}m) — ${prefs.getDisplayName()}"
                                }
                            }
                        }

                        b.mapView.invalidate()
                    }
                    LocationService.ACTION_SYNC_CHANGED -> refreshSyncState()
                    SmsReceiver.ACTION_SMS_RESCUE -> {
                        val lat  = intent.getDoubleExtra("latitude",  0.0)
                        val lon  = intent.getDoubleExtra("longitude", 0.0)
                        val name = intent.getStringExtra("name") ?: "Member"
                        b.mapView.controller.animateTo(GeoPoint(lat, lon))
                        Toast.makeText(this@MainActivity,
                            "📍 SOS from $name", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        IntentFilter().apply {
            addAction(LocationService.ACTION_LOCATION_UPDATE)
            addAction(LocationService.ACTION_SYNC_CHANGED)
            addAction(SmsReceiver.ACTION_SMS_RESCUE)
        }.also {
            // Both actions are sent only by this app (setPackage), so don't export
            ContextCompat.registerReceiver(this, gpsReceiver, it, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    private fun startLocationService() {
        val svc = Intent(this, LocationService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc)
        else startService(svc)
    }

    private fun checkPermissions() {
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERM_CODE)
        } else {
            // Fine location already granted — ask for background location if not yet granted
            requestBackgroundLocationIfNeeded()
            startLocationService()
        }
    }

    /** On Android 10+ request background location AFTER fine location is granted. */
    private fun requestBackgroundLocationIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bgPerm = Manifest.permission.ACCESS_BACKGROUND_LOCATION
            if (ContextCompat.checkSelfPermission(this, bgPerm) != PackageManager.PERMISSION_GRANTED) {
                // Show rationale before requesting
                AlertDialog.Builder(this)
                    .setTitle("Background Location")
                    .setMessage(
                        "RescueCircle needs background location so it can track your position " +
                        "and send SOS alerts even when the screen is off.\n\n" +
                        "Please select \"Allow all the time\" on the next screen."
                    )
                    .setPositiveButton("OK") { _, _ ->
                        ActivityCompat.requestPermissions(
                            this,
                            arrayOf(bgPerm),
                            PERM_BACKGROUND_CODE
                        )
                    }
                    .setNegativeButton("Skip", null)
                    .show()
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        when (code) {
            PERM_CODE -> {
                // Ask the system, not the results array: the request only lists permissions that
                // were still missing, so location already being granted would look "denied" here.
                val locationGranted = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

                if (locationGranted) {
                    requestBackgroundLocationIfNeeded()
                    startLocationService()
                } else {
                    // Location denied — show a dialog explaining why it's needed
                    AlertDialog.Builder(this)
                        .setTitle("Location Permission Required")
                        .setMessage(
                            "RescueCircle needs location access to show your position on the map " +
                            "and send your coordinates during an SOS emergency.\n\n" +
                            "Please grant location permission in App Settings to use this app."
                        )
                        .setPositiveButton("Open Settings") { _, _ ->
                            startActivity(
                                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = android.net.Uri.fromParts("package", packageName, null)
                                }
                            )
                        }
                        .setNegativeButton("Dismiss", null)
                        .show()
                }
            }
            PERM_BACKGROUND_CODE -> {
                // Background location granted/denied — service already running, just log
                val granted = r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED
                android.util.Log.d("MainActivity", "Background location granted: $granted")
            }
        }
    }

    private fun handleNavigationIntent(intent: Intent?) {
        val lat = intent?.getDoubleExtra("focus_lat", 0.0) ?: return
        val lon = intent.getDoubleExtra("focus_lon", 0.0)
        if (lat != 0.0) b.mapView.controller.animateTo(GeoPoint(lat, lon))
    }
}
