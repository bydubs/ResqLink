package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

public class UserAdminActivity extends AppCompatActivity {

    MaterialButton btnNewUser, btnAdminLogin;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_user_admin);

        btnNewUser = findViewById(R.id.btnNewUser);
        btnAdminLogin = findViewById(R.id.btnAdminLogin);

        // ✅ NEW USER → SignInActivity
        btnNewUser.setOnClickListener(v -> {
            Intent intent = new Intent(UserAdminActivity.this, SignInActivity.class);
            startActivity(intent);
        });

        // ✅ ADMIN LOG IN → AdminCreateAccountActivity
        btnAdminLogin.setOnClickListener(v -> {
            Intent intent = new Intent(UserAdminActivity.this, AdminCreateAccountActivity.class);
            startActivity(intent);
        });
    }
}