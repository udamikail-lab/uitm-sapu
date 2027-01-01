package com.uitmsapu.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

public final class SapuMessagingService extends FirebaseMessagingService {
    private static final String CHANNEL = "sapu_updates_v2";

    public static void ensureChannel(android.content.Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || manager.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Ride and shopper updates",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Job status and chat messages");
        manager.createNotificationChannel(channel);
    }

    @Override public void onNewToken(String token) {
        super.onNewToken(token);
        if (com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser() != null) new CloudStore().registerToken();
    }

    @Override public void onCreate() {
        super.onCreate();
        ensureChannel(this);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        String title = message.getData().get("title");
        String body = message.getData().get("body");
        if (message.getNotification() != null) {
            title = message.getNotification().getTitle();
            body = message.getNotification().getBody();
        }
        if (body == null || body.trim().isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            android.util.Log.w("SapuMessaging", "Push received while notifications are disabled.");
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        ensureChannel(this);
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("notificationType", message.getData().get("type"));
        intent.putExtra("notificationJobId", message.getData().get("jobId"));
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, (int) (System.currentTimeMillis() & 0x7fffffff), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        android.app.Notification notification = new android.app.Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_location_pin)
                .setContentTitle(title == null || title.trim().isEmpty() ? "UiTM Sapu" : title)
                .setContentText(body).setStyle(new android.app.Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true).setContentIntent(pending).build();
        manager.notify((int) (System.currentTimeMillis() & 0x7fffffff), notification);
    }
}
