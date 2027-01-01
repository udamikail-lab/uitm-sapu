package com.uitmsapu.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import com.google.firebase.remoteconfig.FirebaseRemoteConfig;
import java.util.HashMap;
import java.util.Map;

/** Checks the server's minimum supported version before the app is used. */
public final class UpdateGate {
    private final Activity activity;
    private AlertDialog dialog;
    private boolean checking;
    public UpdateGate(Activity activity) { this.activity = activity; }
    public void check() {
        if (checking || activity.isFinishing() || (dialog != null && dialog.isShowing())) return;
        checking = true;
        dialog = new AlertDialog.Builder(activity).setTitle("Checking for updates")
                .setMessage("Please wait…").setCancelable(false).create();
        dialog.show();
        FirebaseRemoteConfig config = FirebaseRemoteConfig.getInstance();
        Map<String,Object> defaults = new HashMap<>();
        defaults.put("minimum_version_code", 1L);
        defaults.put("update_url", "https://project-902f6557-8d22-4197-aa6.web.app/");
        config.setDefaultsAsync(defaults).continueWithTask(ignored -> config.fetch(0))
                .continueWithTask(task -> {
                    if (!task.isSuccessful()) throw task.getException();
                    return config.activate();
                }).addOnCompleteListener(task -> {
                    checking = false;
                    if (activity.isFinishing()) return;
                    dialog.dismiss();
                    if (!task.isSuccessful()) { showRetry(); return; }
                    long min = config.getLong("minimum_version_code");
                    if (min > BuildConfig.VERSION_CODE) showUpdate(config.getString("update_url"));
                });
    }
    private void showRetry() {
        dialog = new AlertDialog.Builder(activity).setTitle("Connection needed")
                .setMessage("Connect to the internet to check for app updates.")
                .setCancelable(false).setPositiveButton("Retry", (d,w) -> { dialog = null; check(); })
                .setNegativeButton("Close app", (d,w) -> activity.finish()).show();
    }
    private void showUpdate(String address) {
        Uri url = Uri.parse(address);
        boolean valid = "https".equals(url.getScheme()) && "project-902f6557-8d22-4197-aa6.web.app".equals(url.getHost());
        dialog = new AlertDialog.Builder(activity).setTitle("Update required")
                .setMessage("Install the latest version to continue using UiTM Sapu.")
                .setCancelable(false)
                .setPositiveButton("Get update", (d,w) -> {
                    if (!valid) return;
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, url));
                    } catch (android.content.ActivityNotFoundException error) {
                        dialog = new AlertDialog.Builder(activity).setTitle("Browser unavailable")
                                .setMessage("Enable a browser to download the update, then try again.")
                                .setPositiveButton("Try again", (retry,which) -> showUpdate(address))
                                .setNegativeButton("Close app", (retry,which) -> activity.finish()).show();
                    }
                }).setNegativeButton("Close app", (d,w) -> activity.finish()).show();
    }
}
