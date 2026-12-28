package com.example.splitlauncher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

public class SplitAccessibilityService extends AccessibilityService {
    public static SplitAccessibilityService instance = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private String pendingFloatingPkg = null;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        pendingFloatingPkg = null;
        if (instance == this) {
            instance = null;
        }
    }

    public boolean launchTopAndRecents(String topPkg) {
        if (topPkg == null || topPkg.isEmpty()) return false;

        PackageManager pm = getPackageManager();
        Intent topIntent = pm.getLaunchIntentForPackage(topPkg);
        if (topIntent == null) return false;

        topIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(topIntent);
        } catch (Exception e) {
            return false;
        }

        mainHandler.removeCallbacksAndMessages(null);
        mainHandler.postDelayed(() -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                boolean toggled = performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN);
                if (!toggled) {
                    performGlobalAction(GLOBAL_ACTION_RECENTS);
                }
            }
        }, 800);

        return true;
    }

    // NEW: Launch app -> open Recents -> auto-tap MIUI "Floating windows" button
    public boolean launchInFloatingWindow(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;

        PackageManager pm = getPackageManager();
        Intent intent = pm.getLaunchIntentForPackage(pkg);
        if (intent == null) return false;

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            return false;
        }

        pendingFloatingPkg = pkg;
        mainHandler.removeCallbacksAndMessages(null);

        // 1. Wait for app to come to front, then open Recents
        mainHandler.postDelayed(() -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                performGlobalAction(GLOBAL_ACTION_RECENTS);
            }
        }, 700);

        // 2. Try clicking MIUI's "Floating windows" button in Recents
        mainHandler.postDelayed(this::tryClickMiuiFloatingButton, 1300);
        mainHandler.postDelayed(this::tryClickMiuiFloatingButton, 1800);

        return true;
    }

    private void tryClickMiuiFloatingButton() {
        if (pendingFloatingPkg == null) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        // MIUI 12.5 Recents button text is usually "Floating windows"
        String[] labels = { "Floating windows", "Floating window" };
        for (String label : labels) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(label);
            if (nodes != null) {
                for (AccessibilityNodeInfo node : nodes) {
                    if (clickSelfOrParent(node)) {
                        pendingFloatingPkg = null;
                        return;
                    }
                }
            }
        }
    }

    private boolean clickSelfOrParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        int depth = 0;
        while (current != null && depth < 4) {
            if (current.isClickable()) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            current = current.getParent();
            depth++;
        }
        return false;
    }

    public boolean launchBottomAdjacent(String bottomPkg) {
        if (bottomPkg == null || bottomPkg.isEmpty()) return false;

        PackageManager pm = getPackageManager();
        Intent bottomIntent = pm.getLaunchIntentForPackage(bottomPkg);
        if (bottomIntent == null) return false;

        // MIUI 12.5 ignores LAUNCH_ADJACENT from background services and routes
        // the intent to the top/fullscreen stack; open Recents to pick the bottom pane.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return performGlobalAction(GLOBAL_ACTION_RECENTS);
        }
        return false;
    }

    public boolean launchSplitPair(String topPkg, String bottomPkg) {
        return launchTopAndRecents(topPkg);
    }
}
