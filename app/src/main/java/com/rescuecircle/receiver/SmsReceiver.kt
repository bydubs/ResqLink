package com.rescuecircle.receiver

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.SmsMessage
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.BuildConfig
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.NotificationHelper
import com.rescuecircle.utils.OfflineQueueManager
import com.rescuecircle.utils.SmsHelper

/**
 * Intercepts all incoming SMS and looks for the RESCUE protocol:
 *   RESCUE|displayName|latitude|longitude
 *
 * On match:
 *   1. If this device has internet (admin phone) → write SOS to Firestore
 *      so the admin dashboard sees it even though the sender was offline.
 *   2. Updates member location in Firestore (if logged in as user)
 *   3. Shows a high-priority SOS notification
 *   4. Sends a local broadcast so MainActivity refreshes the map
 */
class SmsReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SmsReceiver"
        const val ACTION_SMS_RESCUE = "com.rescuecircle.SMS_RESCUE"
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

        // Try to parse RESCUE protocol
        val parts = SmsHelper.parseRescueSms(body.toString()) ?: return

        try {
            val name = parts[1].trim()
            val lat  = parts[2].trim().toDouble()
            val lon  = parts[3].trim().toDouble()

            if (BuildConfig.DEBUG) Log.i(TAG, "RESCUE from $name at $lat,$lon")

            // 1. If THIS device has internet → write SOS to Firestore directly.
            //    This bridges the gap: offline user sent SMS, admin (online) receives
            //    it and their app saves it to Firestore so dashboard shows it.
            val relayer = FirebaseRepository.uid   // rules require the relaying account's uid
            if (relayer != null && isNetworkAvailable(context)) {
                val sos = OfflineQueueManager.OfflineSos(
                    userId    = phone,                  // use sender phone as id
                    userName  = name,
                    latitude  = lat,
                    longitude = lon,
                    reason    = "SMS SOS (offline sender)"
                )
                FirebaseFirestore.getInstance().collection("sos_requests")
                    .add(sos.toMap() + mapOf("source" to "sms_received", "relayedBy" to relayer))
                    .addOnSuccessListener { Log.i(TAG, "Auto-saved offline SOS from $name to Firestore") }
                    .addOnFailureListener { e -> Log.e(TAG, "Failed to auto-save SOS: ${e.message}") }
            }

            // 2. Update Firestore member location (if logged in as user)
            if (FirebaseRepository.currentUser != null) {
                FirebaseRepository.updateMemberLocationByPhone(phone, lat, lon)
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
