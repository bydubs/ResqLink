package com.rescuecircle.receiver

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.SmsMessage
import android.util.Log
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.SosSource
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.utils.AppScope
import com.rescuecircle.utils.SyncMonitor
import com.rescuecircle.utils.ResponderText
import com.rescuecircle.utils.PrefsManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.rescuecircle.BuildConfig
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.NotificationHelper
import com.rescuecircle.utils.RelayGuard
import com.rescuecircle.utils.SmsHelper
import com.rescuecircle.utils.SosCode
import com.rescuecircle.utils.SosInbox
import com.rescuecircle.ui.admin.AdminScope

/**
 * Intercepts all incoming SMS and looks for the RESCUE protocol (RESCUE|displayName|latitude|longitude)
 * or the "Ref ..." code every SOS text carries.
 *
 * On match:
 *   1. RESCUE protocol, device online and an approved admin → write SOS to Firestore so the dashboard
 *      sees it even though the sender was offline. A "Ref" text on an admin phone goes to the bell instead.
 *   2. Updates member location in Firestore (if logged in as user)
 *   3. Shows a high-priority SOS notification
 *   4. Sends a local broadcast so MainActivity refreshes the map
 */
class SmsReceiver : BroadcastReceiver() {

    private val repository: ReportRepository by lazy { FirestoreReportRepository() }

    companion object {
        private const val TAG = "SmsReceiver"
        /** 5 tries, waiting 5, 10, 20 and 40 s between them: about 75 s of weak signal is ridden out. */
        private const val MAX_SAVE_TRIES = 5
        const val ACTION_SMS_RESCUE = "com.rescuecircle.SMS_RESCUE"
        const val ACTION_SMS_RESPONDER = "com.rescuecircle.SMS_RESPONDER"
    }

    @SuppressLint("NewApi")
    override fun onReceive(context: Context, intent: Intent) {
        val bundle = intent.extras ?: return
        val pdus   = (bundle.get("pdus") as? Array<*>) ?: return
        val format = bundle.getString("format") ?: "3gpp"

        // Reassemble multi-part SMS
        val body  = StringBuilder()
        var phone = ""
        pdus.forEach { pdu ->
            val sms = SmsMessage.createFromPdu(pdu as ByteArray, format) ?: return@forEach
            if (phone.isEmpty()) phone = sms.originatingAddress ?: ""
            body.append(sms.messageBody)
        }

        if (BuildConfig.DEBUG) Log.d(TAG, "SMS from $phone: $body")

        // A responder's reply to this phone's own SOS: the app cannot reach the server offline, so the text is how it learns help is coming.
        // Only while this phone has an SOS of its own open, so a text that merely says so changes nothing on its own.
        ResponderText.parse(body.toString())?.let { heard ->
            val prefs = PrefsManager(context)
            if (prefs.isEmergencyMode() || SyncMonitor.status(context).hasPendingSos) {
                prefs.setSmsResponder(heard.stage, heard.responder, heard.eta, System.currentTimeMillis())
                context.sendBroadcast(Intent(ACTION_SMS_RESPONDER).setPackage(context.packageName))
            }
            return
        }

        // The RESCUE protocol, or the "Ref ..." code every SOS text carries (see SosCode)
        val parts = SmsHelper.parseRescueSms(body.toString())
        val code = if (parts == null) SosCode.decode(body.toString()) else null
        if (parts == null && code == null) return

        try {
            val name = (parts?.get(1) ?: code!!.name).trim()
            val lat  = parts?.get(2)?.trim()?.toDouble() ?: code!!.latitude
            val lon  = parts?.get(3)?.trim()?.toDouble() ?: code!!.longitude

            if (BuildConfig.DEBUG) Log.i(TAG, "RESCUE from $name at $lat,$lon")

            // A "Ref" text goes to the bell of an admin phone; a tap there saves it (SosCodeSaver). Nothing is saved by itself.
            if (code != null && AdminScope.knownAdmin(context)) SosInbox.add(context, code)

            // 1. If THIS device has internet → write SOS to Firestore directly.
            //    This bridges the gap: offline user sent SMS, admin (online) receives
            //    it and their app saves it to Firestore so dashboard shows it.
            val relayer = FirebaseRepository.uid   // rules require the relaying account's uid
            if (parts != null && relayer != null && phone.isNotEmpty() && lat in -90.0..90.0 && lon in -180.0..180.0 &&
                isNetworkAvailable(context)) {
                AppScope.launch {
                    // The server can be out of reach for a moment even with a connection (weak data): try again a few times
                    // rather than losing the SOS, which only exists as this text. The RelayGuard check comes after the read, so a retry is not a "repeat".
                    var waitMs = 5_000L
                    repeat(MAX_SAVE_TRIES) { attempt ->
                        try {
                            // Only an approved admin's phone may save a relayed SOS (firestore.rules)
                            if (!FirebaseRepository.isAdmin()) return@launch
                            // RelayGuard drops repeats and per-sender floods (a text can claim to be from anyone)
                            if (!RelayGuard.shared.tryRelay(phone, RelayGuard.fingerprint(lat, lon), System.currentTimeMillis())) return@launch
                            repository.saveRelayedSos(RelayedSos(
                                userId    = phone.take(128),        // use sender phone as id
                                userName  = name.take(100),
                                latitude  = lat,
                                longitude = lon,
                                reason    = "SMS SOS (offline sender)",
                                timestamp = System.currentTimeMillis(),
                                source    = SosSource.SMS,
                                relayedBy = relayer
                            ))
                            Log.i(TAG, "Auto-saved offline SOS to Firestore")
                            return@launch
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to auto-save SOS (try ${attempt + 1} of $MAX_SAVE_TRIES): ${e.message}")
                            if (attempt < MAX_SAVE_TRIES - 1) { delay(waitMs); waitMs *= 2 }
                        }
                    }
                }
            }

            // 3. Show heads-up SOS notification
            NotificationHelper.showSosNotification(context, name, lat, lon)

            // 4. Broadcast to MainActivity for live map update
            context.sendBroadcast(Intent(ACTION_SMS_RESCUE).apply {
                setPackage(context.packageName)   // only our own app may receive it
                putExtra("name",      name)
                putExtra("phone",     phone)
                putExtra("latitude",  lat)
                putExtra("longitude", lon)
            })

        } catch (e: Exception) {
            Log.e(TAG, "Parse error: ${e.message}")
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val nw = cm.activeNetwork ?: return false
        val cap = cm.getNetworkCapabilities(nw) ?: return false
        return cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
               cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}
