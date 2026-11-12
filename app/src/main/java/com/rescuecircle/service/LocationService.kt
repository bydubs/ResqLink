package com.rescuecircle.service

import android.app.Service
import android.content.*
import android.location.Location
import android.location.LocationListener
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
import com.rescuecircle.map.BarangayNumbers
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.LocationModel
import com.rescuecircle.model.LocationUpdate
import com.rescuecircle.repository.FirestoreLocationRepository
import com.rescuecircle.repository.LocationRepository
import com.rescuecircle.model.ReportStatus
import com.rescuecircle.model.SosTrigger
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
        private const val UPDATE_MS        = 15_000L
        private const val SHARP_M          = 15f
        private const val SHARP_HOLD_MS    = 30_000L
        private const val FASTEST_MS       = 15_000L
        const val  ACTION_LOCATION_UPDATE  = "com.rescuecircle.MY_LOCATION"
        /** Sent (to this app only) whenever the offline queue or its upload state changes. */
        const val  ACTION_SYNC_CHANGED     = "com.rescuecircle.SYNC_CHANGED"

    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val locationRepository: LocationRepository by lazy { FirestoreLocationRepository() }

    private lateinit var fusedClient:      FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var prefs:            PrefsManager
    private lateinit var crashDetector:    CrashDetector
    private lateinit var shakeDetector:    ShakeDetector

    // Read on every use, not cached: the profile can be edited while this service is running
    // The saved name is "User" until the profile is filled in; the signed-in account's name is the better one to put in an SOS
    private val displayName:     String get() = prefs.getDisplayName().takeUnless { it.isBlank() || it == "User" }
        ?: FirebaseAuth.getInstance().currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "User"
    @Volatile private var currentFix: LocationModel? = null   // always the freshest GPS fix

    private val handler    = Handler(Looper.getMainLooper())
    private val sosLimiter = SosRateLimiter()
    private val sosDispatcher = SosDispatcher(
        sendSms  = { number, message -> if (!SmsHelper.sendSms(this, number, message)) throw java.io.IOException("text not sent") },
        submit   = { sos -> FirebaseRepository.submitSos(sos) },
        queue    = { sos -> OfflineQueueManager.queueSos(this, sos); handler.post { onSosQueued() } },
        isOnline = { isNetworkAvailable() }
    )
    // When losing the connection or GPS should text the contacts (see DeviceAlertLogic)
    private val alerts = DeviceAlertLogic()
    // Networks with internet access right now. Counted from the callbacks because
    // ConnectivityManager.activeNetwork can still report a network that was just lost.
    private val liveNetworks = mutableSetOf<Network>()
    private var isGpsEnabled = false

    // Publishes the position to Firestore, throttled (see LocationUploader)
    private val uploader by lazy {
        LocationUploader(locationRepository, serviceScope,
            userId = { FirebaseAuth.getInstance().currentUser?.uid },
            userName = { displayName },
            placeName = { lat, lon -> resolvePlaceName(lat, lon) })
    }

    // Uploads the offline queue and keeps retrying (see QueueFlusher)
    private val flusher = QueueFlusher(
        scope = serviceScope,
        hasPending = { OfflineQueueManager.hasPending(this) },
        upload = { FirebaseRepository.flushOfflineQueue(this) },
        isOnline = { isNetworkAvailable() },
        post = { block -> handler.post { block() } },
        postDelayed = { r, ms -> handler.postDelayed(r, ms) },
        removeCallbacks = { handler.removeCallbacks(it) },
        sink = object : FlushStatusSink {
            override fun failed(retryAtMs: Long) {
                SyncMonitor.lastAttemptFailed = true
                SyncMonitor.retryAtMs = retryAtMs
            }
            override fun cleared() = SyncMonitor.clearFailure()
        },
        onChanged = { broadcastSync() },
        onSynced = { sos, reports ->
            Toast.makeText(this, "Synced $sos offline SOS alert(s) and $reports report(s) to admin", Toast.LENGTH_LONG).show()
        }
    )

    // Best position for an SOS, from the cheapest source that has one (see BestLocationResolver)
    private val bestLocation = BestLocationResolver(
        inMemory = { currentFix },
        saved = { prefs.getLastLocation() },
        osCached = { osCachedLocation() },
        activeRequest = { waitMs -> requestFreshLocation(waitMs) }
    )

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
                alerts.networkAvailable(System.currentTimeMillis())
                updateNotificationStatus(prefs.getLastLocation()?.accuracy)
            }
            // Flush any queued offline reports / SOS now that we're back online
            flusher.requestFlush()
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
        serviceScope.launch { BarangayNumbers.refresh(this@LocationService) }   // the admins' typed numbers, cached for offline SOS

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
        handler.postDelayed(gpsWatchdog, GpsWatchdog.CHECK_EVERY_MS)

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
            intent?.getBooleanExtra("trigger_sos_button", false) == true  -> triggerSingleSos(SosTrigger.PRESSED_REASON, manual = true)
            intent?.getBooleanExtra("trigger_sos_gesture", false) == true -> onGestureSosDetected()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        handler.removeCallbacks(gpsWatchdog)
        if (gpsListener != null) stopDirectGps()
        crashDetector.stop()
        shakeDetector.stop()
        serviceScope.cancel()
        flusher.cancel()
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
                result.lastLocation?.let { onNewLocation(it, fromDirectGps = false) }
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

    private fun onNewLocation(loc: Location, fromDirectGps: Boolean) {
        if (!fromDirectGps) lastFusedFixAt = System.currentTimeMillis()
        // Once the position is very close, a much worse fix (a network jump) must not replace it
        currentFix?.let { prev ->
            if (prev.accuracy <= SHARP_M && loc.accuracy > prev.accuracy * 2 && System.currentTimeMillis() - prev.timestamp < SHARP_HOLD_MS) return
        }
        val fix = LocationModel(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis())
        currentFix = fix
        prefs.saveLastLocation(fix)

        // Place name + Firestore writes, throttled so we don't geocode / write every 5–10 s
        serviceScope.launch { uploader.onFix(fix) }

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

    /** Place text for a position; cached and rate-limited by the shared resolver (see PlaceNameResolver). */
    private fun resolvePlaceName(lat: Double, lon: Double): String = SmsHelper.getLocationName(lat, lon)

    private fun locationSource(): String = when {
        isGpsEnabled && isNetworkAvailable() -> "GPS+Network"
        isGpsEnabled                         -> "GPS-Offline"
        else                                 -> "Network"
    }

    private fun checkGpsStatus() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val currentlyEnabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)

        when (alerts.gpsChanged(wasOn = isGpsEnabled, isOn = currentlyEnabled, offline = isOffline())) {
            DeviceAlertLogic.GpsAction.NO_GPS_NO_INTERNET_ALERT -> {
                Log.w(TAG, "GPS turned off while offline — sending GPS+internet alert")
                sendDeviceAlert(SmsHelper.DeviceAlert.NO_GPS_NO_INTERNET)
            }
            DeviceAlertLogic.GpsAction.GPS_OFF_SMS_AND_SOS -> {
                Log.w(TAG, "GPS Provider was DISABLED. Triggering SMS Fallback...")
                triggerGpsDisabledSms()
            }
            DeviceAlertLogic.GpsAction.NONE -> {}
        }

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
        flusher.connectionLost()
        if (!alerts.networkLost(System.currentTimeMillis(), isOffline())) return
        handler.postDelayed({
            val gpsOn = (getSystemService(Context.LOCATION_SERVICE) as LocationManager)
                .isProviderEnabled(LocationManager.GPS_PROVIDER)
            alerts.graceElapsed(System.currentTimeMillis(), isOffline(), gpsOn)?.let { alert ->
                Log.w(TAG, "Offline for ${OfflineAlertPolicy.DEFAULT_GRACE_MS / 1000}s (GPS on=$gpsOn) — sending alert SMS")
                sendDeviceAlert(alert)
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
            // No network request: this text goes out when the phone is offline
            val place = PlaceNames.resolver.lastKnown(last.latitude, last.longitude)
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

    private fun getStatusText(accuracy: Float?): String = ServiceStatusText.of(
        gpsOn = isGpsEnabled, networkOn = isNetworkAvailable(), accuracyM = accuracy,
        unsent = OfflineQueueManager.getPendingSos(this).size + OfflineQueueManager.getPendingReports(this).size
    )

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
        triggerSingleSos(SosTrigger.SHAKE_REASON)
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
            val fix = bestLocation.resolve()
            Log.d(TAG, "triggerSingleSos location: $fix")
            val place = fix?.let { resolvePlaceName(it.latitude, it.longitude) }
            val barangay = fix?.let {
                BarangayNumbers.numberFor(BarangayNumbers.load(this@LocationService), CoverageArea.barangays(this@LocationService), it.latitude, it.longitude)
            }

            prefs.clearSmsResponder()   // a new SOS has its own responder
            prefs.setSosTexted(false)   // until this SOS's own texts are counted, the card must not borrow "sent by SMS" from the last one
            // Texts, then Firestore or the offline queue (see SosDispatcher)
            val outcome = sosDispatcher.dispatch(SosDispatcher.Request(
                displayName = name, reason = reason, countSuffix = countSuffix,
                contacts = emergencyContacts, uid = uid, fix = fix, place = place, nowMs = now, barangay = barangay,
                commandCenter = BuildConfig.CMD_SMS_NUMBER.takeIf { it.isNotBlank() }
            ))
            prefs.setSosTexted(sosDispatcher.textsSent > 0)
            handler.post { broadcastSync() }   // the home card says "sent by SMS" only once the texts are known
            if (BuildConfig.DEBUG) Log.d(TAG, "SOS dispatched: $outcome")
        }

        val label = if (manual) "🚨 SOS Sent!" else "🚨 SOS ${sosLimiter.countLabel()} Sent!"
        handler.post { Toast.makeText(this, label, Toast.LENGTH_SHORT).show() }
        vibratePhone()
        prefs.setEmergencyMode(true)
    }

    @Suppress("MissingPermission")
    private suspend fun osCachedLocation(): LocationModel? =
        withTimeoutOrNull(3_000L) { fusedClient.lastLocation.await() }
            ?.let { LocationModel(it.latitude, it.longitude, it.accuracy, it.time) }

    /**
     * An active request for a fix, saved on the phone when it arrives. Asks the fused provider first
     * and, if that gives nothing, the GPS chip directly, which needs no internet. Gives up after [waitMs].
     */
    @Suppress("MissingPermission")
    private suspend fun requestFreshLocation(waitMs: Long): LocationModel? {
        val start = System.currentTimeMillis()
        val cts = CancellationTokenSource()
        try {
            val fused = withTimeoutOrNull(waitMs / 2) {
                fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await()
            }
            val loc = fused ?: run {
                val left = waitMs - (System.currentTimeMillis() - start)
                if (left > 0 && isGpsEnabled) singleGpsFix(left) else null
            } ?: return null
            return LocationModel(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis())
                .also { prefs.saveLastLocation(it) }
        } finally {
            cts.cancel()
        }
    }

    /** One position straight from the GPS chip (no internet needed), or null after [waitMs]. */
    @Suppress("MissingPermission", "DEPRECATION")
    private suspend fun singleGpsFix(waitMs: Long): Location? = try {
        withTimeoutOrNull(waitMs) {
            suspendCancellableCoroutine<Location?> { cont ->
                val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) { if (cont.isActive) cont.resumeWith(Result.success(location)) }
                    @Deprecated("Needed below API 29") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) {}
                }
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
                cont.invokeOnCancellation { lm.removeUpdates(listener) }
            }
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "GPS fix not allowed: ${e.message}")
        null
    }

    // ─── Direct GPS when the fused provider goes quiet (see GpsWatchdog) ──────

    private var gpsListener: LocationListener? = null
    private val startedAt = System.currentTimeMillis()
    @Volatile private var lastFusedFixAt = 0L

    private val gpsWatchdog = object : Runnable {
        override fun run() {
            val need = GpsWatchdog.needsDirectGps(System.currentTimeMillis(), startedAt, lastFusedFixAt, isGpsEnabled)
            if (need && gpsListener == null) startDirectGps() else if (!need && gpsListener != null) stopDirectGps()
            handler.postDelayed(this, GpsWatchdog.CHECK_EVERY_MS)
        }
    }

    @Suppress("MissingPermission")
    private fun startDirectGps() {
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) = onNewLocation(location, fromDirectGps = true)
            @Deprecated("Needed below API 29") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
            override fun onProviderEnabled(p: String) {}
            override fun onProviderDisabled(p: String) {}
        }
        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, UPDATE_MS, 0f, listener, Looper.getMainLooper())
            gpsListener = listener
            Log.i(TAG, "Fused location is quiet — also listening to the GPS chip directly")
        } catch (e: Exception) {
            Log.w(TAG, "Could not listen to GPS directly: ${e.message}")
        }
    }

    private fun stopDirectGps() {
        gpsListener?.let { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(it) }
        gpsListener = null
        Log.i(TAG, "Fused location is back — stopped the direct GPS listener")
    }

    // ─── Offline queue ───────────────────────────────────────────────────────
    // The upload and its retries are QueueFlusher's; the service only reacts to the queue changing.

    /** An SOS has just been put in the offline queue: show it, and if we are online, try to send it. */
    private fun onSosQueued() {
        broadcastSync()
        if (isNetworkAvailable()) flusher.requestFlush()
    }

    /** Tells open screens the queue or its upload state changed so they redraw. */
    private fun broadcastSync() {
        sendBroadcast(Intent(ACTION_SYNC_CHANGED).setPackage(packageName))
        handler.post { updateNotificationStatus(prefs.getLastLocation()?.accuracy) }
    }
}
