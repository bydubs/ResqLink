package com.rescuecircle.ui

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.*
import android.view.LayoutInflater
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.R
import com.rescuecircle.adapter.MembersAdapter
import com.rescuecircle.databinding.ActivityMainBinding
import com.rescuecircle.databinding.BottomSheetQuickActionsBinding
import com.rescuecircle.databinding.DialogAddMemberBinding
import com.rescuecircle.databinding.DialogSosConfirmBinding
import com.rescuecircle.model.CircleMember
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
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object { private const val PERM_CODE = 200 }

    private lateinit var b:       ActivityMainBinding
    private lateinit var prefs:   PrefsManager
    private lateinit var adapter: MembersAdapter

    private var myMarker: Marker? = null
    private val memberMarkers     = mutableMapOf<String, Marker>()
    private var circleListener: ListenerRegistration? = null
    private var circleMembers:  List<CircleMember>    = emptyList()

    private lateinit var gpsReceiver: BroadcastReceiver
    private var rotationOverlay: RotationGestureOverlay? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().userAgentValue = packageName

        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                AssetUtils.copyMapAssetsToInternal(this@MainActivity)
            }
            setupMap()
        }

        b     = ActivityMainBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        if (FirebaseRepository.currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java)); finish(); return
        }

        NotificationHelper.createChannels(this)

        setupMembersList()
        setupSosButton()
        setupQuickActionsButton()
        setupTopBar()
        setupBottomNav()
        setupGpsReceiver()
        checkPermissions()
        handleNavigationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        b.mapView.onResume()
        startCircleListener()
    }

    override fun onPause() { super.onPause(); b.mapView.onPause() }

    override fun onDestroy() {
        super.onDestroy()
        b.mapView.onDetach()
        circleListener?.remove()
        try { unregisterReceiver(gpsReceiver) } catch (_: Exception) {}
    }

    private fun setupTopBar() {
        val groups = listOf("Family", "Work", "Friends")
        val spinnerAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, groups)
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        b.spinnerGroup.adapter = spinnerAdapter

        b.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun setupBottomNav() {
        b.bottomNav.selectedItemId = R.id.nav_map
        b.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_map      -> true
                R.id.nav_groups   -> { showAddMemberDialog(); true }
                R.id.nav_history  -> { Toast.makeText(this, "History coming soon", Toast.LENGTH_SHORT).show(); true }
                R.id.nav_contacts -> { showAddMemberDialog(); true }
                R.id.nav_settings -> { startActivity(Intent(this, SettingsActivity::class.java)); true }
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
        }

        val last   = prefs.getLastLocation()
        val center = if (last != null) GeoPoint(last.latitude, last.longitude)
                     else GeoPoint(14.5995, 120.9842)
        b.mapView.controller.setCenter(center)
        last?.let { addOrUpdateMyMarker(it.latitude, it.longitude) }

        b.btnZoomIn.setOnClickListener { b.mapView.controller.zoomIn() }
        b.btnZoomOut.setOnClickListener { b.mapView.controller.zoomOut() }

        b.btnMyLocation.setOnClickListener {
            prefs.getLastLocation()?.let {
                b.mapView.controller.animateTo(GeoPoint(it.latitude, it.longitude))
                b.mapView.mapOrientation = 0.0f
            }
        }
        b.btnRefresh.setOnClickListener { startCircleListener() }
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

    private fun addOrUpdateMemberMarker(m: CircleMember) {
        if (m.latitude == 0.0) return
        val pt     = GeoPoint(m.latitude, m.longitude)
        val marker = memberMarkers.getOrPut(m.id) {
            Marker(b.mapView).also { mk ->
                mk.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                b.mapView.overlays.add(mk)
            }
        }
        marker.position = pt
        marker.title    = m.name + if (m.inEmergency) " 🚨" else ""
        b.mapView.invalidate()
    }

    private fun setupMembersList() {
        adapter = MembersAdapter { m -> showMemberOptions(m) }
        b.rvMembers.layoutManager = LinearLayoutManager(this)
        b.rvMembers.adapter       = adapter
        b.rvMembers.isNestedScrollingEnabled = false
    }

    private fun startCircleListener() {
        circleListener?.remove()
        circleListener = FirebaseRepository.listenToCircle { members ->
            circleMembers = members
            adapter.submitList(members)
            members.forEach { addOrUpdateMemberMarker(it) }
        }
    }

    private fun showAddMemberDialog() {
        val db = DialogAddMemberBinding.inflate(LayoutInflater.from(this))
        AlertDialog.Builder(this)
            .setTitle("Add Circle Member")
            .setView(db.root)
            .setPositiveButton("Add") { _, _ ->
                val name  = db.etMemberName.text.toString().trim()
                val phone = db.etMemberPhone.text.toString().trim()
                if (name.isEmpty() || phone.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    try { FirebaseRepository.addCircleMember(CircleMember(name = name, phone = phone)) }
                    catch (e: Exception) { Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMemberOptions(m: CircleMember) {
        AlertDialog.Builder(this)
            .setTitle(m.name)
            .setItems(arrayOf("View on Map", "Remove")) { _, which ->
                when (which) {
                    0 -> if (m.latitude != 0.0)
                            b.mapView.controller.animateTo(GeoPoint(m.latitude, m.longitude))
                         else
                            Toast.makeText(this, "No location yet", Toast.LENGTH_SHORT).show()
                    1 -> lifecycleScope.launch {
                            FirebaseRepository.removeCircleMember(m.id)
                            memberMarkers.remove(m.id)?.let { b.mapView.overlays.remove(it); b.mapView.invalidate() }
                         }
                }
            }
            .show()
    }

    private fun setupSosButton() {
        b.cvSOS.setOnClickListener { showSosDialog() }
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
        // When manual button is pressed, trigger the repeating sequence in the service
        val svcIntent = Intent(this, LocationService::class.java).apply {
            putExtra("trigger_sos_gesture", true) 
        }
        startService(svcIntent)
        
        // Local feedback
        Toast.makeText(this, "🚨 Manual SOS Activated! Sending messages...", Toast.LENGTH_LONG).show()
    }

    private fun setupQuickActionsButton() {
        b.btnQuickActions.setOnClickListener { showQuickActionsSheet() }
    }

    private fun showQuickActionsSheet() {
        val sheet    = BottomSheetDialog(this, R.style.BottomSheetTheme)
        val sheetB   = BottomSheetQuickActionsBinding.inflate(layoutInflater)
        sheet.setContentView(sheetB.root)

        sheetB.switchShareLocation.isChecked = prefs.isEmergencyMode()
        sheetB.switchShareLocation.setOnCheckedChangeListener { _, on ->
            prefs.setEmergencyMode(on)
            sheetB.tvShareLocationStatus.text = if (on) "Currently sharing" else "Not sharing"
            if (on) startLocationService()
        }

        sheetB.rowEmergencyContacts.setOnClickListener {
            sheet.dismiss(); showAddMemberDialog()
        }

        sheetB.rowGroupChat.setOnClickListener {
            sheet.dismiss()
            Toast.makeText(this, "Group Chat coming soon", Toast.LENGTH_SHORT).show()
        }

        sheet.show()
    }

    private fun setupGpsReceiver() {
        gpsReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    LocationService.ACTION_LOCATION_UPDATE -> {
                        val lat = intent.getDoubleExtra("latitude",  0.0)
                        val lon = intent.getDoubleExtra("longitude", 0.0)
                        addOrUpdateMyMarker(lat, lon)
                    }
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
            addAction(SmsReceiver.ACTION_SMS_RESCUE)
        }.also { registerReceiver(gpsReceiver, it) }
    }

    private fun startLocationService() {
        val svc = Intent(this, LocationService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc)
        else startService(svc)
    }

    private fun checkPermissions() {
        val needed = listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS
        ).filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERM_CODE)
        else startLocationService()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r); if (code == PERM_CODE) startLocationService()
    }

    private fun handleNavigationIntent(intent: Intent?) {
        val lat = intent?.getDoubleExtra("focus_lat", 0.0) ?: return
        val lon = intent.getDoubleExtra("focus_lon", 0.0)
        if (lat != 0.0) b.mapView.controller.animateTo(GeoPoint(lat, lon))
    }
}
