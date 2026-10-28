package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.rescuecircle.R
import com.rescuecircle.ui.admin.AdminSignInActivity

/**
 * User/Admin selector screen (Screen 1).
 * NEW USER → LoginActivity (Sign In)
 * ADMIN LOG IN → AdminSignInActivity (button stays hidden until the logo is tapped 3 times)
 * 10 taps on the logo → CommandCenterSignUpActivity (the Command Center's own sign-up, its own collection)
 */
class RegisterActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        findViewById<View>(R.id.tvTerms).setOnClickListener { startActivity(Intent(this, TermsActivity::class.java)) }
        findViewById<MaterialButton>(R.id.btnNewUser).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }

        val adminButton = findViewById<MaterialButton>(R.id.btnAdminLogin)
        adminButton.setOnClickListener {
            startActivity(Intent(this, AdminSignInActivity::class.java))
        }
        var taps = 0
        var lastTap = 0L
        findViewById<View>(R.id.ivLogo).setOnClickListener {
            val now = SystemClock.elapsedRealtime()
            taps = if (now - lastTap > TAP_WINDOW_MS) 1 else taps + 1
            lastTap = now
            if (taps >= TAPS_FOR_COMMAND_CENTER) {
                taps = 0
                startActivity(Intent(this, CommandCenterSignUpActivity::class.java))
            } else if (taps >= TAPS_TO_REVEAL) adminButton.visibility = View.VISIBLE
        }
    }

    private companion object {
        const val TAPS_TO_REVEAL = 3
        const val TAPS_FOR_COMMAND_CENTER = 10
        const val TAP_WINDOW_MS = 1500L   // max gap between taps before the count restarts
    }
}
