package com.rescuecircle.ui.main

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Asks for the permissions the home screen needs, in order: location, SMS and notifications first
 * (see [PermissionPlan]), then — on Android 10+ — background location with an explanation, and starts
 * the location service once location is granted. The rules are [PermissionPlan]'s; this is the
 * dialogs and the request plumbing.
 */
class PermissionFlow(
    private val activity: AppCompatActivity,
    /** Called once location is available, to start the location service. */
    private val onLocationReady: () -> Unit
) {
    /** Starts the flow: requests what is missing, or goes straight on if everything is granted. */
    fun start() {
        val needed = PermissionPlan.missing(Build.VERSION.SDK_INT) { granted(it) }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(activity, needed.toTypedArray(), PERM_CODE)
        } else {
            // Fine location already granted — ask for background location if not yet granted
            requestBackgroundLocationIfNeeded()
            onLocationReady()
        }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    /** On Android 10+ request background location AFTER fine location is granted. */
    private fun requestBackgroundLocationIfNeeded() {
        val bgPerm = Manifest.permission.ACCESS_BACKGROUND_LOCATION
        if (!PermissionPlan.needsBackgroundLocation(Build.VERSION.SDK_INT, granted(bgPerm))) return
        // Show rationale before requesting
        AlertDialog.Builder(activity)
            .setTitle("Background Location")
            .setMessage(
                "RescueCircle needs background location so it can track your position " +
                "and send SOS alerts even when the screen is off.\n\n" +
                "Please select \"Allow all the time\" on the next screen."
            )
            .setPositiveButton("OK") { _, _ ->
                ActivityCompat.requestPermissions(activity, arrayOf(bgPerm), PERM_BACKGROUND_CODE)
            }
            .setNegativeButton("Skip", null)
            .show()
    }

    /** Forward the activity's onRequestPermissionsResult here. */
    fun onResult(code: Int, results: IntArray) {
        when (code) {
            PERM_CODE -> {
                // Ask the system, not the results array: the request only lists permissions that
                // were still missing, so location already being granted would look "denied" here.
                if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                    requestBackgroundLocationIfNeeded()
                    onLocationReady()
                } else {
                    showLocationDeniedDialog()
                }
            }
            PERM_BACKGROUND_CODE -> {
                // Background location granted/denied — service already running, just log
                val ok = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
                android.util.Log.d("MainActivity", "Background location granted: $ok")
            }
        }
    }

    /** Location denied — explain why it's needed and offer the app's settings. */
    private fun showLocationDeniedDialog() {
        AlertDialog.Builder(activity)
            .setTitle("Location Permission Required")
            .setMessage(
                "RescueCircle needs location access to show your position on the map " +
                "and send your coordinates during an SOS emergency.\n\n" +
                "Please grant location permission in App Settings to use this app."
            )
            .setPositiveButton("Open Settings") { _, _ ->
                activity.startActivity(
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = android.net.Uri.fromParts("package", activity.packageName, null)
                    }
                )
            }
            .setNegativeButton("Dismiss", null)
            .show()
    }

    private companion object {
        const val PERM_CODE = 200
        const val PERM_BACKGROUND_CODE = 201
    }
}
