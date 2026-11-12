package com.rescuecircle.ui.report

import com.rescuecircle.utils.ErrorText
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.ui.showTopMessage
import com.rescuecircle.utils.AppScope
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.OfflineQueueManager
import com.rescuecircle.utils.PrefsManager
import com.rescuecircle.utils.SmsHelper
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends a finished [ReportDraft]: straight to Firestore when online, otherwise saved in the offline
 * queue with an SMS to the emergency contact. Closes [activity] once the report is safely handled.
 */
class ReportSubmitter(private val activity: AppCompatActivity, private val prefs: PrefsManager) {

    private fun isNetworkAvailable(): Boolean {
        val cm = activity.getSystemService(ConnectivityManager::class.java)
        val nw = cm.activeNetwork ?: return false
        val cap = cm.getNetworkCapabilities(nw) ?: return false
        // VALIDATED: Android has checked this network really reaches the internet. A Wi-Fi with no
        // internet, or mobile data with no load, is connected but not validated.
        return cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
               (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    /** [submitButton] is disabled while sending and restored if the server rejects the report. */
    fun submit(draft: ReportDraft, submitButton: Button) {
        // Firestore rules require the report's userId to be the signed-in user
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            activity.showTopMessage("Please sign in again to submit a report", long = true)
            return
        }

        submitButton.isEnabled = false
        submitButton.text = "Submitting…"

        val lastKnown = prefs.getLastLocation()?.let { it.latitude to it.longitude }
        val report = draft.toReport(uid, prefs.getDisplayName(), lastKnown, System.currentTimeMillis())

        if (!isNetworkAvailable()) {
            saveOffline(report)
            return
        }

        // ── ONLINE path: write directly to Firestore ───────────────────────────
        activity.lifecycleScope.launch {
            try {
                // Firestore keeps a write it can't send yet and sends it when the connection returns,
                // but its call only finishes once the server has answered. Don't leave the screen
                // stuck on "Submitting…" for that long.
                val answered = withTimeoutOrNull(SERVER_WAIT_MS) { FirebaseRepository.submitReport(report) }
                if (answered == null) {
                    Toast.makeText(
                        activity,
                        "📶 Still sending your report (the server is slow to answer). It is saved on this phone and will send by itself.",
                        Toast.LENGTH_LONG
                    ).show()
                    activity.finish()
                    return@launch
                }
                // Also flush any older offline items that haven't synced yet
                // (AppScope: must keep running after this screen closes)
                AppScope.launch {
                    try { FirebaseRepository.flushOfflineQueue(activity.applicationContext) }
                    catch (_: Exception) { /* keep in queue for next attempt */ }
                }
                Toast.makeText(activity, "✅ Incident reported successfully!", Toast.LENGTH_LONG).show()
                activity.finish()
            } catch (e: Exception) {
                // Network present but Firestore failed — show error, do NOT queue offline
                submitButton.isEnabled = true
                submitButton.text = "Send report"
                activity.showTopMessage("⚠️ Couldn't send the report. ${ErrorText.of(e)}", long = true)
            }
        }
    }

    private companion object {
        /** How long to wait for the server before telling the user the report will send later. */
        const val SERVER_WAIT_MS = 12_000L
    }

    /** OFFLINE path: save locally, and text a summary to the emergency contact as a fallback notice. */
    private fun saveOffline(report: OfflineQueueManager.OfflineReport) {
        OfflineQueueManager.queueReport(activity, report)

        val emergencyPhone = prefs.getEmergencyNumber()
        val texted = emergencyPhone.isNotBlank()
        if (texted) {
            SmsHelper.sendReportSms(
                context     = activity,
                phone       = emergencyPhone,
                displayName = report.userName,
                type        = report.type,
                description = report.description,
                lat         = report.latitude,
                lon         = report.longitude,
                victimName  = report.victimName
            )
        }

        Toast.makeText(
            activity,
            "📵 No internet. Your report is saved on this phone and will send by itself." +
                if (texted) "\nAn SMS was sent to your emergency contact." else "",
            Toast.LENGTH_LONG
        ).show()
        activity.finish()
    }
}
