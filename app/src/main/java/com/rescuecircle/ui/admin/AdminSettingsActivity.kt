package com.rescuecircle.ui.admin

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminSettingsBinding
import com.rescuecircle.utils.FirebaseRepository

class AdminSettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminSettingsBinding.inflate(layoutInflater)
        setContentView(b.root)

        val prefs = getSharedPreferences("admin_prefs", MODE_PRIVATE)

        // Switches
        b.switchIncidentAlerts.isChecked = prefs.getBoolean("incident_alerts", true)
        b.switchResponseUpdates.isChecked = prefs.getBoolean("response_updates", true)

        b.switchIncidentAlerts.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("incident_alerts", on).apply()
            Toast.makeText(this, if (on) "Incident alerts ON" else "Incident alerts OFF", Toast.LENGTH_SHORT).show()
        }
        b.switchResponseUpdates.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("response_updates", on).apply()
            Toast.makeText(this, if (on) "Response updates ON" else "Response updates OFF", Toast.LENGTH_SHORT).show()
        }

        // Admin ID - show UID
        b.rowAdminId.setOnClickListener {
            val uid = FirebaseRepository.currentUser?.uid ?: "Not logged in"
            val email = FirebaseRepository.currentUser?.email ?: "—"
            AlertDialog.Builder(this)
                .setTitle("Admin Info")
                .setMessage("📧 Email: $email\n🔑 ID: $uid")
                .setPositiveButton("Copy ID") { _, _ ->
                    val clip = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clip.setPrimaryClip(android.content.ClipData.newPlainText("Admin ID", uid))
                    Toast.makeText(this, "ID copied!", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Close", null)
                .show()
        }

        // Department - change it
        b.rowDepartment.setOnClickListener {
            val current = prefs.getString("department", "—")
            AlertDialog.Builder(this)
                .setTitle("Current Department: $current")
                .setMessage("Do you want to change your department?")
                .setPositiveButton("Change") { _, _ ->
                    startActivity(Intent(this, AdminSelectDepartmentActivity::class.java))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Change Password
        b.rowChangePassword.setOnClickListener {
            val input = EditText(this).apply {
                hint = "Enter new password"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(48, 32, 48, 32)
            }
            AlertDialog.Builder(this)
                .setTitle("Change Password")
                .setView(input)
                .setPositiveButton("Update") { _, _ ->
                    val newPass = input.text.toString().trim()
                    if (newPass.length < 6) {
                        Toast.makeText(this, "Password must be at least 6 characters", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    FirebaseAuth.getInstance().currentUser?.updatePassword(newPass)
                        ?.addOnSuccessListener { Toast.makeText(this, "✅ Password updated!", Toast.LENGTH_SHORT).show() }
                        ?.addOnFailureListener { Toast.makeText(this, "Error: ${it.message}", Toast.LENGTH_SHORT).show() }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Sign Out
        b.rowSignOut.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Sign Out")
                .setMessage("Are you sure you want to sign out?")
                .setPositiveButton("Sign Out") { _, _ ->
                    prefs.edit()
                        .putBoolean("keep_signed_in", false)
                        .remove("department")
                        .apply()
                    FirebaseRepository.logout()
                    startActivity(Intent(this, AdminSignInActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    })
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        setupBottomNav()
    }

    private fun setupBottomNav() {
        b.adminBottomNav.selectedItemId = R.id.admin_nav_settings
        b.adminBottomNav.setOnItemSelectedListener {
            when (it.itemId) {
                R.id.admin_nav_home -> { startActivity(Intent(this, AdminDashboardActivity::class.java)); true }
                R.id.admin_nav_reports -> { startActivity(Intent(this, AdminReportsActivity::class.java)); true }
                R.id.admin_nav_tracking -> { startActivity(Intent(this, AdminTrackingActivity::class.java)); true }
                R.id.admin_nav_settings -> true
                else -> false
            }
        }
    }
}
