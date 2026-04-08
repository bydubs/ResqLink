package com.rescuecircle;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.button.MaterialButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.Map;

public class UserInfoActivity extends AppCompatActivity {

    private static final String TAG = "UserInfoActivity";
    private String selectedBloodType = "";
    private EditText etFullName, etContact, etOccupation, etAddress, etAllergies, etEmergencyName, etEmergencyNumber;
    private FirebaseFirestore db;
    private FirebaseAuth mAuth;
    private MaterialButton btnContinue;

    private final int[] bloodTypePillIds = {
            R.id.btApos, R.id.btAneg,
            R.id.btBpos, R.id.btBneg,
            R.id.btOpos, R.id.btOneg,
            R.id.btABpos, R.id.btABneg
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mAuth = FirebaseAuth.getInstance();
        db = FirebaseFirestore.getInstance();

        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.parseColor("#F5F5F5"));
        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(true);

        setContentView(R.layout.activity_user_info);

        etFullName = findViewById(R.id.etFullName);
        etContact = findViewById(R.id.etContact);
        etOccupation = findViewById(R.id.etOccupation);
        etAddress = findViewById(R.id.etAddress);
        etAllergies = findViewById(R.id.etAllergies);
        etEmergencyName = findViewById(R.id.etEmergencyName);
        etEmergencyNumber = findViewById(R.id.etEmergencyNumber);
        btnContinue = findViewById(R.id.btnContinue);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.flProfileImage).setOnClickListener(v ->
                Toast.makeText(this, "Select Profile Picture", Toast.LENGTH_SHORT).show());

        setupBloodTypePills();
        btnContinue.setOnClickListener(v -> saveDataAndContinue());
    }

    private void setupBloodTypePills() {
        for (int pillId : bloodTypePillIds) {
            TextView pill = findViewById(pillId);
            if (pill != null) {
                pill.setOnClickListener(v -> {
                    selectedBloodType = ((TextView) v).getText().toString();
                    updateBloodTypePills();
                });
            }
        }
    }

    private void updateBloodTypePills() {
        for (int pillId : bloodTypePillIds) {
            TextView pill = findViewById(pillId);
            if (pill == null) continue;
            boolean isSelected = pill.getText().toString().equals(selectedBloodType);
            pill.setBackgroundColor(isSelected ? Color.parseColor("#DF1D20") : Color.parseColor("#F5F5F5"));
            pill.setTextColor(isSelected ? Color.WHITE : Color.parseColor("#888888"));
        }
    }

    private void saveDataAndContinue() {
        FirebaseUser user = mAuth.getCurrentUser();
        if (user == null) {
            Toast.makeText(this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, SignInActivity.class));
            finish();
            return;
        }

        String fullName = etFullName.getText().toString().trim();
        String contact = etContact.getText().toString().trim();
        String occupation = etOccupation.getText().toString().trim();
        String address = etAddress.getText().toString().trim();
        String allergies = etAllergies.getText().toString().trim();
        String emergencyName = etEmergencyName.getText().toString().trim();
        String emergencyNumber = etEmergencyNumber.getText().toString().trim();

        if (fullName.isEmpty()) { etFullName.setError("Full name is required"); return; }
        if (contact.isEmpty()) { etContact.setError("Contact number is required"); return; }

        btnContinue.setEnabled(false);
        btnContinue.setText("Saving...");

        Map<String, Object> userData = new HashMap<>();
        userData.put("fullName", fullName);
        userData.put("contact", contact);
        userData.put("occupation", occupation);
        userData.put("address", address);
        userData.put("bloodType", selectedBloodType);
        userData.put("allergies", allergies);
        userData.put("emergencyName", emergencyName);
        userData.put("emergencyNumber", emergencyNumber);
        userData.put("role", "user");
        userData.put("isProfileComplete", true);

        db.collection("users").document(user.getUid())
                .set(userData, SetOptions.merge())
                .addOnSuccessListener(aVoid -> {
                    Log.d(TAG, "Profile saved successfully");
                    btnContinue.setEnabled(true);
                    btnContinue.setText("Continue");
                    
                    String source = getIntent().getStringExtra("source");
                    if ("profile_edit".equals(source)) {
                        finish();
                    } else {
                        startActivity(new Intent(UserInfoActivity.this, TermsAgreementActivity.class));
                    }
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Error saving profile", e);
                    btnContinue.setEnabled(true);
                    btnContinue.setText("Continue");
                    Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
    }
}