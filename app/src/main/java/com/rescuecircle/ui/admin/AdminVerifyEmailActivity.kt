package com.rescuecircle.ui.admin

import com.rescuecircle.utils.ErrorText
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.databinding.ActivityAdminVerifyEmailBinding

class AdminVerifyEmailActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminVerifyEmailBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminVerifyEmailBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnAdminSendCode.setOnClickListener {
            val email = b.etAdminEmailVerify.text.toString().trim()
            if (email.isEmpty()) {
                b.etAdminEmailVerify.error = "Required"
                return@setOnClickListener
            }
            FirebaseAuth.getInstance().sendPasswordResetEmail(email)
                .addOnSuccessListener {
                    Toast.makeText(this, "Reset link sent to $email", Toast.LENGTH_SHORT).show()
                    startActivity(Intent(this, AdminConfirmEmailActivity::class.java).apply {
                        putExtra("email", email)
                        putExtra("mode", "reset")
                    })
                }
                .addOnFailureListener {
                    Toast.makeText(this, ErrorText.of(it), Toast.LENGTH_SHORT).show()
                }
        }
    }
}

