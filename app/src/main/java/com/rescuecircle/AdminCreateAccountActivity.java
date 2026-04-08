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
import com.google.firebase.firestore.FirebaseFirestore;
import java.util.HashMap;
import java.util.Map;

public class AdminCreateAccountActivity extends AppCompatActivity {

    private TextInputEditText etAdminFirstName, etAdminLastName,
            etAdminEmail, etAdminPassword, etAdminConfirmPassword;
    private MaterialButton btnAdminContinue;
    private FirebaseAuth mAuth;
    private FirebaseFirestore db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_create_account);

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        // Initialize Views
        etAdminFirstName = findViewById(R.id.etAdminFirstName);
        etAdminLastName = findViewById(R.id.etAdminLastName);
        etAdminEmail = findViewById(R.id.etAdminEmail);
        etAdminPassword = findViewById(R.id.etAdminPassword);
        etAdminConfirmPassword = findViewById(R.id.etAdminConfirmPassword);
        btnAdminContinue = findViewById(R.id.btnAdminContinue);

        btnAdminContinue.setOnClickListener(v -> {
            // Null-safe extraction to fix warnings
            String firstName = etAdminFirstName.getText() != null ? etAdminFirstName.getText().toString().trim() : "";
            String lastName = etAdminLastName.getText() != null ? etAdminLastName.getText().toString().trim() : "";
            String email = etAdminEmail.getText() != null ? etAdminEmail.getText().toString().trim() : "";
            String password = etAdminPassword.getText() != null ? etAdminPassword.getText().toString().trim() : "";
            String confirmPassword = etAdminConfirmPassword.getText() != null ? etAdminConfirmPassword.getText().toString().trim() : "";

            // Validation
            if (firstName.isEmpty()) { etAdminFirstName.setError("Required"); return; }
            if (lastName.isEmpty()) { etAdminLastName.setError("Required"); return; }
            if (email.isEmpty()) { etAdminEmail.setError("Required"); return; }
            if (password.length() < 6) { etAdminPassword.setError("Min 6 characters"); return; }
            if (!password.equals(confirmPassword)) {
                etAdminConfirmPassword.setError("Passwords do not match"); return;
            }

            btnAdminContinue.setEnabled(false);
            btnAdminContinue.setText("Creating Admin...");

            mAuth.createUserWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, task -> {
                        if (task.isSuccessful()) {
                            FirebaseUser user = mAuth.getCurrentUser();
                            if (user == null) return;

                            // 1. Set display name
                            user.updateProfile(new UserProfileChangeRequest.Builder()
                                    .setDisplayName(firstName + " " + lastName).build());

                            // 2. Save admin role to Firestore
                            Map<String, Object> userData = new HashMap<>();
                            userData.put("firstName", firstName);
                            userData.put("lastName", lastName);
                            userData.put("email", email);
                            userData.put("role", "admin");
                            userData.put("uid", user.getUid());

                            db.collection("users").document(user.getUid())
                                    .set(userData)
                                    .addOnSuccessListener(unused -> {
                                        // 3. Send verification email
                                        user.sendEmailVerification();
                                        mAuth.signOut(); // Sign out until verified

                                        Toast.makeText(this,
                                                "Admin account created. Check email to verify.",
                                                Toast.LENGTH_LONG).show();

                                        Intent intent = new Intent(
                                                AdminCreateAccountActivity.this,
                                                AdminConfirmEmailActivity.class);
                                        intent.putExtra("email", email);
                                        intent.putExtra("firstName", firstName);
                                        intent.putExtra("lastName", lastName);
                                        startActivity(intent);
                                        finish();
                                    });
                        } else {
                            btnAdminContinue.setEnabled(true);
                            btnAdminContinue.setText("Continue");
                            String msg = task.getException() != null
                                    ? task.getException().getMessage() : "Registration failed";
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
        });
    }
}