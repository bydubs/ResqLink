package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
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

        b.btnBack.setOnClickListener { finish() }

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

        b.rowContact.setOnClickListener { startActivity(Intent(this, HotlinesActivity::class.java)) }
        b.rowAbout.setOnClickListener { startActivity(Intent(this, AboutActivity::class.java)) }

        // Offline map
        b.rowOfflineMap.setOnClickListener { startActivity(Intent(this, OfflineMapActivity::class.java)) }

        // Logout button
        b.btnLogOut.setOnClickListener {
            prefs.setEmergencyMode(false)
            prefs.clearProfile()
            FirebaseRepository.logout()
            startActivity(Intent(this, LoginActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            })
        }
    }
}
