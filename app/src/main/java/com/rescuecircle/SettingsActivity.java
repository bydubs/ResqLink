package com.rescuecircle;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.firebase.auth.FirebaseAuth;

public class SettingsActivity extends AppCompatActivity {

    private SwitchMaterial switchNotifications, switchAlertSound, switchPrivacy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 1. Edge-to-edge setup
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.WHITE);

        View decorView = window.getDecorView();
        WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(window, decorView);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(true);

        setContentView(R.layout.activity_settings);

        // 2. Bottom nav insets
        BottomNavigationView bottomNav = findViewById(R.id.bottomNavigation);
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav, (v, insets) -> {
            int bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
            return insets;
        });

        // 3. Set selected item
        bottomNav.setSelectedItemId(R.id.nav_settings);

        // 4. Bottom nav clicks
        bottomNav.setOnItemSelectedListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.nav_home) {
                Intent intent = new Intent(SettingsActivity.this, DashboardActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                return true;
            } else if (itemId == R.id.nav_settings) {
                return true;
            } else if (itemId == R.id.nav_profile) {
                Intent intent = new Intent(SettingsActivity.this, ProfileActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                return true;
            }
            return false;
        });

        // 5. Wire up switches
        switchNotifications = findViewById(R.id.switchNotifications);
        switchAlertSound = findViewById(R.id.switchAlertSound);
        switchPrivacy = findViewById(R.id.switchPrivacy);

        switchNotifications.setOnCheckedChangeListener((buttonView, isChecked) -> {
            // TODO: Save to SharedPreferences
        });

        switchAlertSound.setOnCheckedChangeListener((buttonView, isChecked) -> {
            // TODO: Save to SharedPreferences
        });

        switchPrivacy.setOnCheckedChangeListener((buttonView, isChecked) -> {
            // TODO: Save to SharedPreferences
        });

        // 6. btnLogOut click
        findViewById(R.id.btnLogOut).setOnClickListener(v -> {
            // Actual Firebase Sign Out
            FirebaseAuth.getInstance().signOut();
            
            Intent intent = new Intent(SettingsActivity.this, FrontPageActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        });
    }
}