package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

public class AdminConfirmEmailActivity extends AppCompatActivity {

    private TextInputEditText etAdminOtpCode;
    private MaterialButton btnAdminVerify;
    private TextView tvAdminResend, tvAdminEmail;
    private CountDownTimer countDownTimer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_confirm_email);

        etAdminOtpCode = findViewById(R.id.etAdminOtpCode);
        btnAdminVerify = findViewById(R.id.btnAdminVerify);
        tvAdminResend  = findViewById(R.id.tvAdminResend);
        tvAdminEmail   = findViewById(R.id.tvAdminEmail);

        // Show the email passed from AdminVerifyEmailActivity
        String email = getIntent().getStringExtra("email");
        if (email != null && tvAdminEmail != null) {
            tvAdminEmail.setText(email);
        }

        startCountdown();

        btnAdminVerify.setOnClickListener(v -> {
            String code = etAdminOtpCode.getText().toString().trim();

            if (code.isEmpty()) {
                etAdminOtpCode.setError("Please enter the verification code");
                return;
            }
            if (code.length() != 5) {
                etAdminOtpCode.setError("Code must be 5 digits");
                return;
            }

            if (countDownTimer != null) countDownTimer.cancel();

            // Proceed to Admin Login Success
            Intent intent = new Intent(AdminConfirmEmailActivity.this, AdminLoginSuccessActivity.class);
            startActivity(intent);
        });

        tvAdminResend.setOnClickListener(v -> {
            Toast.makeText(this, "Code resent!", Toast.LENGTH_SHORT).show();
            startCountdown();
        });
    }

    private void startCountdown() {
        if (countDownTimer != null) countDownTimer.cancel();
        countDownTimer = new CountDownTimer(60000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                long seconds = millisUntilFinished / 1000;
                tvAdminResend.setText(String.format("Resend in %d:%02d", seconds / 60, seconds % 60));
                tvAdminResend.setClickable(false);
            }

            @Override
            public void onFinish() {
                tvAdminResend.setText("Resend code");
                tvAdminResend.setClickable(true);
            }
        }.start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (countDownTimer != null) countDownTimer.cancel();
    }
}
