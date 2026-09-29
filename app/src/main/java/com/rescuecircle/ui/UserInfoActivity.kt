package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.repository.AccountRepository
import com.rescuecircle.repository.FirestoreAccountRepository
import kotlinx.coroutines.launch
import com.rescuecircle.R
import com.rescuecircle.utils.PrefsManager

class UserInfoActivity : AppCompatActivity() {

    private val accounts: AccountRepository by lazy { FirestoreAccountRepository() }

    private lateinit var etFullName: EditText
    private lateinit var etContact: EditText
    private lateinit var etOccupation: EditText
    private lateinit var etAddress: EditText
    private lateinit var etAllergies: EditText
    private lateinit var etEmergencyName: EditText
    private lateinit var etEmergencyNumber: EditText
    private lateinit var etEmergencyName2: EditText
    private lateinit var etEmergencyNumber2: EditText
    private lateinit var etEmergencyName3: EditText
    private lateinit var etEmergencyNumber3: EditText
    private lateinit var btnContinue: MaterialButton
    private lateinit var prefs: PrefsManager

    private var isEditMode = false

    private val bloodTypeIds = listOf(
        R.id.btApos, R.id.btAneg, R.id.btBpos, R.id.btBneg,
        R.id.btOpos, R.id.btOneg, R.id.btABpos, R.id.btABneg
    )
    private val bloodTypeLabels = listOf("A+", "A-", "B+", "B-", "O+", "O-", "AB+", "AB-")
    private var selectedBloodType = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_user_info)

        prefs = PrefsManager(this)
        isEditMode = intent.getBooleanExtra("is_edit_mode", false)

        etFullName         = findViewById(R.id.etFullName)
        etContact          = findViewById(R.id.etContact)
        etOccupation       = findViewById(R.id.etOccupation)
        etAddress          = findViewById(R.id.etAddress)
        etAllergies        = findViewById(R.id.etAllergies)
        etEmergencyName    = findViewById(R.id.etEmergencyName)
        etEmergencyNumber  = findViewById(R.id.etEmergencyNumber)
        etEmergencyName2   = findViewById(R.id.etEmergencyName2)
        etEmergencyNumber2 = findViewById(R.id.etEmergencyNumber2)
        etEmergencyName3   = findViewById(R.id.etEmergencyName3)
        etEmergencyNumber3 = findViewById(R.id.etEmergencyNumber3)
        btnContinue        = findViewById(R.id.btnContinue)

        if (isEditMode) {
            btnContinue.text = "Save Changes"
        }

        // Always load data from prefs if available to ensure sync
        loadExistingData()

        setupBloodTypeSelector()
        btnContinue.setOnClickListener { saveAndContinue() }
        findViewById<CardView>(R.id.btnBack).setOnClickListener { finish() }
    }

    private fun loadExistingData() {
        // Get display name from prefs or Firebase Auth
        val displayName = prefs.getDisplayName()
        val authName = FirebaseAuth.getInstance().currentUser?.displayName

        // Update header name with real name (not the placeholder)
        val tvUserName = findViewById<TextView>(R.id.tvUserName)
        val realName = when {
            displayName.isNotEmpty() && displayName != "User" -> displayName
            !authName.isNullOrEmpty() -> authName
            else -> ""
        }
        if (realName.isNotEmpty()) tvUserName?.text = realName

        // Set text field with existing name
        if (displayName != "User" && displayName.isNotEmpty()) {
            etFullName.setText(displayName)
        } else if (!authName.isNullOrEmpty()) {
            etFullName.setText(authName)
            etFullName.hint = authName
        } else {
            etFullName.hint = "Full Name"
        }
        
        etContact.setText(prefs.getPhone())
        etOccupation.setText(prefs.getOccupation())
        etAddress.setText(prefs.getHomeAddress())
        etAllergies.setText(prefs.getAllergies())

        // Emergency contact 1
        etEmergencyName.setText(prefs.getEmergencyName())
        etEmergencyNumber.setText(prefs.getEmergencyNumber())
        // Emergency contact 2
        etEmergencyName2.setText(prefs.getEmergencyName2())
        etEmergencyNumber2.setText(prefs.getEmergencyNumber2())
        // Emergency contact 3
        etEmergencyName3.setText(prefs.getEmergencyName3())
        etEmergencyNumber3.setText(prefs.getEmergencyNumber3())

        selectedBloodType = prefs.getBloodType()
        if (selectedBloodType.isNotEmpty()) {
            val index = bloodTypeLabels.indexOf(selectedBloodType)
            if (index != -1) updateBloodTypeUI(index)
        }
        
        // Update location display
        updateHeaderLocation()
    }
    
    private fun updateHeaderLocation() {
        val tvUserLocation = findViewById<TextView>(R.id.tvUserLocation)
        val savedAddress = prefs.getHomeAddress()
        
        if (savedAddress.isNotEmpty()) {
            // Show the saved address
            tvUserLocation.text = savedAddress
        } else {
            // Show "Unknown" if no address is saved
            tvUserLocation.text = "Unknown"
        }
    }

    private fun setupBloodTypeSelector() {
        bloodTypeIds.forEachIndexed { i, id ->
            val tv = findViewById<TextView>(id)
            tv.setOnClickListener {
                selectedBloodType = bloodTypeLabels[i]
                updateBloodTypeUI(i)
            }
        }
    }

    private fun updateBloodTypeUI(selectedIndex: Int) {
        bloodTypeIds.forEachIndexed { j, jId ->
            val other = findViewById<TextView>(jId)
            if (j == selectedIndex) {
                other.setBackgroundColor(0xFFD32F2F.toInt())
                other.setTextColor(0xFFFFFFFF.toInt())
            } else {
                other.setBackgroundColor(0xFFEEEEEE.toInt())
                other.setTextColor(0xFF555555.toInt())
            }
        }
    }

    private fun saveAndContinue() {
        val fullName      = etFullName.text.toString().trim()
        val contact       = etContact.text.toString().trim()
        val address       = etAddress.text.toString().trim()
        val occupation    = etOccupation.text.toString().trim()
        val allergies     = etAllergies.text.toString().trim()
        val emergencyNum  = etEmergencyNumber.text.toString().trim()
        val emergencyName = etEmergencyName.text.toString().trim()
        val emergencyNum2  = etEmergencyNumber2.text.toString().trim()
        val emergencyName2 = etEmergencyName2.text.toString().trim()
        val emergencyNum3  = etEmergencyNumber3.text.toString().trim()
        val emergencyName3 = etEmergencyName3.text.toString().trim()

        if (fullName.isEmpty()) { etFullName.error = "Full name required"; return }
        if (contact.isEmpty())  { etContact.error  = "Contact required";   return }
        if (address.isEmpty())  { etAddress.error  = "Address required";   return }

        btnContinue.isEnabled = false
        btnContinue.text = "Saving…"

        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return

        // Update local prefs
        prefs.saveDisplayName(fullName)
        prefs.savePhone(contact)
        prefs.saveHomeAddress(address)
        prefs.saveOccupation(occupation)
        prefs.saveBloodType(selectedBloodType)
        prefs.saveAllergies(allergies)
        prefs.saveEmergencyNumber(emergencyNum)
        prefs.saveEmergencyName(emergencyName)
        prefs.saveEmergencyNumber2(emergencyNum2)
        prefs.saveEmergencyName2(emergencyName2)
        prefs.saveEmergencyNumber3(emergencyNum3)
        prefs.saveEmergencyName3(emergencyName3)

        val data = hashMapOf(
            "fullName"         to fullName,
            "displayName"      to fullName,
            "contact"          to contact,
            "phone"            to contact,
            "occupation"       to occupation,
            "address"          to address,
            "bloodType"        to selectedBloodType,
            "allergies"        to allergies,
            "emergencyName"    to emergencyName,
            "emergencyNumber"  to emergencyNum,
            "emergencyName2"   to emergencyName2,
            "emergencyNumber2" to emergencyNum2,
            "emergencyName3"   to emergencyName3,
            "emergencyNumber3" to emergencyNum3,
            "role"             to "user",
            "updatedAt"        to System.currentTimeMillis()
        )

        lifecycleScope.launch {
            try {
                accounts.saveProfile(uid, data)
                if (isEditMode) {
                    Toast.makeText(this@UserInfoActivity, "Profile Updated", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    startActivity(Intent(this@UserInfoActivity, LoginSuccessActivity::class.java))
                    finishAffinity()
                }
            } catch (e: Exception) {
                btnContinue.isEnabled = true
                btnContinue.text = if (isEditMode) "Save Changes" else "Continue"
                Toast.makeText(this@UserInfoActivity, e.message ?: "Failed to save profile", Toast.LENGTH_LONG).show()
            }
        }
    }
}
