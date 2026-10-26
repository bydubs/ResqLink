package com.rescuecircle.ui

import com.rescuecircle.routing.graph.PlaceLabel
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityMainBinding
import com.rescuecircle.databinding.DialogSosConfirmBinding
import com.rescuecircle.map.MapConfig
import com.rescuecircle.model.SosStatus
import com.rescuecircle.receiver.SmsReceiver
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.repository.Subscription
import com.rescuecircle.service.LocationService
import com.rescuecircle.ui.main.MainMap
import com.rescuecircle.ui.main.PermissionFlow
import com.rescuecircle.ui.main.SosStatusReaction
import com.rescuecircle.ui.main.StatusCard
import com.rescuecircle.utils.AssetUtils
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.NotificationHelper
import com.rescuecircle.utils.PrefsManager
import com.rescuecircle.utils.SmsHelper
import com.rescuecircle.utils.SosCode
import com.rescuecircle.utils.SyncMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.util.GeoPoint

/**
 * The user's home screen: the status card, the SOS / report / hotlines buttons and the map. What
 * the status card says is [StatusCard]'s decision, the map drawing is [MainMap], and the
 * permission requests are [PermissionFlow]; this class wires them to the screen and the location
 * service.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var b:       ActivityMainBinding
    private lateinit var prefs:   PrefsManager
    private lateinit var homeMap: MainMap
    private lateinit var permissions: PermissionFlow

    private val repository: ReportRepository by lazy { FirestoreReportRepository() }
    private var sosStatusSubscription: Subscription? = null
    private lateinit var gpsReceiver: BroadcastReceiver

    /** The responder on the way to this user's SOS, if any; takes priority on the status card. */
    private var responder: StatusCard.Responder? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlaceLabel.preload(this)

        Configuration.getInstance().userAgentValue = packageName

        b     = ActivityMainBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        if (FirebaseRepository.currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java)); finish(); return
        }

        homeMap = MainMap(b.mapView, b.mainScrollView, this) { prefs.getDisplayName() }
        permissions = PermissionFlow(this) { startLocationService() }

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
        permissions.start()
        handleNavigationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        b.mapView.onResume()
        startSosStatusListener()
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
        // The bundled pack was copied just before this; use the shared map setup (see MapConfig)
        MapConfig.apply(this, copyBundledPack = false)
        val last = prefs.getLastLocation()
        homeMap.setup(last?.latitude, last?.longitude)
        if (last != null) showCurrentPlace(last.latitude, last.longitude, null)
    }

    /** The line under the map: where you are now, as street and city (coordinates outside the mapped area). */
    private fun showCurrentPlace(lat: Double, lon: Double, accuracyM: Float?) {
        val place = PlaceLabel.ofBundledOrCoordinates(lat, lon, decimals = 5)
        b.tvCurrentAddress.text = if (accuracyM != null && accuracyM > 0f) "$place · ±${accuracyM.toInt()} m" else place
    }

    // ── Listen to user's own SOS status in Firestore ─────────────────────────
    private fun startSosStatusListener() {
        sosStatusSubscription?.cancel()
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        sosStatusSubscription = repository.observeUserSos(uid, onError = { e ->
            android.util.Log.w("MainActivity", "SOS status listener failed: ${e.message}")
            showTopMessage("⚠️ Can't check your SOS status right now (${e.message?.take(80)})", long = true)
        }) { requests ->
            android.util.Log.i("MainActivity", "SOS status: ${requests.size} request(s), statuses=${requests.map { it.status?.raw }}")
            responder = null
            when (val action = SosStatusReaction.of(SosStatus.from(requests, System.currentTimeMillis()), SyncMonitor.status(this).hasPendingSos)) {
                is SosStatusReaction.Action.ShowResponder -> responder = action.responder
                SosStatusReaction.Action.EmergencyOn -> prefs.setEmergencyMode(true)
                SosStatusReaction.Action.AllClear -> {
                    prefs.setEmergencyMode(false)
                    homeMap.clearSos()
                }
                SosStatusReaction.Action.KeepPending -> {}
            }
            renderStatusCard()
        }
    }

    /** Draws the status card from the current responder, upload state and emergency mode. */
    private fun renderStatusCard() {
        val card = StatusCard.from(SyncMonitor.status(this), prefs.isEmergencyMode(), responder)
        b.statusCard.setCardBackgroundColor(card.colorArgb)
        b.tvStatusValue.text = card.headline
        b.imgStatusIcon.setImageResource(when (card.icon) {
            StatusCard.Icon.ALERT -> android.R.drawable.ic_dialog_alert
            StatusCard.Icon.CHECK -> R.drawable.ic_check_circle
            StatusCard.Icon.DIRECTIONS -> android.R.drawable.ic_menu_directions
        })
        b.tvStatusLastUpdated.text = card.subtitle
    }

    // ── Sync state: redraw now, and once a second while something is waiting (retry countdown) ──
    private val syncHandler = Handler(Looper.getMainLooper())
    private val syncTicker = object : Runnable {
        override fun run() {
            if (SyncMonitor.status(this@MainActivity).hasPending) {
                renderStatusCard()
                syncHandler.postDelayed(this, 1_000L)
            }
        }
    }

    /** The queue or its upload state changed (or the screen came back). */
    private fun refreshSyncState() {
        renderStatusCard()
        syncHandler.removeCallbacks(syncTicker)
        if (SyncMonitor.status(this).hasPending) syncHandler.postDelayed(syncTicker, 1_000L)
    }

    private fun setupSosButton() {
        b.cardSos.setOnClickListener { showSosDialog() }
        b.btnShareSos.setOnClickListener { shareSos() }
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

    /**
     * Opens the share sheet with the SOS text and its paste-in code, for a contact or admin reachable
     * by any app. The code carries the last known position and its own time, not the time of sharing.
     */
    private fun shareSos() {
        val last = prefs.getLastLocation()
        if (last == null) { Toast.makeText(this, "No location yet. Wait for a GPS fix.", Toast.LENGTH_LONG).show(); return }
        val name = prefs.getDisplayName()
        val at = last.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()
        val text = SmsHelper.buildSosMessage(name, last.latitude, last.longitude) +
            " " + SosCode.encode(name, last.latitude, last.longitude, at)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, "Share SOS"))
    }

    private fun sendSos() {
        val svcIntent = Intent(this, LocationService::class.java).apply {
            putExtra("trigger_sos_button", true)
        }
        startService(svcIntent)

        showTopMessage("🚨 Manual SOS Activated! Sending messages...", long = true)

        val last = prefs.getLastLocation()
        if (last != null) {
            homeMap.showSos(last.latitude, last.longitude)
            // Scroll so the map section is visible
            b.mainScrollView.post { b.mainScrollView.smoothScrollTo(0, b.cardLiveLocation.top) }
        }

        // Reflect SOS state instantly on the status card
        renderStatusCard()
    }

    private fun setupGpsReceiver() {
        gpsReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    LocationService.ACTION_LOCATION_UPDATE -> {
                        val accuracy = intent.getFloatExtra("accuracy", 0f)
                        val source = intent.getStringExtra("source") ?: ""
                        android.util.Log.d("MainActivity", "📍 $source (±${accuracy.toInt()}m)")
                        val lat = intent.getDoubleExtra("latitude", 0.0)
                        val lon = intent.getDoubleExtra("longitude", 0.0)
                        homeMap.onPosition(lat, lon, accuracy, source)
                        showCurrentPlace(lat, lon, accuracy)
                    }
                    LocationService.ACTION_SYNC_CHANGED -> refreshSyncState()
                    SmsReceiver.ACTION_SMS_RESCUE -> {
                        val lat  = intent.getDoubleExtra("latitude",  0.0)
                        val lon  = intent.getDoubleExtra("longitude", 0.0)
                        val name = intent.getStringExtra("name") ?: "Member"
                        homeMap.focusOn(lat, lon)
                        showTopMessage("📍 SOS from $name", long = true)
                    }
                }
            }
        }
        IntentFilter().apply {
            addAction(LocationService.ACTION_LOCATION_UPDATE)
            addAction(LocationService.ACTION_SYNC_CHANGED)
            addAction(SmsReceiver.ACTION_SMS_RESCUE)
        }.also {
            // All actions are sent only by this app (setPackage), so don't export
            ContextCompat.registerReceiver(this, gpsReceiver, it, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    private fun startLocationService() {
        val svc = Intent(this, LocationService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc)
        else startService(svc)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        permissions.onResult(code, r)
    }

    private fun handleNavigationIntent(intent: Intent?) {
        val lat = intent?.getDoubleExtra("focus_lat", 0.0) ?: return
        val lon = intent.getDoubleExtra("focus_lon", 0.0)
        if (lat != 0.0) homeMap.focusOn(lat, lon)
    }
}
