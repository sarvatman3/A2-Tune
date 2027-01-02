package com.a2tune.booster;

import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Automates tapping "Storage & cache" (or "Storage") -> "Clear cache" inside Android App Info
 * ONLY while an active cleanup queue is triggered by the user in A2 Tune.
 * Includes a 2.5s safety timeout per screen and floating + notification "Stop" controls.
 */
public class CacheCleanerAccessibilityService extends AccessibilityService {

    public static final String ACTION_STOP_CACHE_CLEAN = "com.a2tune.booster.ACTION_STOP_CACHE_CLEAN";
    private static final String CHANNEL_ID = "a2tune_cache_cleaner";
    private static final int NOTIFICATION_ID = 2109;
    private static final long PER_SCREEN_TIMEOUT_MS = 2500L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String handlingPkg = null;
    private boolean clickedStorageForCurrent = false;
    private boolean clickedClearForCurrent = false;
    private boolean issuedBackForCurrent = false;
    private int scrollAttemptsForCurrent = 0;
    private long lastActionAtMs = 0L;
    private long lastWatchdogCheckMs = 0L;

    private WindowManager windowManager;
    private View stopPillView;
    private TextView stopPillText;
    private boolean receiverRegistered = false;

    private final Runnable timeoutRunnable = this::advanceQueue;
    private final Runnable postClickAdvanceRunnable = this::advanceQueue;

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ACTION_STOP_CACHE_CLEAN.equals(intent.getAction())) {
                cancelQueueByUser();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        registerStopReceiver();
        ensureNotificationChannel();
        maybeEnsureWatcherRunning(true);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        registerStopReceiver();
        ensureNotificationChannel();
    }

    @SuppressWarnings("deprecation")
    private boolean isWatcherProcessAlive() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (android.app.ActivityManager.RunningServiceInfo rsi : am.getRunningServices(100)) {
                    if (rsi.service != null
                            && GameWatcherService.class.getName().equals(rsi.service.getClassName())) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void maybeEnsureWatcherRunning(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - lastWatchdogCheckMs) < 5_000L) {
            return;
        }
        lastWatchdogCheckMs = now;
        try {
            boolean enabled = WatcherConfigStore.isWatcherEnabledFromFile(
                    this,
                    getSharedPreferences(GameWatcherService.PREFS_NAME, MODE_PRIVATE)
                            .getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, false)
            );
            if (!enabled) return;
            WatcherConfigStore.WatcherRuntimeState rt = WatcherConfigStore.readRuntimeState(this);
            boolean alive = isWatcherProcessAlive() || (rt.running && (now - rt.updatedAtMs) < 20_000L);
            if (!alive) {
                Intent serviceIntent = new Intent(this, GameWatcherService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent);
                } else {
                    startService(serviceIntent);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void registerStopReceiver() {
        if (receiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter(ACTION_STOP_CACHE_CLEAN);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(stopReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(stopReceiver, filter);
            }
            receiverRegistered = true;
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        maybeEnsureWatcherRunning(false);
        WatcherConfigStore.CacheCleanQueue queue = WatcherConfigStore.readCacheCleanQueue(this);
        if (!queue.isActive()) {
            if (handlingPkg != null || stopPillView != null) {
                dismissControls();
                resetLocalState();
            }
            return;
        }
        String targetPkg = queue.currentPackage();
        if (targetPkg == null) {
            finishQueue(queue.clearedCount, false);
            return;
        }

        if (!targetPkg.equals(handlingPkg)) {
            handlingPkg = targetPkg;
            clickedStorageForCurrent = false;
            clickedClearForCurrent = false;
            issuedBackForCurrent = false;
            scrollAttemptsForCurrent = 0;
            armPerScreenTimeout(PER_SCREEN_TIMEOUT_MS);
            updateControls(queue.currentIndex + 1, queue.packages.size(), targetPkg);
        }

        long now = System.currentTimeMillis();
        if (now - lastActionAtMs < 200L) {
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return;
        }

        try {
            // Step 2: Check if we are on "Storage & cache" screen showing "Clear cache"
            AccessibilityNodeInfo clearCacheBtn = findClearCacheNode(root);
            if (clearCacheBtn != null) {
                if (clickedClearForCurrent) {
                    if (!clearCacheBtn.isEnabled() && !issuedBackForCurrent) {
                        issuedBackForCurrent = true;
                        handler.removeCallbacks(postClickAdvanceRunnable);
                        lastActionAtMs = now;
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        handler.postDelayed(postClickAdvanceRunnable, 220L);
                    }
                    return;
                }
                if (!clearCacheBtn.isEnabled()) {
                    // Cache is already 0 B -> step back cleanly and advance
                    clickedClearForCurrent = true;
                    issuedBackForCurrent = true;
                    lastActionAtMs = now;
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    handler.postDelayed(postClickAdvanceRunnable, 220L);
                    return;
                }
                if (performClickWithAncestors(clearCacheBtn)) {
                    clickedClearForCurrent = true;
                    lastActionAtMs = now;
                    armPerScreenTimeout(PER_SCREEN_TIMEOUT_MS);
                    handler.removeCallbacks(postClickAdvanceRunnable);
                    handler.postDelayed(() -> {
                        if (!issuedBackForCurrent) {
                            issuedBackForCurrent = true;
                            performGlobalAction(GLOBAL_ACTION_BACK);
                        }
                        advanceQueue();
                    }, 900L);
                }
                return;
            }

            // Step 1: Look for "Storage & cache" / "Storage" on App Info screen
            if (!clickedStorageForCurrent) {
                AccessibilityNodeInfo storageNode = findStorageRowNode(root);
                if (storageNode != null && performClickWithAncestors(storageNode)) {
                    clickedStorageForCurrent = true;
                    lastActionAtMs = now;
                    armPerScreenTimeout(PER_SCREEN_TIMEOUT_MS);
                    return;
                }

                // Scroll down on smaller 720p screens if Storage & cache row is below the fold
                if (scrollAttemptsForCurrent < 3) {
                    AccessibilityNodeInfo scrollable = findScrollableNode(root);
                    if (scrollable != null) {
                        scrollAttemptsForCurrent++;
                        scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                        lastActionAtMs = now;
                    }
                }
            }
        } finally {
            root.recycle();
        }
    }

    @Override
    public void onInterrupt() {
        dismissControls();
        resetLocalState();
    }

    @Override
    public void onDestroy() {
        dismissControls();
        resetLocalState();
        if (receiverRegistered) {
            try {
                unregisterReceiver(stopReceiver);
            } catch (Exception ignored) {
            }
            receiverRegistered = false;
        }
        super.onDestroy();
    }

    private void armPerScreenTimeout(long delayMs) {
        handler.removeCallbacks(timeoutRunnable);
        handler.postDelayed(timeoutRunnable, delayMs);
    }

    private void resetLocalState() {
        handler.removeCallbacksAndMessages(null);
        handlingPkg = null;
        clickedStorageForCurrent = false;
        clickedClearForCurrent = false;
        issuedBackForCurrent = false;
        scrollAttemptsForCurrent = 0;
    }

    private void cancelQueueByUser() {
        WatcherConfigStore.CacheCleanQueue queue = WatcherConfigStore.readCacheCleanQueue(this);
        int cleared = queue.clearedCount;
        finishQueue(cleared, true);
    }

    private void advanceQueue() {
        handler.removeCallbacks(timeoutRunnable);
        handler.removeCallbacks(postClickAdvanceRunnable);
        WatcherConfigStore.CacheCleanQueue queue = WatcherConfigStore.readCacheCleanQueue(this);
        int clearedCount = queue.clearedCount + (clickedClearForCurrent ? 1 : 0);
        if (!queue.isActive()) {
            finishQueue(clearedCount, false);
            return;
        }
        int nextIndex = queue.currentIndex + 1;
        if (nextIndex >= queue.packages.size()) {
            finishQueue(clearedCount, false);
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
        issuedBackForCurrent = false;
        scrollAttemptsForCurrent = 0;
        armPerScreenTimeout(PER_SCREEN_TIMEOUT_MS);
        updateControls(nextIndex + 1, queue.packages.size(), handlingPkg);
        openAppInfoScreen(handlingPkg);
    }

    private void finishQueue(int clearedCount, boolean cancelled) {
        resetLocalState();
        WatcherConfigStore.clearCacheCleanQueue(this);
        dismissControls();
        final String msg = cancelled
                ? "Auto cache cleaning stopped (" + clearedCount + " cleared)"
                : (clearedCount > 0 ? "Cleared App Info cache for " + clearedCount + " app(s)" : "Cache check finished");
        handler.post(() -> Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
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
            handler.postDelayed(this::advanceQueue, 250L);
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "A2 Tune Auto Cache Cleaner",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void updateControls(int current, int total, String pkg) {
        handler.post(() -> {
            showProgressNotification(current, total, pkg);
            showOrUpdateStopPill(current, total);
        });
    }

    private void dismissControls() {
        handler.post(() -> {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(NOTIFICATION_ID);
            } catch (Exception ignored) {
            }
            if (windowManager != null && stopPillView != null) {
                try {
                    windowManager.removeView(stopPillView);
                } catch (Exception ignored) {
                }
                stopPillView = null;
                stopPillText = null;
            }
        });
    }

    private void showProgressNotification(int current, int total, String pkg) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent stopIntent = new Intent(ACTION_STOP_CACHE_CLEAN);
            stopIntent.setPackage(getPackageName());
            PendingIntent stopPi = PendingIntent.getBroadcast(
                    this,
                    2109,
                    stopIntent,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                            ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                            : PendingIntent.FLAG_UPDATE_CURRENT
            );
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            b.setSmallIcon(android.R.drawable.ic_menu_delete)
                    .setContentTitle("Auto-clearing cache (" + current + "/" + total + ")")
                    .setContentText("Cleaning " + pkg + " · Tap Stop to cancel")
                    .setOngoing(true)
                    .addAction(new Notification.Action.Builder(
                            android.R.drawable.ic_media_pause,
                            "Stop",
                            stopPi
                    ).build());
            nm.notify(NOTIFICATION_ID, b.build());
        } catch (Exception ignored) {
        }
    }

    private void showOrUpdateStopPill(int current, int total) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return;
        }
        try {
            if (windowManager == null) {
                windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            }
            if (windowManager == null) return;

            if (stopPillView != null && stopPillText != null) {
                stopPillText.setText("■ Stop Cache Clean (" + current + "/" + total + ")");
                return;
            }

            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            int padH = dp(14);
            int padV = dp(8);
            pill.setPadding(padH, padV, padH, padV);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#E60B1017"));
            bg.setCornerRadius(dp(999));
            bg.setStroke(dp(1), Color.parseColor("#EF4444"));
            pill.setBackground(bg);

            TextView tv = new TextView(this);
            tv.setText("■ Stop Cache Clean (" + current + "/" + total + ")");
            tv.setTextColor(Color.parseColor("#FCA5A5"));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            pill.addView(tv);

            pill.setOnClickListener(v -> cancelQueueByUser());

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(42);

            windowManager.addView(pill, lp);
            stopPillView = pill;
            stopPillText = tv;
        } catch (Exception ignored) {
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()
        ));
    }

    private AccessibilityNodeInfo findClearCacheNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        CharSequence textCs = node.getText();
        CharSequence descCs = node.getContentDescription();
        String viewId = node.getViewIdResourceName() != null
                ? node.getViewIdResourceName().toLowerCase(Locale.US)
                : "";
        String text = textCs != null ? textCs.toString().trim().toLowerCase(Locale.US) : "";
        String desc = descCs != null ? descCs.toString().trim().toLowerCase(Locale.US) : "";
        if (matchesClearCache(text) || matchesClearCache(desc)
                || (viewId.endsWith(":id/button2") && !text.contains("data") && !text.contains("storage"))) {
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
                || text.equals("app storage")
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

    private AccessibilityNodeInfo findScrollableNode(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) {
            return node;
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                AccessibilityNodeInfo found = findScrollableNode(child);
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
