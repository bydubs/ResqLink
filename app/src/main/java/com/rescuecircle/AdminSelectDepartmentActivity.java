package com.rescuecircle;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.google.android.material.button.MaterialButton;

public class AdminSelectDepartmentActivity extends AppCompatActivity {

    // Cards
    private LinearLayout cardFire, cardCrime, cardDisaster,
                         cardAccident, cardMedical, cardLgu;

    // Checkmarks
    private ImageView checkFire, checkCrime, checkDisaster,
                      checkAccident, checkMedical, checkLgu;

    // UI
    private MaterialButton btnContinue;
    private TextView tvSelected, tvInstruction;

    // State
    private LinearLayout selectedCard = null;
    private ImageView selectedCheck   = null;
    private String selectedDepartment = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_admin_select_department);

        // Bind cards
        cardFire      = findViewById(R.id.cardFire);
        cardCrime     = findViewById(R.id.cardCrime);
        cardDisaster  = findViewById(R.id.cardDisaster);
        cardAccident  = findViewById(R.id.cardAccident);
        cardMedical   = findViewById(R.id.cardMedical);
        cardLgu       = findViewById(R.id.cardLgu);

        // Bind checkmarks
        checkFire     = findViewById(R.id.checkFire);
        checkCrime    = findViewById(R.id.checkCrime);
        checkDisaster = findViewById(R.id.checkDisaster);
        checkAccident = findViewById(R.id.checkAccident);
        checkMedical  = findViewById(R.id.checkMedical);
        checkLgu      = findViewById(R.id.checkLgu);

        // Bind UI
        btnContinue   = findViewById(R.id.btnContinue);
        tvSelected    = findViewById(R.id.tvSelected);
        tvInstruction = findViewById(R.id.tvInstruction);

        // Set click listeners
        cardFire.setOnClickListener(v     -> selectDepartment(cardFire,     checkFire,     "Fire & Rescue"));
        cardCrime.setOnClickListener(v    -> selectDepartment(cardCrime,    checkCrime,    "Crime & Safety"));
        cardDisaster.setOnClickListener(v -> selectDepartment(cardDisaster, checkDisaster, "Disaster Response"));
        cardAccident.setOnClickListener(v -> selectDepartment(cardAccident, checkAccident, "Accident Response"));
        cardMedical.setOnClickListener(v  -> selectDepartment(cardMedical,  checkMedical,  "Medical Services"));
        cardLgu.setOnClickListener(v      -> selectDepartment(cardLgu,      checkLgu,      "LGU"));

        // Continue button
        btnContinue.setOnClickListener(v -> {
            if (selectedDepartment != null) {
                // Navigate to AdminDashboardActivity which handles the department extra
                Intent intent = new Intent(AdminSelectDepartmentActivity.this, AdminDashboardActivity.class);
                intent.putExtra("department", selectedDepartment);
                startActivity(intent);
            }
        });
    }

    private void selectDepartment(LinearLayout card, ImageView check, String department) {

        // Deselect previous card
        if (selectedCard != null) {
            selectedCard.setBackground(
                ContextCompat.getDrawable(this, R.drawable.bg_dept_card)
            );
            if (selectedCheck != null) {
                selectedCheck.setVisibility(View.GONE);
            }
        }

        // Select new card
        card.setBackground(
            ContextCompat.getDrawable(this, R.drawable.bg_dept_card_selected)
        );
        check.setVisibility(View.VISIBLE);

        // Update state
        selectedCard       = card;
        selectedCheck      = check;
        selectedDepartment = department;

        // Update UI
        tvInstruction.setText("Department selected");
        tvInstruction.setTextColor(0xFF888888);

        tvSelected.setVisibility(View.VISIBLE);
        tvSelected.setText("Selected: " + department);
        
        // Enable the continue button once a department is selected
        btnContinue.setEnabled(true);
    }
}
