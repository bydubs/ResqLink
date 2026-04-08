package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserProfileChangeRequest;

public class CreateAccountActivity extends AppCompatActivity {

    private TextInputEditText etFirstName, etLastName, etEmail, etPassword, etConfirmPassword;
    private MaterialButton btnContinue;
    private FirebaseAuth mAuth;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_create_account);

        mAuth = FirebaseAuth.getInstance();

        etFirstName = findViewById(R.id.etFirstName);
        etLastName = findViewById(R.id.etLastName);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        etConfirmPassword = findViewById(R.id.etConfirmPassword);
        btnContinue = findViewById(R.id.btnContinue);

        btnContinue.setOnClickListener(v -> {
            String firstName = etFirstName.getText().toString().trim();
            String lastName = etLastName.getText().toString().trim();
            String email = etEmail.getText().toString().trim();
            String password = etPassword.getText().toString().trim();
            String confirmPassword = etConfirmPassword.getText().toString().trim();

            if (firstName.isEmpty()) { etFirstName.setError("First name is required"); return; }
            if (lastName.isEmpty()) { etLastName.setError("Last name is required"); return; }
            if (email.isEmpty()) { etEmail.setError("Email is required"); return; }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                etEmail.setError("Enter a valid email"); return;
            }
            if (password.isEmpty()) { etPassword.setError("Password is required"); return; }
            if (password.length() < 6) { etPassword.setError("Minimum 6 characters"); return; }
            if (!password.equals(confirmPassword)) {
                etConfirmPassword.setError("Passwords do not match"); return;
            }

            btnContinue.setEnabled(false);
            btnContinue.setText("Creating account...");

            mAuth.createUserWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, task -> {
                        if (task.isSuccessful()) {
                            FirebaseUser user = mAuth.getCurrentUser();

                            UserProfileChangeRequest profileUpdate = new UserProfileChangeRequest.Builder()
                                    .setDisplayName(firstName + " " + lastName)
                                    .build();

                            if (user != null) {
                                user.updateProfile(profileUpdate);

                                user.sendEmailVerification()
                                        .addOnCompleteListener(verifyTask -> {
                                            if (verifyTask.isSuccessful()) {
                                                mAuth.signOut(); // Sign out until verified

                                                Toast.makeText(this,
                                                        "Verification email sent to " + email,
                                                        Toast.LENGTH_SHORT).show();

                                                Intent intent = new Intent(
                                                        CreateAccountActivity.this,
                                                        ConfirmEmailActivity.class);
                                                intent.putExtra("email", email);
                                                intent.putExtra("firstName", firstName);
                                                intent.putExtra("lastName", lastName);
                                                intent.putExtra("mode", "registration");
                                                startActivity(intent);
                                                finish();
                                            } else {
                                                btnContinue.setEnabled(true);
                                                btnContinue.setText("Continue");
                                                String error = verifyTask.getException() != null ?
                                                        verifyTask.getException().getMessage() : "Failed to send email";
                                                Toast.makeText(this, "Error: " + error, Toast.LENGTH_LONG).show();
                                            }
                                        });
                            }
                        } else {
                            btnContinue.setEnabled(true);
                            btnContinue.setText("Continue");
                            String msg = task.getException() != null
                                    ? task.getException().getMessage()
                                    : "Registration failed";
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
        });
    }
}