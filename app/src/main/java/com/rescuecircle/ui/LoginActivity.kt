package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.databinding.ActivityLoginBinding
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.PrefsManager
import kotlinx.coroutines.launch

/**
 * SafeTrack-style login screen.
 * Tabs switch between Sign In and Register (opens RegisterActivity).
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var b: ActivityLoginBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b     = ActivityLoginBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        // Tab buttons
        b.btnTabSignIn.setOnClickListener   { /* already on sign-in, no-op */ }
        b.btnTabRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        b.tvForgotPassword.setOnClickListener {
            Toast.makeText(this, "Password reset email will be sent.", Toast.LENGTH_SHORT).show()
            // Optional: FirebaseAuth.sendPasswordResetEmail(email)
        }

        b.btnLogin.setOnClickListener { attemptLogin() }

        // Social buttons (stub — integrate FirebaseUI or custom OAuth as needed)
        b.btnGoogle.setOnClickListener {
            Toast.makeText(this, "Google Sign-In coming soon", Toast.LENGTH_SHORT).show()
        }
        b.btnApple.setOnClickListener {
            Toast.makeText(this, "Apple Sign-In coming soon", Toast.LENGTH_SHORT).show()
        }
    }

    private fun attemptLogin() {
        val email    = b.etEmail.text.toString().trim()
        val password = b.etPassword.text.toString().trim()

        if (!b.cbConsent.isChecked) {
            Toast.makeText(this, "Please accept the Privacy Policy to continue.", Toast.LENGTH_SHORT).show()
            return
        }
        if (email.isEmpty())    { b.etEmail.error    = "Enter your email";    return }
        if (password.isEmpty()) { b.etPassword.error = "Enter your password"; return }

        setLoading(true)
        lifecycleScope.launch {
            try {
                val user    = FirebaseRepository.login(email, password)
                val profile = FirebaseRepository.fetchProfile()
                prefs.saveDisplayName(profile?.get("displayName") as? String ?: user.email ?: "User")
                prefs.savePhone(profile?.get("phone") as? String ?: "")
                startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                finishAffinity()
            } catch (e: Exception) {
                setLoading(false)
                Toast.makeText(this@LoginActivity, "Sign in failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setLoading(on: Boolean) {
        b.progressBar.visibility = if (on) View.VISIBLE else View.GONE
        b.btnLogin.isEnabled     = !on
    }
}
