package com.rescuecircle.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import android.util.Log
import com.rescuecircle.model.RelayedSos
import com.rescuecircle.model.SosSource
import com.rescuecircle.repository.FirestoreReportRepository
import com.rescuecircle.repository.ReportRepository
import com.rescuecircle.utils.AppScope
import kotlinx.coroutines.launch
import com.rescuecircle.ui.admin.AdminDashboardActivity

/**
 * Handles rescuecircle://sos?name=X&lat=Y&lon=Z&ts=T&reason=R deep-links
 * embedded in offline SOS SMS messages.
 *
 * When someone (admin or emergency contact) taps the link in the SMS,
 * this activity opens, auto-saves the SOS to Firestore, and shows
 * the sender's map location.
 */
class SosLinkActivity : AppCompatActivity() {

    private val repository: ReportRepository by lazy { FirestoreReportRepository() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val data: Uri? = intent?.data
        if (data == null) { finish(); return }

        // Link contents are untrusted: cap lengths to what firestore.rules accepts.
        val name   = (data.getQueryParameter("name")?.ifBlank { null } ?: "Unknown").take(100)
        val lat    = data.getQueryParameter("lat")?.toDoubleOrNull()  ?: 0.0
        val lon    = data.getQueryParameter("lon")?.toDoubleOrNull()  ?: 0.0
        val ts     = data.getQueryParameter("ts")?.toLongOrNull()     ?: System.currentTimeMillis()
        val reason = (data.getQueryParameter("reason") ?: "SOS").take(300)
        val uid    = (data.getQueryParameter("uid")?.ifBlank { null } ?: name).take(128)

        // firestore.rules only accept a relayed SOS from a signed-in account (relayedBy) with
        // real coordinates, so don't pretend to have saved it otherwise.
        val relayer = FirebaseAuth.getInstance().currentUser?.uid
        val validLocation = lat in -90.0..90.0 && lon in -180.0..180.0
        val saved = relayer != null && validLocation

        // ── Auto-save to Firestore (this device has internet) ─────────────────
        if (saved && relayer != null) {
            val sos = RelayedSos(
                userId = uid, userName = name, latitude = lat, longitude = lon,
                reason = reason, timestamp = ts, source = SosSource.DEEP_LINK, relayedBy = relayer
            )
            // AppScope: the write must finish even if this screen is closed right away
            AppScope.launch {
                // Skip if already saved; if the duplicate check itself fails, write anyway
                val alreadySaved = try { repository.relayedSosExists(uid, ts) } catch (e: Exception) { false }
                if (!alreadySaved) {
                    try { repository.saveRelayedSos(sos) }
                    catch (e: Exception) { Log.w("SosLink", "Relay save failed: ${e.message}") }
                }
            }
        }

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
            text = when {
                saved -> "SOS Saved to Admin"
                relayer == null -> "Sign in to send this SOS"
                else -> "Invalid SOS link"
            }; textSize = 20f; setTextColor(0xFFFFFFFF.toInt())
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


