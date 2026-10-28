package com.rescuecircle.ui

import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.R

/**
 * Verify Email screen for password reset (Forgot Password flow).
 * Sends a Firebase password-reset e-mail and navigates to ConfirmEmailActivity.
 */
class VerifyEmailActivity : AppCompatActivity() {

    private lateinit var etEmailVerify: TextInputEditText
    private lateinit var btnSendCode: MaterialButton
    private lateinit var mAuth: FirebaseAuth

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_verify_email)

        mAuth = FirebaseAuth.getInstance()
        etEmailVerify = findViewById(R.id.etEmailVerify)
        btnSendCode   = findViewById(R.id.btnSendCode)

        btnSendCode.setOnClickListener { sendReset() }
    }

    private fun sendReset() {
        val email = etEmailVerify.text.toString().trim()
        if (email.isEmpty()) {
            etEmailVerify.error = "Email is required"
            return
        }
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            etEmailVerify.error = "Enter a valid email"
            return
        }

        btnSendCode.isEnabled = false
        btnSendCode.text = "Sending…"

        mAuth.sendPasswordResetEmail(email)
            .addOnCompleteListener { task ->
                btnSendCode.isEnabled = true
                btnSendCode.text = getString(R.string.btn_send_code)
                if (task.isSuccessful) {
                    Toast.makeText(this, "Reset link sent to $email", Toast.LENGTH_SHORT).show()
                    val intent = Intent(this, ConfirmEmailActivity::class.java).apply {
                        putExtra("email", email)
                        putExtra("mode", "reset")
                    }
                    startActivity(intent)
                } else {
                    showTopMessage("Couldn't send the reset email. ${ErrorText.of(task.exception)}", long = true)
                }
            }
    }
}

