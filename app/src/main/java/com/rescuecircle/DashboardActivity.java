package com.rescuecircle;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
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
import com.google.android.material.card.MaterialCardView;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

public class DashboardActivity extends AppCompatActivity {

    private static final int LOCATION_PERMISSION_REQUEST_CODE = 1001;
    private MapView mapView;
    private MyLocationNewOverlay locationOverlay;
    private TextView tvCurrentAddress;
    private FusedLocationProviderClient fusedLocationClient;

    private Location bestAvailableLocation = null;
    private String locationSource = "unknown";
    private float locationAccuracy = 0f;

    private final LocationCallback highAccuracyCallback = new LocationCallback() {
        @Override
        public void onLocationResult(@NonNull LocationResult result) {
            Location loc = result.getLastLocation();
            if (loc != null) updateBestLocation(loc, "GPS");
        }
    };

    private final LocationCallback networkCallback = new LocationCallback() {
        @Override
        public void onLocationResult(@NonNull LocationResult result) {
            Location loc = result.getLastLocation();
            if (loc != null) updateBestLocation(loc, "Cell tower");
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Check internet connection immediately
        if (!NetworkUtil.isInternetAvailable(this)) {
            Toast.makeText(this, "Internet connection required.", Toast.LENGTH_LONG).show();
            // You can optionally finish() or redirect to an offline page here
            // finish();
        }

        Configuration.getInstance().setUserAgentValue(getPackageName());

        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.WHITE);

        View decorView = window.getDecorView();
        WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(window, decorView);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(true);

        setContentView(R.layout.activity_dashboard);

        tvCurrentAddress = findViewById(R.id.tvCurrentAddress);
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

        mapView = findViewById(R.id.mapView);
        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(true);
        mapView.getController().setZoom(16.0);

        locationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), mapView);
        locationOverlay.enableMyLocation();
        locationOverlay.enableFollowLocation();
        mapView.getOverlays().add(locationOverlay);

        BottomNavigationView bottomNav = findViewById(R.id.bottomNavigation);
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav, (v, insets) -> {
            int bottomInset = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            v.setPadding(
                    v.getPaddingLeft(),
                    v.getPaddingTop(),
                    v.getPaddingRight(),
                    bottomInset
            );
            return insets;
        });

        bottomNav.setOnItemSelectedListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.nav_home) {
                return true;
            } else if (itemId == R.id.nav_settings) {
                startActivity(new Intent(DashboardActivity.this, SettingsActivity.class));
                return true;
            } else if (itemId == R.id.nav_profile) {
                startActivity(new Intent(DashboardActivity.this, ProfileActivity.class));
                return true;
            }
            return false;
        });

        MaterialCardView cardSos = findViewById(R.id.cardSos);
        if (cardSos != null) {
            cardSos.setOnClickListener(v -> {
                Intent intent = new Intent(DashboardActivity.this, SosActivity.class);
                if (bestAvailableLocation != null) {
                    intent.putExtra("lat", bestAvailableLocation.getLatitude());
                    intent.putExtra("lon", bestAvailableLocation.getLongitude());
                    intent.putExtra("source", locationSource);
                    intent.putExtra("accuracy", locationAccuracy);
                }
                startActivity(intent);
            });
        }

        MaterialCardView cardReport = findViewById(R.id.cardReport);
        if (cardReport != null) {
            cardReport.setOnClickListener(v -> {
                startActivity(new Intent(DashboardActivity.this, ReportIncidentActivity.class));
            });
        }

        MaterialCardView cardHotlines = findViewById(R.id.cardHotlines);
        if (cardHotlines != null) {
            cardHotlines.setOnClickListener(v -> {
                Intent intent = new Intent(DashboardActivity.this, HotlinesActivity.class);
                startActivity(intent);
            });
        }

        setupLocationUpdates();
        getLastKnownLocation();
    }

    private void getLastKnownLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            fusedLocationClient.getLastLocation().addOnSuccessListener(this, location -> {
                if (location != null) {
                    updateBestLocation(location, "Cached");
                }
            });
        }
    }

    private void setupLocationUpdates() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, LOCATION_PERMISSION_REQUEST_CODE);
            return;
        }

        LocationRequest highAccuracyRequest = new LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY, 5000)
                .setMinUpdateIntervalMillis(2000)
                .build();

        LocationRequest networkRequest = new LocationRequest.Builder(
                Priority.PRIORITY_BALANCED_POWER_ACCURACY, 8000)
                .setMinUpdateIntervalMillis(3000)
                .build();

        fusedLocationClient.requestLocationUpdates(highAccuracyRequest, highAccuracyCallback, Looper.getMainLooper());
        fusedLocationClient.requestLocationUpdates(networkRequest, networkCallback, Looper.getMainLooper());
    }

    private void updateBestLocation(Location location, String source) {
        if (location == null) return;
        if (bestAvailableLocation == null
                || location.getAccuracy() < bestAvailableLocation.getAccuracy()) {
            bestAvailableLocation = location;
            locationSource = source;
            locationAccuracy = location.getAccuracy();
            onLocationReceived(location);
        }
    }

    private void onLocationReceived(Location location) {
        if (location != null) {
            mapView.getController().animateTo(new GeoPoint(location.getLatitude(), location.getLongitude()));
            updateAddressText(location.getLatitude(), location.getLongitude());
        }
    }

    private void updateAddressText(double lat, double lon) {
        Geocoder geocoder = new Geocoder(this, Locale.getDefault());
        try {
            List<Address> addresses = geocoder.getFromLocation(lat, lon, 1);
            String finalAddress;
            if (addresses != null && !addresses.isEmpty()) {
                Address address = addresses.get(0);
                String street = address.getThoroughfare() != null ? address.getThoroughfare() : "";
                String city = address.getLocality() != null ? address.getLocality() : "";
                String addressResult = street.isEmpty() ? city : street + ", " + city;
                finalAddress = addressResult.isEmpty() ? "Location found" : addressResult;
            } else {
                finalAddress = "Location found";
            }

            String accuracyText = locationAccuracy > 0
                    ? " (via " + locationSource + " ±" + Math.round(locationAccuracy) + "m)"
                    : "";
            
            runOnUiThread(() -> tvCurrentAddress.setText(finalAddress + accuracyText));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                setupLocationUpdates();
                getLastKnownLocation();
            } else {
                Toast.makeText(this, "Location permission denied", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mapView != null) {
            mapView.onResume();
            if (locationOverlay != null) {
                locationOverlay.enableMyLocation();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mapView != null) {
            mapView.onPause();
        }
        if (locationOverlay != null) {
            locationOverlay.disableMyLocation();
        }
        if (fusedLocationClient != null) {
            fusedLocationClient.removeLocationUpdates(highAccuracyCallback);
            fusedLocationClient.removeLocationUpdates(networkCallback);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mapView != null) {
            mapView.onDetach();
        }
    }

    private boolean isNetworkAvailable() {
        return NetworkUtil.isInternetAvailable(this);
    }
}