package com.rescuecircle;

import android.Manifest;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.view.WindowCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public class ReportIncidentActivity extends AppCompatActivity {

    private int currentStep = 0;
    private LinearLayout contentArea;
    private TextView tvStepLabel, tvStepTitle, tvSubmitNote;
    private MaterialButton btnNext;
    private View btnBack;

    // Data storage
    private String selectedType = "";
    private String victimName = "";
    private String contactNo = "";
    private int severity = 1;
    private double[] latLon = null;
    private List<String> selectedResponders = new ArrayList<>();
    private String reportDate = "";
    private String reportTime = "";
    private String affectedCount = "";
    private Uri attachedMedia = null;
    private String summaryText = "";

    private FusedLocationProviderClient fusedLocationClient;
    private ActivityResultLauncher<String> mediaPickerLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Edge-to-Edge
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.WHITE);

        setContentView(R.layout.activity_report_incident);

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

        mediaPickerLauncher = registerForActivityResult(new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        attachedMedia = uri;
                        if (currentStep == 2) updateStep(); // Refresh view
                    }
                });

        contentArea = findViewById(R.id.contentArea);
        tvStepLabel = findViewById(R.id.tvStepLabel);
        tvStepTitle = findViewById(R.id.tvStepTitle);
        tvSubmitNote = findViewById(R.id.tvSubmitNote);
        btnNext = findViewById(R.id.btnNext);
        btnBack = findViewById(R.id.btnBack);

        btnNext.setOnClickListener(v -> {
            saveCurrentStepData();
            if (currentStep < 3) {
                currentStep++;
                updateStep();
            } else {
                submitReport();
            }
        });

        btnBack.setOnClickListener(v -> {
            if (currentStep > 0) {
                currentStep--;
                updateStep();
            } else {
                finish();
            }
        });

        updateStep();
    }

    private void updateStep() {
        contentArea.removeAllViews();
        tvSubmitNote.setVisibility(View.GONE);
        btnNext.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#161515")));

        switch (currentStep) {
            case 0:
                tvStepLabel.setText("Step 1 of 4");
                tvStepTitle.setText("Incident Info");
                btnNext.setText("Next — Responders →");
                contentArea.addView(buildStep1());
                break;
            case 1:
                tvStepLabel.setText("Step 2 of 4");
                tvStepTitle.setText("Select Responders");
                btnNext.setText("Next — Details →");
                contentArea.addView(buildStep2());
                break;
            case 2:
                tvStepLabel.setText("Step 3 of 4");
                tvStepTitle.setText("Incident Details");
                btnNext.setText("Next — Review →");
                contentArea.addView(buildStep3());
                break;
            case 3:
                tvStepLabel.setText("Step 4 of 4");
                tvStepTitle.setText("Review & Submit");
                btnNext.setText("Submit Report");
                btnNext.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#DF1D20")));
                tvSubmitNote.setVisibility(View.VISIBLE);
                contentArea.addView(buildStep4());
                break;
        }
        updateProgressBar();
        findViewById(R.id.mainScrollView).scrollTo(0, 0);
    }

    private void updateProgressBar() {
        int activeColor = Color.parseColor("#DF1D20");
        int inactiveColor = Color.parseColor("#2a2a2a");
        int grayText = Color.parseColor("#444444");

        findViewById(R.id.bar1).setBackgroundColor(currentStep >= 0 ? activeColor : inactiveColor);
        findViewById(R.id.dot1).setBackgroundResource(currentStep >= 1 ? R.drawable.bg_circle_red : R.drawable.bg_circle_gray);
        findViewById(R.id.bar2).setBackgroundColor(currentStep >= 1 ? activeColor : inactiveColor);
        findViewById(R.id.dot2).setBackgroundResource(currentStep >= 2 ? R.drawable.bg_circle_red : R.drawable.bg_circle_gray);
        findViewById(R.id.bar3).setBackgroundColor(currentStep >= 2 ? activeColor : inactiveColor);
        findViewById(R.id.dot3).setBackgroundResource(currentStep >= 3 ? R.drawable.bg_circle_red : R.drawable.bg_circle_gray);
        findViewById(R.id.bar4).setBackgroundColor(currentStep >= 3 ? activeColor : inactiveColor);

        TextView[] labels = {findViewById(R.id.tvStep1), findViewById(R.id.tvStep2), findViewById(R.id.tvStep3), findViewById(R.id.tvStep4)};
        for (int i = 0; i < labels.length; i++) {
            labels[i].setTextColor(i <= currentStep ? activeColor : grayText);
            labels[i].setTypeface(null, i == currentStep ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private View buildStep1() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);

        layout.addView(createSectionLabel("WHAT HAPPENED?"));

        // 3x2 Grid
        LinearLayout row1 = createHorizontalLayout();
        row1.addView(createTypeCard("Fire", "🔥"));
        row1.addView(createTypeCard("Medical", "🚑"));
        row1.addView(createTypeCard("Disaster", "🌊"));
        layout.addView(row1);

        LinearLayout row2 = createHorizontalLayout();
        row2.addView(createTypeCard("Crime", "🚔"));
        row2.addView(createTypeCard("Accident", "🚗"));
        row2.addView(createTypeCard("Other", "⚠️"));
        layout.addView(row2);

        layout.addView(createSectionLabel("VICTIM / REPORTER"));
        EditText etVictim = createEditText("Full name of victim", victimName);
        etVictim.setId(View.generateViewId());
        layout.addView(etVictim);

        LinearLayout reporterRow = createHorizontalLayout();
        LinearLayout contactCol = new LinearLayout(this);
        contactCol.setOrientation(LinearLayout.VERTICAL);
        contactCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        contactCol.addView(createSectionLabel("CONTACT NO."));
        contactCol.addView(createEditText("+63 ___", contactNo));
        reporterRow.addView(contactCol);

        LinearLayout severityCol = new LinearLayout(this);
        severityCol.setOrientation(LinearLayout.VERTICAL);
        severityCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        severityCol.addView(createSectionLabel("SEVERITY"));
        severityCol.addView(createSeveritySelector());
        reporterRow.addView(severityCol);
        layout.addView(reporterRow);

        layout.addView(createSectionLabel("LOCATION"));
        layout.addView(createLocationCard());

        return layout;
    }

    private View buildStep2() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.addView(createSectionLabel("WHO SHOULD RESPOND?"));

        String[][] responders = {
                {"Fire & Rescue", "🚒 — BFP"},
                {"Medical / Ambulance", "🚑 — DOH"},
                {"Police / Law Enforcement", "🚔 — PNP"},
                {"Local Government Unit", "🏛️ — LGU"},
                {"Red Cross / First Aid", "🔴 — PNRC"},
                {"Disaster Response", "🌀 — NDRRMC"}
        };

        for (String[] r : responders) {
            layout.addView(createResponderRow(r[0], r[1]));
        }
        return layout;
    }

    private View buildStep3() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);

        layout.addView(createSectionLabel("DATE & TIME"));
        LinearLayout dtRow = createHorizontalLayout();
        dtRow.addView(createDateTimeCard("Date", reportDate.isEmpty() ? "Select Date" : reportDate, true));
        dtRow.addView(createDateTimeCard("Time", reportTime.isEmpty() ? "Select Time" : reportTime, false));
        layout.addView(dtRow);

        layout.addView(createSectionLabel("PEOPLE AFFECTED"));
        layout.addView(createAffectedSelector());

        layout.addView(createSectionLabel("ATTACH PHOTO / VIDEO"));
        layout.addView(createMediaAttachmentCard());

        layout.addView(createSectionLabel("SUMMARY"));
        EditText etSummary = createEditText("Provide a detailed narrative...", summaryText);
        etSummary.setMinHeight(dpToPx(80));
        etSummary.setGravity(Gravity.TOP);
        layout.addView(etSummary);

        return layout;
    }

    private View buildStep4() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);

        MaterialCardView banner = new MaterialCardView(this);
        banner.setCardBackgroundColor(Color.parseColor("#DF1D20"));
        banner.setRadius(dpToPx(12));
        TextView tvBanner = new TextView(this);
        tvBanner.setText("Review carefully. This report will be sent to responders immediately.");
        tvBanner.setTextColor(Color.WHITE);
        tvBanner.setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12));
        tvBanner.setTextSize(12);
        banner.addView(tvBanner);
        layout.addView(banner);

        layout.addView(createSummaryCard("Incident Information", 0));
        layout.addView(createSummaryCard("Responders", 1));
        layout.addView(createSummaryCard("Details", 2));

        return layout;
    }

    // Helper UI Builders
    private TextView createSectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setTextColor(Color.parseColor("#999999"));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dpToPx(16), 0, dpToPx(8));
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout createHorizontalLayout() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(0, 0, 0, dpToPx(8)); // Added bottom margin to the row
        l.setLayoutParams(lp);
        return l;
    }
    private View createTypeCard(String type, String emoji) {
        MaterialCardView card = new MaterialCardView(this);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dpToPx(80), 1);
        lp.setMargins(dpToPx(4), dpToPx(4), dpToPx(4), dpToPx(4));
        card.setLayoutParams(lp);
        card.setRadius(dpToPx(14));
        card.setCardElevation(0);

        boolean isSelected = selectedType.equals(type);
        card.setCardBackgroundColor(isSelected
                ? Color.parseColor("#DF1D20")
                : Color.WHITE);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        inner.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // Emoji — centered with MATCH_PARENT width
        TextView tvEmoji = new TextView(this);
        tvEmoji.setText(emoji);
        tvEmoji.setTextSize(22);
        tvEmoji.setGravity(Gravity.CENTER);
        tvEmoji.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        inner.addView(tvEmoji);

        // Label — centered below emoji
        TextView tvType = new TextView(this);
        tvType.setText(type);
        tvType.setTextSize(11);
        tvType.setGravity(Gravity.CENTER);
        tvType.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        tvType.setTextColor(isSelected
                ? Color.WHITE
                : Color.parseColor("#222222"));
        inner.addView(tvType);

        card.addView(inner);
        card.setOnClickListener(v -> {
            selectedType = type;
            updateStep();
        });
        return card;
    }

    private EditText createEditText(String hint, String text) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(text);
        et.setBackgroundResource(R.drawable.bg_white_rounded);
        et.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        et.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dpToPx(8));
        et.setLayoutParams(lp);
        return et;
    }

    private View createSeveritySelector() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 1; i <= 5; i++) {
            View v = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dpToPx(8), 1);
            lp.setMargins(dpToPx(2), 0, dpToPx(2), 0);
            v.setLayoutParams(lp);
            int currentI = i;
            if (i <= severity) {
                v.setBackgroundColor(severity <= 2 ? Color.parseColor("#DF1D20") : Color.parseColor("#FFA500"));
            } else {
                v.setBackgroundColor(Color.parseColor("#DDDDDD"));
            }
            v.setOnClickListener(view -> {
                severity = currentI;
                updateStep();
            });
            layout.addView(v);
        }
        return layout;
    }

    private View createLocationCard() {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dpToPx(12));
        card.setCardBackgroundColor(Color.WHITE);
        card.setCardElevation(0);

        LinearLayout inner = new LinearLayout(this);
        inner.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        inner.setGravity(Gravity.CENTER_VERTICAL);

        TextView tv = new TextView(this);
        tv.setText(latLon == null ? "📍 Use current GPS location" : "📍 Location Attached");
        tv.setTextColor(Color.parseColor("#DF1D20"));
        inner.addView(tv);

        card.addView(inner);
        card.setOnClickListener(v -> requestLocation());
        return card;
    }

    private void requestLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            fusedLocationClient.getLastLocation().addOnSuccessListener(location -> {
                if (location != null) {
                    latLon = new double[]{location.getLatitude(), location.getLongitude()};
                    Toast.makeText(this, "Location detected", Toast.LENGTH_SHORT).show();
                    updateStep();
                }
            });
        } else {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 100);
        }
    }

    private View createResponderRow(String name, String sub) {
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dpToPx(10));
        card.setLayoutParams(lp);
        card.setRadius(dpToPx(14));
        card.setCardElevation(0);

        boolean isSelected = selectedResponders.contains(name);
        card.setCardBackgroundColor(isSelected ? Color.parseColor("#161515") : Color.WHITE);

        LinearLayout inner = new LinearLayout(this);
        inner.setPadding(dpToPx(14), dpToPx(14), dpToPx(14), dpToPx(14));
        inner.setGravity(Gravity.CENTER_VERTICAL);

        TextView tv = new TextView(this);
        tv.setText(name + "\n" + sub);
        tv.setTextColor(isSelected ? Color.WHITE : Color.parseColor("#222222"));
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        inner.addView(tv);

        View check = new View(this);
        check.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(20), dpToPx(20)));
        check.setBackgroundResource(isSelected ? R.drawable.bg_circle_red : R.drawable.bg_circle_gray);
        inner.addView(check);

        card.addView(inner);
        card.setOnClickListener(v -> {
            if (isSelected) selectedResponders.remove(name);
            else selectedResponders.add(name);
            updateStep();
        });
        return card;
    }

    private View createDateTimeCard(String label, String val, boolean isDate) {
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
        card.setLayoutParams(lp);
        card.setRadius(dpToPx(12));
        card.setCardElevation(0);

        TextView tv = new TextView(this);
        tv.setText(label + ": " + val);
        tv.setPadding(dpToPx(12), dpToPx(16), dpToPx(12), dpToPx(16));
        tv.setTextSize(13);
        card.addView(tv);

        card.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            if (isDate) {
                new DatePickerDialog(this, (view, y, m, d) -> {
                    reportDate = d + "/" + (m + 1) + "/" + y;
                    updateStep();
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
            } else {
                new TimePickerDialog(this, (view, h, min) -> {
                    reportTime = h + ":" + min;
                    updateStep();
                }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
            }
        });
        return card;
    }

    private View createAffectedSelector() {
        LinearLayout row = createHorizontalLayout();
        String[] options = {"1–5 / Few", "6–20 / Several", "20+ / Many"};
        for (String opt : options) {
            MaterialCardView card = new MaterialCardView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
            card.setLayoutParams(lp);
            card.setRadius(dpToPx(12));
            boolean isSel = affectedCount.equals(opt);
            card.setCardBackgroundColor(isSel ? Color.parseColor("#15DF1D20") : Color.WHITE);
            TextView tv = new TextView(this);
            tv.setText(opt);
            tv.setTextSize(11);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, dpToPx(12), 0, dpToPx(12));
            tv.setTextColor(isSel ? Color.parseColor("#DF1D20") : Color.parseColor("#222222"));
            card.addView(tv);
            card.setOnClickListener(v -> {
                affectedCount = opt;
                updateStep();
            });
            row.addView(card);
        }
        return row;
    }

    private View createMediaAttachmentCard() {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dpToPx(16));
        card.setCardElevation(0);
        card.setStrokeColor(Color.parseColor("#CCCCCC"));
        card.setStrokeWidth(dpToPx(1));

        TextView tv = new TextView(this);
        tv.setText(attachedMedia == null ? "📷 Tap to attach evidence\nPhoto or video — optional" : "✅ File Attached");
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dpToPx(24), 0, dpToPx(24));
        card.addView(tv);
        card.setOnClickListener(v -> mediaPickerLauncher.launch("*/*"));
        return card;
    }

    private View createSummaryCard(String title, int step) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout header = createHorizontalLayout();
        header.setPadding(0, dpToPx(16), 0, dpToPx(4));
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(tvTitle);

        TextView edit = new TextView(this);
        edit.setText("Edit");
        edit.setTextColor(Color.parseColor("#DF1D20"));
        edit.setOnClickListener(v -> {
            currentStep = step;
            updateStep();
        });
        header.addView(edit);
        wrap.addView(header);

        MaterialCardView body = new MaterialCardView(this);
        body.setRadius(dpToPx(12));
        body.setCardElevation(0);
        TextView tvBody = new TextView(this);
        tvBody.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        tvBody.setTextSize(13);

        String content = "";
        if (step == 0) content = "Type: " + selectedType + "\nVictim: " + victimName + "\nContact: " + contactNo;
        if (step == 1) content = "Responders: " + selectedResponders.toString();
        if (step == 2) content = "Time: " + reportDate + " " + reportTime + "\nAffected: " + affectedCount;

        tvBody.setText(content);
        body.addView(tvBody);
        wrap.addView(body);
        return wrap;
    }

    private void saveCurrentStepData() {
        // Since we are rebuilding the views, we need to extract data from edittexts if any
        // In a real app we'd use ViewModel or persistent references
    }

    private void submitReport() {
        Toast.makeText(this, "Report submitted successfully!", Toast.LENGTH_LONG).show();
        finish();
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round((float) dp * density);
    }
}