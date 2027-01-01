package com.uitmsapu.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.IBinder;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.ListenerRegistration;
import java.util.HashMap;
import java.util.Map;

public final class DriverTrackingService extends Service {
    private static final String TAG = "SapuTracking";
    private static volatile boolean running;
    private FusedLocationProviderClient locations;
    private LocationCallback locationCallback;
    private ListenerRegistration jobListener;
    private String jobId;
    private Location lastWrittenLocation;

    private static boolean active(String status) {
        return "EN_ROUTE".equals(status) || "ARRIVED_PICKUP".equals(status)
                || "PICKED_UP".equals(status) || "ARRIVED_DESTINATION".equals(status);
    }

    public static boolean isRunning() { return running; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String uid = FirebaseAuth.getInstance().getUid();
        String next = intent == null ? null : intent.getStringExtra("jobId");
        if ((next == null || next.isEmpty()) && uid != null)
            next = getSharedPreferences("driver_tracking", MODE_PRIVATE).getString("job_" + uid, "");
        if (next == null || next.isEmpty() || uid == null) { android.util.Log.w(TAG, "No active job or signed-in user"); stopSelf(); return START_NOT_STICKY; }
        if (jobId != null && !jobId.equals(next)) { android.util.Log.w(TAG, "Another job is already tracked"); return START_NOT_STICKY; }
        android.util.Log.i(TAG, "Starting active-trip location service");
        if (jobListener != null) jobListener.remove();
        stopLocationUpdates();
        jobId = next;
        getSharedPreferences("driver_tracking", MODE_PRIVATE).edit().putString("job_" + uid, jobId).remove("jobId").remove("uid").apply();

        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("driver_location", "Active trip location", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, "driver_location").setSmallIcon(R.drawable.ic_location_pin)
                .setContentTitle("UiTM Sapu: trip in progress").setContentText("Your location is shared with this customer while the trip is active.")
                .setOngoing(true).setContentIntent(open).build();
        if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(302, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        else startForeground(302, notification);
        running = true;
        jobListener = FirebaseFirestore.getInstance().collection("jobs").document(jobId)
                .addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE, (job, error) -> {
            if (error != null) { android.util.Log.e(TAG, "Cannot listen to active job", error); stopLocationUpdates(); return; }
            if (job == null || job.getMetadata().isFromCache()) { android.util.Log.i(TAG, "Waiting for server-confirmed job state"); return; }
            if (!job.exists() || !active(job.getString("status"))
                    || !java.util.Objects.equals(uid, job.getString("driverId"))) {
                android.content.SharedPreferences prefs = getSharedPreferences("driver_tracking", MODE_PRIVATE);
                if (jobId.equals(prefs.getString("job_" + uid, ""))) prefs.edit().remove("job_" + uid).apply();
                android.util.Log.w(TAG, "Job is not assigned and active"); stopSelf(); return;
            }
            android.util.Log.i(TAG, "Active job verified; starting fused location updates");
            beginLocationUpdates();
        });
        return START_STICKY;
    }

    private void beginLocationUpdates() {
        if (locations != null || jobId == null) return;
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return; }
        locations = LocationServices.getFusedLocationProviderClient(this);
        locationCallback = new LocationCallback() {
            @Override public void onLocationResult(LocationResult result) {
                if (result == null) return;
                for (Location location : result.getLocations()) writeIfMoved(location);
            }
        };
        LocationRequest request = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(1000L)
                .setMinUpdateDistanceMeters(5f)
                .setWaitForAccurateLocation(true)
                .build();
        try {
            locations.requestLocationUpdates(request, locationCallback, getMainLooper()).addOnFailureListener(error -> { android.util.Log.e(TAG, "Fused location request failed", error); stopSelf(); });
            locations.getLastLocation().addOnSuccessListener(location -> {
                if (location != null && System.currentTimeMillis() - location.getTime() <= 15000L) writeIfMoved(location);
            });
        } catch (SecurityException error) { android.util.Log.e(TAG, "Location permission rejected", error); stopSelf(); }
    }

    private void writeIfMoved(Location location) {
        if (jobId == null || location == null || (location.hasAccuracy() && location.getAccuracy() > 60f)) return;
        if (lastWrittenLocation != null && lastWrittenLocation.distanceTo(location) < 5f) return;
        String currentJob = jobId;
        Map<String,Object> data = new HashMap<>();
        data.put("point", new GeoPoint(location.getLatitude(), location.getLongitude()));
        data.put("updatedAt", FieldValue.serverTimestamp());
        FirebaseFirestore.getInstance().collection("jobs").document(currentJob).collection("tracking").document("current")
                .set(data).addOnSuccessListener(unused -> { if (currentJob.equals(jobId)) lastWrittenLocation = new Location(location); })
                .addOnFailureListener(error -> android.util.Log.e(TAG, "Could not save active location", error));
    }

    private void stopLocationUpdates() {
        if (locations != null && locationCallback != null) locations.removeLocationUpdates(locationCallback);
        locations = null; locationCallback = null; lastWrittenLocation = null;
    }

    @Override public void onDestroy() {
        running = false;
        if (jobListener != null) jobListener.remove();
        stopLocationUpdates();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
