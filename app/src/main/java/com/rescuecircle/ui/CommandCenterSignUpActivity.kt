package com.rescuecircle.ui

import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import com.rescuecircle.databinding.ActivityCcSignupBinding
import com.rescuecircle.ui.admin.AdminConfirmEmailActivity
import com.rescuecircle.ui.admin.AdminSignInActivity
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch

/**
 * The Command Center's own sign-up (10 taps on the logo of the first screen). It makes a document in
 * `command_center_accounts` (separate from the barangay admins) that stays unapproved until the Firebase
 * console approves it, so asking for it gives nothing by itself. After that it follows the admin sign-up:
 * verify the email.
 */
class CommandCenterSignUpActivity : AppCompatActivity() {
    private lateinit var b: ActivityCcSignupBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCcSignupBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnCcBack.setOnClickListener { finish() }
        b.tvCcSignIn.setOnClickListener {
            startActivity(Intent(this, AdminSignInActivity::class.java).putExtra(AdminSignInActivity.EXTRA_FRESH, true))
        }
        b.btnCcContinue.setOnClickListener { submit() }
    }

    /** Shows [message] on [field] and returns true when [field] fails the check. */
    private fun TextInputEditText.invalid(failed: Boolean, message: String): Boolean {
        if (failed) { error = message; requestFocus() }
        return failed
    }

    private fun submit() {
        val first = b.etCcFirst.text.toString().trim()
        val last = b.etCcLast.text.toString().trim()
        val email = b.etCcEmail.text.toString().trim()
        val pass = b.etCcPassword.text.toString().trim()
        if (b.etCcFirst.invalid(first.isEmpty(), "First name required")) return
        if (b.etCcLast.invalid(last.isEmpty(), "Last name required")) return
        if (b.etCcEmail.invalid(email.isEmpty(), "Email required")) return
        if (b.etCcPassword.invalid(pass.length < 6, "Password must be at least 6 characters")) return
        if (b.etCcConfirm.invalid(pass != b.etCcConfirm.text.toString().trim(), "Passwords don't match")) return

        b.btnCcContinue.isEnabled = false
        b.btnCcContinue.text = "Creating account…"
        lifecycleScope.launch {
            try {
                val user = FirebaseRepository.register(email, pass, "$first $last", "", "command_center")
                user.sendEmailVerification().addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        Toast.makeText(this@CommandCenterSignUpActivity, "Verification email sent to $email", Toast.LENGTH_SHORT).show()
                        startActivity(Intent(this@CommandCenterSignUpActivity, AdminConfirmEmailActivity::class.java).putExtra("email", email))
                        finish()
                    } else {
                        reset()
                        Toast.makeText(this@CommandCenterSignUpActivity,
                            "Account created, but the verification email couldn't be sent. ${ErrorText.of(task.exception)}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                reset()
                Toast.makeText(this@CommandCenterSignUpActivity, "Couldn't create the account. ${ErrorText.of(e)}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun reset() { b.btnCcContinue.isEnabled = true; b.btnCcContinue.text = "Request Command Center account" }
}
