package com.example.splitlauncher;

import android.app.ActivityManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class FloatingSplitService extends Service {

    private static final String PREFS_NAME = "split_launcher_prefs";
    private static final String KEY_TOP_PKG = "top_pkg";
    private static final long REBIND_CHECK_MS = 1200L;

    private WindowManager windowManager;
    private View bubbleView;
    private View pickerView;
    private WindowManager.LayoutParams bubbleParams;
    private WindowManager.LayoutParams pickerParams;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<String> allPackages = new ArrayList<>();
    private final List<String> filteredPackages = new ArrayList<>();
    private ArrayAdapter<String> spinnerAdapter;

    private boolean isAccessibilityConnected = false;
    private boolean isRebinding = false;
    private long lastToggleAttemptMs = 0L;

    private final Runnable rebindWatcher = new Runnable() {
        @Override
        public void run() {
            boolean enabledInSettings = isAccessibilityEnabledInSettings();
            if (!enabledInSettings) {
                isAccessibilityConnected = false;
                isRebinding = false;
            } else if (!isAccessibilityConnected) {
                long elapsed = System.currentTimeMillis() - lastToggleAttemptMs;
                isRebinding = elapsed < 15000L;
            } else {
                isRebinding = false;
            }
            updateAccessibilityStatusText();
            mainHandler.postDelayed(this, REBIND_CHECK_MS);
        }
    };

    private TextView statusText;
    private Spinner appSpinner;
    private SharedPreferences prefs;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        loadInstalledPackages();
        createBubbleOverlay();
        mainHandler.post(rebindWatcher);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if ("ACTION_A11Y_CONNECTED".equals(action)) {
                isAccessibilityConnected = true;
                isRebinding = false;
                updateAccessibilityStatusText();
            } else if ("ACTION_A11Y_DISCONNECTED".equals(action)) {
                isAccessibilityConnected = false;
                isRebinding = isAccessibilityEnabledInSettings();
                updateAccessibilityStatusText();
            }
        }
        return START_STICKY;
    }

    private void loadInstalledPackages() {
        allPackages.clear();
        allPackages.add("None");
        List<android.content.pm.ApplicationInfo> apps =
                getPackageManager().getInstalledApplications(0);
        for (android.content.pm.ApplicationInfo info : apps) {
            if (getPackageManager().getLaunchIntentForPackage(info.packageName) != null) {
                allPackages.add(info.packageName);
            }
        }
        filteredPackages.clear();
        filteredPackages.addAll(allPackages);
    }

    private boolean isAccessibilityEnabledInSettings() {
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        String pkg = getPackageName();
        return enabled.contains(pkg + "/") || enabled.contains(pkg);
    }

    private void updateAccessibilityStatusText() {
        if (statusText == null) return;
        if (isAccessibilityConnected) {
            statusText.setText("Accessibility: ON");
            statusText.setTextColor(Color.parseColor("#66BB6A"));
        } else if (isRebinding) {
            statusText.setText("Accessibility: ON (Rebinding...) — Tap to open Settings");
            statusText.setTextColor(Color.parseColor("#FFEE58"));
        } else {
            statusText.setText("Accessibility: OFF — Tap to open Settings");
            statusText.setTextColor(Color.parseColor("#EF5350"));
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void createBubbleOverlay() {
        TextView bubble = new TextView(this);
        bubble.setText("2X");
        bubble.setTextColor(Color.WHITE);
        bubble.setTextSize(15f);
        bubble.setGravity(Gravity.CENTER);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#1E88E5"));
        bubble.setBackground(bg);

        int sizePx = dp(64);
        bubbleParams = new WindowManager.LayoutParams(
                sizePx, sizePx, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = dp(8);
        bubbleParams.y = dp(180);

        bubble.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = bubbleParams.x;
                        initialY = bubbleParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - initialTouchX);
                        int dy = Math.round(event.getRawY() - initialTouchY);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                            moved = true;
                        }
                        bubbleParams.x = Math.max(0, initialX + dx);
                        bubbleParams.y = Math.max(0, initialY + dy);
                        windowManager.updateViewLayout(bubbleView, bubbleParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            togglePickerOverlay();
                        }
                        return true;
                }
                return false;
            }
        });

        bubbleView = bubble;
        windowManager.addView(bubbleView, bubbleParams);
    }

    private void togglePickerOverlay() {
        if (pickerView != null) {
            removePickerOverlay();
            return;
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(12));
        cardBg.setColor(Color.parseColor("#CC2B2B2B"));
        card.setBackground(cardBg);

        TextView title = new TextView(this);
        title.setText("Pick Top App (None = Unset)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17f);
        card.addView(title);

        statusText = new TextView(this);
        statusText.setTextSize(13f);
        statusText.setPadding(0, dp(6), 0, dp(10));
        statusText.setOnClickListener(v -> {
            lastToggleAttemptMs = System.currentTimeMillis();
            isRebinding = true;
            updateAccessibilityStatusText();
            openAccessibilitySettings();
        });
        updateAccessibilityStatusText();
        card.addView(statusText);

        EditText searchBox = new EditText(this);
        searchBox.setHint("Search app or package...");
        searchBox.setHintTextColor(Color.GRAY);
        searchBox.setTextColor(Color.BLACK);
        searchBox.setBackgroundColor(Color.WHITE);
        searchBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        searchBox.setSingleLine(true);
        card.addView(searchBox);

        appSpinner = new Spinner(this);
        appSpinner.setBackgroundColor(Color.WHITE);
        spinnerAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, filteredPackages);
        appSpinner.setAdapter(spinnerAdapter);

        String savedPkg = prefs.getString(KEY_TOP_PKG, "None");
        int savedIdx = filteredPackages.indexOf(savedPkg);
        if (savedIdx >= 0) appSpinner.setSelection(savedIdx);

        appSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefs.edit().putString(KEY_TOP_PKG, filteredPackages.get(pos)).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });

        LinearLayout.LayoutParams spinnerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spinnerLp.topMargin = dp(8);
        card.addView(appSpinner, spinnerLp);

        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase();
                filteredPackages.clear();
                for (String pkg : allPackages) {
                    if (pkg.equals("None") || q.isEmpty() || pkg.toLowerCase().contains(q)) {
                        filteredPackages.add(pkg);
                    }
                }
                spinnerAdapter.notifyDataSetChanged();
            }
        });

        Button launchBtn = new Button(this);
        launchBtn.setText("1. LAUNCH TOP + RECENTS");
        launchBtn.setOnClickListener(v -> launchSelectedTopApp());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(12);
        card.addView(launchBtn, btnLp);

        Button exitBtn = new Button(this);
        exitBtn.setText("EXIT SPLIT / HOME");
        exitBtn.setOnClickListener(v -> {
            removePickerOverlay();
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        });
        LinearLayout.LayoutParams exitLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        exitLp.topMargin = dp(8);
        card.addView(exitBtn, exitLp);

        Button clearDataBtn = new Button(this);
        clearDataBtn.setText("CLEAR APP DATA");
        clearDataBtn.setBackgroundColor(Color.parseColor("#C62828"));
        clearDataBtn.setTextColor(Color.WHITE);
        clearDataBtn.setOnClickListener(v -> clearLocalDataAndOpenAppInfo());
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clearLp.topMargin = dp(8);
        card.addView(clearDataBtn, clearLp);

        pickerParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        pickerParams.gravity = Gravity.CENTER;
        pickerParams.horizontalMargin = dp(16);

        pickerView = card;
        windowManager.addView(pickerView, pickerParams);
    }

    private void clearLocalDataAndOpenAppInfo() {
        // 1. Wipe SplitLauncher's own prefs & cache directories
        prefs.edit().clear().commit();
        deleteRecursive(getCacheDir());
        if (getExternalCacheDir() != null) {
            deleteRecursive(getExternalCacheDir());
        }
        isAccessibilityConnected = false;
        isRebinding = false;

        Toast.makeText(this, "Local data cleared — tap Storage > Clear data", Toast.LENGTH_LONG).show();
        removePickerOverlay();

        // 2. Open MIUI App info page so Clear data can be triggered immediately
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    private void deleteRecursive(File target) {
        if (target == null || !target.exists()) return;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        target.delete();
    }

    private void launchSelectedTopApp() {
        String selected = prefs.getString(KEY_TOP_PKG, "None");
        if ("None".equals(selected)) {
            Toast.makeText(this, "Pick a Top App first", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(selected);
        if (launch == null) {
            Toast.makeText(this, "Cannot launch " + selected, Toast.LENGTH_SHORT).show();
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
        startActivity(launch);
        removePickerOverlay();
    }

    private void openAccessibilitySettings() {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    private void removePickerOverlay() {
        if (pickerView != null) {
            try {
                windowManager.removeView(pickerView);
            } catch (Exception ignored) { }
            pickerView = null;
            statusText = null;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(rebindWatcher);
        removePickerOverlay();
        if (bubbleView != null) {
            try {
                windowManager.removeView(bubbleView);
            } catch (Exception ignored) { }
            bubbleView = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
