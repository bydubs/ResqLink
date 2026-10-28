package com.rescuecircle.ui.admin

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.databinding.ActivityAdminSigninBinding
import com.rescuecircle.utils.AuthErrorText
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch

class AdminSignInActivity : AppCompatActivity() {
    companion object {
        /** Pass true to drop any signed-in session and show the login form. */
        const val EXTRA_FRESH = "fresh"
    }

    private lateinit var b: ActivityAdminSigninBinding
    private val prefs by lazy { getSharedPreferences("admin_prefs", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminSigninBinding.inflate(layoutInflater)
        setContentView(b.root)

        // Opened from a sign-up page ("Already have one? Sign in"): show the form, as a fresh login
        if (intent.getBooleanExtra(EXTRA_FRESH, false)) {
            FirebaseRepository.logout()
            prefs.edit().putBoolean("keep_signed_in", false).remove("department").apply()
            AdminScope.forget(this)
        }

        // Auto-login if "keep me signed in" was checked and user is still authenticated
        if (prefs.getBoolean("keep_signed_in", false) && FirebaseAuth.getInstance().currentUser != null) {
            startActivity(Intent(this, AdminScope.home(this) ?: AdminSelectDepartmentActivity::class.java))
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

                    // A Command Center account lands in the Command Center; anyone else goes where they last chose
                    val uid = FirebaseRepository.currentUser?.uid
                    val info = try { uid?.let { FirestoreAccountRepository().getAccountInfo(it) } } catch (e: Exception) { null }
                    if (info != null) AdminScope.remember(this@AdminSignInActivity, info)
                    AdminScope.chooseCommandCenter(this@AdminSignInActivity, info?.isCommandCenter == true && info.adminApproved)
                    startActivity(Intent(this@AdminSignInActivity, AdminScope.home(this@AdminSignInActivity) ?: AdminSelectDepartmentActivity::class.java))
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

    }
}
