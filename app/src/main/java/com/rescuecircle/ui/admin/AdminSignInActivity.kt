package com.rescuecircle.ui.admin

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.databinding.ActivityAdminSigninBinding
import com.rescuecircle.utils.AuthErrorText
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch

class AdminSignInActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminSigninBinding
    private val prefs by lazy { getSharedPreferences("admin_prefs", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminSigninBinding.inflate(layoutInflater)
        setContentView(b.root)

        // Auto-login if "keep me signed in" was checked and user is still authenticated
        if (prefs.getBoolean("keep_signed_in", false) && FirebaseAuth.getInstance().currentUser != null) {
            val dept = prefs.getString("department", null)
            val dest = if (dept != null) AdminDashboardActivity::class.java else AdminSelectDepartmentActivity::class.java
            startActivity(Intent(this, dest))
            finish()
            return
        }

        // Restore checkbox state
        b.cbAdminKeepSignedIn.isChecked = prefs.getBoolean("keep_signed_in", false)

        b.btnAdminSignIn.setOnClickListener {
            val email = b.etAdminEmail.text.toString().trim()
            val pass  = b.etAdminPassword.text.toString().trim()
            if (email.isEmpty()) { b.etAdminEmail.error = "Required"; return@setOnClickListener }
            if (pass.isEmpty())  { b.etAdminPassword.error = "Required"; return@setOnClickListener }

            b.btnAdminSignIn.isEnabled = false
            b.btnAdminSignIn.text = "Signing in…"

            lifecycleScope.launch {
                try {
                    FirebaseRepository.login(email, pass)
                    
                    // Check if user is an approved entry in the 'admins' collection
                    val status = FirebaseRepository.adminStatus()

                    if (status != FirebaseRepository.AdminStatus.APPROVED) {
                        val msg = if (status == FirebaseRepository.AdminStatus.PENDING_APPROVAL)
                            "Your admin account is waiting for approval"
                        else
                            "This account is not an admin"
                        Toast.makeText(this@AdminSignInActivity, msg, Toast.LENGTH_LONG).show()
                        FirebaseRepository.logout()
                        b.btnAdminSignIn.isEnabled = true
                        b.btnAdminSignIn.text = "Sign In"
                        return@launch
                    }

                    // Save "keep me signed in" preference
                    prefs.edit().putBoolean("keep_signed_in", b.cbAdminKeepSignedIn.isChecked).apply()

                    val dept = prefs.getString("department", null)
                    val dest = if (dept != null) AdminDashboardActivity::class.java else AdminSelectDepartmentActivity::class.java
                    startActivity(Intent(this@AdminSignInActivity, dest))
                    finish()
                } catch (e: Exception) {
                    b.btnAdminSignIn.isEnabled = true
                    b.btnAdminSignIn.text = "Sign In"
                    Toast.makeText(this@AdminSignInActivity, AuthErrorText.signIn(e), Toast.LENGTH_LONG).show()
                }
            }
        }

        b.tvAdminForgotPassword.setOnClickListener {
            startActivity(Intent(this, AdminVerifyEmailActivity::class.java))
        }

        b.tvAdminSignUp.setOnClickListener {
            startActivity(Intent(this, AdminCreateAccountActivity::class.java))
        }

        b.btnAdminFacebook.setOnClickListener { Toast.makeText(this, "Coming soon", Toast.LENGTH_SHORT).show() }
        b.btnAdminGoogle.setOnClickListener   { Toast.makeText(this, "Coming soon", Toast.LENGTH_SHORT).show() }
        b.btnAdminApple.setOnClickListener    { Toast.makeText(this, "Coming soon", Toast.LENGTH_SHORT).show() }
    }
}
