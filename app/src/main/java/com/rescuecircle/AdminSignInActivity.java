package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;

public class AdminSignInActivity extends AppCompatActivity {

    private TextInputEditText etAdminEmail, etAdminPassword;
    private MaterialButton btnAdminSignIn;
    private TextView tvAdminForgotPassword, tvAdminSignUp;
    private CheckBox cbAdminKeepSignedIn;
    private FirebaseAuth mAuth;
    private FirebaseFirestore db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_signin);

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        etAdminEmail = findViewById(R.id.etAdminEmail);
        etAdminPassword = findViewById(R.id.etAdminPassword);
        btnAdminSignIn = findViewById(R.id.btnAdminSignIn);
        tvAdminForgotPassword = findViewById(R.id.tvAdminForgotPassword);
        tvAdminSignUp = findViewById(R.id.tvAdminSignUp);
        cbAdminKeepSignedIn = findViewById(R.id.cbAdminKeepSignedIn);

        btnAdminSignIn.setOnClickListener(v -> {
            if (!NetworkUtil.isInternetAvailable(this)) {
                Toast.makeText(this, "No internet connection. Please check your network.", Toast.LENGTH_LONG).show();
                return;
            }

            String email = etAdminEmail.getText().toString().trim();
            String password = etAdminPassword.getText().toString().trim();

            if (email.isEmpty()) { etAdminEmail.setError("Email is required"); return; }
            if (password.isEmpty()) { etAdminPassword.setError("Password is required"); return; }

            btnAdminSignIn.setEnabled(false);
            btnAdminSignIn.setText("Signing in...");

            mAuth.signInWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, task -> {
                        if (task.isSuccessful()) {
                            FirebaseUser user = mAuth.getCurrentUser();
                            if (user == null) { resetButton(); return; }

                            // Check if this user has admin role in Firestore
                            db.collection("users").document(user.getUid()).get()
                                    .addOnSuccessListener(doc -> {
                                        String role = doc.getString("role");
                                        if ("admin".equals(role)) {
                                            Intent intent = new Intent(
                                                    AdminSignInActivity.this,
                                                    AdminLoginSuccessActivity.class);
                                            intent.putExtra("userId", user.getUid());
                                            intent.putExtra("userEmail", email);
                                            startActivity(intent);
                                            finish();
                                        } else {
                                            mAuth.signOut();
                                            resetButton();
                                            Toast.makeText(this,
                                                    "Access denied. Admin accounts only.",
                                                    Toast.LENGTH_LONG).show();
                                        }
                                    })
                                    .addOnFailureListener(e -> {
                                        mAuth.signOut();
                                        resetButton();
                                        Toast.makeText(this,
                                                "Could not verify admin status.",
                                                Toast.LENGTH_LONG).show();
                                    });
                        } else {
                            resetButton();
                            String msg = task.getException() != null
                                    ? task.getException().getMessage() : "Sign in failed";
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
        });

        tvAdminForgotPassword.setOnClickListener(v ->
                startActivity(new Intent(AdminSignInActivity.this, AdminVerifyEmailActivity.class)));

        tvAdminSignUp.setOnClickListener(v ->
                startActivity(new Intent(AdminSignInActivity.this, AdminCreateAccountActivity.class)));
    }

    private void resetButton() {
        btnAdminSignIn.setEnabled(true);
        btnAdminSignIn.setText("Sign In");
    }
}