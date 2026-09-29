package com.rescuecircle.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.ui.admin.AdminDashboardActivity
import com.rescuecircle.utils.OfflineQueueManager

/**
 * Handles rescuecircle://sos?name=X&lat=Y&lon=Z&ts=T&reason=R deep-links
 * embedded in offline SOS SMS messages.
 *
 * When someone (admin or circle member) taps the link in the SMS,
 * this activity opens, auto-saves the SOS to Firestore, and shows
 * the sender's map location.
 */
class SosLinkActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val data: Uri? = intent?.data
        if (data == null) { finish(); return }

        val name   = data.getQueryParameter("name")   ?: "Unknown"
        val lat    = data.getQueryParameter("lat")?.toDoubleOrNull()  ?: 0.0
        val lon    = data.getQueryParameter("lon")?.toDoubleOrNull()  ?: 0.0
        val ts     = data.getQueryParameter("ts")?.toLongOrNull()     ?: System.currentTimeMillis()
        val reason = data.getQueryParameter("reason") ?: "SOS"
        val uid    = data.getQueryParameter("uid")    ?: name

        // ── Auto-save to Firestore (this device has internet) ─────────────────
        val sosData = OfflineQueueManager.OfflineSos(
            userId = uid, userName = name, latitude = lat, longitude = lon,
            reason = reason, timestamp = ts
        ).toMap() + ("source" to "sms_deeplink")
        val sosRequests = FirebaseFirestore.getInstance().collection("sos_requests")
        sosRequests
            .whereEqualTo("userId",    uid)
            .whereEqualTo("timestamp", ts)
            .get()
            .addOnSuccessListener { snap ->
                // Not already saved — write it now
                if (snap.isEmpty) sosRequests.add(sosData)
            }
            // Write anyway even if duplicate check fails
            .addOnFailureListener { sosRequests.add(sosData) }

        // ── Show confirmation UI ──────────────────────────────────────────────
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 80, 48, 48)
            setBackgroundColor(0xFF161515.toInt())
        }

        root.addView(TextView(this).apply {
            text = "🚨"; textSize = 60f; gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "SOS Saved to Admin"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt())
            textAlignment = android.view.View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER
            setPadding(0, 16, 0, 8)
        })
        root.addView(TextView(this).apply {
            text = "From: $name\nReason: $reason"; textSize = 14f
            setTextColor(0xFFAAAAAA.toInt()); gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        })

        val osmLink = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon&zoom=16"
        root.addView(TextView(this).apply {
            text = "📍 View on Map"; textSize = 14f; setTextColor(0xFF4FC3F7.toInt())
            gravity = Gravity.CENTER; setPadding(0, 0, 0, 32)
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(osmLink)))
            }
        })

        root.addView(android.widget.Button(this).apply {
            text = "Open Admin Dashboard"
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFFDF1D20.toInt())
            setOnClickListener {
                startActivity(Intent(this@SosLinkActivity, AdminDashboardActivity::class.java))
                finish()
            }
        })

        root.addView(TextView(this).apply {
            text = "✅ SOS data has been saved to the admin database"
            textSize = 12f; setTextColor(0xFF4CAF50.toInt()); gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        })

        setContentView(root)
    }
}


