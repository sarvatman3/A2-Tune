package com.a2tune.booster;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

/**
 * Automates tapping "Storage & cache" -> "Clear cache" inside Android App Info
 * ONLY while an active >20 MB cleanup queue is triggered by the user in A2 Tune.
 */
public class CacheCleanerAccessibilityService extends AccessibilityService {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String handlingPkg = null;
    private boolean clickedStorageForCurrent = false;
    private boolean clickedClearForCurrent = false;
    private long lastActionAtMs = 0L;

    private final Runnable timeoutRunnable = this::advanceQueue;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        WatcherConfigStore.CacheCleanQueue queue = WatcherConfigStore.readCacheCleanQueue(this);
        if (!queue.isActive()) {
            resetLocalState();
            return;
        }
        String targetPkg = queue.currentPackage();
        if (targetPkg == null) {
            finishQueue();
            return;
        }

        if (!targetPkg.equals(handlingPkg)) {
            handlingPkg = targetPkg;
            clickedStorageForCurrent = false;
            clickedClearForCurrent = false;
            armPerAppTimeout();
        }

        long now = System.currentTimeMillis();
        if (now - lastActionAtMs < 240L) {
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }

        try {
            // 1. Check if we are already on Storage & cache screen showing "Clear cache"
            AccessibilityNodeInfo clearCacheBtn = findClearCacheNode(root);
            if (clearCacheBtn != null) {
                if (clickedClearForCurrent) {
                    return;
                }
                if (!clearCacheBtn.isEnabled()) {
                    // Cache is already 0 B
                    clickedClearForCurrent = true;
                    lastActionAtMs = now;
                    handler.postDelayed(this::advanceQueue, 260L);
                    return;
                }
                if (performClickWithAncestors(clearCacheBtn)) {
                    clickedClearForCurrent = true;
                    lastActionAtMs = now;
                    handler.postDelayed(this::advanceQueue, 420L);
                }
                return;
            }

            // 2. Otherwise look for "Storage & cache" / "Storage" on App Info screen
            if (!clickedStorageForCurrent) {
                AccessibilityNodeInfo storageNode = findStorageRowNode(root);
                if (storageNode != null && performClickWithAncestors(storageNode)) {
                    clickedStorageForCurrent = true;
                    lastActionAtMs = now;
                }
            }
        } finally {
            root.recycle();
        }
    }

    @Override
    public void onInterrupt() {
        resetLocalState();
    }

    @Override
    public void onDestroy() {
        resetLocalState();
        super.onDestroy();
    }

    private void armPerAppTimeout() {
        handler.removeCallbacks(timeoutRunnable);
        handler.postDelayed(timeoutRunnable, 8000L);
    }

    private void resetLocalState() {
        handler.removeCallbacks(timeoutRunnable);
        handlingPkg = null;
        clickedStorageForCurrent = false;
        clickedClearForCurrent = false;
    }

    private void advanceQueue() {
        handler.removeCallbacks(timeoutRunnable);
        WatcherConfigStore.CacheCleanQueue queue = WatcherConfigStore.readCacheCleanQueue(this);
        if (!queue.isActive()) {
            finishQueue();
            return;
        }
        int nextIndex = queue.currentIndex + 1;
        int clearedCount = queue.clearedCount + (clickedClearForCurrent ? 1 : 0);
        if (nextIndex >= queue.packages.size()) {
            finishQueue();
            return;
        }
        WatcherConfigStore.writeCacheCleanQueue(
                this,
                queue.packages,
                nextIndex,
                System.currentTimeMillis() + 60_000L,
                clearedCount
        );
        handlingPkg = queue.packages.get(nextIndex);
        clickedStorageForCurrent = false;
        clickedClearForCurrent = false;
        armPerAppTimeout();
        openAppInfoScreen(handlingPkg);
    }

    private void finishQueue() {
        resetLocalState();
        WatcherConfigStore.clearCacheCleanQueue(this);
        try {
            Intent back = new Intent(this, MainActivity.class);
            back.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(back);
        } catch (Exception ignored) {
        }
    }

    private void openAppInfoScreen(String pkg) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", pkg, null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_HISTORY);
            startActivity(intent);
        } catch (Exception e) {
            handler.postDelayed(this::advanceQueue, 300L);
        }
    }

    private AccessibilityNodeInfo findClearCacheNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        CharSequence textCs = node.getText();
        CharSequence descCs = node.getContentDescription();
        String text = textCs != null ? textCs.toString().trim().toLowerCase(Locale.US) : "";
        String desc = descCs != null ? descCs.toString().trim().toLowerCase(Locale.US) : "";
        if (matchesClearCache(text) || matchesClearCache(desc)) {
            return node;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                AccessibilityNodeInfo found = findClearCacheNode(child);
                if (found != null) {
                    if (found != child) child.recycle();
                    return found;
                }
                child.recycle();
            }
        }
        return null;
    }

    private boolean matchesClearCache(String s) {
        if (s.isEmpty()) return false;
        // Strictly match "Clear cache" only, never "Clear storage" or "Clear data"
        return (s.equals("clear cache") || s.contains("clear cache"))
                && !s.contains("data")
                && !s.contains("storage");
    }

    private AccessibilityNodeInfo findStorageRowNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        CharSequence textCs = node.getText();
        String text = textCs != null ? textCs.toString().trim().toLowerCase(Locale.US) : "";
        if (text.equals("storage & cache")
                || text.equals("storage and cache")
                || text.equals("storage")
                || text.equals("storage usage")) {
            return node;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                AccessibilityNodeInfo found = findStorageRowNode(child);
                if (found != null) {
                    if (found != child) child.recycle();
                    return found;
                }
                child.recycle();
            }
        }
        return null;
    }

    private boolean performClickWithAncestors(AccessibilityNodeInfo target) {
        AccessibilityNodeInfo cur = target;
        for (int depth = 0; depth < 5 && cur != null; depth++) {
            if (cur.isClickable() && cur.isEnabled()) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            cur = cur.getParent();
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }
}
