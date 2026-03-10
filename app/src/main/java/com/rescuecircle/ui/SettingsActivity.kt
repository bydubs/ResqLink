package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivitySettingsBinding
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.PrefsManager

class SettingsActivity : AppCompatActivity() {

    private lateinit var b:     ActivitySettingsBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b     = ActivitySettingsBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        setupProfileDisplay()
        setupGenderSpinner()
        loadPersonalDetails()

        b.btnSavePhone.setOnClickListener {
            val newPhone = b.etNewPhone.text.toString().trim()
            if (newPhone.isEmpty()) { b.etNewPhone.error = "Required"; return@setOnClickListener }
            prefs.savePhone(newPhone)
            b.tvPhone.text = "Phone: $newPhone"
            Toast.makeText(this, "Phone updated!", Toast.LENGTH_SHORT).show()
        }

        b.btnSaveDetails.setOnClickListener {
            savePersonalDetails()
        }

        b.btnLogout.setOnClickListener {
            prefs.setEmergencyMode(false)
            FirebaseRepository.logout()
            startActivity(Intent(this, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
        }
    }

    private fun setupProfileDisplay() {
        val user = FirebaseRepository.currentUser
        b.tvEmail.text    = "Email: ${user?.email ?: "—"}"
        b.tvUsername.text  = "Name: ${prefs.getDisplayName()}"
        b.tvPhone.text     = "Phone: ${prefs.getPhone()}"
    }

    private fun setupGenderSpinner() {
        val genders = arrayOf("Not specified", "Male", "Female", "Other")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, genders)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        b.spinnerGender.adapter = adapter
    }

    private fun loadPersonalDetails() {
        val age = prefs.getAge()
        val gender = prefs.getGender()
        val home = prefs.getHomeAddress()
        val work = prefs.getWorkAddress()

        b.tvAgeGender.text = "Age: ${age.ifEmpty { "—" }}, Gender: ${gender.ifEmpty { "—" }}"
        b.tvHomeAddress.text = "Home: ${home.ifEmpty { "—" }}"
        b.tvWorkAddress.text = "Work: ${work.ifEmpty { "—" }}"

        b.etAge.setText(age)
        b.etHomeAddress.setText(home)
        b.etWorkAddress.setText(work)

        val genders = arrayOf("Not specified", "Male", "Female", "Other")
        val genderIndex = genders.indexOf(gender)
        if (genderIndex >= 0) {
            b.spinnerGender.setSelection(genderIndex)
        }
    }

    private fun savePersonalDetails() {
        val age = b.etAge.text.toString().trim()
        val gender = b.spinnerGender.selectedItem.toString()
        val home = b.etHomeAddress.text.toString().trim()
        val work = b.etWorkAddress.text.toString().trim()

        prefs.saveAge(age)
        prefs.saveGender(gender)
        prefs.saveHomeAddress(home)
        prefs.saveWorkAddress(work)

        // Refresh display
        b.tvAgeGender.text = "Age: ${age.ifEmpty { "—" }}, Gender: ${gender.ifEmpty { "—" }}"
        b.tvHomeAddress.text = "Home: ${home.ifEmpty { "—" }}"
        b.tvWorkAddress.text = "Work: ${work.ifEmpty { "—" }}"

        Toast.makeText(this, "Personal details updated!", Toast.LENGTH_SHORT).show()
    }
}
