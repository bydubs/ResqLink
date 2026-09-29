package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.rescuecircle.R
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch

class CreateAccountActivity : AppCompatActivity() {

    private lateinit var etFirstName: TextInputEditText
    private lateinit var etLastName: TextInputEditText
    private lateinit var etEmail: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var etConfirmPassword: TextInputEditText
    private lateinit var btnContinue: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_create_account)

        etFirstName = findViewById(R.id.etFirstName)
        etLastName = findViewById(R.id.etLastName)
        etEmail = findViewById(R.id.etEmail)
        etPassword = findViewById(R.id.etPassword)
        etConfirmPassword = findViewById(R.id.etConfirmPassword)
        btnContinue = findViewById(R.id.btnContinue)

        btnContinue.setOnClickListener {
            val first = etFirstName.text.toString().trim()
            val last = etLastName.text.toString().trim()
            val email = etEmail.text.toString().trim()
            val pass = etPassword.text.toString().trim()
            val confirm = etConfirmPassword.text.toString().trim()

            // Validation
            if (first.isEmpty()) {
                etFirstName.error = "First name required"
                return@setOnClickListener
            }
            if (last.isEmpty()) {
                etLastName.error = "Last name required"
                return@setOnClickListener
            }
            if (email.isEmpty()) {
                etEmail.error = "Email required"
                return@setOnClickListener
            }
            if (pass.isEmpty()) {
                etPassword.error = "Password required"
                return@setOnClickListener
            }
            if (pass.length < 6) {
                etPassword.error = "Password must be at least 6 characters"
                return@setOnClickListener
            }
            if (pass != confirm) {
                etConfirmPassword.error = "Passwords don't match"
                return@setOnClickListener
            }

            btnContinue.isEnabled = false
            btnContinue.text = "Creating Account..."

            lifecycleScope.launch {
                try {
                    val user = FirebaseRepository.registerUser(email, pass, "$first $last")
                    
                    user.sendEmailVerification().addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            Toast.makeText(this@CreateAccountActivity, "Verification email sent to $email", Toast.LENGTH_SHORT).show()
                            val intent = Intent(this@CreateAccountActivity, ConfirmEmailActivity::class.java).apply {
                                putExtra("email", email)
                            }
                            startActivity(intent)
                            finish()
                        } else {
                            btnContinue.isEnabled = true
                            btnContinue.text = "Continue"
                            Toast.makeText(this@CreateAccountActivity, task.exception?.message ?: "Failed to send verification email", Toast.LENGTH_LONG).show()
                        }
                    }
                } catch (e: Exception) {
                    btnContinue.isEnabled = true
                    btnContinue.text = "Continue"
                    Toast.makeText(this@CreateAccountActivity, e.message ?: "Registration failed", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
