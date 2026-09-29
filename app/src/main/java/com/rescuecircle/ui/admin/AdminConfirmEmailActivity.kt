package com.rescuecircle.ui.admin

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.databinding.ActivityAdminConfirmEmailBinding

class AdminConfirmEmailActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminConfirmEmailBinding
    private lateinit var mAuth: FirebaseAuth

    // "registration" (default): sign-up email verification — Firebase's sendEmailVerification()
    // emails a link, so "resend"/"verify" re-check auth's isEmailVerified flag.
    // "reset": password reset — Firebase's sendPasswordResetEmail() also emails a link (never
    // an in-app code), and there is no signed-in user at this point to check isEmailVerified
    // against, so the only correct action here is "go back and sign in with the new password".
    private var mode = "registration"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminConfirmEmailBinding.inflate(layoutInflater)
        setContentView(b.root)

        mAuth = FirebaseAuth.getInstance()
        val email = intent.getStringExtra("email") ?: ""
        mode = intent.getStringExtra("mode") ?: "registration"
        b.tvAdminEmail.text = email

        if (mode == "reset") {
            b.tvAdminConfirmSubtitle.text =
                "A password reset link has been sent to your email.\n" +
                "Open it, set your new password, then come back and sign in."
            b.btnAdminVerify.text = "Back to Sign In"
            b.btnAdminVerify.setOnClickListener {
                startActivity(Intent(this, AdminSignInActivity::class.java))
                finishAffinity()
            }
        } else {
            b.btnAdminVerify.text = "I've Verified My Email"
            b.btnAdminVerify.setOnClickListener { checkVerification() }
        }

        startResendTimer()

        b.tvAdminResend.setOnClickListener {
            if (mode == "reset") {
                mAuth.sendPasswordResetEmail(email).addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Toast.makeText(this, "Reset link resent to $email", Toast.LENGTH_SHORT).show()
                        startResendTimer()
                    } else {
                        Toast.makeText(this, "Failed to resend email", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                mAuth.currentUser?.sendEmailVerification()?.addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Toast.makeText(this, "Verification email resent to $email", Toast.LENGTH_SHORT).show()
                        startResendTimer()
                    } else {
                        Toast.makeText(this, "Failed to resend email", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun checkVerification() {
        mAuth.currentUser?.reload()?.addOnCompleteListener {
            if (mAuth.currentUser?.isEmailVerified == true) {
                Toast.makeText(this, "Email verified!", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, AdminLoginSuccessActivity::class.java))
                finishAffinity()
            } else {
                Toast.makeText(this, "Not yet verified. Please check your inbox.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startResendTimer() {
        b.tvAdminResend.isEnabled = false
        object : CountDownTimer(60000, 1000) {
            override fun onTick(ms: Long) {
                val seconds = ms / 1000
                val m = seconds / 60
                val s = seconds % 60
                b.tvAdminResend.text = "Resend in $m:${s.toString().padStart(2, '0')}"
            }
            override fun onFinish() {
                b.tvAdminResend.text = "Resend Email"
                b.tvAdminResend.isEnabled = true
            }
        }.start()
    }
}

