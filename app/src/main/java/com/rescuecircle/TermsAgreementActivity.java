package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;

public class TermsAgreementActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_terms_agreement);

        CheckBox cbAgree = findViewById(R.id.cbAgree);
        MaterialButton btnAccept = findViewById(R.id.btnAccept);

        btnAccept.setOnClickListener(v -> {
            if (cbAgree.isChecked()) {
                Intent intent = new Intent(TermsAgreementActivity.this, DashboardActivity.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
                finish();
            } else {
                Toast.makeText(this, "Please agree to the terms first", Toast.LENGTH_SHORT).show();
            }
        });
    }
}