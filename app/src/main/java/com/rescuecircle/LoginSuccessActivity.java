package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

public class LoginSuccessActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login_success);

        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();

        // FIX: Use 'tvTitle' because that is the ID in your XML
        TextView tvWelcome = findViewById(R.id.tvTitle);

        if (tvWelcome != null && user != null) {
            String name = user.getDisplayName();
            // This will change "Login Successful" to "Welcome, [Name]!"
            tvWelcome.setText("Welcome, " + (name != null ? name : "User") + "!");
        }

        // FIX: Use 'btnLetsExplore' because that is the ID in your XML
        View btnExplore = findViewById(R.id.btnLetsExplore);
        if (btnExplore != null) {
            btnExplore.setOnClickListener(v -> {
                startActivity(new Intent(this, DashboardActivity.class));
                finish();
            });
        }

        // Optional: Auto-navigate after 2 seconds if they don't click the button
        new Handler().postDelayed(() -> {
            if (!isFinishing()) {
                startActivity(new Intent(this, DashboardActivity.class));
                finish();
            }
        }, 2000);
    }
}