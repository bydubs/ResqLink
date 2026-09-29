package com.rescuecircle.ui

import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.rescuecircle.repository.AccountRepository
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.R
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.PrefsManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class EditProfileActivity : AppCompatActivity() {

    private val accounts: AccountRepository by lazy { FirestoreAccountRepository() }

    private lateinit var etFullName: EditText
    private lateinit var etContact: EditText
    private lateinit var etOccupation: EditText
    private lateinit var etAddress: EditText
    private lateinit var etAllergies: EditText
    private lateinit var etEmergencyName: EditText
    private lateinit var etEmergencyNumber: EditText
    private lateinit var btnSave: MaterialButton

    private val bloodTypeIds = listOf(
        R.id.btApos, R.id.btAneg, R.id.btBpos, R.id.btBneg,
        R.id.btOpos, R.id.btOneg, R.id.btABpos, R.id.btABneg
    )
    private val bloodTypeLabels = listOf("A+", "A-", "B+", "B-", "O+", "O-", "AB+", "AB-")
    private var selectedBloodType = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_profile)

        etFullName        = findViewById(R.id.etFullName)
        etContact         = findViewById(R.id.etContact)
        etOccupation      = findViewById(R.id.etOccupation)
        etAddress         = findViewById(R.id.etAddress)
        etAllergies       = findViewById(R.id.etAllergies)
        etEmergencyName   = findViewById(R.id.etEmergencyName)
        etEmergencyNumber = findViewById(R.id.etEmergencyNumber)
        btnSave           = findViewById(R.id.btnSave)

        setupBloodTypeSelector()
        loadCurrentProfile()

        btnSave.setOnClickListener { saveChanges() }
        findViewById<CardView>(R.id.btnBack).setOnClickListener { finish() }
    }

    private fun setupBloodTypeSelector() {
        bloodTypeIds.forEachIndexed { i, id ->
            val tv = findViewById<TextView>(id)
            tv.setOnClickListener {
                selectedBloodType = bloodTypeLabels[i]
                updateBloodTypeUI()
            }
        }
    }

    private fun updateBloodTypeUI() {
        bloodTypeIds.forEachIndexed { i, id ->
            val tv = findViewById<TextView>(id)
            if (bloodTypeLabels[i] == selectedBloodType) {
                tv.setBackgroundColor(0xFFD32F2F.toInt())
                tv.setTextColor(0xFFFFFFFF.toInt())
            } else {
                tv.setBackgroundColor(0xFFEEEEEE.toInt())
                tv.setTextColor(0xFF555555.toInt())
            }
        }
    }

    private fun loadCurrentProfile() {
        lifecycleScope.launch {
            try {
                val profile = FirebaseRepository.fetchProfile()
                if (profile != null) {
                    etFullName.setText(profile["fullName"] as? String ?: "")
                    etContact.setText(profile["contact"] as? String ?: "")
                    etOccupation.setText(profile["occupation"] as? String ?: "")
                    etAddress.setText(profile["address"] as? String ?: "")
                    etAllergies.setText(profile["allergies"] as? String ?: "")
                    etEmergencyName.setText(profile["emergencyName"] as? String ?: "")
                    etEmergencyNumber.setText(profile["emergencyNumber"] as? String ?: "")

                    selectedBloodType = profile["bloodType"] as? String ?: ""
                    updateBloodTypeUI()
                }
            } catch (e: Exception) {
                Toast.makeText(this@EditProfileActivity, "Error loading profile: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun saveChanges() {
        val fullName = etFullName.text.toString().trim()
        val contact  = etContact.text.toString().trim()
        val address  = etAddress.text.toString().trim()

        if (fullName.isEmpty()) {
            etFullName.error = "Full name required"
            return
        }
        if (contact.isEmpty()) {
            etContact.error = "Contact required"
            return
        }
        if (address.isEmpty()) {
            etAddress.error = "Address required"
            return
        }

        btnSave.isEnabled = false
        btnSave.text = "Saving…"

        val uid = FirebaseRepository.uid
        if (uid == null) {
            Toast.makeText(this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show()
            btnSave.isEnabled = true
            btnSave.text = "Save Changes"
            return
        }

        lifecycleScope.launch {
            try {
                val updates = hashMapOf<String, Any>(
                    "fullName"        to fullName,
                    "contact"         to contact,
                    "occupation"      to etOccupation.text.toString().trim(),
                    "address"         to address,
                    "bloodType"       to selectedBloodType,
                    "allergies"       to etAllergies.text.toString().trim(),
                    "emergencyName"   to etEmergencyName.text.toString().trim(),
                    "emergencyNumber" to etEmergencyNumber.text.toString().trim(),
                    "updatedAt"       to System.currentTimeMillis()
                )

                accounts.updateProfile(uid, updates)

                // SOS texts use the numbers stored on the phone, not the Firebase profile, so
                // keep the local copy in step or the new emergency contact would never be texted.
                PrefsManager(this@EditProfileActivity).apply {
                    saveDisplayName(fullName)
                    savePhone(contact)
                    saveHomeAddress(address)
                    saveOccupation(updates["occupation"] as String)
                    saveBloodType(selectedBloodType)
                    saveAllergies(updates["allergies"] as String)
                    saveEmergencyName(updates["emergencyName"] as String)
                    saveEmergencyNumber(updates["emergencyNumber"] as String)
                }

                Toast.makeText(this@EditProfileActivity, "Profile updated successfully", Toast.LENGTH_SHORT).show()
                finish()
            } catch (e: Exception) {
                btnSave.isEnabled = true
                btnSave.text = "Save Changes"
                Toast.makeText(this@EditProfileActivity, e.message ?: "Failed to save profile", Toast.LENGTH_LONG).show()
            }
        }
    }
}

