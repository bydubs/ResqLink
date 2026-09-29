package com.rescuecircle.ui.admin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

/**
 * Shared location-readiness gate for the admin screens that need GPS (Tracking, Navigation).
 *
 * Two independent conditions must both hold before a subclass can use location:
 *  1. The runtime ACCESS_FINE_LOCATION permission (asked once; Android remembers the answer).
 *  2. The device's Location toggle, which can be switched off/on at any time — re-checked
 *     every time [ensureLocationReady] runs, and the admin is prompted again each time it's off.
 *
 * This was previously duplicated near-identically across AdminTrackingActivity and
 * AdminNavigationActivity; consolidated here so the two copies can't drift apart.
 */
abstract class LocationAwareAdminActivity : AppCompatActivity() {

    companion object {
        private const val LOCATION_PERM_CODE = 5501
    }

    private var locationOffDialogShowing = false

    /**
     * Whether this screen itself must request ACCESS_FINE_LOCATION. The first admin screen to
     * touch location in a session should request it (the admin flow — Login → Dashboard —
     * never passes through the regular-user screen that used to be the only place asking for
     * it); a screen only ever reached afterward (with permission already granted) can set this
     * to false and skip straight to the Location-services check.
     */
    protected open val requestsRuntimePermission: Boolean = true

    /** Dialog message shown when Location is off — lets each screen give screen-specific wording. */
    protected abstract val locationOffMessage: String

    /** Called once the runtime permission (if requested) and Location services are both ready. */
    protected abstract fun onLocationReady()

    /**
     * Entry point: call this from onCreate and onResume. Runs the permission/services checks
     * and calls [onLocationReady] if both already hold; otherwise prompts and returns — the
     * permission-result callback or the next [ensureLocationReady] call (e.g. on resume, after
     * the admin comes back from Settings) will pick up where this left off.
     */
    protected fun ensureLocationReady() {
        if (requestsRuntimePermission) {
            val fineGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fineGranted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    LOCATION_PERM_CODE
                )
                return
            }
        }

        if (!isLocationServicesEnabled()) {
            promptEnableLocationServices()
            return
        }

        onLocationReady()
    }

    /** Exposed so a subclass can do a one-off re-check mid-session (e.g. right before a
     *  network call), without going through the full [ensureLocationReady] gate. */
    protected fun isLocationServicesEnabled(): Boolean =
        LocationManagerCompat.isLocationEnabled(getSystemService(LOCATION_SERVICE) as LocationManager)

    protected fun promptEnableLocationServices() {
        if (locationOffDialogShowing) return
        locationOffDialogShowing = true
        AlertDialog.Builder(this)
            .setTitle("Location Is Off")
            .setMessage(locationOffMessage)
            .setCancelable(false)
            .setPositiveButton("Turn On") { _, _ ->
                locationOffDialogShowing = false
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            .setNegativeButton("Not Now") { _, _ -> locationOffDialogShowing = false }
            .show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != LOCATION_PERM_CODE) return

        val idx = permissions.indexOf(Manifest.permission.ACCESS_FINE_LOCATION)
        val granted = idx >= 0 && grantResults.getOrNull(idx) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            ensureLocationReady()
        } else {
            AlertDialog.Builder(this)
                .setTitle("Location Permission Required")
                .setMessage(
                    "RescueCircle needs your location to show it on the map and calculate " +
                    "routes to incidents. Without it, \"Get Route\" cannot work.\n\n" +
                    "Please grant location permission in App Settings."
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }
}
