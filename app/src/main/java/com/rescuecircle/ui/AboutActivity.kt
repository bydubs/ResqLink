package com.rescuecircle.ui

import com.rescuecircle.ui.admin.paintStatusBar
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivityAboutBinding

/** What ResQLink does with location, and the way to the Terms and Agreement. */
class AboutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(b.root)
        paintStatusBar(0xFF21252E.toInt())   // the page colour, so the top bar blends in
        b.btnBack.setOnClickListener { finish() }
        b.btnTerms.setOnClickListener { startActivity(Intent(this, TermsActivity::class.java)) }
    }
}
