package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.rescuecircle.BuildConfig
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.databinding.ActivityAdminCreateAccountBinding
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch

class AdminCreateAccountActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminCreateAccountBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminCreateAccountBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnAdminContinue.setOnClickListener {
            val first = b.etAdminFirstName.text.toString().trim()
            val last = b.etAdminLastName.text.toString().trim()
            val email = b.etAdminEmail.text.toString().trim()
            val pass = b.etAdminPassword.text.toString().trim()
            val confirm = b.etAdminConfirmPassword.text.toString().trim()

            // Validation
            if (first.isEmpty()) {
                b.etAdminFirstName.error = "First name required"
                b.etAdminFirstName.requestFocus()
                return@setOnClickListener
            }
            if (last.isEmpty()) {
                b.etAdminLastName.error = "Last name required"
                b.etAdminLastName.requestFocus()
                return@setOnClickListener
            }
            if (email.isEmpty()) {
                b.etAdminEmail.error = "Email required"
                b.etAdminEmail.requestFocus()
                return@setOnClickListener
            }
            if (pass.isEmpty()) {
                b.etAdminPassword.error = "Password required"
                b.etAdminPassword.requestFocus()
                return@setOnClickListener
            }
            if (pass.length < 6) {
                b.etAdminPassword.error = "Password must be at least 6 characters"
                b.etAdminPassword.requestFocus()
                return@setOnClickListener
            }
            if (pass != confirm) {
                b.etAdminConfirmPassword.error = "Passwords don't match"
                b.etAdminConfirmPassword.requestFocus()
                return@setOnClickListener
            }

            // Disable button and show loading state
            b.btnAdminContinue.isEnabled = false
            b.btnAdminContinue.text = "Creating Account..."

            lifecycleScope.launch {
                try {
                    if (BuildConfig.DEBUG) Log.d("AdminCreateAccount", "Creating admin account for: $email")

                    // Register admin account
                    val user = FirebaseRepository.register(email, pass, "$first $last", "", "admin")

                    Log.d("AdminCreateAccount", "Admin account created, sending verification email")

                    // Send verification email
                    user.sendEmailVerification().addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            Log.d("AdminCreateAccount", "Verification email sent successfully")
                            Toast.makeText(
                                this@AdminCreateAccountActivity,
                                "Verification email sent to $email",
                                Toast.LENGTH_SHORT
                            ).show()

                            // Navigate to confirm email screen
                            startActivity(Intent(this@AdminCreateAccountActivity, AdminConfirmEmailActivity::class.java).apply {
                                putExtra("email", email)
                            })
                            finish()
                        } else {
                            Log.e("AdminCreateAccount", "Failed to send verification email: ${task.exception?.message}")
                            b.btnAdminContinue.isEnabled = true
                            b.btnAdminContinue.text = "Continue"
                            Toast.makeText(
                                this@AdminCreateAccountActivity,
                                "Account created, but the verification email couldn't be sent. ${ErrorText.of(task.exception)}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } catch (e: Exception) {
                    Log.e("AdminCreateAccount", "Error creating account: ${e.message}", e)
                    b.btnAdminContinue.isEnabled = true
                    b.btnAdminContinue.text = "Continue"
                    Toast.makeText(
                        this@AdminCreateAccountActivity,
                        "Couldn't create the account. ${ErrorText.of(e)}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}

