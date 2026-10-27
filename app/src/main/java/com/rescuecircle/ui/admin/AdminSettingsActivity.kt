package com.rescuecircle.ui.admin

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
import com.rescuecircle.map.CoverageArea
import com.rescuecircle.model.AdminSummary
import com.rescuecircle.model.AreaBorder
import com.rescuecircle.model.Areas
import com.rescuecircle.model.CommandCenter
import com.rescuecircle.model.CommandCenters
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.repository.FirestoreCommandCenterRepository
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

        // The Command Center approves admins and assigns their barangays
        val commandCenter = AdminScope.isCommandCenter(this)
        b.rowManageAdmins.visibility = if (commandCenter) View.VISIBLE else View.GONE
        b.dividerManageAdmins.visibility = b.rowManageAdmins.visibility
        b.rowManageAdmins.setOnClickListener { showAdmins() }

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

    private val accounts by lazy { FirestoreAccountRepository() }

    /** The Command Center's list of every admin; tapping one offers what can be done to it. */
    private fun showAdmins() {
        lifecycleScope.launch {
            val admins = try { accounts.admins() } catch (e: Exception) {
                Toast.makeText(this@AdminSettingsActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show(); return@launch
            }
            AlertDialog.Builder(this@AdminSettingsActivity).setTitle("Admins")
                .setItems(admins.map { "${it.name}\n${it.status}" }.toTypedArray()) { _, i -> adminActions(admins[i]) }
                .setNegativeButton("Close", null).show()
        }
    }

    private fun adminActions(a: AdminSummary) {
        val actions = buildList { if (!a.approved) add("Approve"); if (a.approved && !a.isCommandCenter) add("Assign barangay") }
        if (actions.isEmpty()) { Toast.makeText(this, "${a.name} is a Command Center: nothing to change", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(a.name).setItems(actions.toTypedArray()) { _, i ->
            if (actions[i] == "Approve") approve(a) else pickBarangayFor(a)
        }.setNegativeButton("Back") { _, _ -> showAdmins() }.show()
    }

    private fun approve(a: AdminSummary) {
        lifecycleScope.launch {
            try {
                accounts.approveAdmin(a.id)
                Toast.makeText(this@AdminSettingsActivity, "Approved ${a.name}", Toast.LENGTH_SHORT).show()
                showAdmins()
            } catch (e: Exception) {
                Toast.makeText(this@AdminSettingsActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** One of the 10 barangays, or none (that admin then sees every report). */
    private fun pickBarangayFor(a: AdminSummary) {
        val areas = CoverageArea.barangays(this).sortedBy { it.name }
        if (areas.isEmpty()) { Toast.makeText(this, "Barangay map missing", Toast.LENGTH_LONG).show(); return }
        val names = listOf("No barangay (sees every report)") + areas.map { it.name }
        var picked = areas.indexOfFirst { it.name == a.barangay } + 1   // 0 = none
        AlertDialog.Builder(this).setTitle("Barangay for ${a.name}")
            .setSingleChoiceItems(names.toTypedArray(), picked) { _, which -> picked = which }
            .setPositiveButton("Save") { _, _ -> assign(a, areas.getOrNull(picked - 1)) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Sets the barangay on the admin's account and keeps its station (used for "nearest station") in step. */
    private fun assign(a: AdminSummary, area: AreaBorder?) {
        lifecycleScope.launch {
            try {
                accounts.assignBarangay(a.id, area?.name)
                val centers = FirestoreCommandCenterRepository()
                if (area == null) centers.remove(a.id)
                else Areas.centroid(area)?.let { (lat, lon) ->
                    centers.save(CommandCenter(a.id, CommandCenters.barangayCenterName(area.name), "", lat, lon, a.name))
                }
                Toast.makeText(this@AdminSettingsActivity, "Saved for ${a.name}", Toast.LENGTH_SHORT).show()
                showAdmins()
            } catch (e: Exception) {
                Toast.makeText(this@AdminSettingsActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
