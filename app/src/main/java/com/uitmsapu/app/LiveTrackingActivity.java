package com.uitmsapu.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.MapView;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.maps.model.Marker;
import com.google.android.gms.maps.model.MarkerOptions;
import com.google.android.gms.maps.model.BitmapDescriptor;
import com.google.android.gms.maps.model.BitmapDescriptorFactory;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.ListenerRegistration;

public final class LiveTrackingActivity extends Activity {
    private MapView map;
    private GoogleMap googleMap;
    private Marker marker;
    private TextView status;
    private ListenerRegistration tracking, jobListener;
    private GeoPoint lastPoint;
    private boolean active;
    private boolean motorcycle;
    private boolean cameraInitialized;
    private boolean followDriver = true;
    private final android.os.Handler expiryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable expirePoint = () -> clearPoint("Waiting for a recent driver location...");

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String jobId = getIntent().getStringExtra("jobId");
        if (jobId == null || jobId.isEmpty()) { finish(); return; }
        cameraInitialized = state != null && state.getBoolean("tracking.cameraInitialized", false);
        followDriver = state == null || state.getBoolean("tracking.followDriver", true);
        motorcycle = "motorcycle".equals(getIntent().getStringExtra("vehicleType"));
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12)); root.setBackgroundColor(Color.WHITE);
        TextView back = new TextView(this); back.setText("<  Back"); back.setTextSize(16); back.setTextColor(Color.rgb(19,31,67));
        back.setGravity(Gravity.CENTER_VERTICAL); back.setMinHeight(dp(48)); back.setOnClickListener(v -> finish()); root.addView(back);
        TextView title = new TextView(this); title.setText("Driver location"); title.setTextSize(23); title.setTextColor(Color.rgb(19,31,67)); root.addView(title);
        status = new TextView(this); status.setText("Waiting for the driver to share location..."); status.setTextSize(14); status.setTextColor(Color.rgb(70,80,94)); status.setPadding(0, dp(8), 0, dp(8)); root.addView(status);
        map = new MapView(this); map.onCreate(state); root.addView(map, new LinearLayout.LayoutParams(-1,0,1)); setContentView(root);
        map.getMapAsync(ready -> {
            googleMap = ready;
            googleMap.setOnCameraMoveStartedListener(reason -> {
                if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) followDriver = false;
            });
            if (lastPoint != null && active) showPoint(lastPoint);
        });
        com.google.firebase.firestore.DocumentReference job = FirebaseFirestore.getInstance().collection("jobs").document(jobId);
        com.google.firebase.firestore.DocumentReference trackingRef = job.collection("tracking").document("current");
        jobListener = job.addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE, (snapshot, error) -> {
            if (error != null || snapshot == null || snapshot.getMetadata().isFromCache()) return;
            boolean wasActive = active;
            String value = snapshot.getString("status");
            active = "EN_ROUTE".equals(value) || "ARRIVED_PICKUP".equals(value) || "PICKED_UP".equals(value) || "ARRIVED_DESTINATION".equals(value);
            if (!active) clearPoint("Location is only shared during an active trip.");
            else if (!wasActive) {
                status.setText("Waiting for a recent driver location...");
                trackingRef.get(com.google.firebase.firestore.Source.SERVER)
                        .addOnSuccessListener(point -> renderLocation(point, null))
                        .addOnFailureListener(failure -> status.setText("Driver location is not available yet."));
            }
        });
        tracking = trackingRef.addSnapshotListener(this::renderLocation);
    }
    private void renderLocation(com.google.firebase.firestore.DocumentSnapshot snapshot, FirebaseFirestoreException error) {
        if (error != null) { status.setText("Driver location is not available yet."); return; }
        if (snapshot == null || !snapshot.exists() || !active) return;
        com.google.firebase.Timestamp updated = snapshot.getTimestamp("updatedAt");
        if (updated == null || System.currentTimeMillis() - updated.toDate().getTime() > 120000) { clearPoint("Waiting for a recent driver location..."); return; }
        expiryHandler.removeCallbacks(expirePoint);
        expiryHandler.postDelayed(expirePoint, Math.max(1, 120000 - (System.currentTimeMillis() - updated.toDate().getTime())));
        lastPoint = snapshot.getGeoPoint("point"); if (lastPoint != null) { status.setText("Driver location updated just now."); showPoint(lastPoint); }
    }
    private void clearPoint(String message) { expiryHandler.removeCallbacks(expirePoint); status.setText(message); lastPoint = null; if (marker != null) { marker.remove(); marker = null; } }
    private void showPoint(GeoPoint point) {
        if (googleMap == null) return;
        LatLng position = new LatLng(point.getLatitude(), point.getLongitude());
        if (marker == null) marker = googleMap.addMarker(new MarkerOptions().position(position)
                .title(motorcycle ? "Driver · Motorcycle" : "Driver · Car")
                .icon(vehicleIcon()).anchor(0.5f, 0.5f));
        else marker.setPosition(position);
        if (!cameraInitialized) {
            cameraInitialized = true;
            googleMap.animateCamera(CameraUpdateFactory.newLatLngZoom(position, 15));
        } else if (followDriver) {
            googleMap.animateCamera(CameraUpdateFactory.newLatLng(position));
        }
    }
    private BitmapDescriptor vehicleIcon() {
        int size = dp(56), glyph = dp(34);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE); canvas.drawCircle(size / 2f, size / 2f, size * 0.47f, paint);
        paint.setColor(Color.rgb(94, 32, 126)); canvas.drawCircle(size / 2f, size / 2f, size * 0.40f, paint);
        android.graphics.drawable.Drawable icon = getDrawable(motorcycle ? R.drawable.ic_tracking_motorcycle : R.drawable.ic_sapu_car).mutate();
        icon.setTint(Color.rgb(255, 184, 28));
        int inset = (size - glyph) / 2; icon.setBounds(inset, inset, inset + glyph, inset + glyph); icon.draw(canvas);
        return BitmapDescriptorFactory.fromBitmap(bitmap);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    @Override protected void onResume() { super.onResume(); if (map != null) map.onResume(); }
    @Override protected void onPause() { if (map != null) map.onPause(); super.onPause(); }
    @Override protected void onDestroy() { expiryHandler.removeCallbacksAndMessages(null); if (tracking != null) tracking.remove(); if (jobListener != null) jobListener.remove(); if (map != null) map.onDestroy(); super.onDestroy(); }
    @Override public void onLowMemory() { super.onLowMemory(); if (map != null) map.onLowMemory(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("tracking.cameraInitialized", cameraInitialized);
        state.putBoolean("tracking.followDriver", followDriver);
        super.onSaveInstanceState(state);
        if (map != null) map.onSaveInstanceState(state);
    }
}
