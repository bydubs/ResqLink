package com.rescuecircle.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.rescuecircle.R
import com.rescuecircle.ui.admin.AdminDashboardActivity

/**
 * Splash screen routes to:
 *   - MainActivity (if user is logged in and role is not admin)
 *   - AdminDashboardActivity (if user is admin)
 *   - RegisterActivity (GET STARTED screen) otherwise
 */
@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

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
        val db = FirebaseFirestore.getInstance()
        
        // First check if user is admin (in admins collection)
        db.collection("admins").document(uid).get()
            .addOnSuccessListener { adminDoc ->
                if (adminDoc.exists()) {
                    if (adminDoc.getBoolean("approved") == true) {
                        // Approved admin → go to admin dashboard
                        startActivity(Intent(this, AdminDashboardActivity::class.java))
                        finish()
                    } else {
                        // Admin account not yet approved → sign out and stay on splash
                        FirebaseAuth.getInstance().signOut()
                        Toast.makeText(this, "Your admin account is waiting for approval", Toast.LENGTH_LONG).show()
                        showGetStarted()
                    }
                } else {
                    // Not admin, check regular user collection
                    db.collection("users").document(uid).get()
                        .addOnSuccessListener { userDoc ->
                            if (userDoc.exists()) {
                                // Regular user → go to main activity
                                startActivity(Intent(this, MainActivity::class.java))
                            } else {
                                // User exists in auth but not in Firestore → go to user info
                                startActivity(Intent(this, UserInfoActivity::class.java))
                            }
                            finish()
                        }
                        .addOnFailureListener {
                            // Error checking user, default to main activity
                            startActivity(Intent(this, MainActivity::class.java))
                            finish()
                        }
                }
            }
            .addOnFailureListener {
                // Error checking admin, fallback to user flow
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            }
    }
}
