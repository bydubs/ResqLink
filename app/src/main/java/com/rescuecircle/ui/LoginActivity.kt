package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.R
import com.rescuecircle.ui.admin.AdminDashboardActivity

/**
 * Sign In screen (Screen 2).
 * Sign In → checks role → Dashboard or UserInfo
 * Forgot Password → VerifyEmailActivity
 * Sign Up Here → CreateAccountActivity
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var mAuth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var btnSignIn: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        mAuth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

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
            Toast.makeText(this, "Google Sign-In coming soon", Toast.LENGTH_SHORT).show()
        }
        findViewById<ImageButton>(R.id.btnApple).setOnClickListener {
            Toast.makeText(this, "Apple Sign-In coming soon", Toast.LENGTH_SHORT).show()
        }
        findViewById<ImageButton>(R.id.btnFacebook).setOnClickListener {
            Toast.makeText(this, "Facebook Sign-In coming soon", Toast.LENGTH_SHORT).show()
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
                        Toast.makeText(this, "Please verify your email first. Check your inbox.", Toast.LENGTH_LONG).show()
                        mAuth.signOut()
                        btnSignIn.isEnabled = true
                        btnSignIn.text = "Sign In"
                        return@addOnCompleteListener
                    }
                    checkProfileAndNavigate(user?.uid)
                } else {
                    btnSignIn.isEnabled = true
                    btnSignIn.text = "Sign In"
                    Toast.makeText(this, task.exception?.message ?: "Sign in failed", Toast.LENGTH_LONG).show()
                }
            }
    }

    private fun checkProfileAndNavigate(uid: String?) {
        if (uid == null) return

        // First check if user is admin (in admins collection)
        db.collection("admins").document(uid).get()
            .addOnSuccessListener { adminDoc ->
                if (adminDoc.exists()) {
                    // User is admin → go to admin dashboard
                    startActivity(Intent(this, AdminDashboardActivity::class.java))
                    finishAffinity()
                } else {
                    // Not admin, check regular user collection
                    db.collection("users").document(uid).get()
                        .addOnSuccessListener { userDoc ->
                            when {
                                userDoc.exists() && userDoc.contains("fullName") ->
                                    startActivity(Intent(this, LoginSuccessActivity::class.java))
                                userDoc.exists() ->
                                    startActivity(Intent(this, UserInfoActivity::class.java))
                                else ->
                                    startActivity(Intent(this, UserInfoActivity::class.java))
                            }
                            finishAffinity()
                        }
                        .addOnFailureListener {
                            startActivity(Intent(this, LoginSuccessActivity::class.java))
                            finishAffinity()
                        }
                }
            }
            .addOnFailureListener {
                // Error checking admin, fallback to user flow
                startActivity(Intent(this, LoginSuccessActivity::class.java))
                finishAffinity()
            }
    }
}
