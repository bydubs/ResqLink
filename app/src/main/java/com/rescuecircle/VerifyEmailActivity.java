package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.auth.FirebaseAuth;

public class VerifyEmailActivity extends AppCompatActivity {

    private TextInputEditText etEmailVerify;
    private MaterialButton btnSendCode;
    private FirebaseAuth mAuth;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_verify_email);

        mAuth = FirebaseAuth.getInstance();
        etEmailVerify = findViewById(R.id.etEmailVerify);
        btnSendCode = findViewById(R.id.btnSendCode);

        btnSendCode.setOnClickListener(v -> {
            String email = etEmailVerify.getText().toString().trim();

            if (email.isEmpty()) { etEmailVerify.setError("Email is required"); return; }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                etEmailVerify.setError("Enter a valid email"); return;
            }

            btnSendCode.setEnabled(false);
            btnSendCode.setText("Sending...");

            // Firebase sends a password reset email automatically
            mAuth.sendPasswordResetEmail(email)
                    .addOnCompleteListener(task -> {
                        btnSendCode.setEnabled(true);
                        btnSendCode.setText("Send Code");

                        if (task.isSuccessful()) {
                            Toast.makeText(this,
                                    "Password reset email sent to " + email,
                                    Toast.LENGTH_SHORT).show();

                            Intent intent = new Intent(VerifyEmailActivity.this, ConfirmEmailActivity.class);
                            intent.putExtra("email", email);
                            intent.putExtra("mode", "password_reset");
                            startActivity(intent);
                        } else {
                            String msg = task.getException() != null
                                    ? task.getException().getMessage()
                                    : "Failed to send email";
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
        });
    }
}