package com.example.splitlauncher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;

public class SplitAccessibilityService extends AccessibilityService {
    public static SplitAccessibilityService instance = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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

    public boolean launchBottomAdjacent(String bottomPkg) {
        if (bottomPkg == null || bottomPkg.isEmpty()) return false;

        PackageManager pm = getPackageManager();
        Intent bottomIntent = pm.getLaunchIntentForPackage(bottomPkg);
        if (bottomIntent == null) return false;

        bottomIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
            Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT |
            Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        );
        try {
            startActivity(bottomIntent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean launchSplitPair(String topPkg, String bottomPkg) {
        return launchTopAndRecents(topPkg);
    }
}
