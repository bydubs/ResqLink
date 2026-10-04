package com.rescuecircle.service

import android.app.Service
import android.content.*
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.*
import android.util.Log
import com.rescuecircle.BuildConfig
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.ListenerRegistration
import com.rescuecircle.model.LocationModel
import com.rescuecircle.model.LocationUpdate
import com.rescuecircle.repository.FirestoreLocationRepository
import com.rescuecircle.repository.LocationRepository
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.utils.*
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

/**
 * LocationService — Foreground service that keeps GPS alive and handles SOS triggers.
 * Updates notification status based on Connectivity and GPS availability.
 */
class LocationService : Service() {

    companion object {
        private const val TAG              = "LocationService"
        private const val UPDATE_MS        = 10_000L
        private const val FASTEST_MS       = 5_000L
        const val  ACTION_LOCATION_UPDATE  = "com.rescuecircle.MY_LOCATION"
        /** Sent (to this app only) whenever the offline queue or its upload state changes. */
        const val  ACTION_SYNC_CHANGED     = "com.rescuecircle.SYNC_CHANGED"

        // ── Write throttling (battery, data, Firestore cost) ──────────────────
        private const val GEOCODE_MIN_MOVE_M      = 50.0          // re-resolve place name
        private const val LIVE_MIN_MOVE_M         = 10.0          // live_locations overwrite
        private const val LIVE_MAX_INTERVAL_MS    = 60_000L
        private const val HISTORY_MIN_MOVE_M      = 25.0          // location_history append
        private const val HISTORY_MAX_INTERVAL_MS = 5 * 60_000L
        private const val HISTORY_MAX_ACCURACY_M  = 50f
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val locationRepository: LocationRepository by lazy { FirestoreLocationRepository() }

    private lateinit var fusedClient:      FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var prefs:            PrefsManager
    private lateinit var crashDetector:    CrashDetector
    private lateinit var shakeDetector:    ShakeDetector

    // Read on every use, not cached: the profile can be edited while this service is running
    private val displayName:     String get() = prefs.getDisplayName()
    @Volatile private var currentFix: LocationModel? = null   // always the freshest GPS fix

    // Pre-resolved place name and where it was resolved
    @Volatile private var cachedLocationName: String? = null
    @Volatile private var geocodedAt: Pair<Double, Double>? = null

    // Last Firestore writes (for throttling)
    private var lastLive: LocationModel? = null
    private var lastHistory: LocationModel? = null

    private val handler    = Handler(Looper.getMainLooper())
    private val sosLimiter = SosRateLimiter()
    private val sosDispatcher = SosDispatcher(
        sendSms  = { number, message -> SmsHelper.sendSms(this, number, message) },
        submit   = { sos -> FirebaseRepository.submitSos(sos) },
        queue    = { sos -> OfflineQueueManager.queueSos(this, sos); handler.post { onSosQueued() } },
        isOnline = { isNetworkAvailable() }
    )
    private val offlinePolicy = OfflineAlertPolicy()
    // Networks with internet access right now. Counted from the callbacks because
    // ConnectivityManager.activeNetwork can still report a network that was just lost.
    private val liveNetworks = mutableSetOf<Network>()
    private var bothOffAlerted = false
    private var isGpsEnabled = false

    // Receiver for GPS status changes (System Settings)
    private val gpsStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == LocationManager.PROVIDERS_CHANGED_ACTION) {
                checkGpsStatus()
            }
        }
    }

    // Network callback for real-time connectivity updates
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(liveNetworks) { liveNetworks.add(network) }
            handler.post {
                offlinePolicy.onConnectivity(true, System.currentTimeMillis())
                bothOffAlerted = false
                updateNotificationStatus(prefs.getLastLocation()?.accuracy)
            }
            // Flush any queued offline reports / SOS now that we're back online
            flushOfflineQueue()
        }
        override fun onLost(network: Network) {
            synchronized(liveNetworks) { liveNetworks.remove(network) }
            handler.post {
                updateNotificationStatus(prefs.getLastLocation()?.accuracy)
                onNetworkLost()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
        NotificationHelper.createChannels(this)

        // Initial status check before starting foreground
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        isGpsEnabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)

        startForeground(
            NotificationHelper.NOTIF_SERVICE_ID,
            NotificationHelper.buildServiceNotification(this, getStatusText(prefs.getLastLocation()?.accuracy))
        )


        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        buildLocationCallback()
        startLocationUpdates()

        // Set up detectors
        crashDetector = CrashDetector(this) { onCrashDetected() }
        crashDetector.start()
        shakeDetector = ShakeDetector(this) { onShakeDetected() }
        shakeDetector.start()

        // Register for GPS status changes
        ContextCompat.registerReceiver(
            this, gpsStatusReceiver,
            IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        // Register for Network changes
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val nr = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        cm.registerNetworkCallback(nr, networkCallback)

        Log.d(TAG, "LocationService started.")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.getBooleanExtra("trigger_sos_button", false) == true  -> triggerSingleSos("SOS has been pressed", manual = true)
            intent?.getBooleanExtra("trigger_sos_gesture", false) == true -> onGestureSosDetected()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        crashDetector.stop()
        shakeDetector.stop()
        serviceScope.cancel()
        flushRetry?.let { handler.removeCallbacks(it) }
        try {
            unregisterReceiver(gpsStatusReceiver)
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering gpsStatusReceiver: ${e.message}")
        }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        try {
            cm.unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering networkCallback: ${e.message}")
        }
        Log.d(TAG, "LocationService stopped.")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { onNewLocation(it) }
            }
        }
    }

    @Suppress("MissingPermission")
    private fun startLocationUpdates() {
        try {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_MS)
                .setMinUpdateIntervalMillis(FASTEST_MS)
                .setWaitForAccurateLocation(true)
                .build()
            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission not granted — cannot start updates: ${e.message}")
        }
    }

    private fun stopLocationUpdates() {
        fusedClient.removeLocationUpdates(locationCallback)
    }

    private fun onNewLocation(loc: Location) {
        val fix = LocationModel(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis())
        currentFix = fix
        prefs.saveLastLocation(fix)

        // Place name + Firestore writes, throttled so we don't geocode / write every 5–10 s
        serviceScope.launch { syncLocation(fix) }

        sendBroadcast(Intent(ACTION_LOCATION_UPDATE).apply {
            setPackage(packageName)          // only our own app may receive the user's position
            putExtra("latitude",  fix.latitude)
            putExtra("longitude", fix.longitude)
            putExtra("accuracy",  fix.accuracy)
            putExtra("source",    locationSource())
        })

        // Update notification with new accuracy
        updateNotificationStatus(fix.accuracy)
    }

    // Synchronized: fixes are processed one at a time, which also keeps Nominatim
    // below its 1 request/second limit.
    @Synchronized
    private fun syncLocation(fix: LocationModel) {
        val (lat, lon) = fix.latitude to fix.longitude
        val address = resolvePlaceName(lat, lon)

        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val update = LocationUpdate(
            userId    = uid,
            userName  = displayName,
            latitude  = lat,
            longitude = lon,
            accuracy  = fix.accuracy.toDouble(),
            address   = address,
            timestamp = fix.timestamp
        )

        // ── 1. Live position (overwrite — admin sees current pin) ─────────────
        val live = lastLive
        if (GeoUtils.shouldWrite(live?.latitude, live?.longitude, live?.timestamp ?: 0L,
                lat, lon, fix.timestamp, LIVE_MIN_MOVE_M, LIVE_MAX_INTERVAL_MS)) {
            lastLive = fix
            serviceScope.launch {
                try { locationRepository.saveLiveLocation(update) }
                catch (e: Exception) { Log.e(TAG, "live_locations write failed: ${e.message}") }
            }
        }

        // ── 2. Location history (append — only GPS-quality fixes, only when moved) ──
        val hist = lastHistory
        if (fix.accuracy <= HISTORY_MAX_ACCURACY_M &&
            GeoUtils.shouldWrite(hist?.latitude, hist?.longitude, hist?.timestamp ?: 0L,
                lat, lon, fix.timestamp, HISTORY_MIN_MOVE_M, HISTORY_MAX_INTERVAL_MS)) {
            lastHistory = fix
            serviceScope.launch {
                try { locationRepository.appendHistory(update) }
                catch (e: Exception) { Log.e(TAG, "location_history write failed: ${e.message}") }
            }
        }
    }

    /** Returns the cached place name, re-geocoding only after moving [GEOCODE_MIN_MOVE_M]. */
    private fun resolvePlaceName(lat: Double, lon: Double): String {
        val at     = geocodedAt
        val cached = cachedLocationName
        if (cached != null && at != null &&
            GeoUtils.distanceMeters(at.first, at.second, lat, lon) < GEOCODE_MIN_MOVE_M) {
            return cached
        }
        val name = SmsHelper.getLocationName(lat, lon)
        cachedLocationName = name
        geocodedAt = lat to lon
        return name
    }

    private fun locationSource(): String = when {
        isGpsEnabled && isNetworkAvailable() -> "GPS+Network"
        isGpsEnabled                         -> "GPS-Offline"
        else                                 -> "Network"
    }

    private fun checkGpsStatus() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val currentlyEnabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)

        if (isGpsEnabled && !currentlyEnabled) {
            if (isOffline()) {
                // Already without internet, so this is the "everything is off" case
                if (!bothOffAlerted) {
                    bothOffAlerted = true
                    Log.w(TAG, "GPS turned off while offline — sending GPS+internet alert")
                    sendDeviceAlert(SmsHelper.DeviceAlert.NO_GPS_NO_INTERNET)
                }
            } else {
                Log.w(TAG, "GPS Provider was DISABLED. Triggering SMS Fallback...")
                triggerGpsDisabledSms()
            }
        }
        if (currentlyEnabled) bothOffAlerted = false

        isGpsEnabled = currentlyEnabled
        updateNotificationStatus(prefs.getLastLocation()?.accuracy)
    }

    private fun isOffline(): Boolean = synchronized(liveNetworks) { liveNetworks.isEmpty() }

    /**
     * A network was lost. If that leaves the phone with no data and no Wi-Fi at all, start the
     * grace period; if it is still offline when it ends, text the emergency contacts (once per
     * outage). Losing just one of Wi-Fi/data while the other still works does nothing.
     */
    private fun onNetworkLost() {
        // Nothing to retry against: stop the timer; the next onAvailable flushes straight away
        flushRetry?.let { handler.removeCallbacks(it) }
        flushRetry = null
        SyncMonitor.clearFailure()
        broadcastSync()
        if (!isOffline()) return
        offlinePolicy.onConnectivity(false, System.currentTimeMillis())
        handler.postDelayed({
            if (isOffline() && offlinePolicy.shouldAlert(System.currentTimeMillis()) && !bothOffAlerted) {
                val gpsOn = (getSystemService(Context.LOCATION_SERVICE) as LocationManager)
                    .isProviderEnabled(LocationManager.GPS_PROVIDER)
                Log.w(TAG, "Offline for ${OfflineAlertPolicy.DEFAULT_GRACE_MS / 1000}s (GPS on=$gpsOn) — sending alert SMS")
                if (!gpsOn) bothOffAlerted = true
                sendDeviceAlert(if (gpsOn) SmsHelper.DeviceAlert.NO_INTERNET else SmsHelper.DeviceAlert.NO_GPS_NO_INTERNET)
            }
        }, OfflineAlertPolicy.DEFAULT_GRACE_MS + 1_000L)
    }

    /**
     * Texts every emergency contact that the phone went dark, with the last tracked position.
     * SMS only: nothing is written to Firestore, so admins don't see a stale SOS after the
     * connection comes back.
     */
    private fun sendDeviceAlert(alert: SmsHelper.DeviceAlert) {
        val contacts = prefs.getAllEmergencyContacts().filter { it.second.isNotBlank() }
        if (contacts.isEmpty()) {
            Log.w(TAG, "No emergency contacts set — no alert SMS to send")
            return
        }
        val last     = prefs.getLastLocation()
        val location = if (last != null) {
            val place = cachedLocationName ?: "(${SmsHelper.formatCoords(last.latitude, last.longitude)})"
            SmsHelper.formatSosLocation(place, System.currentTimeMillis() - last.timestamp)
        } else {
            SmsHelper.formatSosLocation(null, 0L)
        }
        serviceScope.launch {
            contacts.forEach { (contactName, contactNum) ->
                SmsHelper.sendSms(this@LocationService, contactNum,
                    SmsHelper.buildDeviceAlertMessage(alert, displayName, location, contactName))
            }
        }
        handler.post {
            Toast.makeText(this, "Alert text sent to ${contacts.size} contact(s)", Toast.LENGTH_LONG).show()
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val nw = cm.activeNetwork ?: return false
            val actNw = cm.getNetworkCapabilities(nw) ?: return false
            return actNw.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                   actNw.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                   actNw.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } else {
            @Suppress("DEPRECATION")
            val ni = cm.activeNetworkInfo
            return ni != null && ni.isConnected
        }
    }

    private fun getStatusText(accuracy: Float?): String {
        val networkActive = isNetworkAvailable()
        val gpsActive = isGpsEnabled

        val mode = when {
            gpsActive && networkActive -> "A-GPS Mode: ${accuracy?.toInt() ?: "---"}m"
            gpsActive && !networkActive -> "GPS Mode: ${accuracy?.toInt() ?: "---"}m"
            !gpsActive && !networkActive -> "SMS Fallback Mode Activated"
            else -> "GPS Disabled - Network Only"
        }
        // Say so in the notification too when something hasn't reached the server yet
        val unsent = OfflineQueueManager.getPendingSos(this).size + OfflineQueueManager.getPendingReports(this).size
        return if (unsent > 0) "$mode · $unsent unsent" else mode
    }

    private fun updateNotificationStatus(accuracy: Float?) {
        val statusText = getStatusText(accuracy)
        NotificationHelper.updateServiceNotification(this, statusText)
    }

    private fun triggerGpsDisabledSms() {
        val emergencyNums = prefs.getAllEmergencyNumbers()
        if (emergencyNums.isEmpty()) return

        val last = prefs.getLastLocation()
        serviceScope.launch {
            val place    = last?.let { SmsHelper.getLocationName(it.latitude, it.longitude) }
            val location = SmsHelper.formatSosLocation(place, System.currentTimeMillis() - (last?.timestamp ?: 0L))
            val fullDetails = "${prefs.getDisplayName()} GPS turned off. Location: $location"
            emergencyNums.forEach { num -> SmsHelper.sendSms(this@LocationService, num, fullDetails) }
        }

        triggerSingleSos("GPS TURNED OFF!")

        handler.post {
            Toast.makeText(this, "GPS OFF: Alert sent to ${emergencyNums.size} contact(s)", Toast.LENGTH_LONG).show()
        }
    }

    private fun onCrashDetected() {
        vibratePhone()
        triggerSingleSos("CRASH DETECTED!")
    }

    private fun onShakeDetected() {
        triggerSingleSos("SHAKE SOS!")
    }

    private fun onGestureSosDetected() {
        triggerSingleSos("GESTURE SOS!")
    }

    private fun vibratePhone() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(500)
        }
    }

    /**
     * Sends an SOS by SMS to the emergency contacts, and to Firestore
     * (or the offline queue). Automatic triggers are rate-limited; [manual] ones never are.
     */
    private fun triggerSingleSos(reason: String, manual: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!sosLimiter.tryAcquire(now, manual)) {
            Log.w(TAG, "Automatic SOS ($reason) suppressed — limit reached, cooling down")
            return
        }

        val uid               = FirebaseAuth.getInstance().currentUser?.uid
        val countSuffix       = if (manual) "" else " ${sosLimiter.countLabel()}"
        val emergencyContacts = prefs.getAllEmergencyContacts()   // name + number pairs
        val name              = displayName

        // ── Do ALL heavy work (location, SMS, Firestore) off the main thread ──
        serviceScope.launch {
            // Resolve best available location (null = no fix at all) and its place name
            val fix = getBestLocation()
            Log.d(TAG, "triggerSingleSos location: $fix")
            val place = fix?.let { resolvePlaceName(it.latitude, it.longitude) }

            // Texts, then Firestore or the offline queue (see SosDispatcher)
            val outcome = sosDispatcher.dispatch(SosDispatcher.Request(
                displayName = name, reason = reason, countSuffix = countSuffix,
                contacts = emergencyContacts, uid = uid, fix = fix, place = place, nowMs = now
            ))
            if (BuildConfig.DEBUG) Log.d(TAG, "SOS dispatched: $outcome")
        }

        val label = if (manual) "🚨 SOS Sent!" else "🚨 SOS ${sosLimiter.countLabel()} Sent!"
        handler.post { Toast.makeText(this, label, Toast.LENGTH_SHORT).show() }
        vibratePhone()
        prefs.setEmergencyMode(true)
    }

    /**
     * Returns the best available fix, or null if there is none at all.
     * Resolution order:
     *  1. In-memory currentFix  (freshest live GPS fix)
     *  2. SharedPrefs last saved fix  (persists across restarts)
     *  3. FusedLocationProvider.lastLocation  (OS-cached fix)
     *  4. FusedLocationProvider.getCurrentLocation  (active fix, up to 10 s wait)
     */
    @Suppress("MissingPermission")
    private suspend fun getBestLocation(): LocationModel? {
        // 1. In-memory (set on every onNewLocation callback)
        currentFix?.let { return it }

        // 2. Prefs (survives process death)
        prefs.getLastLocation()?.let { return it }

        // 3. FusedClient.lastLocation
        try {
            val loc = withTimeoutOrNull(3_000L) { fusedClient.lastLocation.await() }
            if (loc != null) {
                Log.d(TAG, "getBestLocation: used fused lastLocation")
                return LocationModel(loc.latitude, loc.longitude, loc.accuracy, loc.time)
            }
        } catch (e: Exception) {
            Log.w(TAG, "fused lastLocation failed: ${e.message}")
        }

        // 4. getCurrentLocation — active fix request (up to 10 s, useful for cold-start)
        val cts = CancellationTokenSource()
        try {
            val loc = withTimeoutOrNull(10_000L) {
                fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await()
            }
            if (loc != null) {
                Log.d(TAG, "getBestLocation: used getCurrentLocation")
                val fix = LocationModel(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis())
                prefs.saveLastLocation(fix)
                return fix
            }
        } catch (e: Exception) {
            Log.w(TAG, "getCurrentLocation failed: ${e.message}")
        } finally {
            cts.cancel()
        }

        Log.e(TAG, "getBestLocation: no location available")
        return null
    }

    // ─── Flush offline queue to Firestore ────────────────────────────────────

    private val flushBackoff = RetryBackoff()
    @Volatile private var flushing = false
    /** Something was queued while a flush was already running; go round again when it ends. */
    @Volatile private var flushAgain = false
    private var flushRetry: Runnable? = null

    /** An SOS has just been put in the offline queue: show it, and if we are online, try to send it. */
    private fun onSosQueued() {
        broadcastSync()
        if (isNetworkAvailable()) flushOfflineQueue()
    }

    /** Tells open screens the queue or its upload state changed so they redraw. */
    private fun broadcastSync() {
        sendBroadcast(Intent(ACTION_SYNC_CHANGED).setPackage(packageName))
        handler.post { updateNotificationStatus(prefs.getLastLocation()?.accuracy) }
    }

    /**
     * Uploads the offline queue. On failure while still online it tries again on a growing delay
     * (see [RetryBackoff]) instead of waiting for the connection to change, which may never happen.
     */
    private fun flushOfflineQueue() {
        if (!OfflineQueueManager.hasPending(this)) {
            flushBackoff.reset(); SyncMonitor.clearFailure(); broadcastSync()
            return
        }
        if (flushing) { flushAgain = true; return }
        flushing = true
        flushRetry?.let { handler.removeCallbacks(it) }
        flushRetry = null
        Log.d(TAG, "Flushing offline queue…")
        broadcastSync()
        serviceScope.launch {
            var succeeded = false
            try {
                val (sosCount, reportCount) = FirebaseRepository.flushOfflineQueue(this@LocationService)
                succeeded = true
                flushBackoff.reset()
                SyncMonitor.clearFailure()
                if (sosCount + reportCount > 0) handler.post {
                    Toast.makeText(
                        this@LocationService,
                        "Synced $sosCount offline SOS alert(s) and $reportCount report(s) to admin",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Offline queue flush failed: ${e.message}")
                handler.post { scheduleFlushRetry() }
            } finally {
                flushing = false
                broadcastSync()
                // Items queued during this flush weren't in it; send them now (on failure the retry timer handles it)
                if (flushAgain) {
                    flushAgain = false
                    if (succeeded) handler.post { flushOfflineQueue() }
                }
            }
        }
    }

    private fun scheduleFlushRetry() {
        if (!isNetworkAvailable()) return   // offline: the connection coming back triggers the flush
        val delay = flushBackoff.nextDelayMs()
        SyncMonitor.lastAttemptFailed = true
        SyncMonitor.retryAtMs = System.currentTimeMillis() + delay
        Log.d(TAG, "Will retry the offline flush in ${delay / 1000}s")
        val retry = Runnable { flushRetry = null; if (isNetworkAvailable()) flushOfflineQueue() }
        flushRetry = retry
        handler.postDelayed(retry, delay)
        broadcastSync()
    }
}
