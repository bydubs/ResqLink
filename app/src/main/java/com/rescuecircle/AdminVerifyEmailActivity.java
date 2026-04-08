package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

public class AdminVerifyEmailActivity extends AppCompatActivity {

    private TextInputEditText etAdminEmailVerify;
    private MaterialButton btnAdminSendCode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_verify_email);

        etAdminEmailVerify = findViewById(R.id.etAdminEmailVerify);
        btnAdminSendCode   = findViewById(R.id.btnAdminSendCode);

        btnAdminSendCode.setOnClickListener(v -> {
            String email = etAdminEmailVerify.getText().toString().trim();

            if (email.isEmpty()) {
                etAdminEmailVerify.setError("Email is required");
                return;
            }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                etAdminEmailVerify.setError("Enter a valid email");
                return;
            }

            Toast.makeText(this, "Verification code sent to " + email, Toast.LENGTH_SHORT).show();

            // Proceed to Admin Confirm Email
            Intent intent = new Intent(AdminVerifyEmailActivity.this, AdminConfirmEmailActivity.class);
            intent.putExtra("email", email);
            startActivity(intent);
        });
    }
}
