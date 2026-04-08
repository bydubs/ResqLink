package com.rescuecircle;

import android.Manifest;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.RequiresPermission;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

public class SosActivity extends AppCompatActivity {

    private FrameLayout sosContainer;
    private TextView tvLiveBadge;
    private int sosState = 0;
    private CountDownTimer countDownTimer;
    private long startTime = 0;
    private Handler elapsedHandler = new Handler(Looper.getMainLooper());
    private Runnable elapsedRunnable;
    private double lat, lon;
    private boolean isOffline = false;
    private FusedLocationProviderClient fusedLocationClient;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Edge-to-edge
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);

        setContentView(R.layout.activity_sos);

        sosContainer = findViewById(R.id.sosContainer);
        tvLiveBadge = findViewById(R.id.tvLiveBadge);

        lat = getIntent().getDoubleExtra("lat", 0);
        lon = getIntent().getDoubleExtra("lon", 0);

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

        updateState();
    }

    private void updateState() {
        sosContainer.removeAllViews();
        tvLiveBadge.setVisibility(View.GONE);

        switch (sosState) {
            case 0:
                setupState0();
                break;
            case 2:
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED || ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    // TODO: Consider calling
                    //    ActivityCompat#requestPermissions
                    // here to request the missing permissions, and then overriding
                    //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                    //                                          int[] grantResults)
                    // to handle the case where the user grants the permission. See the documentation
                    // for ActivityCompat#requestPermissions for more details.
                    return;
                }
                setupState2();
                break;
            case 3:
                setupState3();
                break;
        }
    }

    private void setupState0() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(0, 100, 0, 0);

        // Banner
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(0, 50, 0, 50);

        View dot = new View(this);
        GradientDrawable dotDrawable = new GradientDrawable();
        dotDrawable.setShape(GradientDrawable.OVAL);
        dotDrawable.setColor(Color.parseColor("#DF1D20"));
        dot.setBackground(dotDrawable);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(24, 24);
        dotParams.setMargins(0, 0, 20, 0);
        dot.setLayoutParams(dotParams);

        AlphaAnimation anim = new AlphaAnimation(0.2f, 1.0f);
        anim.setDuration(500);
        anim.setRepeatMode(Animation.REVERSE);
        anim.setRepeatCount(Animation.INFINITE);
        dot.startAnimation(anim);

        TextView tvBanner = new TextView(this);
        tvBanner.setText("SOS Activating...");
        tvBanner.setTextColor(Color.parseColor("#DF1D20"));
        tvBanner.setTextSize(18);
        tvBanner.setTypeface(null, Typeface.BOLD);

        banner.addView(dot);
        banner.addView(tvBanner);
        layout.addView(banner);

        // Countdown Circle
        FrameLayout circleFrame = new FrameLayout(this);
        LinearLayout.LayoutParams circleParams = new LinearLayout.LayoutParams(dpToPx(120), dpToPx(120));
        circleParams.setMargins(0, 100, 0, 50);
        circleFrame.setLayoutParams(circleParams);

        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setStroke(dpToPx(6), Color.parseColor("#DF1D20"));
        circleFrame.setBackground(circleBg);

        TextView tvCountdown = new TextView(this);
        tvCountdown.setId(View.generateViewId());
        tvCountdown.setText("3");
        tvCountdown.setTextColor(Color.parseColor("#DF1D20"));
        tvCountdown.setTextSize(42);
        tvCountdown.setTypeface(null, Typeface.BOLD);
        FrameLayout.LayoutParams textParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.gravity = Gravity.CENTER;
        tvCountdown.setLayoutParams(textParams);
        circleFrame.addView(tvCountdown);
        layout.addView(circleFrame);

        TextView tvSub1 = new TextView(this);
        tvSub1.setText("Sending emergency alert");
        tvSub1.setTextColor(Color.WHITE);
        tvSub1.setTextSize(13);
        tvSub1.setTypeface(null, Typeface.BOLD);
        layout.addView(tvSub1);

        TextView tvSub2 = new TextView(this);
        tvSub2.setText("Your GPS location will be shared with responders");
        tvSub2.setTextColor(Color.GRAY);
        tvSub2.setTextSize(11);
        LinearLayout.LayoutParams sub2Params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sub2Params.setMargins(0, 10, 0, 0);
        tvSub2.setLayoutParams(sub2Params);
        layout.addView(tvSub2);

        // Cancel Button
        Button btnCancel = new Button(this);
        btnCancel.setText("Cancel SOS");
        btnCancel.setTextColor(Color.WHITE);
        btnCancel.setAllCaps(false);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(Color.parseColor("#2a2a2a"));
        btnBg.setCornerRadius(dpToPx(24));
        btnCancel.setBackground(btnBg);
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(dpToPx(200), ViewGroup.LayoutParams.WRAP_CONTENT);
        btnParams.setMargins(0, 150, 0, 0);
        btnCancel.setLayoutParams(btnParams);
        btnCancel.setOnClickListener(v -> {
            if (countDownTimer != null) countDownTimer.cancel();
            finish();
        });
        layout.addView(btnCancel);

        sosContainer.addView(layout);

        countDownTimer = new CountDownTimer(3000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                tvCountdown.setText(String.valueOf((millisUntilFinished / 1000) + 1));
            }

            @Override
            public void onFinish() {
                triggerSOS();
            }
        }.start();
    }

    private void triggerSOS() {
        isOffline = !isNetworkAvailable();
        if (isOffline) {
            Toast.makeText(this, "No internet — SMS fallback will be used", Toast.LENGTH_LONG).show();
        }
        sosState = 2;
        updateState();
    }

    @RequiresPermission(allOf = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION})
    private void setupState2() {
        tvLiveBadge.setVisibility(View.VISIBLE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dpToPx(20), dpToPx(100), dpToPx(20), 0);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("Emergency Alert Active");
        tvTitle.setTextColor(Color.parseColor("#DF1D20"));
        tvTitle.setTextSize(22);
        tvTitle.setTypeface(null, Typeface.BOLD);
        layout.addView(tvTitle);

        TextView tvSubtitle = new TextView(this);
        tvSubtitle.setText("Responders have been notified");
        tvSubtitle.setTextColor(Color.GRAY);
        tvSubtitle.setTextSize(14);
        layout.addView(tvSubtitle);

        // Map Area
        MapView mapView = new MapView(this);
        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(false);
        LinearLayout.LayoutParams mapParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(130));
        mapParams.setMargins(0, dpToPx(20), 0, dpToPx(20));
        mapView.setLayoutParams(mapParams);
        if (lat != 0 && lon != 0) {
            mapView.getController().setZoom(16.0);
            mapView.getController().setCenter(new GeoPoint(lat, lon));
        } else {
            fusedLocationClient.getLastLocation().addOnSuccessListener(location -> {
                if (location != null) {
                    lat = location.getLatitude();
                    lon = location.getLongitude();
                    mapView.getController().setZoom(16.0);
                    mapView.getController().setCenter(new GeoPoint(lat, lon));
                    updateSosAddress(findViewById(R.id.tvSosAddress));
                }
            });
        }
        layout.addView(mapView);

        // Info Card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#1e1e1e"));
        cardBg.setCornerRadius(dpToPx(12));
        card.setBackground(cardBg);

        TextView tvLocLabel = new TextView(this);
        tvLocLabel.setText("Your location");
        tvLocLabel.setTextColor(Color.GRAY);
        tvLocLabel.setTextSize(12);
        card.addView(tvLocLabel);

        TextView tvSosAddress = new TextView(this);
        tvSosAddress.setId(R.id.tvSosAddress);
        tvSosAddress.setText("Locating...");
        tvSosAddress.setTextColor(Color.WHITE);
        tvSosAddress.setTextSize(14);
        tvSosAddress.setTypeface(null, Typeface.BOLD);
        card.addView(tvSosAddress);
        updateSosAddress(tvSosAddress);

        LinearLayout miniCards = new LinearLayout(this);
        miniCards.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams miniParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        miniParams.setMargins(0, dpToPx(16), 0, 0);
        miniCards.setLayoutParams(miniParams);

        // Elapsed Card
        LinearLayout elapsedCard = createMiniCard("Elapsed", "00:00", "#DF1D20");
        miniCards.addView(elapsedCard);

        // Notified Card
        LinearLayout notifiedCard = createMiniCard("Notified", isOffline ? "SMS Sent" : "3 units", "#FFFFFF");
        miniCards.addView(notifiedCard);

        card.addView(miniCards);
        layout.addView(card);

        // Cancel Button
        Button btnCancel = new Button(this);
        btnCancel.setText("Cancel Emergency");
        btnCancel.setTextColor(Color.WHITE);
        btnCancel.setAllCaps(false);
        btnCancel.setTypeface(null, Typeface.BOLD);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(Color.parseColor("#DF1D20"));
        btnBg.setCornerRadius(dpToPx(8));
        btnCancel.setBackground(btnBg);
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(50));
        btnParams.setMargins(0, dpToPx(40), 0, 0);
        btnCancel.setLayoutParams(btnParams);
        btnCancel.setOnClickListener(v -> showCancelConfirmation());
        layout.addView(btnCancel);

        sosContainer.addView(layout);

        // Start Timer
        startTime = System.currentTimeMillis();
        elapsedRunnable = new Runnable() {
            @Override
            public void run() {
                long millis = System.currentTimeMillis() - startTime;
                int seconds = (int) (millis / 1000);
                int minutes = seconds / 60;
                seconds = seconds % 60;
                TextView tvElapsed = (TextView) elapsedCard.getChildAt(1);
                tvElapsed.setText(String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds));
                elapsedHandler.postDelayed(this, 1000);
            }
        };
        elapsedHandler.post(elapsedRunnable);

        // Auto transition to State 3 for demo after 5 seconds
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (sosState == 2) {
                sosState = 3;
                updateState();
            }
        }, 5000);
    }

    private LinearLayout createMiniCard(String label, String value, String valueColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        card.setLayoutParams(params);

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextColor(Color.GRAY);
        tvLabel.setTextSize(11);
        card.addView(tvLabel);

        TextView tvValue = new TextView(this);
        tvValue.setText(value);
        tvValue.setTextColor(Color.parseColor(valueColor));
        tvValue.setTextSize(16);
        tvValue.setTypeface(null, Typeface.BOLD);
        card.addView(tvValue);

        return card;
    }

    private void setupState3() {
        sosContainer.setBackgroundColor(Color.parseColor("#F5F5F5"));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dpToPx(24), dpToPx(80), dpToPx(24), 0);

        // Checkmark Circle
        FrameLayout checkCircle = new FrameLayout(this);
        LinearLayout.LayoutParams circleParams = new LinearLayout.LayoutParams(dpToPx(72), dpToPx(72));
        circleParams.setMargins(0, 0, 0, dpToPx(24));
        checkCircle.setLayoutParams(circleParams);
        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setColor(Color.parseColor("#DF1D20"));
        checkCircle.setBackground(circleBg);

        ImageView checkIcon = new ImageView(this);
        checkIcon.setImageResource(android.R.drawable.checkbox_on_background); // Placeholder
        checkIcon.setColorFilter(Color.WHITE);
        FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(dpToPx(40), dpToPx(40));
        iconParams.gravity = Gravity.CENTER;
        checkIcon.setLayoutParams(iconParams);
        checkCircle.addView(checkIcon);
        layout.addView(checkCircle);

        TextView tvSent = new TextView(this);
        tvSent.setText("Emergency Alert Sent!");
        tvSent.setTextColor(Color.parseColor("#161515"));
        tvSent.setTextSize(18);
        tvSent.setTypeface(null, Typeface.BOLD);
        layout.addView(tvSent);

        TextView tvDesc = new TextView(this);
        tvDesc.setText("Your location and details have been sent to emergency responders");
        tvDesc.setTextColor(Color.GRAY);
        tvDesc.setTextSize(12);
        tvDesc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descParams.setMargins(0, dpToPx(8), 0, dpToPx(32));
        tvDesc.setLayoutParams(descParams);
        layout.addView(tvDesc);

        // Summary Card
        LinearLayout summary = new LinearLayout(this);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(8));
        GradientDrawable sumBg = new GradientDrawable();
        sumBg.setColor(Color.WHITE);
        sumBg.setCornerRadius(dpToPx(12));
        summary.setBackground(sumBg);
        summary.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        summary.addView(createSummaryRow("Responders notified", isOffline ? "SMS Sent" : "3 units", "#161515"));
        summary.addView(createDivider());
        summary.addView(createSummaryRow("Location shared", "Active", "#27ae60"));
        summary.addView(createDivider());
        summary.addView(createSummaryRow("ETA", "~8 minutes", "#161515"));

        layout.addView(summary);

        // Buttons
        Button btnTrack = new Button(this);
        btnTrack.setText("Track Responders");
        btnTrack.setTextColor(Color.WHITE);
        btnTrack.setAllCaps(false);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#161515"));
        trackBg.setCornerRadius(dpToPx(8));
        btnTrack.setBackground(trackBg);
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(50));
        trackParams.setMargins(0, dpToPx(40), 0, dpToPx(16));
        btnTrack.setLayoutParams(trackParams);
        layout.addView(btnTrack);

        Button btnCancel = new Button(this);
        btnCancel.setText("Cancel Alert");
        btnCancel.setTextColor(Color.parseColor("#DF1D20"));
        btnCancel.setAllCaps(false);
        GradientDrawable cancelBg = new GradientDrawable();
        cancelBg.setStroke(dpToPx(1), Color.parseColor("#DF1D20"));
        cancelBg.setCornerRadius(dpToPx(8));
        btnCancel.setBackground(cancelBg);
        btnCancel.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(50)));
        btnCancel.setOnClickListener(v -> showCancelConfirmation());
        layout.addView(btnCancel);

        sosContainer.addView(layout);
    }

    private LinearLayout createSummaryRow(String label, String value, String valueColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dpToPx(12), 0, dpToPx(12));

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextColor(Color.GRAY);
        tvLabel.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(tvLabel);

        TextView tvValue = new TextView(this);
        tvValue.setText(value);
        tvValue.setTextColor(Color.parseColor(valueColor));
        tvValue.setTypeface(null, Typeface.BOLD);
        row.addView(tvValue);

        return row;
    }

    private View createDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#EEEEEE"));
        divider.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(1)));
        return divider;
    }

    private void updateSosAddress(TextView tv) {
        if (lat == 0 || lon == 0 || tv == null) return;
        new Thread(() -> {
            Geocoder geocoder = new Geocoder(this, Locale.getDefault());
            try {
                List<Address> addresses = geocoder.getFromLocation(lat, lon, 1);
                if (addresses != null && !addresses.isEmpty()) {
                    String addr = addresses.get(0).getAddressLine(0);
                    runOnUiThread(() -> tv.setText(addr));
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }).start();
    }

    private void showCancelConfirmation() {
        new AlertDialog.Builder(this)
                .setTitle("Cancel Emergency")
                .setMessage("Are you sure you want to cancel the SOS?")
                .setPositiveButton("Yes", (dialog, which) -> finish())
                .setNegativeButton("No", null)
                .show();
    }

    private boolean isNetworkAvailable() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
        return activeNetwork != null && activeNetwork.isConnected();
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round((float) dp * density);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (countDownTimer != null) countDownTimer.cancel();
        elapsedHandler.removeCallbacks(elapsedRunnable);
    }
}
