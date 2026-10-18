package com.rescuecircle.receiver

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log
import android.widget.Toast

/**
 * Receives the result of each outgoing SOS text. Sending used to be fire-and-forget, so a text
 * the phone refused (no signal, no SIM chosen, airplane mode) failed silently. Now a failure is
 * logged and the user is told.
 */
class SmsSentReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val to = maskedPhone(intent.getStringExtra(EXTRA_PHONE))
        if (resultCode == Activity.RESULT_OK) {
            Log.i(TAG, "SMS to $to accepted for sending")
            return
        }
        val reason = describe(resultCode)
        Log.e(TAG, "SMS to $to FAILED: $reason (code $resultCode)")
        Toast.makeText(context, "SOS text to $to failed: $reason", Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TAG = "SmsSent"
        const val ACTION_SMS_SENT = "com.rescuecircle.SMS_SENT"
        const val EXTRA_PHONE = "phone"

        /** The radio layer's "no SIM" result (SmsManager.RESULT_RIL_SIM_ABSENT, a hidden constant). */
        private const val RESULT_SIM_ABSENT = 32

        /** Keeps only the last 4 digits so the number isn't written to logs or toasts in full. */
        fun maskedPhone(phone: String?): String =
            phone?.takeIf { it.length > 4 }?.let { "…" + it.takeLast(4) } ?: "contact"

        fun describe(code: Int): String = when (code) {
            SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "generic failure (check SIM and default SMS SIM)"
            SmsManager.RESULT_ERROR_NO_SERVICE      -> "no mobile service"
            SmsManager.RESULT_ERROR_NULL_PDU        -> "invalid message"
            SmsManager.RESULT_ERROR_RADIO_OFF       -> "airplane mode or radio off"
            RESULT_SIM_ABSENT                       -> "no SIM card in the phone"
            else                                    -> "error $code"
        }
    }
}
