package com.rescuecircle.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.repository.AccountRepository
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.ui.admin.AdminDashboardActivity
import kotlinx.coroutines.launch

/**
 * Splash screen routes to:
 *   - MainActivity (if user is logged in and role is not admin)
 *   - AdminDashboardActivity (if user is admin)
 *   - RegisterActivity (GET STARTED screen) otherwise
 */
@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    private val accounts: AccountRepository by lazy { FirestoreAccountRepository() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentUser = FirebaseAuth.getInstance().currentUser
        if (currentUser != null && currentUser.isEmailVerified) {
            checkRoleAndRedirect(currentUser.uid)
            return
        }

        showGetStarted()
    }

    private fun showGetStarted() {
        setContentView(R.layout.activity_splash)

        findViewById<MaterialButton>(R.id.btnGetStarted).setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
    }

    private fun checkRoleAndRedirect(uid: String) {
        lifecycleScope.launch {
            // Any lookup failure falls back to the user flow, as before
            val info = try { accounts.getAccountInfo(uid) } catch (e: Exception) { null }
            when {
                info == null -> {
                    startActivity(Intent(this@SplashActivity, MainActivity::class.java))
                    finish()
                }
                info.isAdmin && !info.awaitingApproval -> {
                    startActivity(Intent(this@SplashActivity, AdminDashboardActivity::class.java))
                    finish()
                }
                info.awaitingApproval -> {
                    // Admin account not yet approved → sign out and stay on splash
                    FirebaseAuth.getInstance().signOut()
                    Toast.makeText(this@SplashActivity, "Your admin account is waiting for approval", Toast.LENGTH_LONG).show()
                    showGetStarted()
                }
                else -> {
                    // Signed up in Auth but no Firestore profile yet → collect it first
                    val next = if (info.hasUserProfile) MainActivity::class.java else UserInfoActivity::class.java
                    startActivity(Intent(this@SplashActivity, next))
                    finish()
                }
            }
        }
    }
}
