package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.R

class ConfirmEmailActivity : AppCompatActivity() {

    private lateinit var tvConfirmSubtitle: TextView
    private lateinit var tvResend: TextView
    private lateinit var btnVerify: MaterialButton
    private lateinit var mAuth: FirebaseAuth

    private var email = ""
    private var mode  = "registration"
    private var resendCountdown = 60
    private var countDownTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_confirm_email)

        mAuth = FirebaseAuth.getInstance()
        email = intent.getStringExtra("email") ?: ""
        mode  = intent.getStringExtra("mode")  ?: "registration"

        tvConfirmSubtitle = findViewById(R.id.tvConfirmSubtitle)
        tvResend          = findViewById(R.id.tvResend)
        btnVerify         = findViewById(R.id.btnVerify)

        tvConfirmSubtitle.text = "We sent a verification link to $email"

        if (mode == "registration") {
            btnVerify.text = "I've Verified My Email"
            btnVerify.setOnClickListener { checkVerification() }
        } else {
            btnVerify.text = "Back to Sign In"
            btnVerify.setOnClickListener {
                startActivity(Intent(this, LoginActivity::class.java))
                finishAffinity()
            }
        }

        startResendTimer()
        tvResend.setOnClickListener { if (resendCountdown == 0) resendEmail() }
    }

    private fun checkVerification() {
        mAuth.currentUser?.reload()?.addOnCompleteListener {
            if (mAuth.currentUser?.isEmailVerified == true) {
                Toast.makeText(this, "Email verified!", Toast.LENGTH_SHORT).show()
                startActivity(Intent(this, LoginActivity::class.java))
                finishAffinity()
            } else {
                Toast.makeText(this, "Not yet verified. Check your inbox.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun resendEmail() {
        if (mode == "registration") {
            mAuth.currentUser?.sendEmailVerification()?.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    Toast.makeText(this, "Verification email resent", Toast.LENGTH_SHORT).show()
                    resendCountdown = 60; startResendTimer()
                }
            }
        } else {
            mAuth.sendPasswordResetEmail(email).addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    Toast.makeText(this, "Reset link resent", Toast.LENGTH_SHORT).show()
                    resendCountdown = 60; startResendTimer()
                }
            }
        }
    }

    private fun startResendTimer() {
        countDownTimer?.cancel()
        countDownTimer = object : CountDownTimer(60_000L, 1_000L) {
            override fun onTick(ms: Long) {
                resendCountdown = (ms / 1000).toInt()
                val m = resendCountdown / 60
                val s = resendCountdown % 60
                tvResend.text = "Resend in $m:${s.toString().padStart(2, '0')}"
                tvResend.isClickable = false
            }
            override fun onFinish() {
                resendCountdown = 0
                tvResend.text = "Resend"
                tvResend.isClickable = true
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        countDownTimer?.cancel()
    }
}

