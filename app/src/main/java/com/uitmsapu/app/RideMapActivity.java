package com.uitmsapu.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.location.LocationManager;
import android.location.LocationListener;
import android.content.pm.PackageManager;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.AdapterView;
import android.widget.Toast;

import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.MapView;
import com.google.android.gms.maps.model.BitmapDescriptorFactory;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.maps.model.LatLngBounds;
import com.google.android.gms.maps.model.Marker;
import com.google.android.gms.maps.model.MarkerOptions;
import com.google.android.gms.maps.model.Polyline;
import com.google.android.gms.maps.model.PolylineOptions;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class RideMapActivity extends Activity {
    private static final String MAP_BACKEND = "https://asia-southeast1-project-902f6557-8d22-4197-aa6.cloudfunctions.net/sapu-maps";
    private static final int INK = Color.rgb(19, 31, 67);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService addressWorker = Executors.newSingleThreadExecutor();
    private MapView map;
    private GoogleMap googleMap;
    private EditText pickupInput, destinationInput, passengersInput, fareInput;
    private LinearLayout shopperItemsContainer;
    private final List<ShopperItemInput> shopperItems = new ArrayList<>();
    private Spinner shopperVehicle;
    private double routeKm = -1, routeMinutes;
    private boolean routeHasTraffic;
    private long scheduledAtMillis;
    private final java.util.Calendar scheduledPickup = java.util.Calendar.getInstance();
    private boolean pickupDateSelected, pickupTimeSelected;
    private Button pickupDateButton, pickupTimeButton;
    private TextView status;
    private LatLng pickup, destination;
    private String pickupName, destinationName;
    private Marker pickupMarker, destinationMarker;
    private Polyline routeLine;
    private boolean selectingPickup = true, updatingText;
    private boolean shopper;
    private boolean shopperFeeEdited, applyingFeeSuggestion;
    private boolean pickupResolving, destinationResolving;
    private int revision, pickupSearchRevision, destinationSearchRevision;
    private static final int LOCATION_PERMISSION = 301;
    private final Handler locationHandler = new Handler(Looper.getMainLooper());
    private LocationManager locationManager;
    private CancellationSignal locationCancellation;
    private LocationListener legacyLocationListener;
    private boolean pendingLocationForPickup, locationRequestActive;
    private int locationRequestRevision, locationGeneration;
    private Button locationButton;
    private TextView mapHint;
    private final Handler suggestionHandler = new Handler(Looper.getMainLooper());
    private Runnable pickupSuggestion, destinationSuggestion;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        shopper = getIntent().getBooleanExtra("shopper", false);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(249, 248, 252));
        map = new MapView(this);
        map.onCreate(state);
        root.addView(map, new FrameLayout.LayoutParams(-1, -1));

        int collapsedSheetHeight = dp(200);
        int[] sheetHeightState = {collapsedSheetHeight};
        int[] bottomInsetState = {0};
        boolean[] sheetExpanded = {false};

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(8));
        sheet.setBackground(bottomSheetBackground());
        sheet.setElevation(dp(8));
        FrameLayout.LayoutParams sheetParams = new FrameLayout.LayoutParams(-1, collapsedSheetHeight, Gravity.BOTTOM);
        root.addView(sheet, sheetParams);

        FrameLayout handle = new FrameLayout(this);
        handle.setClickable(true);
        handle.setFocusable(true);
        handle.setMinimumHeight(dp(48));
        handle.setContentDescription("Drag up to show booking options");
        View handlePill = new View(this);
        GradientDrawable pillBackground = new GradientDrawable();
        pillBackground.setColor(Color.rgb(190, 194, 201));
        pillBackground.setCornerRadius(dp(4));
        handlePill.setBackground(pillBackground);
        FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(dp(42), dp(4), Gravity.CENTER);
        handle.addView(handlePill, pillParams);
        sheet.addView(handle, new LinearLayout.LayoutParams(-1, dp(48)));

        LinearLayout topPanel = new LinearLayout(this);
        topPanel.setOrientation(LinearLayout.VERTICAL);
        topPanel.setPadding(dp(12), dp(6), dp(12), dp(10));
        topPanel.setBackground(mapControlPanelBackground());
        topPanel.setElevation(dp(6));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("<  Back", 16);
        back.setMinHeight(dp(52)); back.setMinWidth(dp(112)); back.setPadding(dp(10), dp(4), dp(12), dp(4));
        back.setGravity(Gravity.CENTER_VERTICAL); back.setContentDescription("Go back to booking options");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(112), dp(52)));
        TextView title = text(shopper ? "Personal shopper" : "Book a ride", 21);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        topPanel.addView(header);

        TextView help = text("Search or tap the map. Hold a pin, then drag to adjust.", 12);
        help.setPadding(dp(4), 0, dp(4), dp(6)); topPanel.addView(help);
        pickupInput = locationRow(topPanel, shopper ? "Shop" : "Pickup", true);
        destinationInput = locationRow(topPanel, shopper ? "Delivery" : "Destination", false);
        watchLocation(pickupInput, true);
        watchLocation(destinationInput, false);

        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        topParams.setMargins(dp(12), dp(8), dp(12), 0);
        root.addView(topPanel, topParams);

        mapHint = text("TAP MAP TO PIN", 10);
        mapHint.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mapHint.setTextColor(INK); mapHint.setPadding(dp(10), dp(7), dp(10), dp(7));
        mapHint.setBackground(rounded(Color.WHITE, Color.rgb(221, 227, 230)));
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM);
        hintParams.setMargins(dp(16), 0, 0, collapsedSheetHeight + dp(12)); root.addView(mapHint, hintParams);
        locationButton = button("My location", false);
        locationButton.setContentDescription("Show my current location on the map");
        locationButton.setOnClickListener(v -> requestLocation(false));
        FrameLayout.LayoutParams locationParams = new FrameLayout.LayoutParams(dp(116), dp(48), Gravity.END | Gravity.BOTTOM);
        locationParams.setMargins(0, 0, dp(16), collapsedSheetHeight + dp(12)); root.addView(locationButton, locationParams);

        status = text(shopper ? "Suggested driver fee: select both locations." : "Suggested fare: select both locations.", 14);
        status.setPadding(dp(12), dp(10), dp(12), dp(10));
        status.setBackground(rounded(Color.WHITE, Color.rgb(185, 193, 193)));
        status.setMinHeight(dp(54));
        addSpaced(sheet, status, 0);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVisibility(View.GONE);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(0, dp(2), 0, dp(10));
        fareInput = input(shopper ? "Your driver fee (RM)" : "Your fare offer (RM)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fareInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (shopper && !applyingFeeSuggestion) shopperFeeEdited = true;
            }
            public void afterTextChanged(Editable s) {}
        });
        addSpaced(form, fareInput, 0);
        Button useCurrent = button(shopper ? "Use my location for delivery" : "Use my location for pickup", false);
        useCurrent.setOnClickListener(v -> requestLocation(true));
        addSpaced(form, useCurrent, 2);

        form.addView(text("Pickup schedule (optional)", 13));
        form.addView(text("Choose both a date and time to book ahead. Otherwise, this is for now.", 12));
        pickupDateButton = button("Pickup date: Now", false);
        pickupDateButton.setContentDescription("Choose pickup date");
        pickupDateButton.setOnClickListener(v -> choosePickupDate());
        addSpaced(form, pickupDateButton, 4);
        pickupTimeButton = button("Pickup time: Now", false);
        pickupTimeButton.setContentDescription("Choose pickup time");
        pickupTimeButton.setOnClickListener(v -> choosePickupClock());
        addSpaced(form, pickupTimeButton, 4);
        Button now = button("Book for now", false);
        now.setOnClickListener(v -> setPickupNow());
        addSpaced(form, now, 8);
        if (shopper) {
            TextView transportLabel = text("Delivery vehicle", 13); form.addView(transportLabel);
            shopperVehicle = new Spinner(this);
            ArrayAdapter<String> vehicleAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[]{"Car", "Motorcycle"});
            vehicleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            shopperVehicle.setAdapter(vehicleAdapter);
            shopperVehicle.setContentDescription("Delivery vehicle type");
            form.addView(shopperVehicle, new LinearLayout.LayoutParams(-1, dp(50)));
            shopperVehicle.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                public void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id) { if (routeKm >= 0) renderFareSuggestion(); }
                public void onNothingSelected(AdapterView<?> parent) {}
            });
            form.addView(text("Motorcycle delivery has a lower suggested fee.", 12));
            TextView itemsLabel = text("Shopping list (add at least one item)", 13);
            itemsLabel.setPadding(0, dp(8), 0, dp(4));
            form.addView(itemsLabel);
            shopperItemsContainer = new LinearLayout(this);
            shopperItemsContainer.setOrientation(LinearLayout.VERTICAL);
            form.addView(shopperItemsContainer);
            shopperItems.clear();
            addShopperItemRow();
            Button addItem = button("+ Add another item", false);
            addItem.setOnClickListener(v -> addShopperItemRow());
            addSpaced(form, addItem, 8);
        } else {
            passengersInput = input("Passengers (1-4)", InputType.TYPE_CLASS_NUMBER);
            passengersInput.setText("1");
            addSpaced(form, passengersInput, 8);
        }
        if (shopper) {
            TextView note = text("Suggested fee fills in automatically. Adjust it if needed. Item costs stay separate.", 12);
            note.setPadding(0, dp(4), 0, dp(8));
            form.addView(note);
        }
        TextView payment = text("PAYMENT · WALLET ONLY\nFunds are held when the driver starts the trip and released when the job is completed.", 12);
        payment.setPadding(dp(12), dp(10), dp(12), dp(10));
        payment.setBackground(rounded(Color.rgb(245, 240, 249), Color.rgb(221, 227, 230)));
        form.addView(payment);
        scroll.addView(form);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        Button save = button(shopper ? "Post shopper job" : "Save ride request", true);
        save.setOnClickListener(v -> saveRide());
        addSpaced(sheet, save, 8);

        handle.setOnClickListener(v -> animateBookingSheet(root, sheet, topPanel, scroll, handle, mapHint,
                locationButton, collapsedSheetHeight, bottomInsetState[0], sheetHeightState, sheetExpanded, !sheetExpanded[0]));
        float[] dragStartY = {0};
        int[] dragStartHeight = {collapsedSheetHeight};
        boolean[] dragging = {false};
        handle.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    dragStartY[0] = event.getRawY();
                    dragStartHeight[0] = sheetHeightState[0];
                    dragging[0] = false;
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    int drag = Math.round(dragStartY[0] - event.getRawY());
                    if (Math.abs(drag) > dp(6)) dragging[0] = true;
                    if (dragging[0]) {
                        int maxHeight = maxBookingSheetHeight(root, topPanel, collapsedSheetHeight, bottomInsetState[0]);
                        int height = Math.max(collapsedSheetHeight, Math.min(maxHeight, dragStartHeight[0] + drag));
                        setBookingSheetHeight(root, sheet, topPanel, scroll, handle, mapHint, locationButton,
                                height, collapsedSheetHeight, bottomInsetState[0], sheetHeightState);
                    }
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    if (dragging[0]) {
                        int delta = Math.round(dragStartY[0] - event.getRawY());
                        int maxHeight = maxBookingSheetHeight(root, topPanel, collapsedSheetHeight, bottomInsetState[0]);
                        int midpoint = collapsedSheetHeight + (maxHeight - collapsedSheetHeight) / 2;
                        boolean expand = event.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL
                                ? sheetHeightState[0] >= midpoint
                                : Math.abs(delta) > dp(36) ? delta > 0 : sheetHeightState[0] >= midpoint;
                        animateBookingSheet(root, sheet, topPanel, scroll, handle, mapHint, locationButton,
                                collapsedSheetHeight, bottomInsetState[0], sheetHeightState, sheetExpanded, expand);
                    } else if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                        view.performClick();
                    }
                    dragging[0] = false;
                    return true;
                }
                default:
                    return true;
            }
        });

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = android.os.Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(android.view.WindowInsets.Type.statusBars()
                    | android.view.WindowInsets.Type.displayCutout()).top
                    : insets.getSystemWindowInsetTop();
            int bottom = android.os.Build.VERSION.SDK_INT >= 30
                    ? Math.max(insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom,
                            insets.isVisible(android.view.WindowInsets.Type.ime())
                                    ? insets.getInsets(android.view.WindowInsets.Type.ime()).bottom : 0)
                    : insets.getSystemWindowInsetBottom();
            bottomInsetState[0] = bottom;
            FrameLayout.LayoutParams updatedTop = (FrameLayout.LayoutParams) topPanel.getLayoutParams();
            updatedTop.topMargin = dp(8) + top;
            topPanel.setLayoutParams(updatedTop);
            FrameLayout.LayoutParams updatedSheet = (FrameLayout.LayoutParams) sheet.getLayoutParams();
            updatedSheet.bottomMargin = bottom;
            sheet.setLayoutParams(updatedSheet);
            FrameLayout.LayoutParams updatedHint = (FrameLayout.LayoutParams) mapHint.getLayoutParams();
            updatedHint.bottomMargin = sheetHeightState[0] + dp(12) + bottom;
            mapHint.setLayoutParams(updatedHint);
            FrameLayout.LayoutParams updatedLocation = (FrameLayout.LayoutParams) locationButton.getLayoutParams();
            updatedLocation.bottomMargin = sheetHeightState[0] + dp(12) + bottom;
            locationButton.setLayoutParams(updatedLocation);
            root.post(() -> {
                boolean keepExpanded = sheetExpanded[0] || sheetHeightState[0] > collapsedSheetHeight;
                int targetHeight = keepExpanded
                        ? maxBookingSheetHeight(root, topPanel, collapsedSheetHeight, bottomInsetState[0]) : collapsedSheetHeight;
                sheetExpanded[0] = keepExpanded;
                setBookingSheetHeight(root, sheet, topPanel, scroll, handle, mapHint, locationButton,
                        targetHeight, collapsedSheetHeight, bottomInsetState[0], sheetHeightState);
            });
            return insets;
        });

        map.getMapAsync(ready -> {
            googleMap = ready;
            root.post(() -> updateMapCameraPadding(root, topPanel, sheet));
            ready.setTrafficEnabled(true);
            ready.getUiSettings().setMyLocationButtonEnabled(false);
            ready.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(4.171, 101.198), 14));
            ready.setOnMapClickListener(p -> setPoint(selectingPickup, p, null, true));
            requestLocation(false);
            ready.setOnMarkerDragListener(new GoogleMap.OnMarkerDragListener() {
                public void onMarkerDragStart(Marker marker) {}
                public void onMarkerDrag(Marker marker) {}
                public void onMarkerDragEnd(Marker marker) {
                    if (marker.equals(pickupMarker)) setPoint(true, marker.getPosition(), null, false);
                    else if (marker.equals(destinationMarker)) setPoint(false, marker.getPosition(), null, false);
                }
            });
        });
        setContentView(root);
        root.post(() -> updateMapCameraPadding(root, topPanel, sheet));
    }

    private void updateMapCameraPadding(android.view.View mapContainer, android.view.View topPanel, android.view.View bottomSheet) {
        if (googleMap == null || mapContainer.getHeight() <= 0 || bottomSheet.getHeight() <= 0) return;
        int coveredTop = bottomSheet.getTop() < topPanel.getBottom() ? bottomSheet.getTop() : topPanel.getBottom();
        int top = Math.max(dp(12), coveredTop + dp(12));
        int bottom = Math.max(dp(12), mapContainer.getHeight() - bottomSheet.getTop() + dp(12));
        googleMap.setPadding(dp(16), top, dp(16), bottom);
    }

    private int maxBookingSheetHeight(android.view.View mapContainer, android.view.View topPanel, int collapsedHeight, int bottomInset) {
        int topLimit = Math.max(dp(8), topPanel.getTop());
        int available = mapContainer.getHeight() - bottomInset - topLimit;
        return Math.max(collapsedHeight, available);
    }

    private void setBookingSheetHeight(FrameLayout root, android.view.View sheet, android.view.View topPanel,
            ScrollView scroll, android.view.View handle, android.view.View mapHint, Button locationButton,
            int height, int collapsedHeight, int bottomInset, int[] currentHeight) {
        int maxHeight = maxBookingSheetHeight(root, topPanel, collapsedHeight, bottomInset);
        int safeHeight = Math.max(collapsedHeight, Math.min(maxHeight, height));
        FrameLayout.LayoutParams sheetParams = (FrameLayout.LayoutParams) sheet.getLayoutParams();
        sheetParams.height = safeHeight;
        sheetParams.bottomMargin = bottomInset;
        sheet.setLayoutParams(sheetParams);
        if (safeHeight > collapsedHeight) sheet.bringToFront();
        else {
            topPanel.bringToFront();
            mapHint.bringToFront();
            locationButton.bringToFront();
        }
        boolean mapControlsVisible = maxHeight - safeHeight > dp(64);
        mapHint.setVisibility(mapControlsVisible ? View.VISIBLE : View.GONE);
        locationButton.setVisibility(mapControlsVisible ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams hintParams = (FrameLayout.LayoutParams) mapHint.getLayoutParams();
        hintParams.bottomMargin = safeHeight + dp(12) + bottomInset;
        mapHint.setLayoutParams(hintParams);
        FrameLayout.LayoutParams locationParams = (FrameLayout.LayoutParams) locationButton.getLayoutParams();
        locationParams.bottomMargin = safeHeight + dp(12) + bottomInset;
        locationButton.setLayoutParams(locationParams);
        scroll.setVisibility(safeHeight > collapsedHeight ? View.VISIBLE : View.GONE);
        handle.setContentDescription(safeHeight > collapsedHeight
                ? "Drag down to hide booking options" : "Drag up to show booking options");
        currentHeight[0] = safeHeight;
        root.postOnAnimation(() -> updateMapCameraPadding(root, topPanel, sheet));
    }

    private void animateBookingSheet(FrameLayout root, android.view.View sheet, android.view.View topPanel,
            ScrollView scroll, android.view.View handle, android.view.View mapHint, Button locationButton,
            int collapsedHeight, int bottomInset, int[] currentHeight, boolean[] expanded, boolean expand) {
        int target = expand ? maxBookingSheetHeight(root, topPanel, collapsedHeight, bottomInset) : collapsedHeight;
        if (expand) scroll.setVisibility(View.VISIBLE);
        int start = Math.max(collapsedHeight, currentHeight[0]);
        android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofInt(start, target);
        animator.setDuration(220);
        animator.addUpdateListener(animation -> setBookingSheetHeight(root, sheet, topPanel, scroll, handle,
                mapHint, locationButton, (int) animation.getAnimatedValue(), collapsedHeight, bottomInset, currentHeight));
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                expanded[0] = expand;
                setBookingSheetHeight(root, sheet, topPanel, scroll, handle, mapHint, locationButton,
                        target, collapsedHeight, bottomInset, currentHeight);
            }
        });
        animator.start();
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocation(boolean useForPickup) {
        pendingLocationForPickup = useForPickup;
        if (!hasLocationPermission()) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_PERMISSION);
            return;
        }
        if (googleMap == null) return;
        try {
            googleMap.setMyLocationEnabled(true);
            mapHint.setText("BLUE DOT · YOU");
            locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
            boolean fine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            String provider = fine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
            if (!locationManager.isProviderEnabled(provider)) {
                Toast.makeText(this, "Turn on device location and try again.", Toast.LENGTH_LONG).show(); return;
            }
            cancelLocationRequest();
            final int token = locationRequestRevision;
            final int generation = ++locationGeneration;
            locationRequestActive = true;
            locationButton.setText("Locating..."); locationButton.setEnabled(false);
            Runnable timeout = () -> {
                if (!locationRequestActive || generation != locationGeneration) return;
                cancelLocationRequest();
                Toast.makeText(this, "Location unavailable. Try again or select a point on the map.", Toast.LENGTH_LONG).show();
            };
            locationHandler.postDelayed(timeout, 20000);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                locationCancellation = new CancellationSignal();
                locationManager.getCurrentLocation(provider, locationCancellation, getMainExecutor(), location -> {
                    locationHandler.removeCallbacks(timeout);
                    applyCurrentLocation(location, useForPickup, token, generation);
                });
            } else {
                legacyLocationListener = new LocationListener() {
                    @Override public void onLocationChanged(Location location) {
                        locationHandler.removeCallbacks(timeout);
                        applyCurrentLocation(location, useForPickup, token, generation);
                    }
                    @Override public void onStatusChanged(String p, int status, Bundle extras) {}
                    @Override public void onProviderEnabled(String p) {}
                    @Override public void onProviderDisabled(String p) {}
                };
                locationManager.requestSingleUpdate(provider, legacyLocationListener, Looper.getMainLooper());
            }
        } catch (SecurityException | IllegalArgumentException e) {
            cancelLocationRequest(); Toast.makeText(this, "Location permission is unavailable.", Toast.LENGTH_LONG).show();
        }
    }

    private void applyCurrentLocation(Location location, boolean useForPickup, int token, int generation) {
        if (!locationRequestActive || generation != locationGeneration || isFinishing() || isDestroyed()) return;
        cancelLocationRequest();
        if (location == null) { Toast.makeText(this, "Could not find your location. Try again.", Toast.LENGTH_LONG).show(); return; }
        LatLng point = new LatLng(location.getLatitude(), location.getLongitude());
        if (token != locationRequestRevision) return;
        if (useForPickup) setPoint(!shopper, point, null, true);
        else googleMap.animateCamera(CameraUpdateFactory.newLatLngZoom(point, 16));
    }

    private void cancelLocationRequest() {
        locationRequestActive = false;
        locationGeneration++;
        locationHandler.removeCallbacksAndMessages(null);
        if (locationCancellation != null) { locationCancellation.cancel(); locationCancellation = null; }
        if (locationManager != null && legacyLocationListener != null) {
            try { locationManager.removeUpdates(legacyLocationListener); } catch (SecurityException ignored) {}
            legacyLocationListener = null;
        }
        if (locationButton != null) { locationButton.setText("My location"); locationButton.setEnabled(true); }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != LOCATION_PERMISSION) return;
        if (hasLocationPermission()) requestLocation(pendingLocationForPickup);
        else { mapHint.setText("LOCATION OFF"); Toast.makeText(this, "Location permission denied. You can still search or pin manually.", Toast.LENGTH_LONG).show(); }
    }

    private EditText locationRow(LinearLayout form, String label, boolean isPickup) {
        LinearLayout row = new LinearLayout(this);
        AutoCompleteTextView field = new AutoCompleteTextView(this);
        field.setHint(label + " location"); field.setTextSize(14); field.setTextColor(INK);
        field.setHintTextColor(Color.rgb(86, 96, 105)); field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setPadding(dp(12), 0, dp(8), 0); field.setBackground(rounded(Color.WHITE, Color.rgb(185, 193, 193)));
        field.setThreshold(1); field.setSingleLine(true);
        field.setDropDownBackgroundDrawable(rounded(Color.WHITE, Color.rgb(185, 193, 193)));
        Drawable pin = getDrawable(R.drawable.ic_location_pin).mutate();
        pin.setTint(isPickup ? Color.rgb(145, 35, 210) : Color.rgb(220, 45, 48));
        pin.setBounds(0, 0, dp(20), dp(20));
        field.setCompoundDrawablesRelative(pin, null, null, null);
        field.setCompoundDrawablePadding(dp(8));
        field.setOnFocusChangeListener((v, focused) -> { if (focused) selectingPickup = isPickup; });
        row.addView(field, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button search = button("Search", false);
        search.setContentDescription("Search " + label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(80), dp(50));
        params.setMargins(dp(6), 0, 0, 0); row.addView(search, params);
        search.setOnClickListener(v -> searchLocation(isPickup));
        field.setOnEditorActionListener((v, action, event) -> { searchLocation(isPickup); return true; });
        addSpaced(form, row, 0);
        return field;
    }

    private void watchLocation(EditText field, boolean isPickup) {
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (updatingText) return;
                if (isPickup) {
                    pickupSearchRevision++;
                    pickupResolving = false;
                    pickup = null; pickupName = null;
                    if (pickupMarker != null) pickupMarker.remove();
                    pickupMarker = null;
                } else {
                    destinationSearchRevision++;
                    destinationResolving = false;
                    destination = null; destinationName = null;
                    if (destinationMarker != null) destinationMarker.remove();
                    destinationMarker = null;
                }
                invalidateRoute();
                status.setText("Search the edited location or tap the map.");
                scheduleSuggestions((AutoCompleteTextView) field, isPickup, s.toString());
            }
            public void afterTextChanged(Editable e) {}
        });
    }

    private void scheduleSuggestions(AutoCompleteTextView field, boolean isPickup, String text) {
        Runnable previous = isPickup ? pickupSuggestion : destinationSuggestion;
        if (previous != null) suggestionHandler.removeCallbacks(previous);
        String query = text.trim();
        if (query.length() < 3 || !field.hasFocus()) { field.dismissDropDown(); return; }
        final int revisionAtRequest = isPickup ? pickupSearchRevision : destinationSearchRevision;
        Runnable task = () -> worker.execute(() -> {
            ArrayList<String> labels = new ArrayList<>();
            ArrayList<LatLng> points = new ArrayList<>();
            try {
                JSONObject response = new JSONObject(request(MAP_BACKEND + "/api/map/search?q=" + URLEncoder.encode(query, "UTF-8"), "GET", null));
                JSONArray features = response.getJSONArray("features");
                for (int i = 0; i < features.length(); i++) {
                    JSONObject feature = features.getJSONObject(i);
                    JSONArray coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates");
                    labels.add(feature.getJSONObject("properties").optString("label", query));
                    points.add(new LatLng(coordinates.getDouble(1), coordinates.getDouble(0)));
                }
            } catch (Exception ignored) {}
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !field.hasFocus() || labels.isEmpty()
                        || revisionAtRequest != (isPickup ? pickupSearchRevision : destinationSearchRevision)) return;
                ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, labels);
                field.setAdapter(adapter);
                field.setOnItemClickListener((parent, view, position, id) -> {
                    String chosen = (String) parent.getItemAtPosition(position);
                    int index = labels.indexOf(chosen);
                    if (index < 0) return;
                    Runnable pending = isPickup ? pickupSuggestion : destinationSuggestion;
                    if (pending != null) suggestionHandler.removeCallbacks(pending);
                    setPoint(isPickup, points.get(index), chosen, true);
                    field.dismissDropDown();
                    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(), 0);
                });
                field.showDropDown();
            });
        });
        if (isPickup) pickupSuggestion = task; else destinationSuggestion = task;
        suggestionHandler.postDelayed(task, 900);
    }

    private void setPoint(boolean isPickup, LatLng point, String name, boolean moveCamera) {
        if (googleMap == null) return;
        locationRequestRevision++;
        boolean needsAddress = name == null;
        if (needsAddress) name = "Address lookup: " + coordinates(point);
        if (isPickup) pickupResolving = needsAddress; else destinationResolving = needsAddress;
        if (isPickup) {
            pickupSearchRevision++;
            pickup = point; pickupName = name;
            if (pickupMarker != null) pickupMarker.remove();
            pickupMarker = googleMap.addMarker(new MarkerOptions().position(point).title(shopper ? "Shop" : "Pickup")
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_VIOLET)).draggable(true));
        } else {
            destinationSearchRevision++;
            destination = point; destinationName = name;
            if (destinationMarker != null) destinationMarker.remove();
            destinationMarker = googleMap.addMarker(new MarkerOptions().position(point).title(shopper ? "Delivery" : "Destination")
                    .draggable(true));
        }
        updatingText = true;
        EditText target = isPickup ? pickupInput : destinationInput;
        target.setText(name); target.setSelection(0);
        updatingText = false;
        selectingPickup = !isPickup;
        if (pickup != null && destination != null) {
            LatLngBounds.Builder bounds = LatLngBounds.builder().include(pickup).include(destination);
            googleMap.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), dp(40)));
        } else if (moveCamera) googleMap.animateCamera(CameraUpdateFactory.newLatLngZoom(point, 15));
        invalidateRoute();
        if (pickup != null && destination != null) requestRoute();
        else if (shopper) status.setText(isPickup ? "Shop pinned. Search or tap for delivery." : "Delivery pinned. Search or tap for shop.");
        else status.setText(isPickup ? "Pickup pinned. Search or tap for destination." : "Destination pinned. Search or tap for pickup.");
        if (needsAddress) resolveAddress(isPickup, point, isPickup ? pickupSearchRevision : destinationSearchRevision);
    }

    private void resolveAddress(boolean isPickup, LatLng point, int token) {
        addressWorker.execute(() -> {
            String address = null;
            if (Geocoder.isPresent()) {
                try {
                    List<Address> results = new Geocoder(this, Locale.getDefault())
                            .getFromLocation(point.latitude, point.longitude, 1);
                    if (results != null && !results.isEmpty()) {
                        Address result = results.get(0);
                        address = result.getAddressLine(0);
                        if (address == null || address.trim().isEmpty()) address = result.getThoroughfare();
                    }
                } catch (Exception ignored) {}
            }
            final String label = address == null || address.trim().isEmpty()
                    ? "Address unavailable: " + coordinates(point) : address;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()
                        || token != (isPickup ? pickupSearchRevision : destinationSearchRevision)) return;
                if (isPickup) pickupResolving = false; else destinationResolving = false;
                if (isPickup) pickupName = label; else destinationName = label;
                EditText target = isPickup ? pickupInput : destinationInput;
                updatingText = true;
                target.setText(label);
                target.setSelection(0);
                updatingText = false;
            });
        });
    }

    private void invalidateRoute() {
        revision++;
        routeKm = -1;
        if (routeLine != null) { routeLine.remove(); routeLine = null; }
        if (!shopper && fareInput != null) fareInput.setText("");
    }

    private void searchLocation(boolean isPickup) {
        EditText field = isPickup ? pickupInput : destinationInput;
        String query = field.getText().toString().trim();
        if (query.isEmpty()) { field.setError("Enter a place to search"); return; }
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(), 0);
        selectingPickup = isPickup;
        final int token = isPickup ? ++pickupSearchRevision : ++destinationSearchRevision;
        status.setText("Searching for " + (isPickup ? (shopper ? "shop" : "pickup") : (shopper ? "delivery" : "destination")) + "...");
        worker.execute(() -> {
            LatLng point = null;
            String name = query;
            try {
                JSONObject response = new JSONObject(request(MAP_BACKEND + "/api/map/search?q=" + URLEncoder.encode(query, "UTF-8"), "GET", null));
                JSONArray features = response.getJSONArray("features");
                if (features.length() > 0) {
                    JSONObject first = features.getJSONObject(0);
                    JSONArray c = first.getJSONObject("geometry").getJSONArray("coordinates");
                    point = new LatLng(c.getDouble(1), c.getDouble(0));
                    name = first.getJSONObject("properties").optString("label", query);
                }
            } catch (Exception ignored) {}
            if (point == null && Geocoder.isPresent()) {
                try {
                    List<Address> results = new Geocoder(this, Locale.getDefault()).getFromLocationName(query + ", Tapah, Perak, Malaysia", 1);
                    if (results != null && !results.isEmpty()) {
                        Address address = results.get(0);
                        point = new LatLng(address.getLatitude(), address.getLongitude());
                        name = address.getAddressLine(0) == null ? query : address.getAddressLine(0);
                    }
                } catch (Exception ignored) {}
            }
            final LatLng result = point;
            final String resultName = name;
            runOnUiThread(() -> {
                if (isFinishing() || token != (isPickup ? pickupSearchRevision : destinationSearchRevision)) return;
                if (result == null) status.setText("Search unavailable or no place found. Tap the map to place a pin.");
                else setPoint(isPickup, result, resultName, true);
            });
        });
    }

    private void requestRoute() {
        final int current = revision;
        final LatLng start = pickup, end = destination;
        status.setText(shopper ? "Calculating suggested driver fee..." : "Calculating suggested fare...");
        worker.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("coordinates", new JSONArray()
                        .put(new JSONArray().put(start.longitude).put(start.latitude))
                        .put(new JSONArray().put(end.longitude).put(end.latitude)));
                JSONObject feature = new JSONObject(request(MAP_BACKEND + "/api/map/route", "POST", payload.toString()))
                        .getJSONArray("features").getJSONObject(0);
                JSONObject summary = feature.getJSONObject("properties").getJSONObject("summary");
                double km = summary.getDouble("distance") / 1000.0;
                double minutes = summary.getDouble("duration") / 60.0;
                JSONArray path = feature.getJSONObject("geometry").getJSONArray("coordinates");
                ArrayList<LatLng> points = new ArrayList<>();
                for (int i = 0; i < path.length(); i++) {
                    JSONArray c = path.getJSONArray(i); points.add(new LatLng(c.getDouble(1), c.getDouble(0)));
                }
                if (points.size() < 2) throw new IllegalStateException("Empty route");
                runOnUiThread(() -> showEstimate(current, km, minutes, points, true));
            } catch (Exception e) {
                float[] distance = new float[1];
                Location.distanceBetween(start.latitude, start.longitude, end.latitude, end.longitude, distance);
                double km = distance[0] / 1000.0;
                double minutes = km * 2.0;
                runOnUiThread(() -> showEstimate(current, km, minutes, null, false));
            }
        });
    }

    private void showEstimate(int current, double km, double minutes, ArrayList<LatLng> points, boolean roadRoute) {
        if (isFinishing() || current != revision) return;
        if (roadRoute && googleMap != null) {
            routeLine = googleMap.addPolyline(new PolylineOptions().addAll(points).color(Color.rgb(94, 32, 126)).width(dp(5)));
            LatLngBounds.Builder bounds = LatLngBounds.builder();
            for (LatLng point : points) bounds.include(point);
            googleMap.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), dp(28)));
        }
        routeKm = km; routeMinutes = minutes; routeHasTraffic = roadRoute;
        renderFareSuggestion();
    }

    private void renderFareSuggestion() {
        if (routeKm < 0) return;
        boolean motorcycle = shopper && shopperVehicle != null && shopperVehicle.getSelectedItemPosition() == 1;
        double fare = FarePolicy.suggestedFare(routeKm, routeMinutes, motorcycle);
        String details = routeHasTraffic
                ? String.format(Locale.US, "%.1f km by road · %.0f min", routeKm, routeMinutes)
                : String.format(Locale.US, "%.1f km estimated · %.0f min", routeKm, routeMinutes);
        String label = motorcycle ? "Suggested motorcycle fee" : shopper ? "Suggested car fee" : "Suggested fare";
        status.setText(String.format(Locale.US, "%s: RM %.2f\n%s", label, fare, details));
        if (!shopper || !shopperFeeEdited) {
            applyingFeeSuggestion = true;
            fareInput.setText(String.format(Locale.US, "%.2f", fare));
            applyingFeeSuggestion = false;
        }
    }

    private void choosePickupDate() {
        new android.app.DatePickerDialog(this, (dateView, year, month, day) -> {
            scheduledPickup.set(java.util.Calendar.YEAR, year);
            scheduledPickup.set(java.util.Calendar.MONTH, month);
            scheduledPickup.set(java.util.Calendar.DAY_OF_MONTH, day);
            pickupDateSelected = true;
            refreshPickupSchedule();
        }, scheduledPickup.get(java.util.Calendar.YEAR), scheduledPickup.get(java.util.Calendar.MONTH),
                scheduledPickup.get(java.util.Calendar.DAY_OF_MONTH)).show();
    }

    private void choosePickupClock() {
        new android.app.TimePickerDialog(this, (timeView, hour, minute) -> {
            scheduledPickup.set(java.util.Calendar.HOUR_OF_DAY, hour);
            scheduledPickup.set(java.util.Calendar.MINUTE, minute);
            pickupTimeSelected = true;
            refreshPickupSchedule();
        }, scheduledPickup.get(java.util.Calendar.HOUR_OF_DAY), scheduledPickup.get(java.util.Calendar.MINUTE), false).show();
    }

    private void refreshPickupSchedule() {
        String dateText = pickupDateSelected
                ? java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(scheduledPickup.getTime())
                : pickupTimeSelected ? "Select date" : "Now";
        String timeText = pickupTimeSelected
                ? new java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(scheduledPickup.getTime())
                : pickupDateSelected ? "Select time" : "Now";
        pickupDateButton.setText("Pickup date: " + dateText);
        pickupTimeButton.setText("Pickup time: " + timeText);

        if (!pickupDateSelected || !pickupTimeSelected) {
            scheduledAtMillis = 0;
            return;
        }
        scheduledPickup.set(java.util.Calendar.SECOND, 0);
        scheduledPickup.set(java.util.Calendar.MILLISECOND, 0);
        scheduledAtMillis = scheduledPickup.getTimeInMillis();
        if (scheduledAtMillis <= System.currentTimeMillis()) {
            scheduledAtMillis = 0;
            Toast.makeText(this, "Choose a future pickup date and time.", Toast.LENGTH_LONG).show();
        }
    }

    private void setPickupNow() {
        pickupDateSelected = false;
        pickupTimeSelected = false;
        scheduledAtMillis = 0;
        scheduledPickup.setTimeInMillis(System.currentTimeMillis());
        refreshPickupSchedule();
    }

    private void saveRide() {
        if (pickup == null || destination == null) { Toast.makeText(this, "Select both locations on the map.", Toast.LENGTH_LONG).show(); return; }
        if (pickupResolving || destinationResolving) { Toast.makeText(this, "Finding the location address. Please wait.", Toast.LENGTH_LONG).show(); return; }
        if (pickupDateSelected != pickupTimeSelected) { Toast.makeText(this, "Choose both a pickup date and time, or book for now.", Toast.LENGTH_LONG).show(); return; }
        if (pickupDateSelected && scheduledAtMillis <= System.currentTimeMillis()) { Toast.makeText(this, "Choose a future pickup date and time, or book for now.", Toast.LENGTH_LONG).show(); return; }
        try {
            int count;
            String item = "";
            ArrayList<String> shopperItemNames = new ArrayList<>();
            ArrayList<Integer> shopperItemQuantities = new ArrayList<>();
            if (shopper) {
                if (shopperItems.isEmpty() || shopperItems.size() > 15) throw new NumberFormatException();
                StringBuilder summary = new StringBuilder();
                int totalQuantity = 0;
                for (ShopperItemInput row : shopperItems) {
                    String name = row.name.getText().toString().trim();
                    int quantity = Integer.parseInt(row.quantity.getText().toString().trim());
                    if (name.isEmpty() || name.length() > 100 || quantity < 1 || quantity > 1000) throw new NumberFormatException();
                    totalQuantity += quantity;
                    if (totalQuantity > 1000) throw new NumberFormatException();
                    shopperItemNames.add(name);
                    shopperItemQuantities.add(quantity);
                    if (summary.length() > 0) summary.append(", ");
                    summary.append(name).append(" × ").append(quantity);
                }
                count = totalQuantity;
                item = summary.toString();
            } else count = Integer.parseInt(passengersInput.getText().toString().trim());
            double offer = Double.parseDouble(fareInput.getText().toString().trim());
            if (count < 1 || (!shopper && count > 4) || !Double.isFinite(offer) || offer <= 0 || offer > 1000000) throw new NumberFormatException();
            Intent result = new Intent();
            result.putExtra("pickup", pickupName); result.putExtra("destination", destinationName);
            result.putExtra("pickupLatitude", pickup.latitude); result.putExtra("pickupLongitude", pickup.longitude);
            result.putExtra("destinationLatitude", destination.latitude); result.putExtra("destinationLongitude", destination.longitude);
            if (shopper) { result.putExtra("item", item); result.putExtra("quantity", count);
                result.putStringArrayListExtra("shopperItemNames", shopperItemNames);
                result.putIntegerArrayListExtra("shopperItemQuantities", shopperItemQuantities);
                result.putExtra("vehicleType", shopperVehicle.getSelectedItemPosition() == 1 ? "motorcycle" : "car"); }
            else result.putExtra("passengers", count);
            result.putExtra("scheduledAtMillis", scheduledAtMillis);
            result.putExtra("fareCents", (int) Math.round(offer * 100));
            setResult(RESULT_OK, result); finish();
        } catch (NumberFormatException e) { Toast.makeText(this, shopper ? "Add at least one item, enter its quantity and a valid driver fee. Total quantity must be 1-1000." : "Enter 1-4 passengers and a valid fare.", Toast.LENGTH_LONG).show(); }
    }

    private void addShopperItemRow() {
        if (shopperItemsContainer == null) return;
        if (shopperItems.size() >= 15) {
            Toast.makeText(this, "You can add up to 15 items.", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout rowLayout = new LinearLayout(this);
        rowLayout.setOrientation(LinearLayout.HORIZONTAL);
        rowLayout.setGravity(Gravity.CENTER_VERTICAL);
        EditText name = input("Item name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        EditText quantity = input("Qty", InputType.TYPE_CLASS_NUMBER);
        quantity.setText("1");
        Button remove = button("−", false);
        remove.setContentDescription("Remove item");
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, dp(50), 1);
        nameParams.setMargins(0, 0, dp(6), dp(7));
        rowLayout.addView(name, nameParams);
        LinearLayout.LayoutParams quantityParams = new LinearLayout.LayoutParams(dp(70), dp(50));
        quantityParams.setMargins(0, 0, dp(6), dp(7));
        rowLayout.addView(quantity, quantityParams);
        LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(dp(48), dp(50));
        removeParams.setMargins(0, 0, 0, dp(7));
        rowLayout.addView(remove, removeParams);
        ShopperItemInput entry = new ShopperItemInput(name, quantity, rowLayout, remove);
        shopperItems.add(entry);
        shopperItemsContainer.addView(rowLayout);
        remove.setOnClickListener(v -> {
            if (shopperItems.size() <= 1) return;
            shopperItems.remove(entry);
            shopperItemsContainer.removeView(rowLayout);
            refreshShopperRemoveButtons();
        });
        refreshShopperRemoveButtons();
    }

    private void refreshShopperRemoveButtons() {
        for (ShopperItemInput row : shopperItems) row.remove.setEnabled(shopperItems.size() > 1);
    }

    private static final class ShopperItemInput {
        final EditText name;
        final EditText quantity;
        final LinearLayout layout;
        final Button remove;
        ShopperItemInput(EditText name, EditText quantity, LinearLayout layout, Button remove) {
            this.name = name; this.quantity = quantity; this.layout = layout; this.remove = remove;
        }
    }

    private String request(String url, String method, String body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            com.google.firebase.auth.FirebaseUser account = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
            if (account == null) throw new IllegalStateException("Sign in required");
            String token = com.google.android.gms.tasks.Tasks.await(account.getIdToken(false), 10, java.util.concurrent.TimeUnit.SECONDS).getToken();
            if (token == null) throw new IllegalStateException("Authentication unavailable");
            connection.setRequestProperty("X-Firebase-Token", "Bearer " + token);
            connection.setConnectTimeout(10000); connection.setReadTimeout(20000); connection.setRequestMethod(method);
            if (body != null) {
                connection.setDoOutput(true); connection.setRequestProperty("Content-Type", "application/json");
                try (java.io.OutputStream out = connection.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            if (connection.getResponseCode() / 100 != 2) throw new IllegalStateException("Map service unavailable");
            try (InputStream in = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                return out.toString("UTF-8");
            }
        } finally { connection.disconnect(); }
    }
    private String coordinates(LatLng p) { return String.format(Locale.US, "%.5f, %.5f", p.latitude, p.longitude); }
    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }
    private TextView text(String value, int size) { TextView t = new TextView(this); t.setText(value); t.setTextColor(INK); t.setTextSize(size); return t; }
    private GradientDrawable rounded(int fill, int border) { GradientDrawable d = new GradientDrawable(); d.setColor(fill); d.setStroke(dp(1), border); d.setCornerRadius(0); return d; }
    private GradientDrawable mapControlPanelBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), Color.rgb(221, 227, 230));
        return background;
    }
    private GradientDrawable bottomSheetBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        int radius = dp(20);
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        background.setStroke(dp(1), Color.rgb(221, 227, 230));
        return background;
    }
    private EditText input(String hint, int type) {
        EditText e = new EditText(this); e.setHint(hint); e.setTextSize(14); e.setTextColor(INK);
        e.setHintTextColor(Color.rgb(86, 96, 105)); e.setInputType(type); e.setSingleLine(true);
        e.setPadding(dp(12), 0, dp(8), 0); e.setBackground(rounded(Color.WHITE, Color.rgb(185, 193, 193)));
        return e;
    }
    private Button button(String label, boolean primary) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextColor(INK); b.setTextSize(14);
        b.setMinHeight(dp(48)); b.setBackground(rounded(primary ? Color.rgb(255, 184, 28) : Color.WHITE, Color.rgb(185, 193, 193))); return b;
    }
    private void addSpaced(LinearLayout parent, android.view.View child, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, child instanceof LinearLayout ? dp(50) : -2);
        p.setMargins(0, dp(top), 0, dp(6)); if (child instanceof EditText || child instanceof Button) p.height = dp(50); parent.addView(child, p);
    }
    @Override protected void onResume() { super.onResume(); if (map != null) map.onResume(); }
    @Override protected void onPause() { if (map != null) map.onPause(); super.onPause(); }
    @Override protected void onDestroy() { suggestionHandler.removeCallbacksAndMessages(null); cancelLocationRequest(); worker.shutdownNow(); addressWorker.shutdownNow(); if (map != null) map.onDestroy(); super.onDestroy(); }
    @Override public void onLowMemory() { super.onLowMemory(); if (map != null) map.onLowMemory(); }
    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); if (map != null) map.onSaveInstanceState(out); }
}
