package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.rescuecircle.R
import com.rescuecircle.ui.admin.AdminSignInActivity

/**
 * User/Admin selector screen (Screen 1).
 * NEW USER → LoginActivity (Sign In)
 * ADMIN LOG IN → AdminSignInActivity
 */
class RegisterActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        findViewById<MaterialButton>(R.id.btnNewUser).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }

        findViewById<MaterialButton>(R.id.btnAdminLogin).setOnClickListener {
            startActivity(Intent(this, AdminSignInActivity::class.java))
        }
    }
}
