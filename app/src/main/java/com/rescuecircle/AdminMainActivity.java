package com.rescuecircle;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.switchmaterial.SwitchMaterial;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

public class AdminMainActivity extends AppCompatActivity {

    // ── screens ──────────────────────────────────────────────────
    private View screenHome, screenTracking, screenReports, screenSettings;

    // ── home ─────────────────────────────────────────────────────
    private MapView adminHomeMapView;
    private MyLocationNewOverlay homeLocationOverlay;

    // ── tracking ─────────────────────────────────────────────────
    private MapView trackingMapView;
    private MyLocationNewOverlay trackingLocationOverlay;
    private LinearLayout pickerItem1, pickerItem2, pickerItem3;
    private TextView tvSelectedLabel;
    private int selectedIncidentIndex = 0;

    // ── reports ──────────────────────────────────────────────────
    private TextView filterAll, filterCompleted, filterActive, filterFire, filterCrime;

    // ── settings ─────────────────────────────────────────────────
    private SwitchMaterial switchIncidentAlerts, switchResponseUpdates;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Configuration.getInstance().setUserAgentValue(getPackageName());

        // Edge-to-edge
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.parseColor("#1e1e1e"));
        WindowInsetsControllerCompat ctrl = new WindowInsetsControllerCompat(window, window.getDecorView());
        ctrl.setAppearanceLightStatusBars(false);
        ctrl.setAppearanceLightNavigationBars(false);

        // Check for a target screen from intent
        int targetScreen = getIntent().getIntExtra("target_screen", R.id.nav_admin_home);
        showScreen(targetScreen);
    }


    //  Screen switcher
    private void showScreen(int navId) {
        if (navId == R.id.nav_admin_home) {
            setContentView(R.layout.activity_admin_dashboard);
            setupHome();
        } else if (navId == R.id.nav_admin_tracking) {
            setContentView(R.layout.activity_admin_tracking);
            setupTracking();
        } else if (navId == R.id.nav_admin_reports) {
            setContentView(R.layout.activity_admin_reports);
            setupReports();
        } else if (navId == R.id.nav_admin_settings) {
            setContentView(R.layout.activity_admin_settings);
            setupSettings();
        }

        // Wire bottom nav on every screen
        BottomNavigationView bottomNav = findViewById(R.id.adminBottomNav);
        if (bottomNav != null) {
            bottomNav.setSelectedItemId(navId);
            ViewCompat.setOnApplyWindowInsetsListener(bottomNav, (v, insets) -> {
                int bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
                return insets;
            });
            bottomNav.setOnItemSelectedListener(item -> {
                if (item.getItemId() != navId) showScreen(item.getItemId());
                return true;
            });
        }
    }

    //  HOME setup
    private void setupHome() {
        // Map
        adminHomeMapView = findViewById(R.id.adminMapView);
        if (adminHomeMapView != null) {
            adminHomeMapView.setTileSource(TileSourceFactory.MAPNIK);
            adminHomeMapView.setMultiTouchControls(true);
            adminHomeMapView.getController().setZoom(15.0);
            homeLocationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), adminHomeMapView);
            homeLocationOverlay.enableMyLocation();
            homeLocationOverlay.enableFollowLocation();
            adminHomeMapView.getOverlays().add(homeLocationOverlay);
        }

        // Incident row clicks → open Tracking
        for (int id : new int[]{R.id.incidentRow1, R.id.incidentRow2, R.id.incidentRow3}) {
            View row = findViewById(id);
            if (row != null) row.setOnClickListener(v -> showScreen(R.id.nav_admin_tracking));
        }

        // See all
        TextView tvSeeAll = findViewById(R.id.tvSeeAll);
        if (tvSeeAll != null) tvSeeAll.setOnClickListener(v -> showScreen(R.id.nav_admin_tracking));

        // Expand map
        TextView tvExpand = findViewById(R.id.tvExpandMap);
        if (tvExpand != null) tvExpand.setOnClickListener(v -> showScreen(R.id.nav_admin_tracking));
    }

    //  TRACKING setup
    private void setupTracking() {
        trackingMapView = findViewById(R.id.trackingMapView);
        if (trackingMapView != null) {
            trackingMapView.setTileSource(TileSourceFactory.MAPNIK);
            trackingMapView.setMultiTouchControls(true);
            trackingMapView.getController().setZoom(16.0);
            trackingLocationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), trackingMapView);
            trackingLocationOverlay.enableMyLocation();
            trackingMapView.getOverlays().add(trackingLocationOverlay);
        }

        pickerItem1 = findViewById(R.id.pickerItem1);
        pickerItem2 = findViewById(R.id.pickerItem2);
        pickerItem3 = findViewById(R.id.pickerItem3);
        tvSelectedLabel = findViewById(R.id.tvSelectedLabel);

        String[] ids = {"#020903429", "#321321314", "#022312435"};
        LinearLayout[] pickers = {pickerItem1, pickerItem2, pickerItem3};

        for (int i = 0; i < pickers.length; i++) {
            final int idx = i;
            if (pickers[i] != null) {
                pickers[i].setOnClickListener(v -> selectIncident(idx, ids, pickers));
            }
        }

        // Respond Now
        View btnRespond = findViewById(R.id.btnRespondNow);
        if (btnRespond != null) {
            btnRespond.setOnClickListener(v ->
                Toast.makeText(this, "Responding to " + ids[selectedIncidentIndex], Toast.LENGTH_SHORT).show()
            );
        }
    }

    private void selectIncident(int idx, String[] ids, LinearLayout[] pickers) {
        selectedIncidentIndex = idx;
        for (int i = 0; i < pickers.length; i++) {
            if (pickers[i] == null) continue;
            pickers[i].setBackgroundResource(
                i == idx ? R.drawable.bg_picker_item_active : R.drawable.bg_picker_item
            );
        }
        if (tvSelectedLabel != null) {
            tvSelectedLabel.setText("SELECTED: " + ids[idx]);
        }
    }

    //  REPORTS setup
    private void setupReports() {
        filterAll       = findViewById(R.id.filterAll);
        filterCompleted = findViewById(R.id.filterCompleted);
        filterActive    = findViewById(R.id.filterActive);
        filterFire      = findViewById(R.id.filterFire);
        filterCrime     = findViewById(R.id.filterCrime);

        TextView[] filters = {filterAll, filterCompleted, filterActive, filterFire, filterCrime};

        for (TextView f : filters) {
            if (f != null) {
                f.setOnClickListener(v -> {
                    for (TextView ft : filters) {
                        if (ft == null) continue;
                        ft.setBackgroundResource(R.drawable.bg_filter_inactive);
                        ft.setTextColor(0xFF888888);
                    }
                    f.setBackgroundResource(R.drawable.bg_filter_active);
                    f.setTextColor(0xFFFFFFFF);
                });
            }
        }

        // Report card clicks
        for (int id : new int[]{R.id.reportCard1, R.id.reportCard2, R.id.reportCard3}) {
            View card = findViewById(id);
            if (card != null) {
                card.setOnClickListener(v ->
                    Toast.makeText(this, "Opening report details", Toast.LENGTH_SHORT).show()
                );
            }
        }
    }

    //  SETTINGS setup
    private void setupSettings() {
        switchIncidentAlerts  = findViewById(R.id.switchIncidentAlerts);
        switchResponseUpdates = findViewById(R.id.switchResponseUpdates);

        // Admin ID click
        View rowAdminId = findViewById(R.id.rowAdminId);
        if (rowAdminId != null) {
            rowAdminId.setOnClickListener(v ->
                Toast.makeText(this, "Admin ID: BFP-TGG-001", Toast.LENGTH_SHORT).show()
            );
        }

        // Department click → re-select department
        View rowDept = findViewById(R.id.rowDepartment);
        if (rowDept != null) {
            rowDept.setOnClickListener(v ->
                startActivity(new Intent(this, AdminSelectDepartmentActivity.class))
            );
        }

        // Change password click
        View rowPw = findViewById(R.id.rowChangePassword);
        if (rowPw != null) {
            rowPw.setOnClickListener(v ->
                startActivity(new Intent(this, AdminVerifyEmailActivity.class))
            );
        }

        // Sign Out click
        View rowSignOut = findViewById(R.id.rowSignOut);
        if (rowSignOut != null) {
            rowSignOut.setOnClickListener(v -> {
                Intent intent = new Intent(this, UserAdminActivity.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
                finish();
            });
        }
    }

    //  Lifecycle – map
    @Override
    protected void onResume() {
        super.onResume();
        if (adminHomeMapView != null)  adminHomeMapView.onResume();
        if (trackingMapView != null)   trackingMapView.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (adminHomeMapView != null)  adminHomeMapView.onPause();
        if (trackingMapView != null)   trackingMapView.onPause();
        if (homeLocationOverlay != null)     homeLocationOverlay.disableMyLocation();
        if (trackingLocationOverlay != null) trackingLocationOverlay.disableMyLocation();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (adminHomeMapView != null)  adminHomeMapView.onDetach();
        if (trackingMapView != null)   trackingMapView.onDetach();
    }
}
