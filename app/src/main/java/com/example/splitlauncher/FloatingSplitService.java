package com.example.splitlauncher;

import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.ContentObserver;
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
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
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

    private static final String CHROME_PKG = "com.android.chrome";
    private static final String DEFAULT_URL = "https://www.google.com";

    private WindowManager windowManager;
    private WindowManager.LayoutParams bubbleParams;
    private View bubbleView;
    private View pickerView;
    private View appPopupView;

    private View chromeWindowView;
    private WindowManager.LayoutParams chromeWindowParams;
    private WebView chromeWebView;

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

        boolean isChrome() {
            if (CHROME_PKG.equals(packageName)) return true;
            return label != null && label.toLowerCase().contains("chrome");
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

        Button chromeWindowBtn = new Button(this);
        chromeWindowBtn.setText("2. Chrome Floating Window");
        chromeWindowBtn.setAllCaps(false);
        chromeWindowBtn.setOnClickListener(v -> {
            if (selectedTopApp == null || !selectedTopApp.isChrome()) {
                Toast.makeText(this, "Pick Chrome first", Toast.LENGTH_SHORT).show();
                return;
            }
            removePicker();
            openChromeFloatingWindow(DEFAULT_URL);
        });
        panel.addView(chromeWindowBtn);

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

    private void openChromeFloatingWindow(String initialUrl) {
        removeChromeFloatingWindow();

        float density = getResources().getDisplayMetrics().density;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int initialW = (int) (screenW * 0.85f);
        int initialH = (int) (screenH * 0.45f);
        int minW = (int) (200 * density);
        int minH = (int) (180 * density);
        int edgeThickness = (int) (14 * density);

        FrameLayout root = new FrameLayout(this);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(14 * density);
        cardBg.setColor(Color.parseColor("#14171F"));
        cardBg.setStroke((int) (2 * density), Color.parseColor("#42A5F5"));
        card.setBackground(cardBg);

        // Header bar (drag here)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1E88E5"));
        int hPad = (int) (8 * density);
        header.setPadding(hPad, (int) (5 * density), hPad, (int) (5 * density));

        TextView title = new TextView(this);
        title.setText("Chrome");
        title.setTextColor(Color.WHITE);
        title.setTextSize(13f);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView backBtn = new TextView(this);
        backBtn.setText(" < ");
        backBtn.setTextColor(Color.WHITE);
        backBtn.setTextSize(14f);
        backBtn.setOnClickListener(v -> {
            if (chromeWebView != null && chromeWebView.canGoBack()) chromeWebView.goBack();
        });
        header.addView(backBtn);

        TextView extBtn = new TextView(this);
        extBtn.setText(" App ");
        extBtn.setTextColor(Color.WHITE);
        extBtn.setTextSize(12f);
        extBtn.setOnClickListener(v -> openUrlInRealChrome(
            chromeWebView != null && chromeWebView.getUrl() != null ? chromeWebView.getUrl() : initialUrl
        ));
        header.addView(extBtn);

        TextView closeBtn = new TextView(this);
        closeBtn.setText(" X ");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(14f);
        closeBtn.setOnClickListener(v -> removeChromeFloatingWindow());
        header.addView(closeBtn);

        card.addView(header);

        // URL bar
        EditText urlInput = new EditText(this);
        urlInput.setText(initialUrl);
        urlInput.setSingleLine(true);
        urlInput.setTextSize(12f);
        urlInput.setTextColor(Color.WHITE);
        urlInput.setBackgroundColor(Color.parseColor("#222834"));
        urlInput.setPadding(hPad, (int) (4 * density), hPad, (int) (4 * density));
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                loadNormalizedUrl(urlInput.getText().toString());
                setChromeWindowFocusable(false);
                return true;
            }
            return false;
        });
        urlInput.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                setChromeWindowFocusable(true);
            }
            return false;
        });
        card.addView(urlInput);

        // WebView inside floating window
        chromeWebView = new WebView(this);
        WebSettings settings = chromeWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        chromeWebView.setWebChromeClient(new WebChromeClient());
        chromeWebView.setWebViewClient(new WebViewClient() {
            private boolean retriedCacheMiss = false;

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null) urlInput.setText(url);
            }

            @Override
            public void onReceivedError(
                WebView view,
                WebResourceRequest request,
                WebResourceError error
            ) {
                if (request != null && request.isForMainFrame() && !retriedCacheMiss) {
                    String desc = error != null ? String.valueOf(error.getDescription()) : "";
                    if (desc.contains("CACHE_MISS")) {
                        retriedCacheMiss = true;
                        view.postDelayed(() -> view.loadUrl(initialUrl), 400);
                    }
                }
            }
        });
        chromeWebView.loadUrl(initialUrl);

        card.addView(chromeWebView, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        root.addView(card, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Left, Right, Bottom resize handles
        View leftEdge = new View(this);
        root.addView(leftEdge, new FrameLayout.LayoutParams(
            edgeThickness, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START
        ));

        View rightEdge = new View(this);
        root.addView(rightEdge, new FrameLayout.LayoutParams(
            edgeThickness, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END
        ));

        View bottomEdge = new View(this);
        root.addView(bottomEdge, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, edgeThickness, Gravity.BOTTOM
        ));

        View cornerHandle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(Color.parseColor("#42A5F5"));
        handleBg.setCornerRadius(6 * density);
        cornerHandle.setBackground(handleBg);
        int cornerSize = (int) (22 * density);
        root.addView(cornerHandle, new FrameLayout.LayoutParams(
            cornerSize, cornerSize, Gravity.BOTTOM | Gravity.END
        ));

        chromeWindowParams = new WindowManager.LayoutParams(
            initialW,
            initialH,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        );
        chromeWindowParams.gravity = Gravity.TOP | Gravity.START;
        chromeWindowParams.x = (screenW - initialW) / 2;
        chromeWindowParams.y = (int) (screenH * 0.12f);

        // Drag header
        header.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = chromeWindowParams.x;
                        startY = chromeWindowParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        chromeWindowParams.x = Math.max(0, startX + (int) (event.getRawX() - touchX));
                        chromeWindowParams.y = Math.max(0, startY + (int) (event.getRawY() - touchY));
                        safeUpdateChromeWindow();
                        return true;
                }
                return false;
            }
        });

        // Resize left
        leftEdge.setOnTouchListener(new View.OnTouchListener() {
            private int startW, startX;
            private float touchX;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startW = chromeWindowParams.width;
                        startX = chromeWindowParams.x;
                        touchX = event.getRawX();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - touchX);
                        int newW = Math.max(minW, Math.min(screenW, startW - dx));
                        chromeWindowParams.width = newW;
                        chromeWindowParams.x = Math.max(0, startX + (startW - newW));
                        safeUpdateChromeWindow();
                        return true;
                }
                return false;
            }
        });

        // Resize right
        rightEdge.setOnTouchListener(new View.OnTouchListener() {
            private int startW;
            private float touchX;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startW = chromeWindowParams.width;
                        touchX = event.getRawX();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newW = startW + (int) (event.getRawX() - touchX);
                        chromeWindowParams.width = Math.max(minW, Math.min(screenW, newW));
                        safeUpdateChromeWindow();
                        return true;
                }
                return false;
            }
        });

        // Resize bottom
        bottomEdge.setOnTouchListener(new View.OnTouchListener() {
            private int startH;
            private float touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startH = chromeWindowParams.height;
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newH = startH + (int) (event.getRawY() - touchY);
                        chromeWindowParams.height = Math.max(minH, Math.min(screenH, newH));
                        safeUpdateChromeWindow();
                        return true;
                }
                return false;
            }
        });

        // Resize corner
        cornerHandle.setOnTouchListener(new View.OnTouchListener() {
            private int startW, startH;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startW = chromeWindowParams.width;
                        startH = chromeWindowParams.height;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int newW = startW + (int) (event.getRawX() - touchX);
                        int newH = startH + (int) (event.getRawY() - touchY);
                        chromeWindowParams.width = Math.max(minW, Math.min(screenW, newW));
                        chromeWindowParams.height = Math.max(minH, Math.min(screenH, newH));
                        safeUpdateChromeWindow();
                        return true;
                }
                return false;
            }
        });

        chromeWindowView = root;
        windowManager.addView(chromeWindowView, chromeWindowParams);
    }

    private void loadNormalizedUrl(String raw) {
        if (chromeWebView == null) return;
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return;
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "https://" + trimmed;
        }
        chromeWebView.loadUrl(trimmed);
    }

    private void setChromeWindowFocusable(boolean focusable) {
        if (chromeWindowParams == null) return;
        if (focusable) {
            chromeWindowParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        } else {
            chromeWindowParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        safeUpdateChromeWindow();
    }

    private void openUrlInRealChrome(String url) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.setPackage(CHROME_PKG);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Chrome not available", Toast.LENGTH_SHORT).show();
        }
    }

    private void safeUpdateChromeWindow() {
        if (chromeWindowView != null && chromeWindowParams != null && windowManager != null) {
            try {
                windowManager.updateViewLayout(chromeWindowView, chromeWindowParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void removeChromeFloatingWindow() {
        if (chromeWebView != null) {
            try {
                chromeWebView.stopLoading();
                chromeWebView.destroy();
            } catch (Exception ignored) {
            }
            chromeWebView = null;
        }
        if (chromeWindowView != null && windowManager != null) {
            try {
                windowManager.removeView(chromeWindowView);
            } catch (Exception ignored) {
            }
            chromeWindowView = null;
            chromeWindowParams = null;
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
        removeChromeFloatingWindow();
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
        removeChromeFloatingWindow();
        if (bubbleView != null && windowManager != null) {
            try {
                windowManager.removeView(bubbleView);
            } catch (Exception ignored) {
            }
            bubbleView = null;
        }
    }
}
