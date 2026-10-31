package com.rescuecircle.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.repository.AccountRepository
import com.rescuecircle.repository.FirestoreAccountRepository
import com.rescuecircle.ui.admin.AdminDashboardActivity
import com.rescuecircle.ui.admin.AdminScope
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
            setContentView(R.layout.activity_splash_logo)   // the logo, not a blank page, while the role is looked up
            checkRoleAndRedirect(currentUser.uid)
            return
        }

        showGetStarted()
    }

    private fun showGetStarted() {
        setContentView(R.layout.activity_splash)

        findViewById<View>(R.id.tvTerms).setOnClickListener { startActivity(Intent(this, TermsActivity::class.java)) }
        findViewById<MaterialButton>(R.id.btnGetStarted).setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
    }

    private fun checkRoleAndRedirect(uid: String) {
        // Carries focus_lat/focus_lon from an SOS notification through to whichever screen opens
        fun open(target: Class<*>) = startActivity(Intent(this, target).apply { intent?.extras?.let { putExtras(it) } })
        lifecycleScope.launch {
            // A failed lookup (a network blip) is tried once more; if it still fails, an admin phone stays in the
            // admin area, and anyone else falls back to the user flow, as before
            suspend fun lookup() = try { accounts.getAccountInfo(uid) } catch (e: Exception) { null }
            val info = lookup() ?: run { kotlinx.coroutines.delay(1500); lookup() }
            when {
                info == null -> {
                    open(if (AdminScope.knownAdmin(this@SplashActivity)) AdminScope.home(this@SplashActivity) ?: AdminDashboardActivity::class.java
                         else MainActivity::class.java)
                    finish()
                }
                info.isAdmin && !info.awaitingApproval -> {
                    AdminScope.remember(this@SplashActivity, info)
                    open(AdminScope.home(this@SplashActivity) ?: AdminDashboardActivity::class.java)
                    finish()
                }
                info.awaitingApproval -> {
                    // Admin account not yet approved → sign out and stay on splash
                    FirebaseAuth.getInstance().signOut()
                    showTopMessage("Your admin account is waiting for approval", long = true)
                    showGetStarted()
                }
                else -> {
                    // Signed up in Auth but no Firestore profile yet → collect it first
                    val next = if (info.hasUserProfile) MainActivity::class.java else UserInfoActivity::class.java
                    open(next)
                    finish()
                }
            }
        }
    }
}
