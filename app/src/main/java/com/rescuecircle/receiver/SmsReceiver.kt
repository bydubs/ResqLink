package com.rescuecircle.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import android.util.Log
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.NotificationHelper
import com.rescuecircle.utils.SmsHelper

/**
 * Intercepts all incoming SMS and looks for the RESCUE protocol:
 *   RESCUE|displayName|latitude|longitude
 *
 * On match:
 *   1. Updates member location in Firestore (if logged in)
 *   2. Shows a high-priority SOS notification
 *   3. Sends a local broadcast so MainActivity refreshes the map
 */
class SmsReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SmsReceiver"
        const val ACTION_SMS_RESCUE = "com.rescuecircle.SMS_RESCUE"
    }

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

        Log.d(TAG, "SMS from $phone: $body")

        // Try to parse RESCUE protocol
        val parts = SmsHelper.parseRescueSms(body.toString()) ?: return

        try {
            val name = parts[1].trim()
            val lat  = parts[2].trim().toDouble()
            val lon  = parts[3].trim().toDouble()

            Log.i(TAG, "RESCUE from $name at $lat,$lon")

            // 1. Update Firestore (non-blocking — fire and forget)
            if (FirebaseRepository.currentUser != null) {
                FirebaseRepository.updateMemberLocationByPhone(phone, lat, lon)
            }

            // 2. Show heads-up SOS notification
            NotificationHelper.showSosNotification(context, name, lat, lon)

            // 3. Broadcast to MainActivity for live map update
            context.sendBroadcast(Intent(ACTION_SMS_RESCUE).apply {
                putExtra("name",      name)
                putExtra("phone",     phone)
                putExtra("latitude",  lat)
                putExtra("longitude", lon)
            })

        } catch (e: Exception) {
            Log.e(TAG, "Parse error: ${e.message}")
        }
    }
}
