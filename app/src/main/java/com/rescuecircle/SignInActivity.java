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

public class SignInActivity extends AppCompatActivity {

    private TextInputEditText etEmail, etPassword;
    private MaterialButton btnSignIn;
    private TextView tvForgotPassword, tvSignUp;
    private CheckBox cbKeepSignedIn;
    private FirebaseAuth mAuth;
    private FirebaseFirestore db;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_signin);

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        btnSignIn = findViewById(R.id.btnSignIn);
        tvForgotPassword = findViewById(R.id.tvForgotPassword);
        tvSignUp = findViewById(R.id.tvSignUp);
        cbKeepSignedIn = findViewById(R.id.cbKeepSignedIn);

        btnSignIn.setOnClickListener(v -> {
            if (!NetworkUtil.isInternetAvailable(this)) {
                Toast.makeText(this, "No internet connection. Please check your network.", Toast.LENGTH_LONG).show();
                return;
            }

            String email = etEmail.getText().toString().trim();
            String password = etPassword.getText().toString().trim();

            if (email.isEmpty()) { etEmail.setError("Email is required"); return; }
            if (password.isEmpty()) { etPassword.setError("Password is required"); return; }

            btnSignIn.setEnabled(false);
            btnSignIn.setText("Signing in...");

            mAuth.signInWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, task -> {
                        if (task.isSuccessful()) {
                            FirebaseUser user = mAuth.getCurrentUser();
                            if (user != null && !user.isEmailVerified()) {
                                Toast.makeText(this,
                                        "Please verify your email first. Check your inbox.",
                                        Toast.LENGTH_LONG).show();
                                mAuth.signOut();
                                btnSignIn.setEnabled(true);
                                btnSignIn.setText("Sign In");
                                return;
                            }
                            
                            // Check if profile is complete
                            checkProfileAndNavigate(user);
                        } else {
                            btnSignIn.setEnabled(true);
                            btnSignIn.setText("Sign In");
                            String msg = task.getException() != null
                                    ? task.getException().getMessage()
                                    : "Sign in failed";
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
        });

        tvForgotPassword.setOnClickListener(v ->
                startActivity(new Intent(SignInActivity.this, VerifyEmailActivity.class)));

        tvSignUp.setOnClickListener(v ->
                startActivity(new Intent(SignInActivity.this, CreateAccountActivity.class)));
    }

    private void checkProfileAndNavigate(FirebaseUser user) {
        if (user == null) return;
        
        db.collection("users").document(user.getUid()).get()
                .addOnSuccessListener(documentSnapshot -> {
                    if (documentSnapshot.exists() && documentSnapshot.contains("fullName")) {
                        // Profile exists, go to Success -> Dashboard
                        Intent intent = new Intent(SignInActivity.this, LoginSuccessActivity.class);
                        intent.putExtra("userId", user.getUid());
                        startActivity(intent);
                    } else {
                        // Profile missing, go to UserInfo
                        Intent intent = new Intent(SignInActivity.this, UserInfoActivity.class);
                        startActivity(intent);
                    }
                    finish();
                })
                .addOnFailureListener(e -> {
                    // On failure, default to success page to avoid locking user out
                    startActivity(new Intent(SignInActivity.this, LoginSuccessActivity.class));
                    finish();
                });
    }
}