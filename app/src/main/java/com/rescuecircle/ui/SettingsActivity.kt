package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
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

        val user = FirebaseRepository.currentUser
        b.tvEmail.text    = "Email: ${user?.email ?: "—"}"
        b.tvUsername.text  = "Name: ${prefs.getDisplayName()}"
        b.tvPhone.text     = "Phone: ${prefs.getPhone()}"

        b.btnSavePhone.setOnClickListener {
            val newPhone = b.etNewPhone.text.toString().trim()
            if (newPhone.isEmpty()) { b.etNewPhone.error = "Required"; return@setOnClickListener }
            prefs.savePhone(newPhone)
            b.tvPhone.text = "Phone: $newPhone"
            Toast.makeText(this, "Phone updated!", Toast.LENGTH_SHORT).show()
        }

        b.btnLogout.setOnClickListener {
            prefs.setEmergencyMode(false)
            FirebaseRepository.logout()
            startActivity(Intent(this, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
        }
    }
}
