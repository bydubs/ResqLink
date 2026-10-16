package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivitySettingsBinding
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.PrefsManager

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        setupBottomNavigation()

        // Notification switch
        b.switchNotifications.isChecked = true
        b.switchNotifications.setOnCheckedChangeListener { _, isChecked ->
            showTopMessage(if (isChecked) "Notifications ON" else "Notifications OFF")
        }

        // Alert sound switch
        b.switchAlertSound.isChecked = true
        b.switchAlertSound.setOnCheckedChangeListener { _, isChecked ->
            showTopMessage(if (isChecked) "Alert Sound ON" else "Alert Sound OFF")
        }

        // Privacy switch
        b.switchPrivacy.isChecked = true
        b.switchPrivacy.setOnCheckedChangeListener { _, isChecked ->
            showTopMessage(if (isChecked) "Privacy ON" else "Privacy OFF")
        }

        // Offline map
        b.rowOfflineMap.setOnClickListener { startActivity(Intent(this, OfflineMapActivity::class.java)) }

        // Logout button
        b.btnLogOut.setOnClickListener {
            prefs.setEmergencyMode(false)
            FirebaseRepository.logout()
            startActivity(Intent(this, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
        }
    }

    private fun setupBottomNavigation() {
        b.bottomNavigation.selectedItemId = R.id.nav_settings
        b.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_settings -> true
                R.id.nav_profile -> {
                    startActivity(Intent(this, ProfileActivity::class.java))
                    finish()
                    true
                }
                else -> false
            }
        }
    }
}
