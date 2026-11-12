package com.rescuecircle.ui

import com.rescuecircle.utils.ErrorText
import com.rescuecircle.routing.graph.PlaceLabel
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.android.material.bottomsheet.BottomSheetBehavior
import android.view.ViewGroup
import com.rescuecircle.databinding.ItemCallRowBinding
import com.rescuecircle.ui.admin.ccAgo
import android.content.IntentFilter
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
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
import com.rescuecircle.ui.admin.navigation.Compass
import com.rescuecircle.ui.main.MainMap
import com.rescuecircle.ui.main.PermissionFlow
import com.rescuecircle.ui.main.SosStatusReaction
import com.rescuecircle.ui.main.StatusCard
import com.rescuecircle.utils.AssetUtils
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.NotificationHelper
import com.rescuecircle.utils.PrefsManager
import com.rescuecircle.utils.ResponderText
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

    /** The phone's compass, for the beam on the user's dot; on only while the screen is. */
    private val compass by lazy { Compass(this) { homeMap.setFacing(it) } }
    private var compassOn = false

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

        homeMap = MainMap(b.mapView, b.root, this) { prefs.getDisplayName() }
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
        setupPanelScrollLine()
        setupHeader()
        setupGpsReceiver()
        permissions.start()
        handleNavigationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        b.mapView.onResume()
        startSosStatusListener()
        refreshSyncState()
        refreshGreeting()
        refreshCallRows()
    }

    override fun onPause() {
        super.onPause()
        compass.stop(); compassOn = false; homeMap.setFacing(null)
        b.mapView.onPause()
        syncHandler.removeCallbacks(syncTicker)
    }

    override fun onDestroy() {
        super.onDestroy()
        b.mapView.onDetach()
        sosStatusSubscription?.cancel()
        try { unregisterReceiver(gpsReceiver) } catch (_: Exception) {}
    }

    /** The name in the header: what is saved on the phone now, then what the account says once it is read. */
    private fun refreshGreeting() {
        b.tvHi.text = "Hi, ${prefs.getDisplayName().substringBefore(' ')}"
        lifecycleScope.launch {
            try {
                FirebaseRepository.syncProfileToPrefs(prefs)
                b.tvHi.text = "Hi, ${prefs.getDisplayName().substringBefore(' ')}"
            } catch (e: Exception) { /* offline: the saved name stays */ }
        }
    }

    /** The header: the gear opens Settings, the avatar Profile (they were the bottom tabs). */
    private fun setupHeader() {
        refreshGreeting()
        b.btnGear.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.imgAvatar.setOnClickListener { startActivity(Intent(this, ProfileActivity::class.java)) }
        b.btnMyLocation.setOnClickListener {
            val here = prefs.getLastLocation()
            if (here == null) showTopMessage("Your position isn't known yet")
            else homeMap.recenter(here.latitude, here.longitude)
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

    /** The saved emergency contacts and the common hotlines as one-tap rows. A tap opens the dialer; nothing is called by itself. */
    private fun refreshCallRows() {
        b.llContacts.removeAllViews()
        val contacts = prefs.getAllEmergencyContacts()
        if (contacts.isEmpty()) {
            addCallRow(b.llContacts, getString(R.string.add_emergency_contact), "") {
                startActivity(Intent(this, UserInfoActivity::class.java).putExtra("is_edit_mode", true))
            }
        }
        contacts.forEach { (name, number) -> addCallRow(b.llContacts, name.ifBlank { number }, number) { dial(number) } }
        if (b.llHotlines.childCount == 0) {
            HOTLINES.forEach { (label, number) -> addCallRow(b.llHotlines, getString(label), number) { dial(number) } }
        }
    }

    private fun addCallRow(into: ViewGroup, title: String, number: String, onClick: () -> Unit) {
        val row = ItemCallRowBinding.inflate(layoutInflater, into, false)
        row.tvCallName.text = title
        row.tvCallNumber.text = number
        row.tvCallNumber.visibility = if (number.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        row.root.setOnClickListener { onClick() }
        into.addView(row.root)
    }

    private fun dial(number: String) {
        try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))) }
        catch (_: Exception) { showTopMessage("Could not open dialer") }
    }

    // ── Listen to user's own SOS status in Firestore ─────────────────────────
    private fun startSosStatusListener() {
        sosStatusSubscription?.cancel()
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        sosStatusSubscription = repository.observeUserSos(uid, onError = { e ->
            android.util.Log.w("MainActivity", "SOS status listener failed: ${e.message}")
            showTopMessage("⚠️ Can't check your SOS status right now ${ErrorText.of(e)}", long = true)
        }) { requests ->
            android.util.Log.i("MainActivity", "SOS status: ${requests.size} request(s), statuses=${requests.map { it.status?.raw }}")
            val lastSos = requests.maxByOrNull { it.timestamp }
            b.tvLastSos.text = lastSos?.let { getString(R.string.last_sos, it.statusOrPending.displayName, ccAgo(System.currentTimeMillis() - it.timestamp)) }
                ?: getString(R.string.no_sos_yet)
            responder = null
            when (val action = SosStatusReaction.of(SosStatus.from(requests, System.currentTimeMillis()), SyncMonitor.status(this).hasPendingSos)) {
                is SosStatusReaction.Action.ShowResponder -> responder = action.responder
                SosStatusReaction.Action.EmergencyOn -> prefs.setEmergencyMode(true)
                SosStatusReaction.Action.AllClear -> {
                    prefs.clearSmsResponder()   // the server confirms it is over, so back online the "resolved" card gives way to All Clear
                    prefs.setEmergencyMode(false)
                    homeMap.clearSos()
                }
                SosStatusReaction.Action.KeepPending -> {}
            }
            renderStatusCard()
        }
    }

    /** The responder a text told this phone about while it could not reach the server, while its own SOS is still open. */
    private fun responderFromText(): StatusCard.Responder? {
        val heard = prefs.getSmsResponder(System.currentTimeMillis()) ?: return null
        // "Resolved" is shown for its own few minutes; the other steps only while this phone's SOS is still open
        if (heard.stage != ResponderText.Stage.DONE && !prefs.isEmergencyMode() && !SyncMonitor.status(this).hasPendingSos) return null
        return StatusCard.Responder(heard.name ?: StatusCard.A_RESPONDER, heard.eta?.let { "$it away" } ?: "", heard.stage)
    }

    /** Draws the status indicator from the current responder, upload state and emergency mode. */
    private fun renderStatusCard() {
        val card = StatusCard.from(SyncMonitor.status(this), prefs.isEmergencyMode(), responder ?: responderFromText())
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
    }

    private fun setupReportButton() {
        b.cardReport.setOnClickListener {
            startActivity(Intent(this, ReportIncidentActivity::class.java))
        }
    }

    /** The lists under the buttons (and their scroll line) fade in as the panel is pulled up, so a pulled-down panel shows no stray bar at the screen edge. */
    private fun setupPanelScrollLine() {
        b.homeScroll.alpha = 0f
        BottomSheetBehavior.from(b.homePanel).addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            // a panel restored already pulled up gets no slide events, so the settled states set it too
            override fun onStateChanged(sheet: android.view.View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_EXPANDED) b.homeScroll.alpha = 1f
                if (newState == BottomSheetBehavior.STATE_COLLAPSED) b.homeScroll.alpha = 0f
            }
            override fun onSlide(sheet: android.view.View, slideOffset: Float) {
                b.homeScroll.alpha = ((slideOffset - 0.3f) / 0.4f).coerceIn(0f, 1f)
            }
        })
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

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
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

        showTopMessage("🚨 Manual SOS Activated! Sending messages...", long = true)

        val last = prefs.getLastLocation()
        if (last != null) {
            homeMap.showSos(last.latitude, last.longitude)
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
                        homeMap.onPosition(lat, lon, accuracy, source, holdAtSos = SyncMonitor.status(this@MainActivity).hasPendingSos)
                        if (!compassOn) compassOn = compass.start(lat, lon)   // needs a position to turn magnetic north into true north
                        showCurrentPlace(lat, lon, accuracy)
                    }
                    LocationService.ACTION_SYNC_CHANGED -> refreshSyncState()
                    SmsReceiver.ACTION_SMS_RESPONDER -> {
                        // "Resolved" by text: this SOS is over, so its pin and trail go now, not when the server is next reachable
                        if (prefs.getSmsResponder(System.currentTimeMillis())?.stage == ResponderText.Stage.DONE) {
                            homeMap.clearSos()
                            prefs.setEmergencyMode(false)
                        }
                        renderStatusCard()
                    }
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
            addAction(SmsReceiver.ACTION_SMS_RESPONDER)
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

/** The numbers on the home panel; the same ones the Hotlines screen dials. */
private val HOTLINES = listOf(
    R.string.hotline_emergency to "911", R.string.hotline_police to "117",
    R.string.hotline_fire to "160", R.string.hotline_red_cross to "143")
