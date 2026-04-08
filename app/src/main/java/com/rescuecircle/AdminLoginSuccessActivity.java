package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;

public class AdminLoginSuccessActivity extends AppCompatActivity {

    private MaterialButton btnAdminLetsExplore;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_login_success);

        btnAdminLetsExplore = findViewById(R.id.btnAdminLetsExplore);

        // Auto navigate to Admin Dashboard after 3 seconds
        new Handler().postDelayed(this::navigateToAdminDashboard, 3000);

        btnAdminLetsExplore.setOnClickListener(v -> navigateToAdminDashboard());
    }

    private void navigateToAdminDashboard() {
        Intent intent = new Intent(AdminLoginSuccessActivity.this, AdminSelectDepartmentActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }


}
