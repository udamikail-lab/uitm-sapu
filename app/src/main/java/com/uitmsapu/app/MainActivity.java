package com.uitmsapu.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Firebase-backed activity for account, booking, driver, profile and chat screens. */
public final class MainActivity extends Activity {
    private static final int INK = Color.rgb(19, 31, 67);
    private static final int MUTED = Color.rgb(102, 113, 125);
    private static final int GOLD = Color.rgb(255, 184, 28);
    private static final int PAPER = Color.rgb(249, 248, 252);
    private static final int CARD = Color.WHITE;
    private static final int LINE = Color.rgb(221, 227, 230);
    private static final int PURPLE = Color.rgb(94, 32, 126);
    private static final int CUSTOMER_PAPER = Color.rgb(250, 244, 253);
    private static final int DRIVER_PAPER = Color.rgb(239, 241, 250);
    private static final long CHAT_MENU_RETENTION_MS = 2L * 60 * 60 * 1000;

    private boolean accountReady;
    private boolean homeVisible;
    private boolean driverMode;
    private String pendingNotificationType, pendingNotificationJob;
    private boolean notificationPromptHandledThisSession;
    private LinearLayout screen;
    private final CloudStore cloud = new CloudStore();
    private UpdateGate updateGate;
    private String profilePhoto = "";
    private String driverSticker = "";
    private String stickerOwner;
    private TextView stickerStatus;
    private ImageView stickerPreview;
    private String activeChatJob;
    private String pendingProofJob;
    private android.net.Uri pendingProofPhoto;
    private String pendingProofPhotoJob;
    private String visibleProofJob;
    private Runnable proofReturn;
    private android.graphics.Bitmap pendingChatPhoto;
    private String pendingTrackingJob;
    private boolean pendingTrackingResume;
    private final java.util.concurrent.ExecutorService chatWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private String pendingCampus, pendingFaculty, pendingVehicle, pendingPlate, pendingVehicleType;
    private com.google.firebase.firestore.ListenerRegistration activeListener, activeDriverListener;
    private com.google.firebase.firestore.ListenerRegistration walletListener, walletTransactionsListener;
    private final java.util.ArrayList<com.google.firebase.firestore.ListenerRegistration> messagePreviewListeners = new java.util.ArrayList<>();
    private int messagePreviewGeneration;
    private final android.os.Handler messageMenuHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable messageMenuExpiry;

    private static final class MessageMenuEntry {
        final com.google.firebase.firestore.DocumentSnapshot job;
        long latestActivityMillis;
        boolean initialSnapshotLoaded;
        MessageMenuEntry(com.google.firebase.firestore.DocumentSnapshot job) {
            this.job = job;
            com.google.firebase.Timestamp created = job.getTimestamp("createdAt");
            latestActivityMillis = created != null ? created.toDate().getTime()
                    : 0;
        }
    }

    private void clearListener() {
        if (activeListener != null) { activeListener.remove(); activeListener = null; }
        if (activeDriverListener != null) { activeDriverListener.remove(); activeDriverListener = null; }
        if (walletListener != null) { walletListener.remove(); walletListener = null; }
        if (walletTransactionsListener != null) { walletTransactionsListener.remove(); walletTransactionsListener = null; }
        clearMessagePreviewListeners();
    }

    private void clearMessagePreviewListeners() {
        messagePreviewGeneration++;
        for (com.google.firebase.firestore.ListenerRegistration listener : messagePreviewListeners) listener.remove();
        messagePreviewListeners.clear();
        if (messageMenuExpiry != null) {
            messageMenuHandler.removeCallbacks(messageMenuExpiry);
            messageMenuExpiry = null;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        captureNotification(getIntent());
        getWindow().setStatusBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        showWelcome();
        updateGate = new UpdateGate(this);
        com.google.firebase.auth.FirebaseUser account = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if (account != null && account.isEmailVerified() && isStudentEmail(account.getEmail())) enterAccount(account);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isAccountReady()) cloud.registerToken();
        if (updateGate != null) updateGate.check();
        resumeActiveTracking();
    }

    private void resumeActiveTracking() {
        String jobId = trackingJobForCurrentUser();
        if (jobId.isEmpty() || DriverTrackingService.isRunning()) return;
        com.google.firebase.auth.FirebaseUser user = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) return;
        com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("jobs").document(jobId).get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener(job -> {
                    if (!user.getUid().equals(com.google.firebase.auth.FirebaseAuth.getInstance().getUid())) return;
                    String status = job.getString("status");
                    if (!job.exists() || !sharingStatus(status) || !user.getUid().equals(job.getString("driverId"))) {
                        getSharedPreferences("driver_tracking", MODE_PRIVATE).edit().remove("job_" + user.getUid()).apply();
                        return;
                    }
                    if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                        beginSharing(jobId);
                    else {
                        pendingTrackingJob = jobId; pendingTrackingResume = true;
                        requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 303);
                    }
                });
    }

    private String trackingJobForCurrentUser() {
        android.content.SharedPreferences prefs = getSharedPreferences("driver_tracking", MODE_PRIVATE);
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        if (uid == null) return "";
        String scoped = prefs.getString("job_" + uid, "");
        if (!scoped.isEmpty()) return scoped;
        return uid.equals(prefs.getString("uid", "")) ? prefs.getString("jobId", "") : "";
    }

    private void clearAccountTracking() {
        driverSticker = ""; stickerOwner = null; stickerStatus = null; stickerPreview = null;
        pendingTrackingJob = null;
        pendingTrackingResume = false;
        pendingProofJob = null;
        pendingProofPhoto = null; pendingProofPhotoJob = null;
        pendingCampus = pendingFaculty = pendingVehicle = pendingPlate = pendingVehicleType = null;
        stopService(new Intent(this, DriverTrackingService.class));
    }

    @Override
    protected void onDestroy() {
        clearListener();
        chatWorker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        handleBackNavigation();
    }

    private void handleBackNavigation() {
        if (proofReturn != null) {
            Runnable action = proofReturn;
            proofReturn = null;
            action.run();
            return;
        }
        if (homeVisible) {
            moveTaskToBack(true);
            return;
        }
        if (!isAccountReady()) {
            showWelcome();
        } else {
            showHome();
        }
    }

    private void showWelcome() {
        LinearLayout content = baseScreen();
        addSpacer(content, 8);
        content.addView(brandRow("CAMPUS RIDES & ERRANDS"));
        addSpacer(content, 30);

        TextView eyebrow = label("MADE FOR YOUR CAMPUS");
        content.addView(eyebrow);
        TextView title = heading("Your campus.\nYour way around.");
        title.setTextSize(34); title.setLineSpacing(0, 1.04f); content.addView(title);
        TextView intro = body("Get a ride or find a personal shopper in one place.");
        intro.setTextSize(16); content.addView(intro);
        addSpacer(content, 22);

        LinearLayout hero = surface(PURPLE, 0, 20);
        TextView heroTag = textStyled("UITM SAPU  /  TAPAH", 11, GOLD, true);
        heroTag.setLetterSpacing(0.10f); hero.addView(heroTag);
        addSpacer(hero, 18);
        TextView heroTitle = textStyled("One community.\nMore ways to move.", 25, Color.WHITE, true);
        hero.addView(heroTitle);
        addSpacer(hero, 16);
        TextView heroCaption = textStyled("RIDES    •    PERSONAL SHOPPER", 11, Color.rgb(242, 232, 247), true);
        hero.addView(heroCaption);
        addFullWidth(content, hero);
        addSpacer(content, 24);

        Button start = primary("Get started");
        start.setOnClickListener(v -> showSetup()); content.addView(start);
        TextView foot = body("Sign in with your registered email address.");
        foot.setTextSize(12); content.addView(foot);
        setContent(content, true);
    }

    private boolean isStudentEmail(String email) {
        return email != null && email.toLowerCase(Locale.ROOT).matches("[^@\\s]+@student\\.uitm\\.edu\\.my");
    }

    private boolean isAccountReady() {
        com.google.firebase.auth.FirebaseUser account = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        return accountReady && account != null && account.isEmailVerified() && isStudentEmail(account.getEmail());
    }

    private String displayName(com.google.firebase.auth.FirebaseUser account) {
        if (account == null) return "";
        String name = account.getDisplayName();
        if (name == null || name.trim().length() < 2) name = account.getEmail();
        return name == null ? "" : name.trim();
    }

    private void enterAccount(com.google.firebase.auth.FirebaseUser account) {
        accountReady = false;
        if (!isStudentEmail(account.getEmail())) { com.google.firebase.auth.FirebaseAuth.getInstance().signOut(); toast("Use your UiTM student email."); showWelcome(); return; }
        String name = displayName(account);
        cloud.saveProfile(name, "Student").addOnSuccessListener(unused -> {
            if (!account.getUid().equals(com.google.firebase.auth.FirebaseAuth.getInstance().getUid())) return;
            accountReady = true;
            cloud.registerToken(); showHome(); resumeActiveTracking(); openPendingNotification();
        }).addOnFailureListener(error -> { accountReady = false; toast("Could not connect. Check your connection and try again."); });
    }

    private void showSetup() { showAuth(false); }

    private void showAuth(boolean registerMode) {
        LinearLayout content = baseScreen();
        TextView back = textStyled("‹  Back", 15, MUTED, false);
        back.setMinHeight(dp(48)); back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(v -> { if (registerMode) showAuth(false); else showWelcome(); }); content.addView(back);
        addSpacer(content, 8); content.addView(brandRow("YOUR CAMPUS PROFILE")); addSpacer(content, 24);
        TextView title = heading(registerMode ? "Create account" : "Welcome back");
        title.setTextSize(28); content.addView(title);
        content.addView(body(registerMode ? "Register with your UiTM student email." : "Sign in with your student email and password."));
        addSpacer(content, 14);
        LinearLayout form = surface(Color.WHITE, 0, 16); content.addView(form);
        EditText name = input("Your full name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        if (registerMode) { form.addView(label("FULL NAME")); form.addView(name); }
        form.addView(label("STUDENT EMAIL"));
        EditText email = input("name@student.uitm.edu.my", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS); form.addView(email);
        form.addView(label("PASSWORD"));
        EditText password = input("Your password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); form.addView(password);
        addSpacer(content, 18);
        Button submit = primary(registerMode ? "Create account" : "Sign in"); content.addView(submit);
        submit.setOnClickListener(v -> {
            String address = email.getText().toString().trim().toLowerCase(Locale.ROOT);
            String secret = password.getText().toString();
            if (!isStudentEmail(address)) { email.setError("Use your @student.uitm.edu.my email"); return; }
            if (secret.length() < 6) { password.setError("Use at least 6 characters"); return; }
            String fullName = name.getText().toString().trim();
            if (registerMode && fullName.length() < 2) { name.setError("Enter your name"); return; }
            submit.setEnabled(false);
            com.google.firebase.auth.FirebaseAuth auth = com.google.firebase.auth.FirebaseAuth.getInstance();
            if (registerMode) {
                auth.createUserWithEmailAndPassword(address, secret).addOnCompleteListener(task -> {
                    submit.setEnabled(true);
                    if (!task.isSuccessful() || auth.getCurrentUser() == null) { toast("Could not create account. If already registered, sign in."); return; }
                    com.google.firebase.auth.FirebaseUser account = auth.getCurrentUser();
                    account.updateProfile(new com.google.firebase.auth.UserProfileChangeRequest.Builder().setDisplayName(fullName).build())
                        .addOnCompleteListener(profile -> account.sendEmailVerification().addOnCompleteListener(sent -> {
                            auth.signOut(); toast(sent.isSuccessful() ? "Check your email to verify your account, then sign in." : "Account created, but verification email failed.");
                            showAuth(false);
                        }));
                });
            } else {
                auth.signInWithEmailAndPassword(address, secret).addOnCompleteListener(task -> {
                    submit.setEnabled(true);
                    if (!task.isSuccessful() || auth.getCurrentUser() == null) { toast("Sign in failed. Check your email and password."); return; }
                    com.google.firebase.auth.FirebaseUser account = auth.getCurrentUser();
                    if (!account.isEmailVerified()) {
                        account.sendEmailVerification().addOnCompleteListener(sent -> {
                            auth.signOut(); toast(sent.isSuccessful() ? "Verify your email. A new link was sent." : "Verify your email before signing in.");
                        }); return;
                    }
                    enterAccount(account);
                });
            }
        });
        Button other = secondary(registerMode ? "Already have an account? Sign in" : "New here? Create an account");
        other.setOnClickListener(v -> showAuth(!registerMode)); content.addView(other);
        setContent(content, true);
    }

    private void showHome() {
        driverMode = false;
        clearListener();
        if (!isAccountReady()) {
            accountReady = false;
            showWelcome();
            return;
        }
        ensureNotificationPermission();
        LinearLayout content = baseScreen();
        addSpacer(content, 6);
        content.addView(mainHeader());
        addSpacer(content, 20);

        LinearLayout hero = surface(PURPLE, 0, 20);
        TextView heroLabel = textStyled("AROUND CAMPUS", 11, GOLD, true);
        heroLabel.setLetterSpacing(0.08f); hero.addView(heroLabel);
        addSpacer(hero, 8);
        TextView heroTitle = textStyled("Make your next\nmove easier.", 23, Color.WHITE, true);
        hero.addView(heroTitle);
        addSpacer(hero, 8);
        hero.addView(textStyled("Choose a service to get started.", 13, Color.rgb(242, 232, 247), false));
        addFullWidth(content, hero);
        addSpacer(content, 16);
        TextView welcome = heading("Hi, " + firstName(displayName(com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser())) + ".");
        welcome.setTextSize(30); content.addView(welcome);
        content.addView(bottomNav("home"));
        content.addView(body("Where can we help you today?"));
        addSpacer(content, 14);
        TextView section = heading("What do you need?");
        section.setTextSize(19); content.addView(section);
        LinearLayout services = new LinearLayout(this);
        services.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout ride = serviceTile("Book a ride", "Choose pickup & destination");
        LinearLayout shop = serviceTile("Personal shopper", "Get help with an errand");
        ride.setContentDescription("Book a ride. Choose pickup and destination.");
        shop.setContentDescription("Personal shopper. Get help with an errand.");
        ride.setOnClickListener(v -> showRideForm());
        shop.setOnClickListener(v -> showShopperForm());
        LinearLayout.LayoutParams rideParams = new LinearLayout.LayoutParams(0, -1, 1);
        rideParams.setMargins(0, 0, dp(8), 0);
        services.addView(ride, rideParams);
        services.addView(shop, new LinearLayout.LayoutParams(0, -1, 1));
        content.addView(services, new LinearLayout.LayoutParams(-1, dp(154)));
        addSpacer(content, 14);

        LinearLayout bookingHeader = new LinearLayout(this);
        bookingHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView activeHeading = heading("Active booking");
        activeHeading.setTextSize(19);
        bookingHeader.addView(activeHeading, new LinearLayout.LayoutParams(0, -2, 1));
        Button myBooking = secondary("Booking history");
        myBooking.setContentDescription("Open active, canceled and completed bookings");
        myBooking.setOnClickListener(v -> showMyBookings());
        bookingHeader.addView(myBooking, new LinearLayout.LayoutParams(-2, dp(48)));
        content.addView(bookingHeader);
        LinearLayout activeBookings = driverJobList();
        content.addView(activeBookings);
        listenOwnedBookings(activeBookings, null, null);

        addSpacer(content, 16);
        LinearLayout wallet = card();
        wallet.addView(label("WALLET BALANCE"));
        TextView balance = heading("RM 0.00"); balance.setTextSize(25); wallet.addView(balance);
        TextView held = body("RM 0.00 held for active jobs"); wallet.addView(held);
        Button openWallet = secondary("Open wallet"); openWallet.setOnClickListener(v -> showWallet()); wallet.addView(openWallet);
        content.addView(wallet);
        walletListener = cloud.listenWallet((snapshot, error) -> {
            if (error != null) { balance.setText("Balance unavailable"); return; }
            long available = snapshot == null || !snapshot.exists() || snapshot.getLong("balanceSen") == null ? 0 : snapshot.getLong("balanceSen");
            long reserved = snapshot == null || !snapshot.exists() || snapshot.getLong("heldSen") == null ? 0 : snapshot.getLong("heldSen");
            balance.setText(money((int) Math.min(Integer.MAX_VALUE, available)));
            held.setText(money((int) Math.min(Integer.MAX_VALUE, reserved)) + " held for active jobs");
        });
        setContent(content, true);
        homeVisible = true;
    }

    private void ensureNotificationPermission() {
        SapuMessagingService.ensureChannel(this);
        if (android.os.Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED
                || notificationPromptHandledThisSession) return;
        notificationPromptHandledThisSession = true;
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        if (!preferences.getBoolean("notification_permission_requested", false)) {
            preferences.edit().putBoolean("notification_permission_requested", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 201);
        } else {
            showNotificationSettingsDialog();
        }
    }

    private void showNotificationSettingsDialog() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Notifications are off")
                .setMessage("Turn them on to receive job updates and chat messages.")
                .setPositiveButton("Open settings", (dialog, which) -> {
                    android.content.Intent settings = new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                    try { startActivity(settings); }
                    catch (android.content.ActivityNotFoundException error) {
                        startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:" + getPackageName())));
                    }
                })
                .setNegativeButton("Later", null)
                .show();
    }

    private void showMyBookings() {
        showMyBookings(0);
    }

    private void showWallet() {
        clearListener();
        LinearLayout content = baseScreen();
        addTopBar(content, "Wallet", "Balance, job payments and top-ups");
        LinearLayout balanceCard = card();
        balanceCard.addView(label("AVAILABLE BALANCE"));
        TextView available = heading("RM 0.00"); available.setTextSize(30); balanceCard.addView(available);
        TextView reserved = body("RM 0.00 held for active jobs"); balanceCard.addView(reserved);
        TextView earnings = heading("Driver / PS earnings · RM 0.00"); balanceCard.addView(earnings);
        content.addView(balanceCard);
        walletListener = cloud.listenWallet((snapshot, error) -> {
            if (error != null) { available.setText("Balance unavailable"); return; }
            long balance = snapshot == null || !snapshot.exists() || snapshot.getLong("balanceSen") == null ? 0 : snapshot.getLong("balanceSen");
            long held = snapshot == null || !snapshot.exists() || snapshot.getLong("heldSen") == null ? 0 : snapshot.getLong("heldSen");
            available.setText(money((int) Math.min(Integer.MAX_VALUE, balance)));
            reserved.setText(money((int) Math.min(Integer.MAX_VALUE, held)) + " held for active jobs");
            Long earned = snapshot == null ? null : snapshot.getLong("earningsSen");
            earnings.setText("Driver / PS earnings · " + money(earned == null ? 0 : (int) Math.min(Integer.MAX_VALUE, earned)));
        });
        Button topUp = primary("Top up wallet"); topUp.setOnClickListener(v -> showTopUpDialog()); content.addView(topUp);
        Button withdraw = secondary("Withdraw"); withdraw.setOnClickListener(v -> showWithdrawDialog()); content.addView(withdraw);
        addSpacer(content, 8);
        content.addView(heading("Recent activity"));
        LinearLayout entries = new LinearLayout(this); entries.setOrientation(LinearLayout.VERTICAL); content.addView(entries);
        walletTransactionsListener = cloud.listenWalletTransactions((snapshot, error) -> {
            entries.removeAllViews();
            if (error != null) { entries.addView(body("Could not load wallet activity.")); return; }
            if (snapshot == null || snapshot.isEmpty()) { entries.addView(body("No wallet activity yet.")); return; }
            for (com.google.firebase.firestore.DocumentSnapshot item : snapshot.getDocuments()) {
                String type = item.getString("type");
                Long cents = item.getLong("amountSen");
                long amount = cents == null ? 0 : Math.abs(cents);
                String label;
                if ("TOP_UP".equals(type)) label = "Wallet top-up";
                else if ("HOLD".equals(type)) label = "Funds held for job";
                else if ("HOLD_ADJUST".equals(type)) label = "Shopping amount reserved";
                else if ("REFUND".equals(type)) label = "Canceled job refund";
                else if ("RELEASE".equals(type)) label = "Payment released";
                else if ("EARN".equals(type)) label = "Job earnings";
                else if ("WITHDRAW".equals(type)) label = "Withdrawal · " + ("EARNINGS".equals(item.getString("source")) ? "Driver / PS earnings" : "Customer balance");
                else label = "Wallet activity";
                if ("TOP_UP".equals(type) || "REFUND".equals(type) || "EARN".equals(type)) label += "  +" + money((int) Math.min(Integer.MAX_VALUE, amount));
                else if ("WITHDRAW".equals(type)) label += "  −" + money((int) Math.min(Integer.MAX_VALUE, amount));
                else label += "  " + money((int) Math.min(Integer.MAX_VALUE, amount));
                LinearLayout row = card(); row.addView(body(label)); entries.addView(row);
            }
        });
        setContent(content, true);
    }

    private void showWithdrawDialog() {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), 0);
        form.addView(body("Select the balance to deduct. No money is transferred to a bank account."));
        Spinner source = spinner(new String[]{"Customer balance", "Driver / PS earnings"});
        source.setSelection(driverMode ? 1 : 0); form.addView(source);
        form.addView(label("AMOUNT"));
        EditText amount = input("RM 0.00", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        form.addView(amount);
        TextView balance = body("Available balance: loading..."); form.addView(balance);
        Button withdrawAll = secondary("Withdraw all"); withdrawAll.setEnabled(false); form.addView(withdrawAll);
        final long[] balances = {-1, -1};
        Runnable updateBalance = () -> {
            long selected = balances[source.getSelectedItemPosition()];
            balance.setText(selected < 0 ? "Available balance unavailable" : "Available balance: " + money((int) Math.min(Integer.MAX_VALUE, selected)));
            withdrawAll.setEnabled(selected > 0 && selected <= Integer.MAX_VALUE);
        };
        source.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                amount.setText(""); updateBalance.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        withdrawAll.setOnClickListener(v -> {
            long selected = balances[source.getSelectedItemPosition()];
            if (selected > 0 && selected <= Integer.MAX_VALUE)
                amount.setText(BigDecimal.valueOf(selected, 2).toPlainString());
        });
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Withdraw").setView(form).setPositiveButton("Continue", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final int cents;
            try {
                BigDecimal value = new BigDecimal(amount.getText().toString().trim()).movePointRight(2);
                cents = value.setScale(0, RoundingMode.UNNECESSARY).intValueExact();
                if (cents < 1) throw new ArithmeticException();
            } catch (Exception error) { amount.setError("Enter a valid amount with at most two decimal places."); return; }
            long available = balances[source.getSelectedItemPosition()];
            if (available < 0) { toast("Balance unavailable. Try again."); return; }
            if (cents > available) { amount.setError("Amount exceeds available balance."); return; }
            String chosen = source.getSelectedItemPosition() == 1 ? "EARNINGS" : "CUSTOMER";
            new android.app.AlertDialog.Builder(this).setTitle("Confirm withdrawal")
                    .setMessage("Deduct " + money(cents) + " from " + source.getSelectedItem() + "? No real money will be transferred.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Withdraw", (confirm, which) -> {
                        dialog.dismiss();
                        cloud.withdraw(cents, chosen).addOnSuccessListener(done -> toast("Withdrawal recorded."))
                                .addOnFailureListener(error -> toast(operationError(error, "Could not withdraw. Try again.")));
                    }).show();
        }));
        com.google.firebase.firestore.ListenerRegistration balanceListener = cloud.listenWallet((snapshot, error) -> {
            if (error != null) { balances[0] = balances[1] = -1; }
            else {
                Long customer = snapshot == null ? null : snapshot.getLong("balanceSen");
                Long earnings = snapshot == null ? null : snapshot.getLong("earningsSen");
                balances[0] = customer == null ? 0 : Math.max(0, customer);
                balances[1] = earnings == null ? 0 : Math.max(0, earnings);
            }
            updateBalance.run();
        });
        dialog.setOnDismissListener(unused -> balanceListener.remove());
        dialog.show();
    }

    private void showTopUpDialog() {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), 0);
        EditText amount = input("Amount (RM 1.00–5,000.00)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        form.addView(amount);
        Spinner method = spinner(new String[]{"E-wallet", "Card", "Online banking"}); form.addView(method);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Top up wallet").setView(form)
                .setPositiveButton("Continue", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final int cents;
            try {
                cents = new BigDecimal(amount.getText().toString().trim()).multiply(new BigDecimal("100"))
                        .setScale(0, RoundingMode.HALF_UP).intValueExact();
                if (cents < 100 || cents > 500000) throw new ArithmeticException();
            } catch (Exception error) { amount.setError("Enter an amount from RM1.00 to RM5,000.00."); return; }
            String[] methods = {"EWALLET", "CARD", "ONLINE_BANKING"};
            String selected = method.getSelectedItem().toString();
            String value = methods[method.getSelectedItemPosition()];
            String message = "Approve top-up of " + money(cents) + " via " + selected + "?";
            new android.app.AlertDialog.Builder(this).setTitle("Confirm top-up").setMessage(message)
                    .setNegativeButton("Cancel", null).setPositiveButton("Approve top-up", (confirm, which) -> {
                        cloud.topUp(cents, value).addOnSuccessListener(done -> toast("Top-up approved and added to your wallet."))
                                .addOnFailureListener(error -> toast(error.getMessage() == null ? "Top-up failed. Try again." : error.getMessage()));
                    }).show();
        }));
        dialog.show();
    }

    private void showMyBookings(int selectedTab) {
        driverMode = false;
        clearListener();
        LinearLayout content = baseScreen();
        addTopBar(content, "My Booking", "Manage active and past bookings");

        LinearLayout tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        Button[] tabs = new Button[]{driverJobsTab("Active", true), driverJobsTab("Canceled", false), driverJobsTab("Completed", false)};
        LinearLayout[] pages = new LinearLayout[]{driverJobList(), driverJobList(), driverJobList()};
        for (int i = 0; i < tabs.length; i++) {
            final int page = i;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(50), 1);
            if (i < tabs.length - 1) params.setMargins(0, 0, dp(4), 0);
            tabsRow.addView(tabs[i], params);
            tabs[i].setOnClickListener(v -> selectDriverJobsTab(page, tabs, pages));
        }
        content.addView(tabsRow);
        addSpacer(content, 10);
        for (LinearLayout page : pages) content.addView(page);
        selectDriverJobsTab(Math.max(0, Math.min(selectedTab, pages.length - 1)), tabs, pages);
        listenOwnedBookings(pages[0], pages[1], pages[2]);
        setContent(content, true);
    }

    private void listenOwnedBookings(LinearLayout activeBookings, LinearLayout canceledBookings, LinearLayout completedBookings) {
        activeListener = cloud.listenMine((snapshot, error) -> {
            activeBookings.removeAllViews();
            if (canceledBookings != null) canceledBookings.removeAllViews();
            if (completedBookings != null) completedBookings.removeAllViews();
            if (error != null) {
                activeBookings.addView(body("Could not load bookings. Check your connection."));
                if (canceledBookings != null) canceledBookings.addView(body("Could not load bookings. Check your connection."));
                if (completedBookings != null) completedBookings.addView(body("Could not load bookings. Check your connection."));
                return;
            }

            int activeCount = 0, canceledCount = 0, completedCount = 0;
            String currentUid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
            if (snapshot != null) for (com.google.firebase.firestore.DocumentSnapshot item : snapshot.getDocuments()) {
                if (currentUid == null || !currentUid.equals(item.getString("ownerId"))) continue;
                String status = item.getString("status");
                if (isCompletedBooking(status)) {
                    if (completedBookings != null) { completedBookings.addView(cloudWorkCard(item, false, 2)); completedCount++; }
                } else if (isCanceledBooking(status)) {
                    if (canceledBookings != null) { canceledBookings.addView(cloudWorkCard(item, false, 1)); canceledCount++; }
                } else if (isActiveBooking(status)) {
                    View bookingCard = cloudWorkCard(item, false, canceledBookings == null ? -1 : 0);
                    if (canceledBookings == null) {
                        bookingCard.setFocusable(true);
                        bookingCard.setContentDescription("Open active booking in My Booking");
                        bookingCard.setOnClickListener(v -> showMyBookings(0));
                    }
                    activeBookings.addView(bookingCard); activeCount++;
                }
            }
            if (activeCount == 0) activeBookings.addView(emptyState("No active bookings", "Your active rides and shopping jobs will appear here."));
            if (canceledBookings != null && canceledCount == 0) canceledBookings.addView(emptyState("No canceled bookings", "Bookings you cancel will appear here."));
            if (completedBookings != null && completedCount == 0) completedBookings.addView(emptyState("No completed bookings", "Finished rides and shopping jobs will appear here."));
        });
    }

    private boolean isActiveBooking(String status) {
        return "OPEN".equals(status) || isAcceptedOrActiveDriverJob(status);
    }

    private boolean isCanceledBooking(String status) {
        return "CANCELLED".equals(status);
    }

    private boolean isCompletedBooking(String status) {
        return "COMPLETED".equals(status);
    }

    private TextView textStyled(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(size); view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout surface(int color, int radius, int padding) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color); shape.setCornerRadius(dp(radius));
        view.setBackground(shape);
        return view;
    }

    private void addFullWidth(LinearLayout parent, View view) {
        parent.setClipChildren(false);
        parent.setClipToPadding(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(-dp(20), 0, -dp(20), 0);
        parent.addView(view, params);
    }

    private LinearLayout brandRow(String caption) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_sapu_car);
        mark.setPadding(dp(8), dp(8), dp(8), dp(8));
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable markShape = new GradientDrawable();
        markShape.setColor(GOLD); mark.setBackground(markShape);
        row.addView(mark, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(-2, -2);
        wordsParams.setMargins(dp(10), 0, 0, 0); row.addView(words, wordsParams);
        words.addView(textStyled("UiTM Sapu", 18, INK, true));
        TextView sub = textStyled(caption, 9, MUTED, true);
        sub.setLetterSpacing(0.06f); words.addView(sub);
        return row;
    }

    private LinearLayout mainHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(brandRow("CAMPUS SERVICES"), new LinearLayout.LayoutParams(0, -2, 1));
        android.widget.ImageButton notifications = new android.widget.ImageButton(this);
        notifications.setImageResource(R.drawable.ic_notifications);
        notifications.setBackgroundColor(Color.TRANSPARENT);
        notifications.setContentDescription("Open notifications");
        notifications.setOnClickListener(v -> showNotifications());
        header.addView(notifications, new LinearLayout.LayoutParams(dp(48), dp(48)));
        Button profile = secondary("Profile");
        profile.setContentDescription("Open profile");
        profile.setOnClickListener(v -> showProfile());
        header.addView(profile, new LinearLayout.LayoutParams(dp(88), dp(48)));
        return header;
    }

    private LinearLayout serviceTile(String title, String description) {
        LinearLayout tile = surface(Color.WHITE, 0, 14);
        tile.setFocusable(true); tile.setClickable(true);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource("Book a ride".equals(title) ? R.drawable.ic_sapu_car : R.drawable.ic_shopping_cart);
        icon.setColorFilter(PURPLE); icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
        addSpacer(tile, 8);
        TextView name = textStyled(title, 16, INK, true);
        name.setMaxLines(2); tile.addView(name);
        TextView detail = textStyled(description, 12, MUTED, false);
        detail.setMaxLines(2); tile.addView(detail);
        return tile;
    }

    private void showRideForm() {
        startActivityForResult(new Intent(this, RideMapActivity.class), 101);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 108) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) readStickerPhoto(data.getData());
            return;
        }
        if (requestCode == 107) {
            String jobId = pendingProofJob; pendingProofJob = null;
            if (resultCode == RESULT_OK && jobId != null && data != null && data.getData() != null) {
                pendingProofPhoto = data.getData();
                pendingProofPhotoJob = jobId;
                if (jobId.equals(visibleProofJob) && proofReturn != null) showDeliveryProof(jobId, true, proofReturn);
            }
            return;
        }
        if (requestCode == 106) {
            android.graphics.Bitmap photo = pendingChatPhoto;
            pendingChatPhoto = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && photo != null)
                saveChatPhoto(data.getData(), photo);
            return;
        }
        if (requestCode == 105 && resultCode == RESULT_OK && data != null && data.getData() != null) {
            selectProfilePhoto(data.getData()); return;
        }
        if (requestCode == 104 && resultCode == RESULT_OK && data != null && data.getData() != null) {
            sendChatImage(data.getData()); return;
        }
        if (requestCode == 103 && resultCode == RESULT_OK && data != null) {
            android.os.Bundle extras = data.getExtras();
            android.graphics.Bitmap bitmap = extras == null ? null : (android.graphics.Bitmap) extras.get("data");
            if (bitmap != null) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bytes);
                profilePhoto = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
                showProfile();
            }
            return;
        }
        if ((requestCode != 101 && requestCode != 102) || resultCode != RESULT_OK || data == null) return;
        com.google.firebase.auth.FirebaseUser account = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if (!isAccountReady()) { showWelcome(); return; }
        String ownerName = displayName(account);
        boolean shopper = requestCode == 102;
        List<CloudStore.ShopperItem> shopperItems = new java.util.ArrayList<>();
        if (shopper) {
            java.util.ArrayList<String> names = data.getStringArrayListExtra("shopperItemNames");
            java.util.ArrayList<Integer> quantities = data.getIntegerArrayListExtra("shopperItemQuantities");
            if (names != null && quantities != null) for (int i = 0; i < Math.min(names.size(), quantities.size()); i++)
                shopperItems.add(new CloudStore.ShopperItem(names.get(i), quantities.get(i), i));
            if (shopperItems.isEmpty()) shopperItems.add(new CloudStore.ShopperItem(
                    data.getStringExtra("item"), data.getIntExtra("quantity", 1), 0));
        }
        cloud.createJob(shopper ? "shopper" : "ride", ownerName, data.getStringExtra("pickup"),
                data.getStringExtra("destination"), shopper ? data.getStringExtra("item") : "",
                shopper ? data.getIntExtra("quantity", 1) : 0,
                shopper ? 0 : data.getIntExtra("passengers", 1), data.getIntExtra("fareCents", 0),
                pointFromResult(data, "pickup"), pointFromResult(data, "destination"),
                shopper && "motorcycle".equals(data.getStringExtra("vehicleType")) ? "motorcycle" : "car", data.getLongExtra("scheduledAtMillis", 0), shopperItems)
                .addOnSuccessListener(ref -> { toast("Request posted."); showHome(); })
                .addOnFailureListener(error -> {
                    if (error.getMessage() != null && error.getMessage().contains("unfinished ride")) toast("You already have an unfinished ride.");
                    else toast("Could not post request. Check your connection.");
                });
    }

    private com.google.firebase.firestore.GeoPoint pointFromResult(Intent data, String prefix) {
        if (!data.hasExtra(prefix + "Latitude") || !data.hasExtra(prefix + "Longitude")) return null;
        double lat = data.getDoubleExtra(prefix + "Latitude", Double.NaN);
        double lng = data.getDoubleExtra(prefix + "Longitude", Double.NaN);
        if (!Double.isFinite(lat) || !Double.isFinite(lng) || Math.abs(lat) > 90 || Math.abs(lng) > 180) return null;
        return new com.google.firebase.firestore.GeoPoint(lat, lng);
    }

    private void showShopperForm() {
        Intent intent = new Intent(this, RideMapActivity.class);
        intent.putExtra("shopper", true);
        startActivityForResult(intent, 102);
    }

    private void showJobs() {
        showJobs(1, null);
    }

    private void showJobs(int selectedTab, String focusJobId) {
        driverMode = true;
        clearListener();
        LinearLayout content = baseScreen();
        addSpacer(content, 6);
        content.addView(mainHeader());
        addSpacer(content, 20);
        content.addView(heading("Driver jobs"));
        content.addView(body("Manage your rides and shopper deliveries"));
        content.addView(bottomNav("jobs"));
        LinearLayout driverHeader = surface(INK, 0, 18);
        TextView driverLabel = textStyled("DRIVER MODE", 12, GOLD, true);
        driverHeader.addView(driverLabel);
        TextView driverTitle = textStyled("Your jobs", 24, Color.WHITE, true);
        driverHeader.addView(driverTitle);
        driverHeader.addView(textStyled("Set your availability, then choose a job below.", 14, Color.WHITE, false));
        addFullWidth(content, driverHeader);
        addSpacer(content, 12);
        Button availability = primary("Checking availability...");
        availability.setEnabled(false);
        content.addView(availability);
        Button earningsButton = secondary("Wallet and driver earnings");
        earningsButton.setOnClickListener(v -> showWallet()); content.addView(earningsButton);
        cloud.getOnline(profile -> {
            if (!availability.isAttachedToWindow()) return;
            boolean online = Boolean.TRUE.equals(profile.getBoolean("online"));
            availability.setText(online ? "Go offline" : "Go online");
            availability.setContentDescription(online ? "Currently online. Go offline" : "Currently offline. Go online");
            availability.setEnabled(true);
            availability.setOnClickListener(v -> {
                availability.setEnabled(false);
                cloud.setOnline(!online).addOnSuccessListener(done -> showJobs(selectedTab, focusJobId))
                        .addOnFailureListener(error -> { availability.setEnabled(true); toast("Complete your profile, licence and UiTM sticker before going online."); });
            });
        }, error -> { if (availability.isAttachedToWindow()) availability.setText("Could not load availability"); });
        addSpacer(content, 8);
        TextView categoryHint = body("Choose a job category");
        categoryHint.setTextColor(MUTED);
        content.addView(categoryHint);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        Button[] tabs = {
                driverJobsTab("Accepted Job", false),
                driverJobsTab("Available Job", false),
                driverJobsTab("Completed Job", false)
        };
        for (int i = 0; i < tabs.length; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1f);
            if (i < tabs.length - 1) params.setMargins(0, 0, dp(4), 0);
            tabRow.addView(tabs[i], params);
        }
        content.addView(tabRow);
        addSpacer(content, 12);

        LinearLayout acceptedJobs = driverJobList();
        LinearLayout availableJobs = driverJobList();
        availableJobs.addView(body("Checking driver availability…"));
        LinearLayout completedJobs = driverJobList();
        LinearLayout[] pages = {acceptedJobs, availableJobs, completedJobs};
        for (LinearLayout page : pages) content.addView(page);
        selectDriverJobsTab(selectedTab, tabs, pages);
        for (int i = 0; i < tabs.length; i++) {
            final int selected = i;
            tabs[i].setOnClickListener(v -> selectDriverJobsTab(selected, tabs, pages));
        }
        setContent(content, true);
        activeDriverListener = cloud.listenMine((snapshot, error) -> {
            acceptedJobs.removeAllViews();
            completedJobs.removeAllViews();
            if (error != null) {
                acceptedJobs.addView(body("Could not load accepted jobs."));
                completedJobs.addView(body("Could not load completed jobs."));
                return;
            }
            int acceptedCount = 0;
            int completedCount = 0;
            String currentUid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
            if (snapshot != null) for (com.google.firebase.firestore.DocumentSnapshot item : snapshot.getDocuments()) {
                if (currentUid == null || !currentUid.equals(item.getString("driverId"))) continue;
                String status = item.getString("status");
                if (isCompletedDriverJob(status)) {
                    View jobCard = cloudWorkCard(item, false);
                    completedJobs.addView(jobCard);
                    if (item.getId().equals(focusJobId)) scrollToDriverJob(jobCard);
                    completedCount++;
                } else if (isAcceptedOrActiveDriverJob(status)) {
                    View jobCard = cloudWorkCard(item, false);
                    acceptedJobs.addView(jobCard);
                    if (item.getId().equals(focusJobId)) scrollToDriverJob(jobCard);
                    acceptedCount++;
                }
            }
            if (acceptedCount == 0) acceptedJobs.addView(emptyState("No accepted jobs", "Jobs you accept will appear here until you finish them."));
            if (completedCount == 0) completedJobs.addView(emptyState("No completed jobs", "Finished jobs will be kept here."));
        });
        cloud.getOnline(profile -> {
            if (!availableJobs.isAttachedToWindow()) return;
            availableJobs.removeAllViews();
            if (!Boolean.TRUE.equals(profile.getBoolean("online"))) {
                availableJobs.addView(emptyState("Driver mode is off", "Open Profile and switch your availability on to see jobs.")); return;
            }
            String savedCampus = profile.getString("campus");
            final String activeCampus = savedCampus == null ? "" : savedCampus.trim();
            if (activeCampus.isEmpty()) {
                availableJobs.addView(emptyState("Campus required", "Choose your campus in Profile to see available jobs."));
                return;
            }
            String driverType = profile.getString("vehicleType");
            final String activeVehicle = driverType == null ? "car" : driverType;
            activeListener = cloud.listenOpen((snapshot, error) -> {
                availableJobs.removeAllViews();
                if (error != null) { availableJobs.addView(body("Could not load jobs. Check your connection.")); return; }
                int count = 0;
                if (snapshot != null) for (com.google.firebase.firestore.DocumentSnapshot job : snapshot.getDocuments()) {
                    if (com.google.firebase.auth.FirebaseAuth.getInstance().getUid().equals(job.getString("ownerId"))) continue;
                    String ownerCampus = job.getString("ownerCampus");
                    if (ownerCampus == null || !activeCampus.equalsIgnoreCase(ownerCampus.trim())) continue;
                    String required = job.getString("requiredVehicle");
                    if (required == null) required = "car";
                    if (!activeVehicle.equals(required) || ("motorcycle".equals(activeVehicle) && !"shopper".equals(job.getString("type")))) continue;
                    availableJobs.addView(cloudWorkCard(job, true)); count++;
                }
                if (count == 0) availableJobs.addView(emptyState("No open jobs", "Ride and shopper requests from your campus will appear here."));
            });
        }, error -> { availableJobs.removeAllViews(); availableJobs.addView(body("Could not load driver status.")); });
    }

    private void scrollToDriverJob(View jobCard) {
        jobCard.post(() -> {
            android.graphics.Rect bounds = new android.graphics.Rect(0, 0, jobCard.getWidth(), jobCard.getHeight());
            jobCard.requestRectangleOnScreen(bounds, true);
        });
    }

    private LinearLayout driverJobList() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        return list;
    }

    private Button driverJobsTab(String title, boolean selected) {
        Button tab = new Button(this);
        tab.setText(title);
        tab.setTextSize(11);
        tab.setAllCaps(false);
        tab.setSingleLine(true);
        tab.setMinHeight(dp(48));
        tab.setPadding(dp(2), 0, dp(2), 0);
        tab.setElevation(0);
        styleDriverJobsTab(tab, selected);
        return tab;
    }

    private void styleDriverJobsTab(Button tab, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(selected ? (driverMode ? INK : PURPLE) : CARD);
        background.setCornerRadius(0);
        if (!selected) background.setStroke(dp(1), LINE);
        tab.setBackground(background);
        tab.setTextColor(selected ? Color.WHITE : INK);
        tab.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void selectDriverJobsTab(int selected, Button[] tabs, LinearLayout[] pages) {
        for (int i = 0; i < tabs.length; i++) {
            styleDriverJobsTab(tabs[i], i == selected);
            pages[i].setVisibility(i == selected ? View.VISIBLE : View.GONE);
        }
    }

    private boolean isAcceptedOrActiveDriverJob(String status) {
        return "ACCEPTED".equals(status) || "EN_ROUTE".equals(status) || "ARRIVED_PICKUP".equals(status)
                || "PICKED_UP".equals(status) || "ARRIVED_DESTINATION".equals(status);
    }

    private boolean isCompletedDriverJob(String status) {
        return "COMPLETED".equals(status);
    }

    private void showProfile() {
        clearListener();
        com.google.firebase.auth.FirebaseUser account = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        LinearLayout content = baseScreen();
        addTopBar(content, "Profile", "Account and availability");
        LinearLayout identity = card();
        TextView name = heading(!isAccountReady() ? "Unknown user" : displayName(account));
        name.setTextSize(22);
        identity.addView(name);
        identity.addView(body(!isAccountReady() || account.getEmail() == null ? "" : "Student · " + account.getEmail()));
        content.addView(identity);
        if (account != null) addDriverRating(content, account.getUid());
        addSpacer(content, 12);

        LinearLayout details = card();
        details.addView(label("CAMPUS"));
        Spinner campus = spinner(UiTMCatalog.CAMPUSES); details.addView(campus);
        details.addView(label("FACULTY"));
        Spinner faculty = spinner(UiTMCatalog.facultiesFor(null)); details.addView(faculty);
        faculty.setContentDescription("Faculty");
        TextView facultyHint = body("Choose a campus to see its faculties."); details.addView(facultyHint);
        campus.setContentDescription("Campus");
        campus.setEnabled(false); faculty.setEnabled(false);
        campus.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = campus.getItemAtPosition(position).toString();
                if (!selected.equals(faculty.getTag())) setFacultyOptions(faculty, facultyHint, selected, null);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        details.addView(label("VEHICLE TYPE"));
        Spinner vehicleType = spinner(new String[]{"Car", "Motorcycle"}); details.addView(vehicleType);
        details.addView(body("Motorcycles are for personal shopper deliveries only."));
        details.addView(label("DRIVER VEHICLE"));
        EditText vehicle = input("Vehicle make and model", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS); details.addView(vehicle);
        EditText plate = input("Registration number", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS); details.addView(plate);
        details.addView(label("PROFILE PHOTO"));
        ImageView face = new ImageView(this);
        face.setContentDescription("Your profile photo");
        face.setAdjustViewBounds(true); face.setMaxHeight(dp(160)); details.addView(face);
        TextView photoState = body("A face photo and vehicle details are required for driver mode."); details.addView(photoState);
        Button camera = secondary("Take face photo");
        camera.setOnClickListener(v -> {
            Intent capture = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            if (capture.resolveActivity(getPackageManager()) == null) { toast("No camera app available."); return; }
            pendingCampus = campus.getSelectedItem().toString(); pendingFaculty = faculty.getSelectedItem().toString();
            pendingVehicle = vehicle.getText().toString(); pendingPlate = plate.getText().toString();
            pendingVehicleType = vehicleType.getSelectedItemPosition() == 1 ? "motorcycle" : "car";
            startActivityForResult(capture, 103);
        });
        details.addView(camera);
        Button choosePhoto = secondary("Choose profile photo");
        choosePhoto.setOnClickListener(v -> {
            pendingCampus = campus.getSelectedItem().toString(); pendingFaculty = faculty.getSelectedItem().toString();
            pendingVehicle = vehicle.getText().toString(); pendingPlate = plate.getText().toString();
            pendingVehicleType = vehicleType.getSelectedItemPosition() == 1 ? "motorcycle" : "car";
            Intent picker = new Intent(Intent.ACTION_GET_CONTENT); picker.setType("image/*");
            try { startActivityForResult(Intent.createChooser(picker, "Choose profile photo"), 105); }
            catch (android.content.ActivityNotFoundException error) { toast("No photo picker available."); }
        });
        details.addView(choosePhoto);
        Button documents = secondary("Driver licence and UiTM sticker");
        documents.setOnClickListener(v -> showDriverDocuments()); details.addView(documents);
        Button save = primary("Save profile"); save.setEnabled(false); details.addView(save);
        content.addView(details); addSpacer(content, 12);
        cloud.getOnline(profile -> {
            if (!profile.exists()) { toast("Could not load profile."); return; }
            setSelection(campus, pendingCampus != null ? pendingCampus : profile.getString("campus"));
            setFacultyOptions(faculty, facultyHint, campus.getSelectedItem().toString(),
                    pendingFaculty != null ? pendingFaculty : profile.getString("faculty"));
            campus.setEnabled(true); save.setEnabled(true);
            vehicleType.setSelection("motorcycle".equals(pendingVehicleType != null ? pendingVehicleType : profile.getString("vehicleType")) ? 1 : 0);
            vehicle.setText(pendingVehicle != null ? pendingVehicle : profile.getString("vehicle"));
            plate.setText(pendingPlate != null ? pendingPlate : profile.getString("plate"));
            pendingCampus = pendingFaculty = pendingVehicle = pendingPlate = pendingVehicleType = null;
            if (profilePhoto.isEmpty() && profile.getString("photo") != null) profilePhoto = profile.getString("photo");
            if (!profilePhoto.isEmpty()) {
                try { byte[] bytes = android.util.Base64.decode(profilePhoto, android.util.Base64.DEFAULT);
                    face.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length)); photoState.setText("Face photo added.");
                } catch (IllegalArgumentException ignored) { photoState.setText("Take a face photo."); }
            }
        }, error -> toast("Could not load profile."));
        save.setOnClickListener(v -> {
            if (!campus.getSelectedItem().toString().equals(faculty.getTag())) {
                setFacultyOptions(faculty, facultyHint, campus.getSelectedItem().toString(), null);
            }
            if (campus.getSelectedItemPosition() == 0 || faculty.getSelectedItemPosition() == 0) { toast("Choose your campus and faculty."); return; }
            save.setEnabled(false);
            cloud.saveDetails(campus.getSelectedItem().toString(), faculty.getSelectedItem().toString(),
                    vehicle.getText().toString().trim(), plate.getText().toString().trim(), profilePhoto,
                    vehicleType.getSelectedItemPosition() == 1 ? "motorcycle" : "car")
                .addOnSuccessListener(unused -> { save.setEnabled(true); toast("Profile saved."); })
                .addOnFailureListener(error -> { save.setEnabled(true); toast("Could not save profile."); });
        });
        Button signOut = secondary("Sign out");
        signOut.setOnClickListener(v -> {
            signOut.setEnabled(false);
            clearAccountTracking();
            cloud.removeCurrentDevice().addOnSuccessListener(unused -> {
                clearListener();
                com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
                accountReady = false;
                profilePhoto = "";
                showWelcome();
            }).addOnFailureListener(error -> {
                com.google.firebase.messaging.FirebaseMessaging.getInstance().deleteToken();
                clearListener(); com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
                accountReady = false; profilePhoto = ""; showWelcome();
                toast("Signed out.");
            });
        });
        content.addView(signOut);
        setContent(content, true);
    }

    private void showDriverDocuments() {
        clearListener();
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        if (uid == null) return;
        if (!uid.equals(stickerOwner)) { driverSticker = ""; stickerOwner = uid; }
        LinearLayout content = baseScreen();
        addTopBar(content, "Driver documents", "Required before going online", this::showProfile);
        content.addView(body("Your licence details and sticker photo are private. They are not automatically verified."));
        content.addView(label("DRIVING LICENCE NUMBER"));
        EditText number = input("Licence number", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        number.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)}); content.addView(number);
        content.addView(label("LICENCE EXPIRY DATE"));
        Button expiry = secondary("Select expiry date"); content.addView(expiry);
        final java.util.Calendar selected = java.util.Calendar.getInstance();
        final boolean[] dateSet = {false};
        expiry.setOnClickListener(v -> {
            java.util.Calendar now = java.util.Calendar.getInstance();
            new android.app.DatePickerDialog(this, (picker, year, month, day) -> {
                selected.set(year, month, day, 23, 59, 59); selected.set(java.util.Calendar.MILLISECOND, 999);
                dateSet[0] = true; expiry.setText(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(selected.getTime()));
            }, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH), now.get(java.util.Calendar.DAY_OF_MONTH)).show();
        });
        content.addView(label("UITM VEHICLE STICKER"));
        stickerPreview = new ImageView(this); stickerPreview.setContentDescription("Your UiTM sticker photo");
        stickerPreview.setAdjustViewBounds(true); stickerPreview.setMaxHeight(dp(180));
        stickerPreview.setScaleType(ImageView.ScaleType.FIT_CENTER); content.addView(stickerPreview);
        stickerStatus = body("No sticker photo selected."); content.addView(stickerStatus);
        Button choose = secondary("Choose sticker photo");
        choose.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(intent, 108); } catch (android.content.ActivityNotFoundException e) { toast("No image picker available."); }
        }); content.addView(choose);
        Button save = primary("Save driver documents"); save.setEnabled(false); content.addView(save);
        setContent(content, true, false);
        com.google.firebase.firestore.DocumentReference ref = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                .collection("users").document(uid).collection("private").document("driver");
        ref.get(com.google.firebase.firestore.Source.SERVER).addOnSuccessListener(doc -> {
            if (!save.isAttachedToWindow() || !uid.equals(com.google.firebase.auth.FirebaseAuth.getInstance().getUid())) return;
            number.setText(doc.getString("licenseNumber"));
            com.google.firebase.Timestamp timestamp = doc.getTimestamp("licenseExpiry");
            if (timestamp != null) { selected.setTime(timestamp.toDate()); dateSet[0] = true; expiry.setText(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(selected.getTime())); }
            String stored = doc.getString("stickerPhoto");
            if (driverSticker.isEmpty() && stored != null) driverSticker = stored;
            if (!driverSticker.isEmpty()) {
                try { byte[] image = android.util.Base64.decode(driverSticker, android.util.Base64.DEFAULT); stickerPreview.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length)); }
                catch (IllegalArgumentException e) { stickerStatus.setText("Sticker photo could not be displayed."); }
            }
            stickerStatus.setText(driverSticker.isEmpty() ? "No sticker photo selected." : "Sticker photo added.");
            save.setEnabled(true);
        }).addOnFailureListener(e -> { if (save.isAttachedToWindow()) toast("Could not load driver documents. Check your connection."); });
        save.setOnClickListener(v -> {
            String value = number.getText().toString().trim();
            if (value.isEmpty()) { number.setError("Enter your licence number."); return; }
            if (!dateSet[0] || selected.getTimeInMillis() <= System.currentTimeMillis()) { toast("Choose a future licence expiry date."); return; }
            if (driverSticker.isEmpty()) { toast("Choose a photo of your UiTM sticker."); return; }
            java.util.Map<String,Object> data = new java.util.HashMap<>();
            data.put("licenseNumber", value); data.put("licenseExpiry", new com.google.firebase.Timestamp(selected.getTime())); data.put("stickerPhoto", driverSticker);
            save.setEnabled(false);
            ref.set(data).addOnSuccessListener(done -> { save.setEnabled(true); toast("Driver documents saved."); })
                    .addOnFailureListener(e -> { save.setEnabled(true); toast("Could not save driver documents."); });
        });
    }

    private void readStickerPhoto(android.net.Uri uri) {
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        if (uid == null) return;
        chatWorker.execute(() -> {
            try {
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, bounds); }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IllegalArgumentException();
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options(); options.inSampleSize = 1;
                while (bounds.outWidth / options.inSampleSize > 800 || bounds.outHeight / options.inSampleSize > 800) options.inSampleSize *= 2;
                android.graphics.Bitmap bitmap;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bitmap = android.graphics.BitmapFactory.decodeStream(in, null, options); }
                if (bitmap == null) throw new IllegalArgumentException();
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                for (int quality = 80; quality >= 30; quality -= 10) { bytes.reset(); bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, bytes); if (bytes.size() <= 280000) break; }
                if (bytes.size() > 280000) throw new IllegalArgumentException();
                String encoded = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
                runOnUiThread(() -> {
                    if (!uid.equals(com.google.firebase.auth.FirebaseAuth.getInstance().getUid())) return;
                    driverSticker = encoded; stickerOwner = uid;
                    if (stickerStatus != null && stickerStatus.isAttachedToWindow()) stickerStatus.setText("Sticker photo selected. Save your documents.");
                    if (stickerPreview != null && stickerPreview.isAttachedToWindow()) stickerPreview.setImageBitmap(bitmap);
                });
            } catch (Exception e) { runOnUiThread(() -> toast("Could not read sticker photo. Choose another image.")); }
        });
    }

    private void setSelection(Spinner spinner, String value) {
        if (value == null) return;
        for (int i = 0; i < spinner.getCount(); i++) if (value.equals(spinner.getItemAtPosition(i))) { spinner.setSelection(i); return; }
    }

    private void setFacultyOptions(Spinner faculty, TextView hint, String campus, String savedFaculty) {
        String[] options = UiTMCatalog.facultiesFor(campus);
        faculty.setTag(campus);
        faculty.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options));
        faculty.setEnabled(options.length > 1);
        setSelection(faculty, UiTMCatalog.savedFacultyFor(campus, savedFaculty));
        hint.setText("Select campus".equals(campus) ? "Choose a campus to see its faculties."
                : options.length > 1 ? "Faculties for the selected campus."
                : "No faculty list is available for this campus. Choose another campus or contact support.");
    }

    private boolean chatAvailable(String status) {
        return "ACCEPTED".equals(status) || "EN_ROUTE".equals(status) || "ARRIVED_PICKUP".equals(status)
                || "PICKED_UP".equals(status) || "ARRIVED_DESTINATION".equals(status) || "COMPLETED".equals(status);
    }

    private boolean chatReadable(String status) {
        return chatAvailable(status) || isCanceledBooking(status);
    }

    private boolean sharingStatus(String status) {
        return "EN_ROUTE".equals(status) || "ARRIVED_PICKUP".equals(status)
                || "PICKED_UP".equals(status) || "ARRIVED_DESTINATION".equals(status);
    }

    private void startTrip(String jobId) {
        android.util.Log.i("SapuTrip", "Start trip action received");
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.util.Log.w("SapuTrip", "Location permission required before trip start");
            pendingTrackingJob = jobId; pendingTrackingResume = false;
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 303);
            return;
        }
        String active = trackingJobForCurrentUser();
        if (!active.isEmpty() && !active.equals(jobId)) { android.util.Log.w("SapuTrip", "Another local trip is still active"); toast("Finish your active trip before starting another."); return; }
        cloud.changeJobStatus(jobId, "ACCEPTED", "EN_ROUTE").addOnSuccessListener(unused -> { android.util.Log.i("SapuTrip", "Trip activated; starting location sharing"); beginSharing(jobId); })
                .addOnFailureListener(error -> {
                    android.util.Log.e("SapuTrip", "Could not activate trip", error);
                    toast(operationError(error, "Could not start trip. Check the job and connection."));
                });
    }

    private void beginSharing(String jobId) {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingTrackingJob = jobId; pendingTrackingResume = true;
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 303);
            return;
        }
        String active = trackingJobForCurrentUser();
        if (!active.isEmpty() && !active.equals(jobId)) { toast("Finish your active trip before starting another."); return; }
        try {
            Intent service = new Intent(this, DriverTrackingService.class).putExtra("jobId", jobId);
            startForegroundService(service);
            toast("Trip started. Location is shared during the active trip.");
        } catch (RuntimeException error) { android.util.Log.e("SapuTracking", "Could not start tracking service", error); toast("Location sharing will restart when Android allows it."); }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 201) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                cloud.registerToken();
            } else {
                showNotificationSettingsDialog();
            }
            return;
        }
        if (requestCode != 303) return;
        String job = pendingTrackingJob; boolean resume = pendingTrackingResume; pendingTrackingJob = null; pendingTrackingResume = false;
        if (job == null) return;
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) { if (resume) beginSharing(job); else startTrip(job); }
        else toast("Location permission is needed to share your location during a trip.");
    }

    private void advanceJob(String id, String from, String to) {
        cloud.changeJobStatus(id, from, to).addOnSuccessListener(unused -> toast("Job status updated."))
                .addOnFailureListener(error -> toast(operationError(error, "Could not update the job. Try again.")));
    }

    private String operationError(Exception error, String fallback) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.trim().isEmpty() || message.length() > 180
                || message.contains("PERMISSION_DENIED") || message.contains("FAILED_PRECONDITION")) return fallback;
        return message;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        captureNotification(intent);
        if (isAccountReady()) openPendingNotification();
    }

    private void captureNotification(Intent intent) {
        if (intent == null || intent.getStringExtra("notificationType") == null) return;
        pendingNotificationType = intent.getStringExtra("notificationType");
        pendingNotificationJob = intent.getStringExtra("notificationJobId");
        intent.removeExtra("notificationType"); intent.removeExtra("notificationJobId");
    }

    private void openPendingNotification() {
        if (pendingNotificationType == null) return;
        String type = pendingNotificationType, job = pendingNotificationJob;
        pendingNotificationType = pendingNotificationJob = null;
        openNotification(type, job);
    }

    private void showNotifications() {
        clearListener();
        LinearLayout content = baseScreen();
        addTopBar(content, "Notifications", "Your recent updates");
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list);
        setContent(content, true, false);
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        if (uid == null) return;
        activeListener = com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("users").document(uid)
                .collection("notifications").orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(50).addSnapshotListener((snapshot, error) -> {
                    list.removeAllViews();
                    if (error != null) { list.addView(body("Could not load notifications.")); return; }
                    if (snapshot == null || snapshot.isEmpty()) { list.addView(body("No notifications yet.")); return; }
                    for (com.google.firebase.firestore.DocumentSnapshot item : snapshot.getDocuments()) {
                        Button row = secondary(item.getString("title") + "\n" + item.getString("body"));
                        row.setMinHeight(dp(72));
                        row.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        row.setOnClickListener(v -> openNotification(item.getString("type"), item.getString("jobId")));
                        list.addView(row);
                    }
                });
    }

    private void openNotification(String type, String jobId) {
        if ("wallet".equals(type)) { showWallet(); return; }
        if ("new_job".equals(type)) { showJobs(); return; }
        if (jobId == null || jobId.isEmpty()) { showNotifications(); return; }
        com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("jobs").document(jobId).get()
                .addOnSuccessListener(job -> {
                    String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
                    if (!job.exists() || uid == null || (!uid.equals(job.getString("ownerId")) && !uid.equals(job.getString("driverId")))) { toast("Job unavailable."); return; }
                    if ("chat".equals(type)) showConversation(job, "Notifications", this::showNotifications);
                    else if (uid.equals(job.getString("driverId"))) showJobs(isCompletedDriverJob(job.getString("status")) ? 2 : 0, jobId);
                    else showMyBookings(isCanceledBooking(job.getString("status")) ? 1 : isCompletedBooking(job.getString("status")) ? 2 : 0);
                }).addOnFailureListener(error -> toast("Could not open notification."));
    }

    private void showMessages() {
        clearListener();
        final boolean messagesForDriver = driverMode;
        LinearLayout content = baseScreen();
        addTopBar(content, messagesForDriver ? "Driver messages" : "Customer messages",
                messagesForDriver ? "Conversations with your customers" : "Conversations with your drivers and shoppers",
                messagesForDriver ? this::showJobs : this::showHome,
                messagesForDriver ? "Back to driver jobs" : "Back to customer home");
        LinearLayout modeBanner = surface(messagesForDriver ? INK : PURPLE, 0, 14);
        modeBanner.addView(textStyled(messagesForDriver ? "DRIVER MODE" : "CUSTOMER MODE", 12, Color.WHITE, true));
        modeBanner.addView(textStyled(messagesForDriver ? "Chats for jobs you accepted" : "Chats for bookings you made", 14, Color.WHITE, false));
        content.addView(modeBanner); addSpacer(content, 12);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL); content.addView(list);
        setContent(content, true, false);
        activeListener = cloud.listenMine((snapshot, error) -> {
            clearMessagePreviewListeners();
            final int generation = messagePreviewGeneration;
            list.removeAllViews();
            if (error != null) { list.addView(body("Could not load conversations.")); return; }
            java.util.ArrayList<MessageMenuEntry> entries = new java.util.ArrayList<>();
            if (snapshot != null) for (com.google.firebase.firestore.DocumentSnapshot item : snapshot.getDocuments()) {
                String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
                String participant = item.getString(messagesForDriver ? "driverId" : "ownerId");
                if (uid != null && uid.equals(participant) && isVisibleInMessageMenu(item)) entries.add(new MessageMenuEntry(item));
            }
            if (entries.isEmpty()) {
                list.addView(emptyState("No conversations yet", messagesForDriver ? "Chats appear after you accept a job." : "Chats appear after a driver accepts your request."));
                return;
            }
            final int[] awaitingInitialSnapshots = {entries.size()};
            for (MessageMenuEntry entry : entries) {
                messagePreviewListeners.add(cloud.listenLatestMessage(entry.job.getId(), (messages, messageError) -> {
                    if (generation != messagePreviewGeneration) return;
                    if (messages != null && !messages.isEmpty()) {
                        com.google.firebase.Timestamp latest = messages.getDocuments().get(0).getTimestamp("createdAt");
                        if (latest != null) entry.latestActivityMillis = latest.toDate().getTime();
                    }
                    if (!entry.initialSnapshotLoaded) {
                        entry.initialSnapshotLoaded = true;
                        awaitingInitialSnapshots[0]--;
                    }
                    if (awaitingInitialSnapshots[0] == 0) renderMessageMenu(list, entries, generation);
                }));
            }
        });
    }

    private boolean isVisibleInMessageMenu(com.google.firebase.firestore.DocumentSnapshot job) {
        String status = job.getString("status");
        if (!chatReadable(status)) return false;
        String assignedDriver = job.getString("driverId");
        if (assignedDriver == null || assignedDriver.trim().isEmpty()) return false;
        if (!isCompletedBooking(status) && !isCanceledBooking(status)) return true;
        com.google.firebase.Timestamp closedAt = job.getTimestamp("closedAt");
        if (closedAt == null) return true;
        long age = System.currentTimeMillis() - closedAt.toDate().getTime();
        return age < CHAT_MENU_RETENTION_MS || age < 0;
    }

    private void renderMessageMenu(LinearLayout list, java.util.ArrayList<MessageMenuEntry> entries, int generation) {
        if (generation != messagePreviewGeneration) return;
        entries.removeIf(entry -> !isVisibleInMessageMenu(entry.job));
        entries.sort((first, second) -> Long.compare(second.latestActivityMillis, first.latestActivityMillis));
        list.removeAllViews();
        if (entries.isEmpty()) {
            list.addView(emptyState("No conversations yet", driverMode ? "Chats appear after you accept a job." : "Chats appear after a driver accepts your request."));
        } else {
            for (MessageMenuEntry entry : entries) list.addView(messageCard(entry.job));
        }
        scheduleMessageMenuExpiry(list, entries, generation);
    }

    private void scheduleMessageMenuExpiry(LinearLayout list, java.util.ArrayList<MessageMenuEntry> entries, int generation) {
        if (messageMenuExpiry != null) messageMenuHandler.removeCallbacks(messageMenuExpiry);
        messageMenuExpiry = null;
        long nextExpiryMillis = Long.MAX_VALUE;
        for (MessageMenuEntry entry : entries) {
            String status = entry.job.getString("status");
            if (!isCompletedBooking(status) && !isCanceledBooking(status)) continue;
            com.google.firebase.Timestamp closedAt = entry.job.getTimestamp("closedAt");
            if (closedAt == null) continue;
            nextExpiryMillis = Math.min(nextExpiryMillis, closedAt.toDate().getTime() + CHAT_MENU_RETENTION_MS);
        }
        if (nextExpiryMillis == Long.MAX_VALUE) return;
        long delayMillis = Math.max(0, nextExpiryMillis - System.currentTimeMillis());
        messageMenuExpiry = () -> {
            if (generation != messagePreviewGeneration) return;
            renderMessageMenu(list, entries, generation);
        };
        messageMenuHandler.postDelayed(messageMenuExpiry, delayMillis);
    }

    private LinearLayout messageCard(com.google.firebase.firestore.DocumentSnapshot item) {
        LinearLayout conversation = card();
        boolean ride = "ride".equals(item.getString("type"));
        conversation.setClickable(true); conversation.setFocusable(true);
        conversation.setContentDescription("Open " + (ride ? "ride" : "shopper") + " conversation, " + jobSummary(item));
        String me = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        boolean customer = me != null && me.equals(item.getString("ownerId"));
        String otherName = item.getString(customer ? "driverName" : "ownerName");
        if (otherName == null || otherName.trim().isEmpty()) otherName = customer ? "Driver" : "Customer";
        TextView personName = textStyled(otherName, 17, INK, true); conversation.addView(personName);
        conversation.addView(label((customer ? "YOUR BOOKING · " : "ACCEPTED JOB · ") + (ride ? "RIDE" : "PERSONAL SHOPPER")));
        TextView summary = textStyled(jobSummary(item), 14, INK, false);
        summary.setPadding(0, dp(6), 0, dp(4)); conversation.addView(summary);
        conversation.setOnClickListener(v -> showConversation(item));
        return conversation;
    }

    private void showConversation(com.google.firebase.firestore.DocumentSnapshot item) {
        showConversation(item, "Messages", this::showMessages);
    }

    private void showConversation(com.google.firebase.firestore.DocumentSnapshot item, int bookingTab) {
        showConversation(item, "My Booking", () -> showMyBookings(bookingTab));
    }

    private void showConversation(com.google.firebase.firestore.DocumentSnapshot item, String returnLabel, Runnable returnAction) {
        clearListener();
        boolean ride = "ride".equals(item.getString("type"));
        String currentUid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        boolean customerConversation = currentUid != null && currentUid.equals(item.getString("ownerId"));
        int chatColor = customerConversation ? PURPLE : INK;
        activeChatJob = item.getId();
        getWindow().setStatusBarColor(chatColor);
        getWindow().getDecorView().setSystemUiVisibility(0);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(customerConversation ? CUSTOMER_PAPER : DRIVER_PAPER);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(20), dp(8), dp(20), dp(12));
        header.setBackgroundColor(chatColor);
        applyTopSystemInset(header, dp(20), dp(8), dp(20), dp(12));
        TextView back = textStyled("<  " + returnLabel, 15, Color.WHITE, false);
        back.setMinHeight(dp(56)); back.setMinWidth(dp(112)); back.setPadding(dp(10), 0, dp(12), 0);
        back.setGravity(Gravity.CENTER_VERTICAL); back.setContentDescription("Back to " + returnLabel);
        back.setOnClickListener(v -> returnAction.run()); header.addView(back);
        LinearLayout personRow = new LinearLayout(this);
        personRow.setOrientation(LinearLayout.HORIZONTAL); personRow.setGravity(Gravity.CENTER_VERTICAL);
        boolean canceledChat = isCanceledBooking(item.getString("status"));
        personRow.setClickable(!canceledChat); personRow.setFocusable(!canceledChat); personRow.setMinimumHeight(dp(56));
        personRow.setContentDescription(canceledChat ? "Other participant" : "View other participant profile");
        ImageView avatar = new ImageView(this);
        avatar.setBackgroundColor(Color.rgb(236, 226, 245)); avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setImageResource(android.R.drawable.ic_menu_myplaces);
        avatar.setContentDescription("Participant profile photo");
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        avatarParams.setMargins(0, 0, dp(12), 0); personRow.addView(avatar, avatarParams);
        LinearLayout titleGroup = new LinearLayout(this); titleGroup.setOrientation(LinearLayout.VERTICAL);
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        boolean customer = uid != null && uid.equals(item.getString("ownerId"));
        String initialName = item.getString(customer ? "driverName" : "ownerName");
        if (initialName == null || initialName.trim().isEmpty()) initialName = customer ? "Driver" : "Customer";
        TextView title = textStyled(initialName, 20, Color.WHITE, true); titleGroup.addView(title);
        titleGroup.addView(textStyled(customer ? "Your driver / shopper" : "Your customer", 12, Color.WHITE, false));
        personRow.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1)); header.addView(personRow);
        final org.json.JSONObject[] otherProfile = {null};
        java.util.function.Consumer<org.json.JSONObject> renderProfile = profile -> {
            otherProfile[0] = profile;
            String name = profile.optString("name", "");
            if (!name.isEmpty()) title.setText(name);
            android.graphics.Bitmap photo = decodeProfilePhoto(profile.optString("photo", ""));
            if (photo != null) avatar.setImageBitmap(photo);
        };
        if (!canceledChat) {
            personRow.setOnClickListener(v -> {
                if (otherProfile[0] != null) { showChatProfile(otherProfile[0], item); return; }
                toast("Loading profile...");
                loadChatProfile(item.getId(), profile -> { renderProfile.accept(profile); showChatProfile(profile, item); });
            });
            loadChatProfile(item.getId(), renderProfile);
        }
        TextView trip = textStyled(jobSummary(item), 13, Color.rgb(242, 232, 247), false);
        trip.setMaxLines(2); trip.setPadding(0, dp(4), 0, 0); header.addView(trip);
        screen.addView(header);

        ScrollView history = new ScrollView(this);
        history.setFillViewport(true);
        history.setClipToPadding(false);
        LinearLayout messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(dp(16), dp(16), dp(16), dp(16));
        history.addView(messages);
        screen.addView(history, new LinearLayout.LayoutParams(-1, 0, 1));

        if (isCanceledBooking(item.getString("status"))) {
            TextView readOnly = body("Booking canceled · sending is disabled. You can still delete your own messages.");
            readOnly.setPadding(dp(16), dp(12), dp(16), dp(12));
            readOnly.setBackgroundColor(Color.WHITE);
            screen.addView(readOnly);
        } else {
            LinearLayout composer = new LinearLayout(this);
            composer.setOrientation(LinearLayout.HORIZONTAL);
            composer.setGravity(Gravity.BOTTOM);
            composer.setPadding(dp(12), dp(8), dp(12), dp(12));
            composer.setBackgroundColor(Color.WHITE);
            EditText input = input("Write a message", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setSingleLine(false); input.setMaxLines(4); input.setMinHeight(dp(50));
            input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});
            LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(0, -2, 1);
            fieldParams.setMargins(0, 0, dp(8), 0);
            Button attach = secondary("Photo");
            attach.setContentDescription("Attach a photo");
            attach.setOnClickListener(v -> {
                Intent picker = new Intent(Intent.ACTION_GET_CONTENT); picker.setType("image/*");
                try { startActivityForResult(Intent.createChooser(picker, "Choose a photo"), 104); }
                catch (android.content.ActivityNotFoundException error) { toast("No photo picker available."); }
            });
            LinearLayout.LayoutParams attachParams = new LinearLayout.LayoutParams(dp(72), dp(50));
            attachParams.setMargins(0, 0, dp(8), 0); composer.addView(attach, attachParams);
            composer.addView(input, fieldParams);
            Button send = primary("Send");
            send.setContentDescription("Send message");
            composer.addView(send, new LinearLayout.LayoutParams(dp(80), dp(50)));
            screen.addView(composer);
            send.setOnClickListener(v -> {
                String text = input.getText().toString().trim();
                if (text.isEmpty()) { input.setError("Write a message first"); return; }
                send.setEnabled(false);
                cloud.sendMessage(item.getId(), text).addOnSuccessListener(ref -> {
                    if (text.equals(input.getText().toString().trim())) input.setText("");
                    send.setEnabled(true);
                }).addOnFailureListener(error -> { send.setEnabled(true); toast("Message could not be sent. Try again."); });
            });
        }
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(screen);
        activeListener = cloud.listenMessages(item.getId(), (snapshot, error) -> {
            boolean nearBottom = history.getChildCount() == 0 ||
                    history.getChildAt(0).getBottom() - (history.getHeight() + history.getScrollY()) < dp(80);
            messages.removeAllViews();
            if (error != null) { messages.addView(body("Could not load messages. Check your connection.")); return; }
            if (snapshot == null || snapshot.isEmpty()) {
                TextView empty = body("No messages yet. Say hello or share your trip details.");
                empty.setGravity(Gravity.CENTER); empty.setPadding(dp(16), dp(30), dp(16), dp(20)); messages.addView(empty);
            } else for (com.google.firebase.firestore.DocumentSnapshot message : snapshot.getDocuments()) {
                String senderUid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
                boolean mine = senderUid != null && senderUid.equals(message.getString("senderId"));
                LinearLayout row = new LinearLayout(this);
                row.setGravity(mine ? Gravity.END : Gravity.START);
                LinearLayout bubble = new LinearLayout(this);
                bubble.setOrientation(LinearLayout.VERTICAL);
                bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
                GradientDrawable background = new GradientDrawable();
                background.setColor(mine ? chatColor : Color.WHITE);
                background.setStroke(dp(1), mine ? chatColor : LINE); background.setCornerRadius(0);
                bubble.setBackground(background);
                String otherRole = senderUid != null && senderUid.equals(item.getString("ownerId")) ? "DRIVER" : "CUSTOMER";
                TextView sender = textStyled(mine ? "YOU" : otherRole, 10,
                        mine ? Color.rgb(242, 232, 247) : MUTED, true); bubble.addView(sender);
                String imagePath = message.getString("imagePath");
                if (imagePath != null && !imagePath.isEmpty()) {
                    ImageView image = new ImageView(this); image.setAdjustViewBounds(true);
                    image.setMinimumHeight(dp(100)); image.setMaxHeight(dp(260));
                    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    image.setContentDescription(mine ? "Your photo message. Hold for options." : "Photo in chat. Tap to enlarge. Hold for save options.");
                    bubble.addView(image, new LinearLayout.LayoutParams(-1, -2));
                    TextView loading = textStyled("Loading photo...", 12, mine ? Color.WHITE : MUTED, false); bubble.addView(loading);
                    final android.graphics.Bitmap[] loadedPhoto = {null};
                    image.setOnLongClickListener(v -> {
                        if (mine) { showMessageActions(item.getId(), message, imagePath, loadedPhoto[0]); return true; }
                        if (loadedPhoto[0] != null) { showChatPhoto(loadedPhoto[0], true); return true; }
                        return false;
                    });
                    cloud.loadPhoto(imagePath).addOnSuccessListener(bytes -> {
                        if (isFinishing() || isDestroyed()) return;
                        android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        if (bitmap == null) { loading.setText("Photo unavailable"); return; }
                        loadedPhoto[0] = bitmap;
                        image.setImageBitmap(bitmap); loading.setVisibility(View.GONE);
                        image.setOnClickListener(v -> showChatPhoto(bitmap));
                    }).addOnFailureListener(photoError -> loading.setText("Photo unavailable"));
                } else {
                    String bodyText = message.getString("body");
                    TextView messageText = textStyled(bodyText == null ? "" : bodyText, 15, mine ? Color.WHITE : INK, false);
                    messageText.setPadding(0, dp(4), 0, dp(2)); bubble.addView(messageText);
                    if (mine) {
                        bubble.setContentDescription("Your message. Hold for options.");
                        bubble.setOnLongClickListener(v -> {
                            showMessageActions(item.getId(), message, null, null);
                            return true;
                        });
                    }
                }
                com.google.firebase.Timestamp sentAt = message.getTimestamp("createdAt");
                if (sentAt != null) {
                    String time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(sentAt.toDate());
                    TextView timestamp = textStyled(time, 11, mine ? Color.rgb(242, 232, 247) : MUTED, false);
                    timestamp.setGravity(Gravity.END); bubble.addView(timestamp);
                }
                LinearLayout.LayoutParams bubbleParams = new LinearLayout.LayoutParams(-2, -2);
                bubbleParams.width = Math.round(getResources().getDisplayMetrics().widthPixels * 0.75f);
                row.addView(bubble, bubbleParams);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2); rowParams.setMargins(0, 0, 0, dp(8));
                messages.addView(row, rowParams);
            }
            if (nearBottom) history.post(() -> history.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void showMessageActions(String jobId, com.google.firebase.firestore.DocumentSnapshot message,
            String imagePath, android.graphics.Bitmap photo) {
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        if (uid == null || !uid.equals(message.getString("senderId"))) return;
        String[] actions = photo == null
                ? new String[]{"Delete for everyone"}
                : new String[]{"Save photo", "Delete for everyone"};
        new android.app.AlertDialog.Builder(this)
                .setTitle("Message options")
                .setItems(actions, (dialog, which) -> {
                    if (photo != null && which == 0) showChatPhoto(photo, true);
                    else confirmDeleteMessage(jobId, message, imagePath);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteMessage(String jobId, com.google.firebase.firestore.DocumentSnapshot message, String imagePath) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Delete for everyone?")
                .setMessage("This removes the message from both participants' chat.")
                .setPositiveButton("Delete for everyone", (dialog, which) -> cloud.deleteMessage(jobId, message.getId(), imagePath)
                        .addOnSuccessListener(unused -> toast("Message deleted for both participants."))
                        .addOnFailureListener(error -> toast("Could not delete this message. Check your connection.")))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void selectProfilePhoto(android.net.Uri uri) {
        toast("Preparing profile photo...");
        chatWorker.execute(() -> {
            try {
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, bounds); }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IllegalArgumentException("Invalid image");
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options(); options.inSampleSize = 1;
                while (bounds.outWidth / options.inSampleSize > 512 || bounds.outHeight / options.inSampleSize > 512) options.inSampleSize *= 2;
                android.graphics.Bitmap bitmap;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bitmap = android.graphics.BitmapFactory.decodeStream(in, null, options); }
                if (bitmap == null) throw new IllegalArgumentException("Invalid image");
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    android.media.ExifInterface exif = new android.media.ExifInterface(in);
                    int orientation = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
                    android.graphics.Matrix matrix = new android.graphics.Matrix();
                    if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_90) matrix.postRotate(90);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_180) matrix.postRotate(180);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_270) matrix.postRotate(270);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL) matrix.postScale(-1, 1);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL) matrix.postScale(1, -1);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_TRANSPOSE) { matrix.postRotate(90); matrix.postScale(-1, 1); }
                    else if (orientation == android.media.ExifInterface.ORIENTATION_TRANSVERSE) { matrix.postRotate(270); matrix.postScale(-1, 1); }
                    if (!matrix.isIdentity()) bitmap = android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                } catch (Exception ignored) {}
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(); bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, bytes);
                String encoded = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
                if (encoded.length() > 260000) throw new IllegalArgumentException("Image too large");
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) { profilePhoto = encoded; showProfile(); toast("Photo selected. Save your profile."); } });
            } catch (Exception error) { runOnUiThread(() -> toast("Could not read profile photo.")); }
        });
    }

    private void sendChatImage(android.net.Uri uri) {
        final String jobId = activeChatJob;
        if (jobId == null) { toast("Open a conversation first."); return; }
        toast("Preparing photo...");
        chatWorker.execute(() -> {
            try {
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, bounds); }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IllegalArgumentException("Invalid image");
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options(); options.inSampleSize = 1;
                while (bounds.outWidth / options.inSampleSize > 1600 || bounds.outHeight / options.inSampleSize > 1600) options.inSampleSize *= 2;
                android.graphics.Bitmap bitmap;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bitmap = android.graphics.BitmapFactory.decodeStream(in, null, options); }
                if (bitmap == null) throw new IllegalArgumentException("Invalid image");
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    android.media.ExifInterface exif = new android.media.ExifInterface(in);
                    int orientation = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL);
                    android.graphics.Matrix matrix = new android.graphics.Matrix();
                    if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_90) matrix.postRotate(90);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_180) matrix.postRotate(180);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_ROTATE_270) matrix.postRotate(270);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL) matrix.postScale(-1, 1);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL) matrix.postScale(1, -1);
                    else if (orientation == android.media.ExifInterface.ORIENTATION_TRANSPOSE) { matrix.postRotate(90); matrix.postScale(-1, 1); }
                    else if (orientation == android.media.ExifInterface.ORIENTATION_TRANSVERSE) { matrix.postRotate(270); matrix.postScale(-1, 1); }
                    if (!matrix.isIdentity()) bitmap = android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                } catch (Exception ignored) {}
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(); bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, bytes);
                byte[] data = bytes.toByteArray();
                if (data.length == 0 || data.length > 3 * 1024 * 1024) throw new IllegalArgumentException("Image too large");
                runOnUiThread(() -> cloud.sendPhoto(jobId, data).addOnSuccessListener(unused -> toast("Photo sent."))
                        .addOnFailureListener(error -> toast("Could not send photo. Try again.")));
            } catch (Exception error) { runOnUiThread(() -> toast("Could not read photo. Choose another image.")); }
        });
    }

    private void loadChatProfile(String jobId, java.util.function.Consumer<org.json.JSONObject> done) {
        loadChatProfile(jobId, true, done);
    }

    private void loadChatProfile(String jobId, boolean requireChat, java.util.function.Consumer<org.json.JSONObject> done) {
        chatWorker.execute(() -> {
            java.net.HttpURLConnection connection = null;
            try {
                com.google.firebase.auth.FirebaseUser user = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
                if (user == null) return;
                String token = com.google.android.gms.tasks.Tasks.await(user.getIdToken(false), 10, java.util.concurrent.TimeUnit.SECONDS).getToken();
                connection = (java.net.HttpURLConnection) new java.net.URL("https://asia-southeast1-project-902f6557-8d22-4197-aa6.cloudfunctions.net/sapu-maps/api/chat/profile").openConnection();
                connection.setRequestMethod("POST"); connection.setConnectTimeout(10000); connection.setReadTimeout(15000);
                connection.setRequestProperty("Content-Type", "application/json"); connection.setRequestProperty("X-Firebase-Token", "Bearer " + token);
                connection.setDoOutput(true);
                try (java.io.OutputStream out = connection.getOutputStream()) { out.write(new org.json.JSONObject().put("jobId", jobId).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
                if (connection.getResponseCode() != 200) return;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = connection.getInputStream()) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) != -1) { out.write(b, 0, n); if (out.size() > 300000) throw new java.io.IOException("Profile too large"); } }
                org.json.JSONObject result = new org.json.JSONObject(out.toString("UTF-8"));
                runOnUiThread(() -> { if (!isFinishing() && !isDestroyed() && (!requireChat || jobId.equals(activeChatJob))) done.accept(result); });
            } catch (Exception ignored) {} finally { if (connection != null) connection.disconnect(); }
        });
    }

    private android.graphics.Bitmap decodeProfilePhoto(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > 260000) return null;
        try { byte[] bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT); return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length); }
        catch (IllegalArgumentException error) { return null; }
    }

    private void showChatProfile(org.json.JSONObject profile, com.google.firebase.firestore.DocumentSnapshot job) {
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(16), dp(20), dp(8));
        String profileViewer = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        content.setBackgroundColor(profileViewer != null && profileViewer.equals(job.getString("driverId")) ? DRIVER_PAPER : CUSTOMER_PAPER);
        android.graphics.Bitmap bitmap = decodeProfilePhoto(profile.optString("photo", ""));
        ImageView image = new ImageView(this);
        image.setBackgroundColor(Color.rgb(236, 226, 245));
        image.setImageResource(android.R.drawable.ic_menu_myplaces);
        if (bitmap != null) image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription("Profile photo");
        content.addView(image, new LinearLayout.LayoutParams(dp(120), dp(120)));
        TextView name = heading(profile.optString("name", "Participant")); content.addView(name);
        LinearLayout orderCard = card();
        orderCard.setClickable(true); orderCard.setFocusable(true);
        orderCard.addView(label("ORDER WITH YOU"));
        String status = job.getString("status");
        boolean ride = "ride".equals(job.getString("type"));
        orderCard.addView(body((ride ? "Ride" : "Personal shopper") + " · "
                + (status == null ? "" : status.replace('_', ' '))));
        orderCard.addView(body(jobSummary(job)));
        Long driverFee = job.getLong("fare");
        orderCard.addView(body((ride ? "Fare: " : "Driver fee: ") + money(driverFee == null ? 0 : driverFee.intValue())));
        if (!ride) {
            Long itemTotal = job.getLong("itemsTotalSen");
            orderCard.addView(body(itemTotal == null || itemTotal < 0
                    ? "Item total: to be confirmed in chat" : "Item total: " + money(itemTotal.intValue())));
        }
        String currentUid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        boolean isDriver = currentUid != null && currentUid.equals(job.getString("driverId"));
        boolean isOwner = currentUid != null && currentUid.equals(job.getString("ownerId"));
        boolean driverJobVisible = isDriver && (isAcceptedOrActiveDriverJob(status) || isCompletedDriverJob(status));
        Button openOrder = null;
        if (driverJobVisible || isOwner) {
            orderCard.setContentDescription("Open this order in " + (driverJobVisible ? "Driver jobs" : "My Booking"));
            openOrder = secondary(driverJobVisible ? "Open in Driver jobs" : "Open in My Booking");
            orderCard.addView(openOrder);
        }
        content.addView(orderCard);
        if ("driver".equals(profile.optString("profileType"))) {
            content.addView(label("DRIVER DETAILS"));
            String driverUid = job.getString("driverId");
            if (driverUid != null && !driverUid.isEmpty()) addDriverRating(content, driverUid);
            String vehicleType = profile.optString("vehicleType", "car");
            content.addView(body("Vehicle type: " + ("motorcycle".equals(vehicleType) ? "Motorcycle" : "Car")));
            for (String[] field : new String[][]{{"vehicle", "Vehicle"}, {"plate", "Registration"}, {"campus", "Campus"}, {"faculty", "Faculty"}}) {
                String value = profile.optString(field[0], "");
                if (!value.isEmpty()) content.addView(body(field[1] + ": " + value));
            }
        }
        ScrollView profileScroll = new ScrollView(this);
        profileScroll.setFillViewport(false);
        profileScroll.addView(content);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Profile and order").setView(profileScroll).setPositiveButton("Close", null).create();
        if (openOrder != null) {
            View.OnClickListener open = v -> { dialog.dismiss(); openChatOrder(job); };
            orderCard.setOnClickListener(open);
            openOrder.setOnClickListener(open);
        }
        dialog.show();
    }

    private void showChatPhoto(android.graphics.Bitmap bitmap) {
        showChatPhoto(bitmap, false);
    }

    private void showChatPhoto(android.graphics.Bitmap bitmap, boolean allowSave) {
        ImageView image = new ImageView(this); image.setImageBitmap(bitmap); image.setAdjustViewBounds(true); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        android.app.AlertDialog.Builder dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Photo in chat").setView(image);
        if (allowSave) dialog.setPositiveButton("Save to device", (unused, which) -> chooseChatPhotoSaveLocation(bitmap));
        dialog.setNegativeButton("Close", null).show();
    }

    private void chooseChatPhotoSaveLocation(android.graphics.Bitmap bitmap) {
        pendingChatPhoto = bitmap;
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        save.addCategory(Intent.CATEGORY_OPENABLE);
        save.setType("image/jpeg");
        save.putExtra(Intent.EXTRA_TITLE, "uitm-sapu-chat-photo.jpg");
        try { startActivityForResult(save, 106); }
        catch (android.content.ActivityNotFoundException error) {
            pendingChatPhoto = null;
            toast("No file app is available to save this photo.");
        }
    }

    private void saveChatPhoto(android.net.Uri uri, android.graphics.Bitmap bitmap) {
        toast("Saving photo...");
        chatWorker.execute(() -> {
            try (java.io.OutputStream output = getContentResolver().openOutputStream(uri, "w")) {
                if (output == null || !bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, output))
                    throw new java.io.IOException("Could not encode image");
                runOnUiThread(() -> toast("Photo saved to your device."));
            } catch (Exception error) {
                runOnUiThread(() -> toast("Could not save this photo."));
            }
        });
    }

    private void openChatOrder(com.google.firebase.firestore.DocumentSnapshot job) {
        String currentUid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        String status = job.getString("status");
        if (currentUid != null && currentUid.equals(job.getString("driverId"))
                && (isAcceptedOrActiveDriverJob(status) || isCompletedDriverJob(status))) {
            showJobs(isCompletedDriverJob(status) ? 2 : 0, job.getId());
        } else if (currentUid != null && currentUid.equals(job.getString("ownerId"))) {
            showMyBookings(isCanceledBooking(status) ? 1 : isCompletedBooking(status) ? 2 : 0);
        } else toast("This order is not available in your job list.");
    }

    private String jobSummary(com.google.firebase.firestore.DocumentSnapshot job) {
        String pickup = job.getString("pickup"), destination = job.getString("destination");
        String item = job.getString("item");
        return (pickup == null ? "" : pickup) + " → " + (destination == null ? "" : destination)
                + (item == null || item.isEmpty() ? "" : " · " + item);
    }

    private String walletPaymentMessage(com.google.firebase.firestore.DocumentSnapshot job) {
        if (!"WALLET".equals(job.getString("paymentMethod"))) return "";
        Long amount = job.getLong("walletHeldSen");
        int held = amount == null ? 0 : (int) Math.min(Integer.MAX_VALUE, Math.max(0, amount));
        String status = job.getString("walletStatus");
        if ("HELD".equals(status)) return "Wallet payment · " + money(held) + " held until job completion.";
        if ("RELEASED".equals(status)) return "Wallet payment released to the driver.";
        if ("REFUNDED".equals(status)) return "Wallet funds refunded after cancellation.";
        if ("NO_CHARGE".equals(status)) return "No wallet funds were charged.";
        return "Payment: Wallet · funds are held after driver acceptance.";
    }

    private void openJobLocation(com.google.firebase.firestore.DocumentSnapshot job, boolean pickup) {
        com.google.firebase.firestore.GeoPoint point = job.getGeoPoint(pickup ? "pickupPoint" : "destinationPoint");
        String address = job.getString(pickup ? "pickup" : "destination");
        String query;
        if (point != null) query = String.format(Locale.US, "%.7f,%.7f", point.getLatitude(), point.getLongitude());
        else if (address != null && !address.trim().isEmpty()) {
            query = address.trim();
            if (query.startsWith("Address unavailable: ")) query = query.substring("Address unavailable: ".length());
        } else { toast("Location unavailable for this job."); return; }
        android.net.Uri uri = android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(query));
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        try { startActivity(intent); }
        catch (android.content.ActivityNotFoundException error) { toast("Install a map app to open this location."); }
    }

    private void addJobLocation(LinearLayout box, com.google.firebase.firestore.DocumentSnapshot job, boolean pickup, String title) {
        String address = job.getString(pickup ? "pickup" : "destination");
        box.addView(label(title.toUpperCase(Locale.ROOT)));
        TextView location = body(address == null ? "Location unavailable" : address);
        location.setTextColor(PURPLE);
        location.setMinHeight(dp(48)); location.setGravity(Gravity.CENTER_VERTICAL);
        location.setClickable(true); location.setFocusable(true);
        location.setContentDescription("Open " + title.toLowerCase(Locale.ROOT) + " location in a map app");
        location.setOnClickListener(v -> openJobLocation(job, pickup)); box.addView(location);
        Button open = secondary("Open " + title.toLowerCase(Locale.ROOT) + " in maps");
        open.setContentDescription("Open " + title.toLowerCase(Locale.ROOT) + " location in a map app");
        open.setOnClickListener(v -> openJobLocation(job, pickup)); box.addView(open);
    }

    private View cloudWorkCard(com.google.firebase.firestore.DocumentSnapshot job, boolean canAccept) {
        return cloudWorkCard(job, canAccept, -1);
    }

    private View cloudWorkCard(com.google.firebase.firestore.DocumentSnapshot job, boolean canAccept, int bookingTab) {
        LinearLayout box = card();
        boolean ride = "ride".equals(job.getString("type"));
        String jobVehicle = job.getString("requiredVehicle");
        box.addView(label(ride ? "RIDE · CAR" : "PERSONAL SHOPPER · " + ("motorcycle".equals(jobVehicle) ? "MOTORCYCLE" : "CAR")));
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        boolean driverJob = canAccept || (uid != null && uid.equals(job.getString("driverId")));
        boolean ownerJob = uid != null && uid.equals(job.getString("ownerId"));
        if (driverJob) {
            addJobLocation(box, job, true, ride ? "Pickup" : "Shop");
            addJobLocation(box, job, false, ride ? "Drop-off" : "Delivery");
        } else if (ownerJob) {
            addJobLocation(box, job, true, ride ? "Pickup" : "Shop");
            addJobLocation(box, job, false, ride ? "Drop-off" : "Delivery");
        } else box.addView(body(jobSummary(job)));
        com.google.firebase.Timestamp scheduledAt = job.getTimestamp("scheduledAt");
        if (scheduledAt != null) box.addView(body("Scheduled: " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(scheduledAt.toDate())));
        Long fare = job.getLong("fare");
        String state = job.getString("status");
        String person = ownerJob ? job.getString("driverName") : job.getString("ownerName");
        if (person == null || person.trim().isEmpty()) person = ownerJob ? "Waiting for driver" : "Customer";
        box.addView(body((ownerJob ? "Driver / shopper: " : "Customer: ") + person));
        box.addView(body((ride ? "Fare: " : "Driver fee: ") + money(fare == null ? 0 : fare.intValue()) + " · " + state));
        String paymentStatus = walletPaymentMessage(job);
        if (!paymentStatus.isEmpty()) box.addView(body(paymentStatus));
        if (!ride) addShopperItemSection(box, job, !canAccept && uid != null
                && uid.equals(job.getString("driverId")) && canEnterShopperTotal(state));
        Long itemsTotal = job.getLong("itemsTotalSen");
        if (ownerJob && !ride && itemsTotal != null && itemsTotal >= 0 && fare != null && fare >= 0)
            box.addView(body("Total including items: " + money((int) Math.min(Integer.MAX_VALUE, fare + itemsTotal))));
        if (!canAccept && driverJob) {
            String next = null, action = null;
            if ("ACCEPTED".equals(state)) { action = "Start trip"; }
            else if ("EN_ROUTE".equals(state)) { next = "ARRIVED_PICKUP"; action = ride ? "Arrived at pickup" : "Arrived at shop"; }
            else if ("ARRIVED_PICKUP".equals(state)) { next = "PICKED_UP"; action = ride ? "Passenger picked up" : "Items collected"; }
            else if ("PICKED_UP".equals(state)) { next = "ARRIVED_DESTINATION"; action = ride ? "Arrived at destination" : "Arrived at delivery"; }
            else if ("ARRIVED_DESTINATION".equals(state)) { next = "COMPLETED"; action = "Complete job"; }
            if (action != null) {
                Button progress = primary(action); final String target = next;
                progress.setOnClickListener(v -> {
                    if (target == null) startTrip(job.getId());
                    else if (!ride && "COMPLETED".equals(target)) completeShopperJob(job.getId(), state, progress);
                    else advanceJob(job.getId(), state, target);
                });
                box.addView(progress);
            }
        }
        if (!canAccept && uid != null && uid.equals(job.getString("ownerId"))) {
            String assignedDriver = job.getString("driverId");
            if (assignedDriver != null && !assignedDriver.isEmpty()) {
                if (!isCanceledBooking(state)) {
                    Button driverProfile = secondary("View driver / shopper profile");
                    driverProfile.setOnClickListener(v -> loadChatProfile(job.getId(), false, profile -> {
                        if (driverProfile.isAttachedToWindow()) showChatProfile(profile, job);
                    }));
                    box.addView(driverProfile);
                }
                if ("COMPLETED".equals(state)) {
                    Button rate = secondary("Rate driver / shopper");
                    rate.setOnClickListener(v -> showRating(job)); box.addView(rate);
                }
                Button report = secondary("Report driver / shopper");
                report.setOnClickListener(v -> showReport(job.getId())); box.addView(report);
            }
            if (bookingTab >= 0 && assignedDriver != null && !assignedDriver.isEmpty() && chatReadable(state)) {
                Button viewChat = secondary("View chat");
                viewChat.setContentDescription("View chat for " + jobSummary(job));
                viewChat.setOnClickListener(v -> showConversation(job, bookingTab));
                box.addView(viewChat);
            }
            if (sharingStatus(state)) {
                Button track = secondary("See driver location");
                String actualVehicle = job.getString("driverVehicleType");
                final String vehicleType = actualVehicle == null ? job.getString("requiredVehicle") : actualVehicle;
                track.setOnClickListener(v -> startActivity(new Intent(this, LiveTrackingActivity.class)
                        .putExtra("jobId", job.getId()).putExtra("vehicleType", vehicleType))); box.addView(track);
            }
            if ("OPEN".equals(state) || "ACCEPTED".equals(state)) {
                Button cancel = secondary("Cancel booking");
                cancel.setOnClickListener(v -> new android.app.AlertDialog.Builder(this).setMessage("Cancel this booking?")
                        .setPositiveButton("Cancel booking", (dialog, which) -> advanceJob(job.getId(), state, "CANCELLED"))
                        .setNegativeButton("Keep booking", null).show()); box.addView(cancel);
            }
        }
        if (canAccept) {
            Button accept = primary("Accept job"); box.addView(accept);
            accept.setOnClickListener(v -> { accept.setEnabled(false); cloud.accept(job.getId())
                .addOnSuccessListener(unused -> { toast("Job accepted."); showJobs(0, job.getId()); })
                .addOnFailureListener(error -> {
                    String detail = error.getMessage();
                    boolean campusMismatch = detail != null && detail.toLowerCase(java.util.Locale.ROOT).contains("campus");
                    if (error instanceof com.google.firebase.firestore.FirebaseFirestoreException) {
                        campusMismatch |= ((com.google.firebase.firestore.FirebaseFirestoreException) error).getCode()
                                == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED;
                    }
                    toast(campusMismatch ? "Only drivers from the same campus can accept this job."
                            : operationError(error, "Job unavailable or driver mode is off."));
                    showJobs();
                }); });
        }
        if (!canAccept && !ride && "COMPLETED".equals(state) && (driverJob || ownerJob)) {
            Button proof = secondary("View delivery proof");
            proof.setOnClickListener(v -> showDeliveryProof(job.getId(), false,
                    driverJob ? () -> showJobs(2, job.getId()) : () -> showMyBookings(2)));
            box.addView(proof);
            if (driverJob) {
                Button submitProof = secondary("Submit delivery proof");
                submitProof.setOnClickListener(v -> showDeliveryProof(job.getId(), true, () -> showJobs(2, job.getId())));
                box.addView(submitProof);
            }
        }
        return box;
    }

    private void completeShopperJob(String jobId, String state, Button button) {
        LinearLayout currentScreen = screen;
        String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
        button.setEnabled(false);
        cloud.changeJobStatus(jobId, state, "COMPLETED").addOnSuccessListener(unused -> {
            toast("Job completed.");
            if (screen == currentScreen && uid != null && uid.equals(com.google.firebase.auth.FirebaseAuth.getInstance().getUid())) {
                showDeliveryProof(jobId, true, () -> showJobs(2, jobId));
            }
        }).addOnFailureListener(error -> {
            button.setEnabled(true);
            toast(operationError(error, "Could not complete the job. Try again."));
        });
    }

    private void addDriverRating(LinearLayout content, String uid) {
        TextView rating = body("Driver / PS rating: loading"); content.addView(rating);
        cloud.driverRating(uid).addOnSuccessListener(doc -> {
            Long count = doc.getLong("count"), sum = doc.getLong("sum");
            rating.setText(count == null || count == 0 || sum == null ? "Driver / PS rating: no ratings yet"
                    : String.format(Locale.US, "Driver / PS rating: %.1f / 5 (%d)", (double) sum / count, count));
        }).addOnFailureListener(error -> rating.setText("Rating unavailable"));
    }

    private void showRating(com.google.firebase.firestore.DocumentSnapshot job) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(24), dp(16), dp(24), dp(8));
        ImageView photo = new ImageView(this);
        photo.setImageResource(android.R.drawable.ic_menu_myplaces); photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setContentDescription("Driver profile photo");
        form.addView(photo, new LinearLayout.LayoutParams(dp(80), dp(80)));
        String name = job.getString("driverName");
        TextView driver = heading(name == null || name.trim().isEmpty() ? "Driver / shopper" : name);
        form.addView(driver);
        final int[] selectedStars = {0};
        LinearLayout starRow = new LinearLayout(this); starRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] stars = new TextView[5];
        for (int i = 0; i < stars.length; i++) {
            final int rating = i + 1;
            TextView star = textStyled("★", 30, MUTED, true);
            star.setGravity(Gravity.CENTER); star.setMinHeight(dp(48));
            star.setClickable(true); star.setFocusable(true); star.setContentDescription(rating + (rating == 1 ? " star" : " stars"));
            star.setOnClickListener(v -> {
                selectedStars[0] = rating;
                for (int j = 0; j < stars.length; j++) stars[j].setTextColor(j < rating ? GOLD : MUTED);
            });
            stars[i] = star; starRow.addView(star, new LinearLayout.LayoutParams(0, dp(48), 1));
        }
        form.addView(starRow);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this).setTitle("Rate driver / shopper")
                .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Submit rating", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int rating = selectedStars[0];
            if (rating < 1) { toast("Choose a star rating."); return; }
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            cloud.feedback("rate", job.getId(), rating).addOnSuccessListener(done -> { dialog.dismiss(); toast("Rating saved."); })
                    .addOnFailureListener(error -> { dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(true); toast(operationError(error, "Could not save rating.")); });
        }));
        dialog.show();
        loadChatProfile(job.getId(), false, profile -> {
            if (!dialog.isShowing()) return;
            android.graphics.Bitmap bitmap = decodeProfilePhoto(profile.optString("photo", ""));
            if (bitmap != null) photo.setImageBitmap(bitmap);
            String loadedName = profile.optString("name", ""); if (!loadedName.isEmpty()) driver.setText(loadedName);
        });
    }

    private void showReport(String jobId) {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), 0);
        form.addView(label("DESCRIBE THE PROBLEM"));
        EditText reason = input("Describe the issue in detail", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        reason.setSingleLine(false); reason.setGravity(Gravity.TOP | Gravity.START); reason.setPadding(dp(12), dp(12), dp(12), dp(12));
        reason.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(500)});
        form.addView(reason); reason.getLayoutParams().height = dp(120);
        TextView counter = body("0 / 500"); counter.setGravity(Gravity.END); form.addView(counter);
        reason.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { counter.setText(s.length() + " / 500"); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        String[][] suggestions = {{"Late delivery", "Unprofessional behavior"}, {"Wrong items", "Other"}};
        for (String[] row : suggestions) {
            LinearLayout options = new LinearLayout(this); options.setOrientation(LinearLayout.HORIZONTAL);
            for (String suggestion : row) {
                Button option = secondary(suggestion); option.setTextSize(12);
                option.setOnClickListener(v -> { if (!"Other".equals(suggestion)) reason.setText(suggestion + ": "); reason.requestFocus(); reason.setSelection(reason.length()); });
                options.addView(option, new LinearLayout.LayoutParams(0, dp(48), 1));
            }
            form.addView(options);
        }
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this).setTitle("Report driver / shopper").setView(form)
                .setPositiveButton("Submit report", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = reason.getText().toString().trim();
            if (value.isEmpty()) { reason.setError("Describe the problem."); return; }
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            cloud.feedback("report", jobId, value).addOnSuccessListener(done -> { dialog.dismiss(); toast("Report submitted."); })
                    .addOnFailureListener(error -> { dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(true); toast(operationError(error, "Could not submit report.")); });
        }));
        dialog.show();
    }

    private void uploadDeliveryProof(String jobId, android.net.Uri uri) {
        chatWorker.execute(() -> {
            try {
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, bounds); }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IllegalArgumentException();
                android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options(); opts.inSampleSize = 1;
                while (bounds.outWidth / opts.inSampleSize > 800 || bounds.outHeight / opts.inSampleSize > 800) opts.inSampleSize *= 2;
                android.graphics.Bitmap bitmap;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bitmap = android.graphics.BitmapFactory.decodeStream(in, null, opts); }
                if (bitmap == null) throw new IllegalArgumentException();
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                for (int quality = 80; quality >= 30; quality -= 10) {
                    bytes.reset(); bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, bytes);
                    if (bytes.size() <= 500000) break;
                }
                if (bytes.size() > 500000) throw new IllegalArgumentException();
                String encoded = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP);
                runOnUiThread(() -> cloud.feedback("proof", jobId, encoded).addOnSuccessListener(done -> {
                            pendingProofPhoto = null; pendingProofPhotoJob = null;
                            toast("Delivery proof uploaded.");
                            if (jobId.equals(visibleProofJob) && proofReturn != null)
                                showDeliveryProof(jobId, true, proofReturn);
                        })
                        .addOnFailureListener(error -> {
                            toast(operationError(error, "Could not upload proof."));
                            if (jobId.equals(visibleProofJob) && proofReturn != null) showDeliveryProof(jobId, true, proofReturn);
                        }));
            } catch (Exception error) { runOnUiThread(() -> {
                toast("Could not read image. Choose another photo.");
                if (jobId.equals(visibleProofJob) && proofReturn != null) showDeliveryProof(jobId, true, proofReturn);
            }); }
        });
    }

    private void chooseDeliveryProof(String jobId) {
        pendingProofJob = jobId;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(picker, 107); }
        catch (android.content.ActivityNotFoundException error) { pendingProofJob = null; toast("No image picker available."); }
    }

    private void showDeliveryProof(String jobId, boolean canUpload, Runnable returnAction) {
        clearListener();
        if (!jobId.equals(pendingProofPhotoJob)) { pendingProofPhoto = null; pendingProofPhotoJob = null; }
        LinearLayout content = baseScreen();
        addTopBar(content, "Delivery proof", "Photo for this completed shopper job", returnAction);
        TextView status = body("Loading delivery proof...");
        content.addView(status);
        ImageView image = new ImageView(this);
        image.setAdjustViewBounds(true);
        image.setMaxHeight(dp(420));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("Delivery proof photo");
        image.setVisibility(View.GONE);
        content.addView(image);
        Button submit = null;
        if (canUpload) {
            Button upload = secondary("Choose photo");
            upload.setOnClickListener(v -> chooseDeliveryProof(jobId));
            content.addView(upload);
            submit = primary("Submit delivery proof");
            submit.setEnabled(pendingProofPhoto != null);
            submit.setOnClickListener(v -> { v.setEnabled(false); submitProof(jobId); });
            content.addView(submit);
        }
        setContent(content, true, false);
        visibleProofJob = jobId;
        proofReturn = returnAction;
        if (canUpload && pendingProofPhoto != null) {
            image.setImageURI(pendingProofPhoto); image.setVisibility(View.VISIBLE);
            status.setText("Photo ready to submit"); return;
        }
        cloud.deliveryProof(jobId).addOnSuccessListener(doc -> {
            if (!jobId.equals(visibleProofJob)) return;
            String encoded = doc.getString("image");
            if (encoded == null) { status.setText("No delivery proof uploaded yet."); return; }
            try {
                byte[] bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT);
                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap == null) { status.setText("Invalid delivery proof."); return; }
                image.setImageBitmap(bitmap);
                image.setVisibility(View.VISIBLE);
                status.setText("Delivery photo");
            } catch (IllegalArgumentException error) { status.setText("Invalid delivery proof."); }
        }).addOnFailureListener(error -> status.setText("Could not load delivery proof."));
    }

    private void submitProof(String jobId) {
        if (pendingProofPhoto != null) uploadDeliveryProof(jobId, pendingProofPhoto);
    }

    private void addShopperItemSection(LinearLayout card, com.google.firebase.firestore.DocumentSnapshot job, boolean assignedDriver) {
        card.addView(label("SHOPPING LIST"));
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        card.addView(rows);
        String summary = job.getString("item");
        Long quantityValue = job.getLong("quantity");
        long quantity = quantityValue == null ? 1 : quantityValue;
        renderShopperItems(rows, new java.util.ArrayList<>(), summary, quantity, job, assignedDriver);
        cloud.getShopperItems(job.getId()).addOnSuccessListener(items -> renderShopperItems(rows, items, summary, quantity, job, assignedDriver))
                .addOnFailureListener(error -> renderShopperItems(rows, new java.util.ArrayList<>(), summary, quantity, job, false));

        Long total = job.getLong("itemsTotalSen");
        card.addView(body(total == null || total < 0
                ? "Item total: waiting for driver" : "Item total: " + money(total.intValue())));
        if (assignedDriver && canEnterShopperTotal(job.getString("status"))) {
            Button price = secondary(total == null || total < 0 ? "Enter total item cost" : "Update total item cost");
            price.setOnClickListener(v -> showShopperTotalDialog(job));
            card.addView(price);
        }
    }

    private void renderShopperItems(LinearLayout rows, List<CloudStore.ShopperItem> items, String fallback, long fallbackQuantity,
            com.google.firebase.firestore.DocumentSnapshot job, boolean assignedDriver) {
        rows.removeAllViews();
        if (items != null && !items.isEmpty()) {
            boolean completed = "COMPLETED".equals(job.getString("status"));
            for (CloudStore.ShopperItem item : items) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                if (assignedDriver && item.id != null) {
                    android.widget.CheckBox check = new android.widget.CheckBox(this);
                    check.setText("");
                    check.setMinWidth(dp(48));
                    check.setMinHeight(dp(48));
                    check.setButtonTintList(new android.content.res.ColorStateList(
                            new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                            new int[]{Color.rgb(94, 32, 126), Color.rgb(120, 128, 133)}));
                    check.setChecked(item.purchased);
                    check.setContentDescription((item.purchased ? "Untick item: " : "Tick item: ") + item.name);
                    check.setTag(new String[]{job.getId(), item.id, item.name});
                    check.setOnCheckedChangeListener(this::saveShopperItemCheck);
                    row.addView(check, new LinearLayout.LayoutParams(dp(48), dp(48)));
                } else if (completed) {
                    TextView mark = body(item.purchased ? "✓" : "○");
                    mark.setTextSize(19);
                    mark.setGravity(Gravity.CENTER);
                    mark.setTextColor(item.purchased ? Color.rgb(94, 32, 126) : Color.rgb(120, 128, 133));
                    mark.setContentDescription(item.purchased ? "Item ticked" : "Item not ticked");
                    row.addView(mark, new LinearLayout.LayoutParams(dp(48), dp(48)));
                }
                TextView itemName = body(item.name + " × " + item.quantity);
                row.addView(itemName, new LinearLayout.LayoutParams(0, -2, 1));
                rows.addView(row);
            }
        } else if (fallback != null && !fallback.trim().isEmpty()) {
            rows.addView(body("• " + fallback + (fallbackQuantity > 0 ? " · quantity " + fallbackQuantity : "")));
        } else rows.addView(body("No item details available."));
    }

    private void saveShopperItemCheck(android.widget.CompoundButton button, boolean checked) {
        Object tag = button.getTag();
        if (!(tag instanceof String[])) return;
        String[] item = (String[]) tag;
        button.setEnabled(false);
        if (item.length > 2) button.setContentDescription((checked ? "Untick item: " : "Tick item: ") + item[2]);
        cloud.setShopperItemPurchased(item[0], item[1], checked)
                .addOnSuccessListener(unused -> button.setEnabled(true))
                .addOnFailureListener(error -> {
                    button.setOnCheckedChangeListener(null);
                    button.setChecked(!checked);
                    if (item.length > 2) button.setContentDescription((checked ? "Tick item: " : "Untick item: ") + item[2]);
                    button.setOnCheckedChangeListener(this::saveShopperItemCheck);
                    button.setEnabled(true);
                    toast("Could not update this item. Check your connection.");
                });
    }

    private boolean canEnterShopperTotal(String status) {
        return "ACCEPTED".equals(status) || "EN_ROUTE".equals(status) || "ARRIVED_PICKUP".equals(status)
                || "PICKED_UP".equals(status) || "ARRIVED_DESTINATION".equals(status);
    }

    private void showShopperTotalDialog(com.google.firebase.firestore.DocumentSnapshot job) {
        Long saved = job.getLong("itemsTotalSen");
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), 0);
        TextView note = body("Enter the combined cost of all requested items. The driver fee is separate.");
        content.addView(note);
        EditText totalInput = input("Total item cost (RM)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (saved != null && saved >= 0) totalInput.setText(String.format(Locale.US, "%.2f", saved / 100.0));
        content.addView(totalInput);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Shopping item total")
                .setView(content)
                .setPositiveButton("Save total", null)
                .setNegativeButton("Cancel", null)
                .create();
        dialog.setOnShowListener(unused -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String raw = totalInput.getText().toString().trim();
                long cents = new BigDecimal(raw).multiply(new BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact();
                if (cents < 0 || cents > 10_000_000) throw new NumberFormatException();
                cloud.updateShopperItemsTotal(job.getId(), (int) cents)
                        .addOnSuccessListener(done -> {
                            toast("Item total saved. Driver fee stays separate.");
                            dialog.dismiss();
                            String uid = com.google.firebase.auth.FirebaseAuth.getInstance().getUid();
                            if (uid != null && uid.equals(job.getString("ownerId"))) showHome(); else showJobs();
                        })
                        .addOnFailureListener(error -> toast(operationError(error, "Could not save the item total. Check the job is still active.")));
            } catch (NumberFormatException | ArithmeticException error) {
                totalInput.setError("Enter an amount from RM0.00 to RM100,000.00.");
            }
        }));
        dialog.show();
    }

    private LinearLayout bottomNav(String active) {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER);
        nav.setPadding(0, dp(16), 0, dp(8));
        Button home = navButton("Customer", "home".equals(active));
        Button jobs = navButton("Driver", "jobs".equals(active));
        home.setContentDescription("Customer mode" + ("home".equals(active) ? ", selected" : ""));
        jobs.setContentDescription("Driver mode" + ("jobs".equals(active) ? ", selected" : ""));
        home.setOnClickListener(v -> showHome());
        jobs.setOnClickListener(v -> showJobs());
        nav.addView(home, new LinearLayout.LayoutParams(0, dp(50), 1));
        nav.addView(jobs, new LinearLayout.LayoutParams(0, dp(50), 1));
        return nav;
    }

    private Button navButton(String text, boolean selected) {
        Button button = secondary(text);
        GradientDrawable background = new GradientDrawable();
        background.setColor(selected ? ("Driver".equals(text) ? INK : PURPLE) : Color.TRANSPARENT);
        background.setCornerRadius(0);
        button.setBackground(background);
        button.setElevation(0);
        if (selected) {
            button.setTextColor(Color.WHITE);
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return button;
    }

    private LinearLayout baseScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(!isAccountReady() ? PAPER : driverMode ? DRIVER_PAPER : CUSTOMER_PAPER);
        root.setPadding(dp(20), dp(20), dp(20), dp(10));
        applyTopSystemInset(root, dp(20), dp(20), dp(20), dp(10));
        return root;
    }

    private void applyTopSystemInset(View view, int left, int baseTop, int right, int bottom) {
        view.setOnApplyWindowInsetsListener((target, insets) -> {
            int top = android.os.Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(android.view.WindowInsets.Type.statusBars()).top
                    : insets.getSystemWindowInsetTop();
            target.setPadding(left, baseTop + top, right, bottom);
            return insets;
        });
    }

    private void setContent(LinearLayout content, boolean scrollable) {
        setContent(content, scrollable, true);
    }

    private void setContent(LinearLayout content, boolean scrollable, boolean chatLauncher) {
        homeVisible = false;
        visibleProofJob = null;
        proofReturn = null;
        activeChatJob = null;
        getWindow().setStatusBarColor(!isAccountReady() ? PAPER : driverMode ? DRIVER_PAPER : CUSTOMER_PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        if (isAccountReady() && chatLauncher) {
            scroll.setClipToPadding(false);
            scroll.setPadding(0, 0, 0, dp(76));
            FrameLayout frame = new FrameLayout(this);
            frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
            Button chat = new Button(this);
            chat.setText("Chat");
            chat.setAllCaps(false);
            chat.setTextColor(Color.WHITE);
            chat.setTextSize(14);
            chat.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            chat.setContentDescription("Open messages");
            GradientDrawable background = new GradientDrawable();
            background.setColor(driverMode ? INK : PURPLE);
            background.setCornerRadius(dp(4));
            chat.setBackground(background);
            chat.setElevation(dp(6));
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(72), dp(52), Gravity.END | Gravity.BOTTOM);
            params.setMargins(0, 0, dp(16), dp(18));
            frame.addView(chat, params);
            chat.setOnClickListener(v -> showMessages());
            setContentView(frame);
        } else {
            setContentView(scroll);
        }
        screen = content;
    }

    private void addBrand(LinearLayout content) {
        TextView brand = heading("UiTM Sapu");
        brand.setTextSize(28);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        content.addView(brand);
        TextView strap = label("CAMPUS RIDES · PERSONAL SHOPPER");
        content.addView(strap);
    }

    private void addTopBar(LinearLayout content, String title, String subtitle) {
        addTopBar(content, title, subtitle, this::showHome, "Back to home");
    }

    private void addTopBar(LinearLayout content, String title, String subtitle, Runnable backAction) {
        addTopBar(content, title, subtitle, backAction, "Back to job");
    }

    private void addTopBar(LinearLayout content, String title, String subtitle, Runnable backAction, String backDescription) {
        TextView back = new TextView(this);
        back.setText("‹  Back");
        back.setTextColor(MUTED);
        back.setTextSize(16);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setMinHeight(dp(56)); back.setMinWidth(dp(112));
        back.setPadding(dp(10), dp(4), dp(12), dp(4));
        back.setContentDescription(backDescription);
        back.setOnClickListener(v -> backAction.run());
        content.addView(back);
        TextView h = heading(title);
        h.setTextSize(26);
        content.addView(h);
        TextView s = body(subtitle);
        s.setTextColor(MUTED);
        content.addView(s);
        addSpacer(content, 4);
    }

    private EditText input(String hint, int inputType) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setTextColor(INK);
        edit.setHintTextColor(MUTED);
        edit.setTextSize(16);
        edit.setSingleLine(true);
        edit.setInputType(inputType);
        edit.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setStroke(dp(1), LINE);
        bg.setCornerRadius(0);
        edit.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        params.setMargins(0, 0, 0, dp(10));
        edit.setLayoutParams(params);
        return edit;
    }

    private Spinner spinner(String[] values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values);
        spinner.setAdapter(adapter);
        spinner.setMinimumHeight(dp(54));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        params.setMargins(0, 0, 0, dp(10));
        spinner.setLayoutParams(params);
        return spinner;
    }

    private Button primary(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(INK);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinHeight(dp(50));
        button.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(GOLD);
        bg.setCornerRadius(0);
        button.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        params.setMargins(0, 0, 0, dp(10));
        button.setLayoutParams(params);
        return button;
    }

    private Button secondary(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(INK);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setMinHeight(dp(50));
        button.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setStroke(dp(1), LINE);
        bg.setCornerRadius(0);
        button.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        params.setMargins(0, 0, 0, dp(10));
        button.setLayoutParams(params);
        return button;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setStroke(dp(1), LINE);
        bg.setCornerRadius(0);
        card.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(12));
        card.setLayoutParams(params);
        return card;
    }

    private View emptyState(String title, String message) {
        LinearLayout wrapper = card();
        wrapper.setPadding(dp(16), dp(18), dp(16), dp(18));
        TextView h = heading(title);
        h.setTextSize(18);
        wrapper.addView(h);
        wrapper.addView(body(message));
        return wrapper;
    }

    private TextView heading(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(INK);
        view.setTextSize(25);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, 0, 0, dp(6));
        return view;
    }

    private TextView body(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(MUTED);
        view.setTextSize(15);
        view.setLineSpacing(0, 1.15f);
        view.setPadding(0, 0, 0, dp(8));
        return view;
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(PURPLE);
        view.setTextSize(12);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setLetterSpacing(0.08f);
        view.setPadding(0, 0, 0, dp(6));
        return view;
    }

    private void addSpacer(LinearLayout parent, int heightDp) {
        View spacer = new View(this);
        parent.addView(spacer, new LinearLayout.LayoutParams(1, dp(heightDp)));
    }

    private String firstName(String name) {
        int space = name.indexOf(' ');
        return space > 0 ? name.substring(0, space) : name;
    }

    private String money(int cents) {
        return String.format(Locale.US, "RM %.2f", cents / 100.0);
    }

    private int parseMoney(String value) {
        try {
            return (int) Math.round(Double.parseDouble(value.trim()) * 100.0);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}

