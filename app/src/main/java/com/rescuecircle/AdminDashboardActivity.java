package com.rescuecircle;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.firebase.auth.FirebaseAuth;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

public class AdminDashboardActivity extends AppCompatActivity {

    private static final int LOCATION_PERMISSION_REQUEST_CODE = 2001;

    // Shared UI
    private BottomNavigationView bottomNav;

    // Dashboard Views
    private MapView adminMapView;
    private MyLocationNewOverlay locationOverlay;
    private TextView tvAdminCurrentAddress, tvDeptBadge;
    private FusedLocationProviderClient fusedLocationClient;
    private String selectedDepartment;

    // Tracking Views
    private MapView trackingMapView;
    private MyLocationNewOverlay trackingLocationOverlay;
    private int selectedIncidentIndex = 0;

    // Reports Views
    private TextView filterAll, filterCompleted, filterActive, filterFire, filterCrime;

    // Settings Views
    private SwitchMaterial switchIncidentAlerts, switchResponseUpdates;

    private final LocationCallback highAccuracyCallback = new LocationCallback() {
        @Override
        public void onLocationResult(@NonNull LocationResult result) {
            Location loc = result.getLastLocation();
            if (loc != null) updateBestLocation(loc);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Configuration.getInstance().setUserAgentValue(getPackageName());

        // Edge-to-edge UI
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.parseColor("#1E1E1E"));
        WindowInsetsControllerCompat ctrl = new WindowInsetsControllerCompat(window, window.getDecorView());
        ctrl.setAppearanceLightStatusBars(false);
        ctrl.setAppearanceLightNavigationBars(false);

        selectedDepartment = getIntent().getStringExtra("department");

        // Start at Dashboard (Home tab)
        showScreen(R.id.admin_nav_home);
    }

    private void showScreen(int navId) {
        detachMaps();

        if (navId == R.id.admin_nav_home) {
            setContentView(R.layout.activity_admin_dashboard);
            setupDashboard();
        } else if (navId == R.id.admin_nav_tracking) {
            setContentView(R.layout.activity_admin_tracking);
            setupTracking();
        } else if (navId == R.id.admin_nav_reports) {
            setContentView(R.layout.activity_admin_reports);
            setupReports();
        } else if (navId == R.id.admin_nav_settings) {
            setContentView(R.layout.activity_admin_settings);
            setupSettings();
        }

        bottomNav = findViewById(R.id.adminBottomNav);
        if (bottomNav != null) {
            bottomNav.setOnItemSelectedListener(null);
            bottomNav.setSelectedItemId(navId);

            ViewCompat.setOnApplyWindowInsetsListener(bottomNav, (v, insets) -> {
                int bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                v.setPadding(0, 0, 0, bottom);
                return insets;
            });

            bottomNav.setOnItemSelectedListener(item -> {
                int itemId = item.getItemId();
                if (itemId != navId) {
                    showScreen(itemId);
                }
                return true;
            });
        }
    }

    private void setupDashboard() {
        tvAdminCurrentAddress = findViewById(R.id.tvAdminCurrentAddress);
        tvDeptBadge = findViewById(R.id.tvDeptBadge);
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

        if (selectedDepartment != null && tvDeptBadge != null) {
            tvDeptBadge.setText(selectedDepartment);
        }

        TextView tvSeeAll = findViewById(R.id.tvSeeAll);
        if (tvSeeAll != null) tvSeeAll.setOnClickListener(v -> showScreen(R.id.admin_nav_tracking));

        TextView tvExpandMap = findViewById(R.id.tvExpandMap);
        if (tvExpandMap != null) tvExpandMap.setOnClickListener(v -> showScreen(R.id.admin_nav_tracking));

        adminMapView = findViewById(R.id.adminMapView);
        if (adminMapView != null) {
            adminMapView.setTileSource(TileSourceFactory.MAPNIK);
            adminMapView.setMultiTouchControls(true);
            adminMapView.getController().setZoom(16.0);
            locationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), adminMapView);
            locationOverlay.enableMyLocation();
            locationOverlay.enableFollowLocation();
            adminMapView.getOverlays().add(locationOverlay);
        }

        setupLocationUpdates();
    }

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

        LinearLayout[] pickers = {
                findViewById(R.id.pickerItem1),
                findViewById(R.id.pickerItem2),
                findViewById(R.id.pickerItem3)
        };

        for (int i = 0; i < pickers.length; i++) {
            final int idx = i;
            if (pickers[i] != null) {
                pickers[i].setOnClickListener(v -> {
                    selectedIncidentIndex = idx;
                    for (LinearLayout p : pickers) {
                        if (p != null) p.setBackgroundResource(R.drawable.bg_picker_item);
                    }
                    pickers[idx].setBackgroundResource(R.drawable.bg_picker_item_active);

                    TextView tvLabel = findViewById(R.id.tvSelectedLabel);
                    if (tvLabel != null) {
                        String[] ids = {"#020903429", "#321321314", "#022312435"};
                        tvLabel.setText("SELECTED: " + ids[idx]);
                    }
                });
            }
        }

        View btnRespond = findViewById(R.id.btnRespondNow);
        if (btnRespond != null) {
            btnRespond.setOnClickListener(v ->
                    Toast.makeText(this, "Responding to incident #" + selectedIncidentIndex, Toast.LENGTH_SHORT).show()
            );
        }
    }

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
                        if (ft != null) {
                            ft.setBackgroundResource(R.drawable.bg_filter_inactive);
                            ft.setTextColor(0xFF888888);
                        }
                    }
                    f.setBackgroundResource(R.drawable.bg_filter_active);
                    f.setTextColor(0xFFFFFFFF);
                });
            }
        }

        int[] cards = {R.id.reportCard1, R.id.reportCard2, R.id.reportCard3};
        for (int id : cards) {
            View card = findViewById(id);
            if (card != null) {
                card.setOnClickListener(v ->
                        Toast.makeText(this, "Opening report details...", Toast.LENGTH_SHORT).show()
                );
            }
        }
    }

    private void setupSettings() {
        switchIncidentAlerts  = findViewById(R.id.switchIncidentAlerts);
        switchResponseUpdates = findViewById(R.id.switchResponseUpdates);

        View rowAdminId = findViewById(R.id.rowAdminId);
        if (rowAdminId != null) {
            rowAdminId.setOnClickListener(v ->
                    Toast.makeText(this, "Admin ID: BFP-TGG-001", Toast.LENGTH_SHORT).show()
            );
        }

        View rowDept = findViewById(R.id.rowDepartment);
        if (rowDept != null) {
            rowDept.setOnClickListener(v ->
                    startActivity(new Intent(this, AdminSelectDepartmentActivity.class))
            );
        }

        View rowPw = findViewById(R.id.rowChangePassword);
        if (rowPw != null) {
            rowPw.setOnClickListener(v ->
                    startActivity(new Intent(this, AdminVerifyEmailActivity.class))
            );
        }

        View rowSignOut = findViewById(R.id.rowSignOut);
        if (rowSignOut != null) {
            rowSignOut.setOnClickListener(v ->
                    new AlertDialog.Builder(this)
                            .setTitle("Sign Out")
                            .setMessage("Are you sure you want to sign out?")
                            .setPositiveButton("Sign Out", (d, w) -> {
                                // Actual Firebase Sign Out
                                FirebaseAuth.getInstance().signOut();
                                
                                Intent intent = new Intent(this, FrontPageActivity.class);
                                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                startActivity(intent);
                                finish();
                            })
                            .setNegativeButton("Cancel", null)
                            .show()
            );
        }
    }

    private void setupLocationUpdates() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                    LOCATION_PERMISSION_REQUEST_CODE);
            return;
        }
        LocationRequest request = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000).build();
        fusedLocationClient.requestLocationUpdates(request, highAccuracyCallback, Looper.getMainLooper());
    }

    private void updateBestLocation(Location loc) {
        if (adminMapView != null) {
            adminMapView.getController().animateTo(new GeoPoint(loc.getLatitude(), loc.getLongitude()));
        }
        if (tvAdminCurrentAddress != null) {
            Geocoder geocoder = new Geocoder(this, Locale.getDefault());
            try {
                List<Address> addresses = geocoder.getFromLocation(loc.getLatitude(), loc.getLongitude(), 1);
                if (addresses != null && !addresses.isEmpty()) {
                    tvAdminCurrentAddress.setText(addresses.get(0).getAddressLine(0));
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_REQUEST_CODE
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            setupLocationUpdates();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adminMapView != null)   adminMapView.onResume();
        if (trackingMapView != null) trackingMapView.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (adminMapView != null)   adminMapView.onPause();
        if (trackingMapView != null) trackingMapView.onPause();
        if (locationOverlay != null)         locationOverlay.disableMyLocation();
        if (trackingLocationOverlay != null) trackingLocationOverlay.disableMyLocation();
        if (fusedLocationClient != null) {
            fusedLocationClient.removeLocationUpdates(highAccuracyCallback);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        detachMaps();
    }

    private void detachMaps() {
        if (adminMapView != null)   { adminMapView.onDetach();   adminMapView = null; }
        if (trackingMapView != null) { trackingMapView.onDetach(); trackingMapView = null; }
        locationOverlay = null;
        trackingLocationOverlay = null;
    }
}