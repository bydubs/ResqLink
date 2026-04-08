package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;

public class FrontPageActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        // Auto-login check
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser != null && currentUser.isEmailVerified()) {
            if (NetworkUtil.isInternetAvailable(this)) {
                checkUserRoleAndRedirect(currentUser.getUid());
                // We don't call setContentView yet to avoid flicker
                return;
            } else {
                // No internet to check role, but we have a session. 
                // Defaulting to User Dashboard as it's the most common.
                startActivity(new Intent(FrontPageActivity.this, DashboardActivity.class));
                finish();
                return;
            }
        }

        setContentView(R.layout.activity_front_page);

        MaterialButton btnGetStarted = findViewById(R.id.btnGetStarted);

        btnGetStarted.setOnClickListener(v -> {
            Intent intent = new Intent(FrontPageActivity.this, UserAdminActivity.class);
            startActivity(intent);
        });
    }

    private void checkUserRoleAndRedirect(String uid) {
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
                .addOnSuccessListener(documentSnapshot -> {
                    String role = documentSnapshot.getString("role");
                    if ("admin".equals(role)) {
                        startActivity(new Intent(FrontPageActivity.this, AdminDashboardActivity.class));
                    } else {
                        startActivity(new Intent(FrontPageActivity.this, DashboardActivity.class));
                    }
                    finish();
                })
                .addOnFailureListener(e -> {
                    // If Firestore fails, default to User Dashboard
                    startActivity(new Intent(FrontPageActivity.this, DashboardActivity.class));
                    finish();
                });
    }
}