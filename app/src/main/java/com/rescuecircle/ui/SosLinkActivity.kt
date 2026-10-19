package com.rescuecircle.ui

import com.rescuecircle.utils.FirebaseRepository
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
import com.rescuecircle.utils.RelayGuard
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
        val canTry = relayer != null && validLocation
        // A link can carry any name/position, so repeats and floods from one sender are dropped
        val allowed = canTry &&
            RelayGuard.shared.tryRelay(uid, RelayGuard.fingerprint(lat, lon), System.currentTimeMillis())

        // What the screen says follows what actually happened, not what we hoped would
        val titleView = TextView(this).apply {
            text = when {
                relayer == null -> "Sign in to send this SOS"
                !validLocation  -> "Invalid SOS link"
                !allowed        -> "This SOS was already sent"
                else            -> "Saving SOS…"
            }
        }
        val statusView = TextView(this)

        // ── Auto-save to Firestore (this device has internet) ─────────────────
        if (allowed && relayer != null) {
            val sos = RelayedSos(
                userId = uid, userName = name, latitude = lat, longitude = lon,
                reason = reason, timestamp = ts, source = SosSource.DEEP_LINK, relayedBy = relayer
            )
            // AppScope: the write must finish even if this screen is closed right away
            AppScope.launch {
                // Skip if already saved; if the duplicate check itself fails, write anyway
                // Only an approved admin's phone may save a relayed SOS (firestore.rules)
                val isAdmin = try { FirebaseRepository.isAdmin() } catch (e: Exception) { false }
                val alreadySaved = isAdmin && try { repository.relayedSosExists(uid, ts) } catch (e: Exception) { false }
                val outcome = when {
                    !isAdmin -> SaveOutcome.NOT_RESPONDER
                    alreadySaved -> SaveOutcome.ALREADY
                    else -> try { repository.saveRelayedSos(sos); SaveOutcome.SAVED }
                            catch (e: Exception) { Log.w("SosLink", "Relay save failed: ${e.message}"); SaveOutcome.FAILED }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    titleView.text = when (outcome) {
                        SaveOutcome.SAVED   -> "SOS Saved to Admin"
                        SaveOutcome.ALREADY -> "This SOS was already sent"
                        SaveOutcome.FAILED  -> "Could not send this SOS"
                        SaveOutcome.NOT_RESPONDER -> "Only responders can send this SOS"
                    }
                    statusView.text = when (outcome) {
                        SaveOutcome.SAVED   -> "✅ SOS data has been saved to the admin database"
                        SaveOutcome.ALREADY -> "✅ The admin database already has it"
                        SaveOutcome.FAILED  -> "⚠️ Check your connection and try again"
                        SaveOutcome.NOT_RESPONDER -> "⚠️ This account is not an approved responder. Call the person or the hotline."
                    }
                    statusView.setTextColor(if (outcome == SaveOutcome.FAILED || outcome == SaveOutcome.NOT_RESPONDER) 0xFFFF8A65.toInt() else 0xFF4CAF50.toInt())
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
        root.addView(titleView.apply {
            textSize = 20f; setTextColor(0xFFFFFFFF.toInt())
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

        root.addView(statusView.apply {
            textSize = 12f; setTextColor(0xFF4CAF50.toInt()); gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        })

        setContentView(root)
    }
}

/** How saving a relayed SOS ended, so the screen can say so. */
private enum class SaveOutcome { SAVED, ALREADY, FAILED, NOT_RESPONDER }

