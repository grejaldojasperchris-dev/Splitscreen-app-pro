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
        instance = null;
    }

    public boolean launchTopAndRecents(String topPkg) {
        PackageManager pm = getPackageManager();
        Intent topIntent = pm.getLaunchIntentForPackage(topPkg);
        if (topIntent == null) return false;

        topIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(topIntent);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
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
        PackageManager pm = getPackageManager();
        Intent bottomIntent = pm.getLaunchIntentForPackage(bottomPkg);
        if (bottomIntent == null) return false;

        bottomIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK |
            Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT |
            Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        );
        startActivity(bottomIntent);
        return true;
    }

    public boolean launchSplitPair(String topPkg, String bottomPkg) {
        return launchTopAndRecents(topPkg);
    }
}
