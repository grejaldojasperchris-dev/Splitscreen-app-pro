package com.example.splitlauncher;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class FloatingSplitService extends Service {
    public static boolean isRunning = false;

    private WindowManager windowManager;
    private View bubbleView;
    private View pickerView;
    private boolean pickerVisible = false;
    private boolean launchingSequence = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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

    private final List<AppEntry> installedApps = new ArrayList<>();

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
        createFloatingBubble();
    }

    private void loadLaunchableApps() {
        installedApps.clear();
        installedApps.add(new AppEntry("None", ""));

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
        installedApps.addAll(found);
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
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 40;
        params.y = 300;

        bubble.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        startX = event.getRawX();
                        startY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - startX);
                        int dy = (int) (event.getRawY() - startY);
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                        params.x = initialX + dx;
                        params.y = initialY + dy;
                        windowManager.updateViewLayout(bubbleView, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) togglePicker();
                        return true;
                }
                return false;
            }
        });

        bubbleView = bubble;
        windowManager.addView(bubbleView, params);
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
        title.setText("Pick Apps (None = Unset)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16f);
        panel.addView(title);

        Spinner topSpinner = new Spinner(this);
        Spinner bottomSpinner = new Spinner(this);
        ArrayAdapter<AppEntry> adapter = new ArrayAdapter<>(
            this, android.R.layout.simple_spinner_dropdown_item, installedApps
        );
        topSpinner.setAdapter(adapter);
        bottomSpinner.setAdapter(adapter);

        topSpinner.setSelection(0);
        bottomSpinner.setSelection(0);

        panel.addView(label("Top App"));
        panel.addView(topSpinner);
        panel.addView(label("Bottom App"));
        panel.addView(bottomSpinner);

        Button step1Btn = new Button(this);
        step1Btn.setText("1. Launch Top + Recents");
        step1Btn.setOnClickListener(v -> {
            AppEntry top = (AppEntry) topSpinner.getSelectedItem();
            if (top == null || top.isNone()) {
                Toast.makeText(this, "Top App is None", Toast.LENGTH_SHORT).show();
                return;
            }

            SplitAccessibilityService svc = requireService();
            if (svc == null) return;

            if (!svc.launchTopAndRecents(top.packageName)) {
                Toast.makeText(this, "Top app cannot be launched", Toast.LENGTH_SHORT).show();
            } else {
                removePicker();
            }
        });
        panel.addView(step1Btn);

        Button step2Btn = new Button(this);
        step2Btn.setText("2. Launch Bottom Adjacent");
        step2Btn.setOnClickListener(v -> {
            AppEntry bottom = (AppEntry) bottomSpinner.getSelectedItem();
            if (bottom == null || bottom.isNone()) {
                Toast.makeText(this, "Bottom App is None", Toast.LENGTH_SHORT).show();
                return;
            }

            SplitAccessibilityService svc = requireService();
            if (svc == null) return;

            if (!svc.launchBottomAdjacent(bottom.packageName)) {
                Toast.makeText(this, "Bottom app cannot be launched", Toast.LENGTH_SHORT).show();
            } else {
                removePicker();
            }
        });
        panel.addView(step2Btn);

        Button openBothBtn = new Button(this);
        openBothBtn.setText("Open Both (1 Top, 2 Bottom)");
        openBothBtn.setOnClickListener(v -> {
            if (launchingSequence) return;

            AppEntry top = (AppEntry) topSpinner.getSelectedItem();
            AppEntry bottom = (AppEntry) bottomSpinner.getSelectedItem();

            boolean hasTop = top != null && !top.isNone();
            boolean hasBottom = bottom != null && !bottom.isNone();

            if (!hasTop && !hasBottom) {
                Toast.makeText(this, "Both slots are None", Toast.LENGTH_SHORT).show();
                return;
            }

            SplitAccessibilityService svc = requireService();
            if (svc == null) return;

            launchingSequence = true;
            mainHandler.removeCallbacksAndMessages(null);
            removePicker();

            if (hasTop && !hasBottom) {
                svc.launchTopAndRecents(top.packageName);
                launchingSequence = false;
                return;
            }

            if (!hasTop) {
                svc.launchBottomAdjacent(bottom.packageName);
                launchingSequence = false;
                return;
            }

            svc.launchTopAndRecents(top.packageName);
            mainHandler.postDelayed(() -> {
                SplitAccessibilityService current = SplitAccessibilityService.instance;
                if (current != null) {
                    current.launchBottomAdjacent(bottom.packageName);
                }
                launchingSequence = false;
            }, 2200);
        });
        panel.addView(openBothBtn);

        Button closeAllBtn = new Button(this);
        closeAllBtn.setText("Close Everything");
        closeAllBtn.setOnClickListener(v -> stopSelf());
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

        pickerView = panel;
        windowManager.addView(pickerView, params);
        pickerVisible = true;
    }

    private SplitAccessibilityService requireService() {
        SplitAccessibilityService svc = SplitAccessibilityService.instance;
        if (svc == null) {
            Toast.makeText(this, "Turn on SplitLauncher in Accessibility", Toast.LENGTH_LONG).show();
            openAccessibilitySettings();
        }
        return svc;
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

    private void removePicker() {
        if (pickerView != null) {
            windowManager.removeView(pickerView);
            pickerView = null;
        }
        pickerVisible = false;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        launchingSequence = false;
        mainHandler.removeCallbacksAndMessages(null);
        removePicker();
        if (bubbleView != null) {
            windowManager.removeView(bubbleView);
            bubbleView = null;
        }
    }
}
