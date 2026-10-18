package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.auth.FirebaseAuth
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.repository.AccountRepository
import com.rescuecircle.repository.FirestoreAccountRepository
import kotlinx.coroutines.launch
import com.rescuecircle.R
import com.rescuecircle.utils.AuthErrorText
import com.rescuecircle.ui.admin.AdminDashboardActivity

/**
 * Sign In screen (Screen 2).
 * Sign In → checks role → Dashboard or UserInfo
 * Forgot Password → VerifyEmailActivity
 * Sign Up Here → CreateAccountActivity
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var mAuth: FirebaseAuth
    private val accounts: AccountRepository by lazy { FirestoreAccountRepository() }
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var btnSignIn: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        mAuth = FirebaseAuth.getInstance()

        etEmail   = findViewById(R.id.etEmail)
        etPassword = findViewById(R.id.etPassword)
        btnSignIn  = findViewById(R.id.btnSignIn)

        btnSignIn.setOnClickListener { attemptSignIn() }

        findViewById<TextView>(R.id.tvForgotPassword).setOnClickListener {
            startActivity(Intent(this, VerifyEmailActivity::class.java))
        }

        findViewById<TextView>(R.id.tvSignUp).setOnClickListener {
            startActivity(Intent(this, CreateAccountActivity::class.java))
        }

        findViewById<ImageButton>(R.id.btnGoogle).setOnClickListener {
            showTopMessage("Google Sign-In coming soon")
        }
        findViewById<ImageButton>(R.id.btnApple).setOnClickListener {
            showTopMessage("Apple Sign-In coming soon")
        }
        findViewById<ImageButton>(R.id.btnFacebook).setOnClickListener {
            showTopMessage("Facebook Sign-In coming soon")
        }
    }

    private fun attemptSignIn() {
        val email    = etEmail.text.toString().trim()
        val password = etPassword.text.toString().trim()

        if (email.isEmpty())    { etEmail.error    = "Email is required";    return }
        if (password.isEmpty()) { etPassword.error = "Password is required"; return }

        btnSignIn.isEnabled = false
        btnSignIn.text = "Signing in..."

        mAuth.signInWithEmailAndPassword(email, password)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val user = mAuth.currentUser
                    if (user != null && !user.isEmailVerified) {
                        showTopMessage("Please verify your email first. Check your inbox.", long = true)
                        mAuth.signOut()
                        btnSignIn.isEnabled = true
                        btnSignIn.text = "Sign In"
                        return@addOnCompleteListener
                    }
                    checkProfileAndNavigate(user?.uid)
                } else {
                    btnSignIn.isEnabled = true
                    btnSignIn.text = "Sign In"
                    showTopMessage(AuthErrorText.signIn(task.exception), long = true)
                }
            }
    }

    private fun checkProfileAndNavigate(uid: String?) {
        if (uid == null) return

        lifecycleScope.launch {
            // Any lookup failure falls back to the user flow, as before
            val info = try { accounts.getAccountInfo(uid) } catch (e: Exception) { null }

            // Same rule as the splash screen: an unapproved admin does not get in
            if (info?.awaitingApproval == true) {
                mAuth.signOut()
                showTopMessage("Your admin account is waiting for approval", long = true)
                btnSignIn.isEnabled = true
                btnSignIn.text = "Sign In"
                return@launch
            }

            val next = when {
                info == null -> LoginSuccessActivity::class.java
                info.isAdmin -> AdminDashboardActivity::class.java
                info.hasFullName -> LoginSuccessActivity::class.java
                else -> UserInfoActivity::class.java
            }
            startActivity(Intent(this@LoginActivity, next))
            finishAffinity()
        }
    }
}
