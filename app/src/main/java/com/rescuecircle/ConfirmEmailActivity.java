package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

public class ConfirmEmailActivity extends AppCompatActivity {

    private MaterialButton btnVerify;
    private TextView tvResend, tvConfirmSubtitle;
    private CountDownTimer countDownTimer;
    private FirebaseAuth mAuth;
    private String email;
    private String mode; // "registration" or "password_reset"

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_confirm_email);

        mAuth = FirebaseAuth.getInstance();
        btnVerify = findViewById(R.id.btnVerify);
        tvResend = findViewById(R.id.tvResend);
        tvConfirmSubtitle = findViewById(R.id.tvConfirmSubtitle);

        email = getIntent().getStringExtra("email");
        mode = getIntent().getStringExtra("mode");
        if (email == null) mode = "registration";

        if ("password_reset".equals(mode)) {
            tvConfirmSubtitle.setText(
                    "A password reset link has been sent to\n" + email +
                            "\n\nClick the link in the email, then come back and sign in.");
            btnVerify.setText("Go to Sign In");
        } else {
            tvConfirmSubtitle.setText(
                    "A verification link has been sent to\n" + email +
                            "\n\nClick the link in the email to verify your account.");
            btnVerify.setText("I've Verified — Sign In");
        }

        startCountdown();

        btnVerify.setOnClickListener(v -> {
            if ("password_reset".equals(mode)) {
                startActivity(new Intent(ConfirmEmailActivity.this, SignInActivity.class));
                finish();
                return;
            }

            // For registration: re-check if user has verified their email
            FirebaseUser user = mAuth.getCurrentUser();
            if (user != null) {
                user.reload().addOnCompleteListener(task -> {
                    if (user.isEmailVerified()) {
                        if (countDownTimer != null) countDownTimer.cancel();
                        
                        // User is verified. Sign out first so they can sign in properly at the login page
                        mAuth.signOut();
                        
                        Toast.makeText(this, "Email verified! Please sign in.", Toast.LENGTH_LONG).show();
                        
                        // Navigate back to SignInActivity
                        Intent intent = new Intent(ConfirmEmailActivity.this, SignInActivity.class);
                        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(intent);
                        finish();
                    } else {
                        Toast.makeText(this,
                                "Email not verified yet. Please check your inbox.",
                                Toast.LENGTH_LONG).show();
                    }
                });
            } else {
                // User not signed in — go to sign in
                startActivity(new Intent(ConfirmEmailActivity.this, SignInActivity.class));
                finish();
            }
        });

        tvResend.setOnClickListener(v -> resendEmail());
    }

    private void resendEmail() {
        FirebaseUser user = mAuth.getCurrentUser();
        if (user != null && !"password_reset".equals(mode)) {
            user.sendEmailVerification().addOnCompleteListener(task -> {
                if (task.isSuccessful()) {
                    Toast.makeText(this, "Verification email resent!", Toast.LENGTH_SHORT).show();
                    startCountdown();
                } else {
                    Toast.makeText(this, "Failed to resend email.", Toast.LENGTH_SHORT).show();
                }
            });
        } else if ("password_reset".equals(mode)) {
            mAuth.sendPasswordResetEmail(email).addOnCompleteListener(task -> {
                Toast.makeText(this,
                        task.isSuccessful() ? "Reset email resent!" : "Failed to resend.",
                        Toast.LENGTH_SHORT).show();
                if (task.isSuccessful()) startCountdown();
            });
        }
    }

    private void startCountdown() {
        if (countDownTimer != null) countDownTimer.cancel();
        tvResend.setClickable(false);
        countDownTimer = new CountDownTimer(60000, 1000) {
            @Override public void onTick(long ms) {
                long s = ms / 1000;
                tvResend.setText(String.format("Resend in %d:%02d", s / 60, s % 60));
            }
            @Override public void onFinish() {
                tvResend.setText("Resend email");
                tvResend.setClickable(true);
            }
        }.start();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (countDownTimer != null) countDownTimer.cancel();
    }
}