package com.rescuecircle.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.*
import android.util.Log
import android.widget.Toast
import com.google.android.gms.location.*
import com.rescuecircle.model.CircleMember
import com.rescuecircle.model.LocationModel
import com.rescuecircle.utils.*

/**
 * LocationService — Foreground service that keeps GPS alive.
 */
class LocationService : Service() {

    companion object {
        private const val TAG              = "LocationService"
        private const val UPDATE_MS        = 10_000L 
        private const val FASTEST_MS       = 5_000L
        const val  ACTION_LOCATION_UPDATE  = "com.rescuecircle.MY_LOCATION"
        
        private const val SOS_MESSAGE_COUNT = 5
        private const val SOS_MESSAGE_DELAY_MS = 10_000L
    }

    private lateinit var fusedClient:      FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var prefs:            PrefsManager
    private lateinit var crashDetector:    CrashDetector
    private lateinit var shakeDetector:    ShakeDetector

    private var circleMembers: List<CircleMember> = emptyList()
    private var displayName:   String             = "User"
    
    private val handler = Handler(Looper.getMainLooper())
    private var sosRunnable: Runnable? = null
    private var messagesSent = 0

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
        NotificationHelper.createChannels(this)

        startForeground(
            NotificationHelper.NOTIF_SERVICE_ID,
            NotificationHelper.buildServiceNotification(this, "Acquiring high-precision location…")
        )

        displayName = prefs.getDisplayName()

        FirebaseRepository.listenToCircle { members ->
            circleMembers = members
            Log.d(TAG, "Circle updated: ${members.size} members")
        }

        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        buildLocationCallback()
        startLocationUpdates()

        // Set up crash detection
        crashDetector = CrashDetector(this) { force -> onCrashDetected(force) }
        crashDetector.start()

        // Set up shake-to-SOS detection
        shakeDetector = ShakeDetector(this) { onShakeDetected() }
        shakeDetector.start()

        Log.d(TAG, "LocationService started.")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Check if intent came from gesture launch
        if (intent?.getBooleanExtra("trigger_sos_gesture", false) == true) {
            onGestureSosDetected()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        crashDetector.stop()
        shakeDetector.stop()
        stopSosLoop()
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
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_MS)
            .setMinUpdateIntervalMillis(FASTEST_MS)
            .setWaitForAccurateLocation(true)
            .build()
        fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
    }

    private fun stopLocationUpdates() {
        fusedClient.removeLocationUpdates(locationCallback)
    }

    private fun onNewLocation(loc: Location) {
        val lat = loc.latitude
        val lon = loc.longitude
        val acc = loc.accuracy

        prefs.saveLastLocation(LocationModel(lat, lon, acc, System.currentTimeMillis()))

        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(
            NotificationHelper.NOTIF_SERVICE_ID,
            NotificationHelper.buildServiceNotification(
                this, "Precise: %.5f, %.5f".format(lat, lon)
            )
        )

        // Don't auto-send messages here unless SOS is active. 
        // triggerSos handles the loop.
        
        sendBroadcast(Intent(ACTION_LOCATION_UPDATE).apply {
            putExtra("latitude",  lat)
            putExtra("longitude", lon)
        })
    }

    private fun onCrashDetected(force: Float) {
        vibratePhone()
        startSosLoop("CRASH DETECTED!")
    }

    private fun onShakeDetected() {
        handler.post {
            Toast.makeText(this, "🚨 Shake SOS Activated!", Toast.LENGTH_LONG).show()
        }
        vibratePhone()
        startSosLoop("SHAKE-TO-SOS GESTURE DETECTED!")
    }
    
    private fun onGestureSosDetected() {
        handler.post {
            Toast.makeText(this, "🚨 Gesture SOS Activated!", Toast.LENGTH_LONG).show()
        }
        vibratePhone()
        startSosLoop("SCREEN-OFF GESTURE SOS!")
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

    private fun startSosLoop(reason: String) {
        stopSosLoop() // Reset any existing loop
        prefs.setEmergencyMode(true)
        messagesSent = 0
        
        sosRunnable = object : Runnable {
            override fun run() {
                if (messagesSent < SOS_MESSAGE_COUNT) {
                    sendOneSosMessage(reason)
                    messagesSent++
                    handler.postDelayed(this, SOS_MESSAGE_DELAY_MS)
                } else {
                    stopSosLoop()
                }
            }
        }
        handler.post(sosRunnable!!)
    }
    
    private fun stopSosLoop() {
        sosRunnable?.let { handler.removeCallbacks(it) }
        sosRunnable = null
    }

    private fun sendOneSosMessage(reason: String) {
        val loc = prefs.getLastLocation() ?: return
        val msg = "${SmsHelper.RESCUE_PREFIX}${displayName}|${loc.latitude}|${loc.longitude}" +
                  "\n\u26A0\uFE0F $reason\n" +
                  "https://www.openstreetmap.org/?mlat=${loc.latitude}&mlon=${loc.longitude}&zoom=16"

        circleMembers.forEach { m -> SmsHelper.sendSms(this, m.phone, msg) }
        Log.d(TAG, "SOS Message $messagesSent sent")
    }
}
