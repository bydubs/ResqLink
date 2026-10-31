package com.rescuecircle.ui

import com.rescuecircle.ui.admin.paintStatusBar
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivityHotlinesBinding

class HotlinesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHotlinesBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHotlinesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        paintStatusBar(0xFF21252E.toInt())   // the page colour, so the top bar blends in

        binding.btnBack.setOnClickListener { finish() }
        setupHotlineCards()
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

        binding.rowDisaster.setOnClickListener { dialNumber("911") }
        binding.rowRedCross.setOnClickListener { dialNumber("143") }
        binding.rowMentalHealth.setOnClickListener { dialNumber("1800-1888-1553") }
    }

    private fun dialNumber(phoneNumber: String) {
        try {
            val intent = Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:$phoneNumber")
            }
            startActivity(intent)
        } catch (e: Exception) {
            showTopMessage("Could not open dialer")
        }
    }
}


