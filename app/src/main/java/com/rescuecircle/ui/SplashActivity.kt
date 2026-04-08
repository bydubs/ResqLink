package com.rescuecircle.ui

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.R
import com.rescuecircle.utils.FirebaseRepository

/**
 * Splash screen routes to:
 *   - MainActivity (with auto-SOS if launched while locked)
 *   - LoginActivity otherwise
 */
@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        // Detect if the app was launched from a screen-off gesture (device is locked)
        val kgm = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isLocked = kgm.isKeyguardLocked

        Handler(Looper.getMainLooper()).postDelayed({
            if (FirebaseRepository.currentUser != null) {
                val intent = Intent(this, MainActivity::class.java)
                if (isLocked) {
                    // Pass a flag to MainActivity to trigger SOS immediately
                    intent.putExtra("trigger_sos_gesture", true)
                }
                startActivity(intent)
            } else {
                startActivity(Intent(this, LoginActivity::class.java))
            }
            finish()
        }, 1500)
    }
}
