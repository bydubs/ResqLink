package com.rescuecircle.ui.admin

import android.app.AlertDialog
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.Report
import com.rescuecircle.model.SosSource
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.routing.graph.PlaceLabel
import com.rescuecircle.utils.ErrorText
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.RelayGuard
import com.rescuecircle.utils.SmsHelper
import com.rescuecircle.utils.SosCode
import com.rescuecircle.utils.SosInbox
import kotlinx.coroutines.launch

/** Shows what an SOS code says and saves it as an SOS on confirmation. Used by the bell's SOS texts and the Reports screen's paste. */
object SosCodeSaver {
    /** The bell's rows for the SOS texts this phone has received and not saved yet; a tap opens [confirm]. */
    fun notices(activity: AppCompatActivity): List<Notice> {
        val now = System.currentTimeMillis()
        return SosInbox.all(activity).map { c ->
            val ageMin = ((now - c.atMs) / 60_000L).coerceAtLeast(0)
            Notice("SOS SMS", c.name.ifBlank { "Unknown" }, placeOf(c), "${ageMin}m ago", true) { confirm(activity, c) }
        }
    }

    private fun placeOf(c: SosCode.Decoded) = PlaceLabel.ofBundled(c.latitude, c.longitude) ?: SmsHelper.formatCoords(c.latitude, c.longitude)

    fun confirm(activity: AppCompatActivity, code: SosCode.Decoded) {
        val ageMin = ((System.currentTimeMillis() - code.atMs) / 60_000L).coerceAtLeast(0)
        val stale = if (ageMin * 60_000L > Report.EXPIRY_MS) "\n\nOlder than 95 minutes: the dashboard will not list it as active." else ""
        AlertDialog.Builder(activity).setTitle("Save this SOS?")
            .setMessage("${code.name.ifBlank { "Unknown" }}\n${placeOf(code)}\n$ageMin min ago$stale")
            .setPositiveButton("Save") { _, _ -> save(activity, code) }
            .setNegativeButton("Cancel", null).show()
    }

    /**
     * Saves the SOS the way a relayed text does (admin-only by the rules, repeats and floods dropped by
     * [RelayGuard]). A code carries no phone number, so it is filed under its own id and has no call-back number.
     */
    private fun save(activity: AppCompatActivity, code: SosCode.Decoded) {
        val relayer = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val id = "code-${code.name.uppercase()}-${code.atMs / 60_000L}"
        val repository = FirestoreReportRepository()
        activity.lifecycleScope.launch {
            val msg = try {
                when {
                    !FirebaseRepository.isAdmin() -> "Only approved admins can save an SOS code"
                    repository.relayedSosExists(id, code.atMs) -> "This SOS is already saved".also { SosInbox.remove(activity, code) }
                    !RelayGuard.shared.tryRelay(id, RelayGuard.fingerprint(code.latitude, code.longitude), System.currentTimeMillis()) ->
                        "Too many SOS saved just now. Try again in a few minutes."
                    else -> {
                        repository.saveRelayedSos(RelayedSos(
                            userId = id, userName = code.name.ifBlank { "Unknown" }.take(100),
                            latitude = code.latitude, longitude = code.longitude,
                            reason = "SOS code (pasted by admin)", timestamp = code.atMs,
                            source = SosSource.SMS, relayedBy = relayer
                        ))
                        SosInbox.remove(activity, code)
                        "SOS saved"
                    }
                }
            } catch (e: Exception) { ErrorText.of(e) }
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        }
    }
}
