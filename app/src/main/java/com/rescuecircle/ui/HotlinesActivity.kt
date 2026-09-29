package com.rescuecircle.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityHotlinesBinding

class HotlinesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHotlinesBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHotlinesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBottomNavigation()
        setupHotlineCards()
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigation.selectedItemId = R.id.nav_home
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    finish()
                    true
                }
                R.id.nav_profile -> {
                    startActivity(Intent(this, ProfileActivity::class.java))
                    finish()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupHotlineCards() {
        // Set up click listeners for each hotline card to dial the number
        binding.card911.setOnClickListener {
            dialNumber("911")
        }

        binding.rowPolice.setOnClickListener {
            dialNumber("117")
        }

        binding.rowFire.setOnClickListener {
            dialNumber("160")
        }

        binding.root.findViewById<android.widget.LinearLayout>(R.id.rowDisaster)?.setOnClickListener {
            dialNumber("911")
        }
    }

    private fun dialNumber(phoneNumber: String) {
        try {
            val intent = Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:$phoneNumber")
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open dialer", Toast.LENGTH_SHORT).show()
        }
    }
}


