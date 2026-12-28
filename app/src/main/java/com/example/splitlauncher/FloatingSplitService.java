package com.example.splitlauncher;

import android.app.ActivityOptions;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class FloatingSplitService extends Service {
    public static boolean isRunning = false;

    private WindowManager windowManager;
    private WindowManager.LayoutParams bubbleParams;
    private View bubbleView;
    private View pickerView;
    private View appPopupView;
    private View floatingAppWindow;
    private WindowManager.LayoutParams floatingAppParams;
    private TextView a11yStatusView;
    private boolean pickerVisible = false;

    private AppEntry selectedTopApp = new AppEntry("None", "");

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ContentObserver a11yObserver;

    private final Runnable a11yPollRunnable = new Runnable() {
        @Override
        public void run() {
            updateAccessibilityStatusUi();
            if (pickerVisible) {
                mainHandler.postDelayed(this, 1500);
            }
        }
    };

    private static class AppEntry {
        final String label;
        final String packageName;

        AppEntry(String label, String packageName) {
            this.label = label;
            this.packageName = packageName;
        }

        boolean isNone() {
            return packageName == null || packageName.isEmpty();
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final List<AppEntry> allApps = new ArrayList<>();
    private final List<AppEntry> filteredApps = new ArrayList<>();
    private ArrayAdapter<AppEntry> popupAdapter;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        isRunning = true;
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        loadLaunchableApps();
        registerAccessibilityWatcher();
        createFloatingBubble();
    }

    private void loadLaunchableApps() {
        allApps.clear();
        allApps.add(new AppEntry("None", ""));

        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN, null);
        query.addCategory(Intent.CATEGORY_LAUNCHER);

        List<ResolveInfo> list = pm.queryIntentActivities(query, 0);
        List<AppEntry> found = new ArrayList<>();
        for (ResolveInfo info : list) {
            String pkg = info.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            String label = info.loadLabel(pm).toString();
            found.add(new AppEntry(label, pkg));
        }

        Collections.sort(found, Comparator.comparing(a -> a.label.toLowerCase()));
        allApps.addAll(found);

        filteredApps.clear();
        filteredApps.addAll(allApps);
    }

    private void registerAccessibilityWatcher() {
        a11yObserver = new ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                updateAccessibilityStatusUi();
            }
        };
        try {
            getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                a11yObserver
            );
        } catch (Exception ignored) {
        }
    }

    private boolean isAccessibilityEnabledInSettings() {
        String enabled = Settings.Secure.getString(
            getContentResolver(),
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        );
        if (TextUtils.isEmpty(enabled)) return false;

        ComponentName expected = new ComponentName(this, SplitAccessibilityService.class);
        String flat = expected.flattenToString();
        String shortFlat = expected.flattenToShortString();

        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabled);
        while (splitter.hasNext()) {
            String entry = splitter.next();
            if (entry.equalsIgnoreCase(flat) || entry.equalsIgnoreCase(shortFlat)) {
                return true;
            }
        }
        return false;
    }

    private boolean isAccessibilityReady() {
        return SplitAccessibilityService.instance != null || isAccessibilityEnabledInSettings();
    }

    private void updateAccessibilityStatusUi() {
        if (a11yStatusView == null) return;
        boolean connected = SplitAccessibilityService.instance != null;
        boolean enabled = isAccessibilityEnabledInSettings();

        if (connected) {
            a11yStatusView.setText("Accessibility: ON (Connected)");
            a11yStatusView.setTextColor(Color.parseColor("#66BB6A"));
        } else if (enabled) {
            a11yStatusView.setText("Accessibility: ON (Rebinding...)");
            a11yStatusView.setTextColor(Color.parseColor("#FFEE58"));
        } else {
            a11yStatusView.setText("Accessibility: OFF");
            a11yStatusView.setTextColor(Color.parseColor("#EF5350"));
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void createFloatingBubble() {
        TextView bubble = new TextView(this);
        bubble.setText("2X");
        bubble.setTextColor(Color.WHITE);
        bubble.setTextSize(16f);
        bubble.setGravity(Gravity.CENTER);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#1E88E5"));
        bubble.setBackground(bg);

        int size = (int) (58 * getResources().getDisplayMetrics().density);
        bubbleParams = new WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = 40;
        bubbleParams.y = 300;

        bubble.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = bubbleParams.x;
                        initialY = bubbleParams.y;
                        startX = event.getRawX();
                        startY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - startX);
                        int dy = (int) (event.getRawY() - startY);
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                        bubbleParams.x = initialX + dx;
                        bubbleParams.y = initialY + dy;
                        safeUpdateBubble();
                        return true;
                    case MotionEvent.ACTION_UP:
                        clampBubbleToScreen(size);
                        safeUpdateBubble();
                        if (!moved) togglePicker();
                        return true;
                }
                return false;
            }
        });

        bubbleView = bubble;
        windowManager.addView(bubbleView, bubbleParams);
    }

    private void ensureBubbleVisible() {
        if (windowManager == null) return;
        int size = (int) (58 * getResources().getDisplayMetrics().density);
        clampBubbleToScreen(size);
        if (bubbleView == null) {
            createFloatingBubble();
        } else {
            try {
                windowManager.removeView(bubbleView);
            } catch (Exception ignored) {
            }
            try {
                windowManager.addView(bubbleView, bubbleParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void clampBubbleToScreen(int size) {
        int maxX = Math.max(0, getResources().getDisplayMetrics().widthPixels - size);
        int maxY = Math.max(0, getResources().getDisplayMetrics().heightPixels - size);
        bubbleParams.x = Math.max(0, Math.min(bubbleParams.x, maxX));
        bubbleParams.y = Math.max(0, Math.min(bubbleParams.y, maxY));
    }

    private void safeUpdateBubble() {
        if (bubbleView != null && windowManager != null) {
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void togglePicker() {
        if (pickerVisible) {
            removePicker();
        } else {
            showPicker();
        }
    }

    private void showPicker() {
        if (pickerView != null) return;
        ensureBubbleVisible();

        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad, pad, pad, pad);

        GradientDrawable card = new GradientDrawable();
        card.setCornerRadius(24 * density);
        card.setColor(Color.parseColor("#E614171F"));
        panel.setBackground(card);

        TextView title = new TextView(this);
        title.setText("Pick Top App (None = Unset)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16f);
        panel.addView(title);

        a11yStatusView = new TextView(this);
        a11yStatusView.setTextSize(12f);
        a11yStatusView.setPadding(0, 6, 0, 8);
        panel.addView(a11yStatusView);
        updateAccessibilityStatusUi();

        panel.addView(label("Top App"));

        Button selectorBtn = new Button(this);
        selectorBtn.setText(selectedTopApp.label);
        selectorBtn.setAllCaps(false);
        selectorBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        selectorBtn.setBackgroundColor(Color.WHITE);
        selectorBtn.setTextColor(Color.BLACK);
        selectorBtn.setOnClickListener(v -> openAppPopup(selectorBtn));
        panel.addView(selectorBtn);

        Button step1Btn = new Button(this);
        step1Btn.setText("1. Launch Top + Recents");
        step1Btn.setOnClickListener(v -> {
            if (selectedTopApp == null || selectedTopApp.isNone()) {
                Toast.makeText(this, "None", Toast.LENGTH_SHORT).show();
                return;
            }

            if (!isAccessibilityReady()) {
                Toast.makeText(this, "Turn on SplitLauncher in Accessibility", Toast.LENGTH_LONG).show();
                openAccessibilitySettings();
                return;
            }

            SplitAccessibilityService svc = SplitAccessibilityService.instance;
            if (svc == null) {
                Toast.makeText(this, "Accessibility is ON; reconnecting...", Toast.LENGTH_SHORT).show();
                openAccessibilitySettings();
                return;
            }

            if (!svc.launchTopAndRecents(selectedTopApp.packageName)) {
                Toast.makeText(this, "Top app cannot be launched", Toast.LENGTH_SHORT).show();
            } else {
                removePicker();
            }
        });
        panel.addView(step1Btn);

        // NEW: Open chosen app in a draggable, resizable floating window
        Button floatingWinBtn = new Button(this);
        floatingWinBtn.setText("2. Floating Window (Drag & Resize)");
        floatingWinBtn.setAllCaps(false);
        floatingWinBtn.setOnClickListener(v -> {
            if (selectedTopApp == null || selectedTopApp.isNone()) {
                Toast.makeText(this, "Pick an app first", Toast.LENGTH_SHORT).show();
                return;
            }
            removePicker();
            openFloatingAppWindow(selectedTopApp);
        });
        panel.addView(floatingWinBtn);

        Button closeAllBtn = new Button(this);
        closeAllBtn.setText("Exit Split / Home");
        closeAllBtn.setOnClickListener(v -> exitSplitToHomeKeepBubble());
        panel.addView(closeAllBtn);

        int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.85f);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.CENTER;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

        pickerView = panel;
        windowManager.addView(pickerView, params);
        pickerVisible = true;

        mainHandler.removeCallbacks(a11yPollRunnable);
        mainHandler.postDelayed(a11yPollRunnable, 1500);
    }

    // NEW: Draggable & side-by-side resizable floating window
    private void openFloatingAppWindow(AppEntry app) {
        removeFloatingAppWindow();

        float density = getResources().getDisplayMetrics().density;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int initialW = (int) (screenW * 0.72f);
        int initialH = (int) (screenH * 0.42f);
        int minW = (int) (180 * density);
        int minH = (int) (140 * density);
        int edgeThickness = (int) (16 * density);

        FrameLayout root = new FrameLayout(this);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(14 * density);
        cardBg.setColor(Color.parseColor("#F0181C26"));
        cardBg.setStroke((int) (2 * density), Color.parseColor("#42A5F5"));
        content.setBackground(cardBg);

        // Header bar (drag here)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1E88E5"));
        int hPad = (int) (10 * density);
        header.setPadding(hPad, (int) (6 * density), hPad, (int) (6 * density));

        TextView headerTitle = new TextView(this);
        headerTitle.setText(app.label);
        headerTitle.setTextColor(Color.WHITE);
        headerTitle.setTextSize(14f);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        );
        header.addView(headerTitle, titleParams);

        TextView closeBtn = new TextView(this);
        closeBtn.setText(" X ");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(15f);
        closeBtn.setPadding(hPad, 0, 0, 0);
        closeBtn.setOnClickListener(v -> removeFloatingAppWindow());
        header.addView(closeBtn);

        content.addView(header, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ));

        // Body area
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER);
        body.setPadding(hPad, hPad, hPad, hPad);

        TextView info = new TextView(this);
        info.setText(app.packageName + "\nDrag top bar • Grab left/right/bottom edges to resize");
        info.setTextColor(Color.LTGRAY);
        info.setTextSize(12f);
        info.setGravity(Gravity.CENTER);
        body.addView(info);

        Button launchBtn = new Button(this);
        launchBtn.setText("Launch " + app.label);
        launchBtn.setAllCaps(false);
        launchBtn.setOnClickListener(v -> launchAppInBounds(app.packageName));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        );
        btnLp.topMargin = (int) (10 * density);
        body.addView(launchBtn, btnLp);

        content.addView(body, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ));

        root.addView(content, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Right resize edge
        View rightEdge = new View(this);
        rightEdge.setBackgroundColor(Color.TRANSPARENT);
        FrameLayout.LayoutParams rightLp = new FrameLayout.LayoutParams(
            edgeThickness, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END
        );
        root.addView(rightEdge, rightLp);

        // Left resize edge
        View leftEdge = new View(this);
        leftEdge.setBackgroundColor(Color.TRANSPARENT);
        FrameLayout.LayoutParams leftLp = new FrameLayout.LayoutParams(
            edgeThickness, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START
        );
        root.addView(leftEdge, leftLp);

        // Bottom resize edge
        View bottomEdge = new View(this);
        bottomEdge.setBackgroundColor(Color.TRANSPARENT);
        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, edgeThickness, Gravity.BOTTOM
        );
        root.addView(bottomEdge, bottomLp);

        // Visible bottom-right corner handle
        View cornerHandle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(Color.parseColor("#42A5F5"));
        handleBg.setCornerRadius(6 * density);
        cornerHandle.setBackground(handleBg);
        int cornerSize = (int) (22 * density);
        FrameLayout.LayoutParams cornerLp = new FrameLayout.LayoutParams(
            cornerSize, cornerSize, Gravity.BOTTOM | Gravity.END
        );
        root.addView(cornerHandle, cornerLp);

        floatingAppParams = new WindowManager.LayoutParams(
            initialW,
            initialH,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );
        floatingAppParams.gravity = Gravity.TOP | Gravity.START;
        floatingAppParams.x = (screenW - initialW) / 2;
        floatingAppParams.y = (screenH - initialH) / 3;

        // Drag via header
        header.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = floatingAppParams.x;
                        startY = floatingAppParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        floatingAppParams.x = Math.max(0, startX + (int) (event.getRawX() - touchX));
                        floatingAppParams.y = Math.max(0, startY + (int) (event.getRawY() - touchY));
                        safeUpdateFloatingApp();
                        return true;
                }
                return false;
            }
        });

        // Resize right side
        rightEdge.setOnTouchListener(new View.OnTouchListener() {
            private int startW;
            private float touchX;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startW = floatingAppParams.width;
                        touchX = event.getRawX();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newW = startW + (int) (event.getRawX() - touchX);
                        floatingAppParams.width = Math.max(minW, Math.min(screenW, newW));
                        safeUpdateFloatingApp();
                        return true;
                }
                return false;
            }
        });

        // Resize left side
        leftEdge.setOnTouchListener(new View.OnTouchListener() {
            private int startW, startX;
            private float touchX;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startW = floatingAppParams.width;
                        startX = floatingAppParams.x;
                        touchX = event.getRawX();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - touchX);
                        int newW = Math.max(minW, Math.min(screenW, startW - dx));
                        int actualDx = startW - newW;
                        floatingAppParams.width = newW;
                        floatingAppParams.x = Math.max(0, startX + actualDx);
                        safeUpdateFloatingApp();
                        return true;
                }
                return false;
            }
        });

        // Resize bottom edge
        bottomEdge.setOnTouchListener(new View.OnTouchListener() {
            private int startH;
            private float touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startH = floatingAppParams.height;
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newH = startH + (int) (event.getRawY() - touchY);
                        floatingAppParams.height = Math.max(minH, Math.min(screenH, newH));
                        safeUpdateFloatingApp();
                        return true;
                }
                return false;
            }
        });

        // Resize both width & height from corner handle
        cornerHandle.setOnTouchListener(new View.OnTouchListener() {
            private int startW, startH;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startW = floatingAppParams.width;
                        startH = floatingAppParams.height;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newW = startW + (int) (event.getRawX() - touchX);
                        int newH = startH + (int) (event.getRawY() - touchY);
                        floatingAppParams.width = Math.max(minW, Math.min(screenW, newW));
                        floatingAppParams.height = Math.max(minH, Math.min(screenH, newH));
                        safeUpdateFloatingApp();
                        return true;
                }
                return false;
            }
        });

        floatingAppWindow = root;
        windowManager.addView(floatingAppWindow, floatingAppParams);
    }

    private void launchAppInBounds(String packageName) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) {
            Toast.makeText(this, "Cannot launch app", Toast.LENGTH_SHORT).show();
            return;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && floatingAppParams != null) {
                ActivityOptions options = ActivityOptions.makeBasic();
                Rect bounds = new Rect(
                    floatingAppParams.x,
                    floatingAppParams.y,
                    floatingAppParams.x + floatingAppParams.width,
                    floatingAppParams.y + floatingAppParams.height
                );
                options.setLaunchBounds(bounds);
                startActivity(intent, options.toBundle());
            } else {
                startActivity(intent);
            }
        } catch (Exception e) {
            startActivity(intent);
        }
    }

    private void safeUpdateFloatingApp() {
        if (floatingAppWindow != null && floatingAppParams != null && windowManager != null) {
            try {
                windowManager.updateViewLayout(floatingAppWindow, floatingAppParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void removeFloatingAppWindow() {
        if (floatingAppWindow != null && windowManager != null) {
            try {
                windowManager.removeView(floatingAppWindow);
            } catch (Exception ignored) {
            }
            floatingAppWindow = null;
            floatingAppParams = null;
        }
    }

    private void openAppPopup(Button selectorBtn) {
        if (appPopupView != null) {
            removeAppPopup();
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (12 * density);

        LinearLayout popup = new LinearLayout(this);
        popup.setOrientation(LinearLayout.VERTICAL);
        popup.setPadding(pad, pad, pad, pad);
        popup.setBackgroundColor(Color.WHITE);

        EditText searchBox = new EditText(this);
        searchBox.setHint("Search apps...");
        searchBox.setTextColor(Color.BLACK);
        searchBox.setHintTextColor(Color.DKGRAY);
        searchBox.setSingleLine(true);
        popup.addView(searchBox);

        ListView listView = new ListView(this);
        filteredApps.clear();
        filteredApps.addAll(allApps);
        popupAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, filteredApps);
        listView.setAdapter(popupAdapter);

        int listHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.45f);
        popup.addView(listView, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            listHeight
        ));

        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterApps(s == null ? "" : s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry chosen = filteredApps.get(position);
            selectedTopApp = chosen;
            selectorBtn.setText(chosen.label);
            removeAppPopup();
        });

        int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.80f);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.CENTER;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

        appPopupView = popup;
        windowManager.addView(appPopupView, params);
    }

    private void filterApps(String query) {
        String q = query.trim().toLowerCase();
        filteredApps.clear();
        filteredApps.add(new AppEntry("None", ""));

        for (AppEntry entry : allApps) {
            if (entry.isNone()) continue;
            if (q.isEmpty()
                || entry.label.toLowerCase().contains(q)
                || entry.packageName.toLowerCase().contains(q)) {
                filteredApps.add(entry);
            }
        }

        if (popupAdapter != null) {
            popupAdapter.notifyDataSetChanged();
        }
    }

    private void exitSplitToHomeKeepBubble() {
        removePicker();
        removeFloatingAppWindow();
        SplitAccessibilityService svc = SplitAccessibilityService.instance;
        if (svc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
            } catch (Exception ignored) {
            }
        }

        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(home);
        } catch (Exception ignored) {
        }

        mainHandler.postDelayed(this::ensureBubbleVisible, 400);
    }

    private void openAccessibilitySettings() {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.LTGRAY);
        tv.setPadding(0, 16, 0, 4);
        return tv;
    }

    private void removeAppPopup() {
        if (appPopupView != null && windowManager != null) {
            try {
                windowManager.removeView(appPopupView);
            } catch (Exception ignored) {
            }
            appPopupView = null;
            popupAdapter = null;
        }
    }

    private void removePicker() {
        mainHandler.removeCallbacks(a11yPollRunnable);
        removeAppPopup();
        if (pickerView != null && windowManager != null) {
            try {
                windowManager.removeView(pickerView);
            } catch (Exception ignored) {
            }
            pickerView = null;
        }
        a11yStatusView = null;
        pickerVisible = false;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        mainHandler.removeCallbacksAndMessages(null);
        if (a11yObserver != null) {
            try {
                getContentResolver().unregisterContentObserver(a11yObserver);
            } catch (Exception ignored) {
            }
            a11yObserver = null;
        }
        removePicker();
        removeFloatingAppWindow();
        if (bubbleView != null && windowManager != null) {
            try {
                windowManager.removeView(bubbleView);
            } catch (Exception ignored) {
            }
            bubbleView = null;
        }
    }
}
