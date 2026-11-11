package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.databinding.ActivityAdminSettingsBinding
import com.rescuecircle.map.BarangayNumbers
import com.rescuecircle.utils.FirebaseRepository

class AdminSettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminSettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        paintStatusBar(0xFF1A202B.toInt())   // the top of the screen's background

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

        // What the subtitles say comes from the account, not from a sample
        b.tvAdminIdSub.text = FirebaseRepository.currentUser?.email ?: "Not signed in"
        b.tvDepartmentSub.text = when {
            AdminScope.isCommandCenter(this) -> "Command Center"
            AdminScope.agency(this) != null -> AdminScope.agency(this)!!.let { if (it.code.equals(it.department, ignoreCase = true)) it.department else "${it.department} · ${it.code}" }
            else -> "Not chosen yet"
        }

        // Offline map
        b.rowOfflineMap.setOnClickListener {
            startActivity(Intent(this, com.rescuecircle.ui.OfflineMapActivity::class.java))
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

        // My Barangay is assigned by the Command Center; it cannot be picked here
        b.tvBarangaySub.text = when {
            AdminScope.isCommandCenter(this) -> "Command Center: every barangay"
            AdminScope.barangay(this) != null -> "Assigned by the Command Center: ${AdminScope.barangay(this)}"
            else -> "Not assigned yet: you see every report"
        }
        b.rowCommandCenter.setOnClickListener {
            Toast.makeText(this, "Only the Command Center can change a barangay", Toast.LENGTH_SHORT).show()
        }

        // The barangay admin's number: saved for the barangay, it is where users' SOS fallback texts go
        val myBarangay = AdminScope.barangay(this)
        b.rowAdminNumber.visibility = if (myBarangay != null) View.VISIBLE else View.GONE
        b.dividerAdminNumber.visibility = b.rowAdminNumber.visibility
        if (myBarangay != null) {
            fun show() { b.tvAdminNumberSub.text = BarangayNumbers.load(this)[myBarangay] ?: "Not set" }
            show()
            lifecycleScope.launch { BarangayNumbers.refresh(this@AdminSettingsActivity); show() }
            b.rowAdminNumber.setOnClickListener {
                val input = EditText(this).apply {
                    hint = "09XXXXXXXXX"
                    inputType = android.text.InputType.TYPE_CLASS_PHONE
                    setText(BarangayNumbers.load(this@AdminSettingsActivity)[myBarangay])
                    setPadding(48, 32, 48, 32)
                    setTextColor(context.getColor(com.rescuecircle.R.color.ccc_text)); setHintTextColor(context.getColor(com.rescuecircle.R.color.ccc_muted))
                }
                AlertDialog.Builder(this).setTitle("Admin number for $myBarangay").setView(input)
                    .setPositiveButton("Save") { _, _ ->
                        val num = input.text.toString().trim()
                        // Same check SosDispatcher makes before it texts; a blank clears the number
                        if (num.isNotEmpty() && !(Regex("\\+?[0-9][0-9 ()-]*").matches(num) && num.count { it.isDigit() } in 10..13)) {
                            Toast.makeText(this, "Enter a valid phone number", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        lifecycleScope.launch {
                            try { BarangayNumbers.save(this@AdminSettingsActivity, myBarangay, num); show() }
                            catch (e: Exception) { Toast.makeText(this@AdminSettingsActivity, ErrorText.of(e), Toast.LENGTH_SHORT).show() }
                        }
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        }

        // The Command Center approves admins and assigns their barangays
        val commandCenter = AdminScope.isCommandCenter(this)
        b.rowManageAdmins.visibility = if (commandCenter) View.VISIBLE else View.GONE
        b.dividerManageAdmins.visibility = b.rowManageAdmins.visibility
        b.rowManageAdmins.setOnClickListener { startActivity(Intent(this, CommandCenterActivity::class.java)) }

        // Change Password
        b.rowChangePassword.setOnClickListener {
            val input = EditText(this).apply {
                hint = "Enter new password"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(48, 32, 48, 32)
                setTextColor(context.getColor(com.rescuecircle.R.color.ccc_text)); setHintTextColor(context.getColor(com.rescuecircle.R.color.ccc_muted))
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
                        ?.addOnFailureListener { Toast.makeText(this, ErrorText.of(it), Toast.LENGTH_SHORT).show() }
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
                    AdminScope.forget(this)
                    FirebaseRepository.logout()
                    startActivity(Intent(this, AdminSignInActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    })
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        b.btnBack.setOnClickListener { finish() }
    }
}
