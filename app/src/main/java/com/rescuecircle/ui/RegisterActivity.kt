package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.databinding.ActivityRegisterBinding
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.PrefsManager
import kotlinx.coroutines.launch

class RegisterActivity : AppCompatActivity() {

    private lateinit var b: ActivityRegisterBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b     = ActivityRegisterBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        b.btnTabSignIn.setOnClickListener   { finish() }
        b.btnTabRegister.setOnClickListener { /* already here */ }
        b.btnRegister.setOnClickListener    { attemptRegister() }
    }

    private fun attemptRegister() {
        val name     = b.etDisplayName.text.toString().trim()
        val email    = b.etEmail.text.toString().trim()
        val password = b.etPassword.text.toString().trim()
        val confirm  = b.etConfirmPassword.text.toString().trim()
        val phone    = b.etPhone.text.toString().trim()

        when {
            name.isEmpty()      -> { b.etDisplayName.error    = "Enter your name";             return }
            email.isEmpty()     -> { b.etEmail.error          = "Enter your email";            return }
            password.length < 6 -> { b.etPassword.error       = "Min 6 characters";            return }
            password != confirm -> { b.etConfirmPassword.error = "Passwords don't match";      return }
            phone.isEmpty()     -> { b.etPhone.error          = "Phone number required";       return }
        }
        setLoading(true)
        lifecycleScope.launch {
            try {
                FirebaseRepository.register(email, password, name, phone)
                prefs.saveDisplayName(name); prefs.savePhone(phone)
                startActivity(Intent(this@RegisterActivity, MainActivity::class.java))
                finishAffinity()
            } catch (e: Exception) {
                setLoading(false)
                Toast.makeText(this@RegisterActivity, "Registration failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setLoading(on: Boolean) {
        b.progressBar.visibility = if (on) View.VISIBLE else View.GONE
        b.btnRegister.isEnabled  = !on
    }
}
