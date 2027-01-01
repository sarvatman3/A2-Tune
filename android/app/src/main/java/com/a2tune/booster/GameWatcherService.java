package com.a2tune.booster;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GameWatcherService extends Service {

    public static final String PREFS_NAME = "a2_tune_prefs";
    public static final String KEY_WATCHER_ENABLED = "watcher_enabled";
    public static final String KEY_LIBRARY_PACKAGES = "library_packages";
    public static final String KEY_RESTRICTED_PACKAGES = "restricted_packages";
    public static final String KEY_PROTECTED_PACKAGES = "protected_packages";
    public static final String KEY_MODE = "mode";
    public static final String KEY_DOWNSCALE = "downscale";
    public static final String KEY_REFRESH_TARGET = "refresh_target";
    public static final String KEY_FORCE_GPU = "force_gpu";
    public static final String KEY_DISABLE_HW_OVERLAYS = "disable_hw_overlays";
    public static final String KEY_BLOCK_DND = "block_notifications_dnd";
    public static final String KEY_CLEAR_RAM_ON_BOOST = "clear_ram_on_boost";
    public static final String KEY_SHOW_FPS = "show_fps";
    public static final String KEY_SHOW_RAM = "show_ram";
    public static final String KEY_SHOW_CPU_TEMP = "show_cpu_temp";
    public static final String KEY_SHOW_BATTERY_TEMP = "show_battery_temp";
    public static final String KEY_SHOW_BATTERY_STATUS = "show_battery_status";
    public static final String KEY_SHOW_CLOCK = "show_clock";

    private static final String CHANNEL_ID = "a2_tune_watcher_v2";
    private static final int NOTIFICATION_ID = 4201;
    private static final Pattern PKG_PATTERN = Pattern.compile("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/");
    private static final Pattern SAFE_PKG = Pattern.compile("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$");

    private static volatile boolean running = false;
    private static volatile String currentActiveGamePkg = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger capsuleGeneration = new AtomicInteger(0);
    private final List<Runnable> capsuleCallbacks = new ArrayList<>();
    private ScheduledExecutorService scheduler;
    private ExecutorService workerExecutor;
    private WindowManager windowManager;

    private View edgeHandleView;
    private View scrimAndSidebarRoot;
    private View boostToastView;
    private TextView capsuleTitleView;
    private TextView capsuleDetailView;
    private View capsuleDot1;
    private View capsuleDot2;
    private View capsuleDot3;
    private View capsuleProgressFill;
    private LinearLayout capsuleRoot;
    private TextView fpsValueView;
    private TextView ramValueView;
    private TextView timeValueView;
    private TextView batteryValueView;
    private TextView cpuTempValueView;
    private TextView batTempValueView;
    private TextView statusNoteView;

    private boolean sidebarVisible = false;
    private boolean choreographerActive = false;
    private boolean dndActivatedByBooster = false;
    private volatile boolean selfWhitelisted = false;
    private long lastFpsSampleNs = 0L;
    private int frameCounter = 0;
    private int latestFps = 60;
    private int nullPollMisses = 0;
    private String lastUsageForegroundPkg = null;
    private long lastUsageEventTs = 0L;

    public static boolean isServiceRunning() {
        return running;
    }

    public static String getCurrentActiveGamePkg() {
        return currentActiveGamePkg;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification("Standby · Booster ready"));

        workerExecutor = Executors.newSingleThreadExecutor();
        workerExecutor.execute(this::ensureSelfWhitelistedOnce);

        scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(this::pollForegroundGame, 400, 700, TimeUnit.MILLISECONDS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        updateNotification(currentActiveGamePkg != null
                ? "Booster active · " + currentActiveGamePkg
                : "Standby · Booster ready");
        if (workerExecutor != null && !workerExecutor.isShutdown() && !selfWhitelisted) {
            workerExecutor.execute(this::ensureSelfWhitelistedOnce);
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (prefs().getBoolean(KEY_WATCHER_ENABLED, false)) {
            try {
                Intent restartIntent = new Intent(getApplicationContext(), WatcherRestartReceiver.class);
                restartIntent.setAction(WatcherRestartReceiver.ACTION_RESTART_WATCHER);
                PendingIntent pi = PendingIntent.getBroadcast(
                        getApplicationContext(),
                        4202,
                        restartIntent,
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                                ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT
                                : PendingIntent.FLAG_ONE_SHOT
                );
                AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
                if (am != null) {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 800L, pi);
                }
            } catch (Exception ignored) {
            }
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        if (currentActiveGamePkg != null) {
            final String pkg = currentActiveGamePkg;
            currentActiveGamePkg = null;
            ExecutorService cleanup = Executors.newSingleThreadExecutor();
            cleanup.execute(() -> {
                try {
                    deactivateGameMode(pkg);
                } finally {
                    cleanup.shutdown();
                }
            });
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (workerExecutor != null) {
            workerExecutor.shutdownNow();
        }
        mainHandler.post(this::removeAllOverlays);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        mainHandler.post(() -> {
            if (edgeHandleView != null) {
                if (windowManager != null) {
                    try {
                        windowManager.removeView(edgeHandleView);
                    } catch (Exception ignored) {
                    }
                }
                edgeHandleView = null;
                if (currentActiveGamePkg != null) {
                    attachEdgeHandle();
                }
            }
            if (sidebarVisible) {
                closeSidebar();
                if (currentActiveGamePkg != null) {
                    openSidebar();
                }
            }
        });
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private List<String> readStringArrayPref(String key) {
        List<String> list = new ArrayList<>();
        try {
            String raw = prefs().getString(key, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String pkg = arr.optString(i, "").trim();
                if (SAFE_PKG.matcher(pkg).matches()) {
                    list.add(pkg);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private void pollForegroundGame() {
        if (!prefs().getBoolean(KEY_WATCHER_ENABLED, true)) {
            return;
        }

        String topPkg = getTopForegroundPackage();

        if (topPkg == null) {
            nullPollMisses++;
            if (nullPollMisses < 2) {
                return;
            }
        } else {
            nullPollMisses = 0;
        }

        // If the user returned directly to A2 Tune while a game was active, close overlays right away
        if (getPackageName().equals(topPkg)) {
            if (currentActiveGamePkg != null) {
                final String previousGame = currentActiveGamePkg;
                currentActiveGamePkg = null;
                mainHandler.post(this::removeAllOverlays);
                updateNotification("Standby · Booster ready");
                runWorker(() -> deactivateGameMode(previousGame));
            }
            return;
        }

        Set<String> library = new HashSet<>(readStringArrayPref(KEY_LIBRARY_PACKAGES));
        boolean inLibrary = isLibraryGame(topPkg, library);

        if (inLibrary && !topPkg.equals(currentActiveGamePkg)) {
            final String previousGame = currentActiveGamePkg;
            currentActiveGamePkg = topPkg;
            final String launchGamePkg = topPkg;
            final String launchMode = prefs().getString(KEY_MODE, "balanced");
            final boolean launchDnd = prefs().getBoolean(KEY_BLOCK_DND, false);
            final int gen = capsuleGeneration.incrementAndGet();
            updateNotification("Booster active · " + launchGamePkg);

            // Show Stage 1 immediately and ALWAYS arm a hard safety hide timer so capsule never gets stuck
            mainHandler.post(() -> {
                cancelCapsuleTasks();
                showStagedBoostCapsule(
                        "A2 Tune activated",
                        launchGamePkg + " · " + launchMode.toUpperCase(Locale.US) + (launchDnd ? " · DND ON" : ""),
                        0,
                        Color.parseColor("#3B82F6"),
                        gen
                );
                attachEdgeHandle();
                scheduleCapsuleTask(() -> {
                    if (gen == capsuleGeneration.get()) {
                        hideBoostCapsuleAnimated();
                    }
                }, 6500L);
            });

            // Offload all blocking Shizuku work to the single worker thread so polling stays instant
            runWorker(() -> {
                if (previousGame != null) {
                    deactivateGameMode(previousGame);
                }
                activateGameMode(launchGamePkg, gen);
            });
        } else if (!inLibrary && currentActiveGamePkg != null) {
            final String previousGame = currentActiveGamePkg;
            currentActiveGamePkg = null;
            // Remove overlay and reset notification IMMEDIATELY before Shizuku restoration finishes
            mainHandler.post(this::removeAllOverlays);
            updateNotification("Standby · Booster ready");
            runWorker(() -> deactivateGameMode(previousGame));
        }
    }

    private void runWorker(Runnable task) {
        if (workerExecutor != null && !workerExecutor.isShutdown()) {
            workerExecutor.execute(task);
        }
    }

    private void ensureSelfWhitelistedOnce() {
        if (selfWhitelisted || !ShizukuHolder.hasPermission()) {
            return;
        }
        String pkg = getPackageName();
        String out = ShizukuHolder.exec(
                this,
                "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " SYSTEM_ALERT_WINDOW allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " GET_USAGE_STATS allow 2>/dev/null; "
                        + "am set-standby-bucket " + pkg + " active 2>/dev/null"
        );
        if (out != null && !out.startsWith("ERROR:")) {
            selfWhitelisted = true;
        }
    }

    private PowerManager.WakeLock acquireShortWakeLock(long timeoutMs) {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "a2tune:boost");
                wl.setReferenceCounted(false);
                wl.acquire(timeoutMs);
                return wl;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void releaseWakeLock(PowerManager.WakeLock wl) {
        try {
            if (wl != null && wl.isHeld()) {
                wl.release();
            }
        } catch (Exception ignored) {
        }
    }

    private boolean isLibraryGame(String topPkg, Set<String> library) {
        if (topPkg == null) return false;
        if (library.contains(topPkg)) return true;

        // Auto-match all Free Fire package editions if any Free Fire edition is in library
        boolean hasFreeFireInLib = false;
        for (String p : library) {
            if (p.contains("freefire") || p.equals("com.garena.game.ffi")) {
                hasFreeFireInLib = true;
                break;
            }
        }
        if (hasFreeFireInLib && (topPkg.contains("freefire") || topPkg.equals("com.garena.game.ffi"))) {
            return true;
        }

        // Auto-match BGMI / PUBG editions
        boolean hasBgmiInLib = false;
        for (String p : library) {
            if (p.contains("pubg") || p.contains("imobile")) {
                hasBgmiInLib = true;
                break;
            }
        }
        if (hasBgmiInLib && (topPkg.contains("pubg") || topPkg.contains("imobile"))) {
            return true;
        }

        return false;
    }

    private String getTopForegroundPackage() {
        // Method 1: UsageStatsManager (Native Android, fast, works with or without Shizuku)
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm != null) {
                long now = System.currentTimeMillis();
                long start = lastUsageEventTs > 0L
                        ? Math.max(now - 120_000L, lastUsageEventTs - 1_000L)
                        : now - 120_000L;
                UsageEvents events = usm.queryEvents(start, now);
                if (events != null) {
                    UsageEvents.Event event = new UsageEvents.Event();
                    String lastResumed = null;
                    long lastResumedTs = 0L;
                    long maxTs = lastUsageEventTs;
                    boolean currentGamePaused = false;
                    while (events.hasNextEvent()) {
                        events.getNextEvent(event);
                        int type = event.getEventType();
                        long evTs = event.getTimeStamp();
                        String pkgName = event.getPackageName();
                        if (pkgName == null || !SAFE_PKG.matcher(pkgName).matches()) {
                            continue;
                        }
                        if (type == UsageEvents.Event.ACTIVITY_RESUMED
                                || type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                            lastResumed = pkgName;
                            lastResumedTs = evTs;
                            if (pkgName.equals(lastUsageForegroundPkg)) {
                                currentGamePaused = false;
                            }
                            if (evTs > maxTs) {
                                maxTs = evTs;
                            }
                        } else if (type == UsageEvents.Event.ACTIVITY_PAUSED
                                || type == UsageEvents.Event.MOVE_TO_BACKGROUND
                                || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                            if (evTs > maxTs) {
                                maxTs = evTs;
                            }
                            if (pkgName.equals(lastUsageForegroundPkg) && evTs >= lastResumedTs) {
                                currentGamePaused = true;
                            }
                        }
                    }
                    lastUsageEventTs = maxTs;
                    if (lastResumed != null && !currentGamePaused) {
                        lastUsageForegroundPkg = lastResumed;
                    } else if (currentGamePaused && (lastResumed == null || lastResumed.equals(lastUsageForegroundPkg))) {
                        // Active game paused/stopped without a fresh resume -> clear so dumpsys/AM checks real top app
                        lastUsageForegroundPkg = null;
                    } else if (lastResumed != null) {
                        lastUsageForegroundPkg = lastResumed;
                    }
                }

                if (lastUsageForegroundPkg == null && currentActiveGamePkg == null) {
                    List<UsageStats> stats = usm.queryUsageStats(
                            UsageStatsManager.INTERVAL_DAILY,
                            now - 30 * 60 * 1000L,
                            now
                    );
                    if (stats != null && !stats.isEmpty()) {
                        UsageStats latest = null;
                        for (UsageStats s : stats) {
                            if (s == null || s.getPackageName() == null) continue;
                            if (!SAFE_PKG.matcher(s.getPackageName()).matches()) continue;
                            if (latest == null || s.getLastTimeUsed() > latest.getLastTimeUsed()) {
                                latest = s;
                            }
                        }
                        if (latest != null && latest.getLastTimeUsed() > 0L) {
                            lastUsageForegroundPkg = latest.getPackageName();
                            lastUsageEventTs = latest.getLastTimeUsed();
                        }
                    }
                }

                if (lastUsageForegroundPkg != null) {
                    return lastUsageForegroundPkg;
                }
            }
        } catch (Exception ignored) {
        }

        // Method 2: Shizuku dumpsys activity activities or dumpsys window
        if (ShizukuHolder.hasPermission()) {
            try {
                String out = ShizukuHolder.exec(
                        this,
                        "dumpsys activity activities 2>/dev/null | grep -m1 -E \"topResumedActivity|mResumedActivity|mFocusedApp\""
                );
                String pkg = parseTopPackage(out);
                if (pkg != null && !pkg.equals(getPackageName())) {
                    return pkg;
                }

                String winOut = ShizukuHolder.exec(
                        this,
                        "dumpsys window 2>/dev/null | grep -m1 \"mCurrentFocus\""
                );
                pkg = parseTopPackage(winOut);
                if (pkg != null && !pkg.equals(getPackageName())) {
                    return pkg;
                }
            } catch (Exception ignored) {
            }
        }

        // Method 3: ActivityManager running processes with importance foreground
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null) {
                    for (ActivityManager.RunningAppProcessInfo pi : procs) {
                        if (pi.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                                && pi.pkgList != null && pi.pkgList.length > 0) {
                            String candidate = pi.pkgList[0];
                            if (!candidate.equals(getPackageName()) && SAFE_PKG.matcher(candidate).matches()) {
                                return candidate;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        return null;
    }

    private String parseTopPackage(String dumpsysOutput) {
        if (dumpsysOutput == null || dumpsysOutput.isEmpty() || dumpsysOutput.startsWith("ERROR:")) {
            return null;
        }
        Matcher m = PKG_PATTERN.matcher(dumpsysOutput);
        if (m.find()) {
            String candidate = m.group(1);
            if (SAFE_PKG.matcher(candidate).matches()) {
                return candidate;
            }
        }
        return null;
    }

    private void activateGameMode(String gamePkg) {
        activateGameMode(gamePkg, -1);
    }

    private long getAvailableDataBytes() {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            return stat.getAvailableBytes();
        } catch (Exception e) {
            return 0L;
        }
    }

    private String formatBytesShort(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return (bytes / (1024L * 1024L)) + " MB";
        }
        if (bytes >= 1024L) {
            return (bytes / 1024L) + " KB";
        }
        return "0 MB";
    }

    private static final class CacheTrimResult {
        final int externalAppsCleared;
        final int protectedSkipped;
        final long freedBytes;
        final boolean trimSucceeded;

        CacheTrimResult(int externalAppsCleared, int protectedSkipped, long freedBytes, boolean trimSucceeded) {
            this.externalAppsCleared = externalAppsCleared;
            this.protectedSkipped = protectedSkipped;
            this.freedBytes = freedBytes;
            this.trimSucceeded = trimSucceeded;
        }
    }

    private long getAvailableRamBytes() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return mi.availMem;
            }
        } catch (Exception ignored) {
        }
        return 0L;
    }

    private boolean hasWriteSecureSettings() {
        try {
            return checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    private void applyGlobalSettingStandalone(String key, int value) {
        if (!hasWriteSecureSettings()) {
            return;
        }
        try {
            Settings.Global.putInt(getContentResolver(), key, value);
        } catch (Exception ignored) {
        }
    }

    private void applyDndStandalone(boolean enable) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm.isNotificationPolicyAccessGranted()) {
                nm.setInterruptionFilter(enable
                        ? NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        : NotificationManager.INTERRUPTION_FILTER_ALL);
                return;
            }
        } catch (Exception ignored) {
        }
        applyGlobalSettingStandalone("zen_mode", enable ? 1 : 0);
    }

    private Set<String> fetchNonSystemPackagesNoShizuku() {
        Set<String> result = new HashSet<>();
        try {
            PackageManager pm = getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(mainIntent, 0)) {
                if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    String pkg = ri.activityInfo.packageName;
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && SAFE_PKG.matcher(pkg).matches()) {
                            result.add(pkg);
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static final class RamClearResult {
        final int killedApps;
        final long freedBytes;

        RamClearResult(int killedApps, long freedBytes) {
            this.killedApps = killedApps;
            this.freedBytes = freedBytes;
        }
    }

    private RamClearResult clearBackgroundRam(Set<String> thirdParty, Set<String> protectedSet, boolean hasShizuku) {
        long beforeBytes = getAvailableRamBytes();
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int killed = 0;

        // Works WITHOUT Shizuku via KILL_BACKGROUND_PROCESSES (skips system apps, active game, A2 Tune, and protected apps)
        if (am != null) {
            for (String appPkg : thirdParty) {
                if (!SAFE_PKG.matcher(appPkg).matches() || protectedSet.contains(appPkg)) continue;
                try {
                    am.killBackgroundProcesses(appPkg);
                    killed++;
                } catch (Exception ignored) {
                }
            }
        }

        // Release any unreferenced Java objects in our own process
        System.gc();

        // When Shizuku is running, also force-stop any still-running unprotected non-system apps
        if (hasShizuku && !thirdParty.isEmpty()) {
            Set<String> runningProcs = fetchRunningProcesses();
            StringBuilder stopCmd = new StringBuilder();
            for (String appPkg : thirdParty) {
                if (!SAFE_PKG.matcher(appPkg).matches() || protectedSet.contains(appPkg)) continue;
                if (runningProcs.contains(appPkg)) {
                    stopCmd.append("am force-stop ").append(appPkg).append(" 2>/dev/null; ");
                }
            }
            if (stopCmd.length() > 0) {
                ShizukuHolder.exec(this, stopCmd.toString());
            }
        }

        try {
            Thread.sleep(220L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        long afterBytes = getAvailableRamBytes();
        return new RamClearResult(killed, Math.max(0L, afterBytes - beforeBytes));
    }

    private CacheTrimResult trimAndClearCaches(Set<String> thirdParty, Set<String> protectedSet, String activeGamePkg) {
        long beforeBytes = getAvailableDataBytes();
        boolean hasShizuku = ShizukuHolder.hasPermission();
        boolean trimOk = false;

        if (hasShizuku) {
            // Step A: Real Android 13 internal cache trim via PackageManager (system UID, never touches logins/data)
            String trimOut = ShizukuHolder.exec(
                    this,
                    "pm trim-caches 999999999999 2>&1 || cmd package trim-caches 999999999999 2>&1"
            );
            trimOk = trimOut == null || (!trimOut.startsWith("ERROR:") && !trimOut.toLowerCase(Locale.US).contains("exception"));
        } else {
            // Standalone fallback: clear A2 Tune's own cache directory safely
            try {
                if (getCacheDir() != null) {
                    deleteDirContents(getCacheDir());
                }
                if (getExternalCacheDir() != null) {
                    deleteDirContents(getExternalCacheDir());
                }
            } catch (Exception ignored) {
            }
        }

        // Step B: Sweep external cache folders for unprotected non-system apps
        int externalCount = 0;
        int protectedSkipped = 0;
        StringBuilder cacheCmd = new StringBuilder();
        for (String appPkg : thirdParty) {
            if (!SAFE_PKG.matcher(appPkg).matches()) continue;
            if (protectedSet.contains(appPkg)) {
                if (!appPkg.equals(getPackageName()) && (activeGamePkg == null || !appPkg.equals(activeGamePkg))) {
                    protectedSkipped++;
                }
                continue;
            }
            if (hasShizuku) {
                cacheCmd.append("rm -rf \"/sdcard/Android/data/").append(appPkg).append("/cache/\"* 2>/dev/null; ");
            }
            externalCount++;
        }
        if (hasShizuku && cacheCmd.length() > 0) {
            ShizukuHolder.exec(this, cacheCmd.toString());
        }

        long afterBytes = getAvailableDataBytes();
        long freedBytes = Math.max(0L, afterBytes - beforeBytes);
        return new CacheTrimResult(externalCount, protectedSkipped, freedBytes, trimOk);
    }

    private void deleteDirContents(java.io.File dir) {
        java.io.File[] files = dir.listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            if (f.isDirectory()) {
                deleteDirContents(f);
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private void activateGameMode(String gamePkg, int capsuleGen) {
        PowerManager.WakeLock wl = acquireShortWakeLock(15_000L);
        try {
            SharedPreferences p = prefs();
            String mode = p.getString(KEY_MODE, "balanced");
            float scale = p.getFloat(KEY_DOWNSCALE, 0.85f);
            int refresh = p.getInt(KEY_REFRESH_TARGET, 45);
            boolean forceGpu = p.getBoolean(KEY_FORCE_GPU, true);
            boolean disableHw = p.getBoolean(KEY_DISABLE_HW_OVERLAYS, false);
            boolean blockDnd = p.getBoolean(KEY_BLOCK_DND, false);
            boolean clearRam = p.getBoolean(KEY_CLEAR_RAM_ON_BOOST, true);

            Set<String> protectedSet = new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES));
            protectedSet.add(getPackageName());
            protectedSet.add(gamePkg);

            boolean hasShizuku = ShizukuHolder.hasPermission();
            int protectedSkipped = 0;
            final List<String> closedApps = new ArrayList<>();
            Set<String> thirdParty = hasShizuku ? fetchThirdPartyPackages() : fetchNonSystemPackagesNoShizuku();
            if (thirdParty.isEmpty()) {
                thirdParty = fetchNonSystemPackagesNoShizuku();
            }

            if (hasShizuku) {
                ensureSelfWhitelistedOnce();

                // Stage 1 commands: game mode + display + DND
                StringBuilder cmd = new StringBuilder();
                if ("monster".equals(mode)) {
                    cmd.append("cmd game mode performance ").append(gamePkg).append(" 2>/dev/null; ");
                    cmd.append("cmd power set-fixed-performance-mode-enabled true 2>/dev/null; ");
                    cmd.append(String.format(Locale.US,
                            "device_config put game_overlay %s mode=2,downscaleFactor=%.2f,fps=%d 2>/dev/null; ",
                            gamePkg, scale, refresh));
                } else if ("balanced".equals(mode)) {
                    cmd.append("cmd game mode performance ").append(gamePkg).append(" 2>/dev/null; ");
                    cmd.append("cmd power set-fixed-performance-mode-enabled false 2>/dev/null; ");
                    cmd.append(String.format(Locale.US,
                            "device_config put game_overlay %s mode=2,downscaleFactor=%.2f,fps=%d 2>/dev/null; ",
                            gamePkg, scale, refresh));
                } else {
                    cmd.append("cmd game mode standard ").append(gamePkg).append(" 2>/dev/null; ");
                    cmd.append("cmd power set-fixed-performance-mode-enabled false 2>/dev/null; ");
                }

                cmd.append("settings put global force_gpu_rendering ").append(forceGpu ? "1" : "0").append("; ");
                cmd.append("settings put global disable_hw_overlays ").append(disableHw ? "1" : "0").append("; ");
                if (blockDnd) {
                    dndActivatedByBooster = true;
                    cmd.append("cmd notification set_dnd on 2>/dev/null || settings put global zen_mode 1; ");
                }
                ShizukuHolder.exec(this, cmd.toString());
            } else {
                // Standalone mode (NO Shizuku running): use one-time granted WRITE_SECURE_SETTINGS & NotificationPolicy
                applyGlobalSettingStandalone("force_gpu_rendering", forceGpu ? 1 : 0);
                applyGlobalSettingStandalone("disable_hw_overlays", disableHw ? 1 : 0);
                if (blockDnd) {
                    dndActivatedByBooster = true;
                    applyDndStandalone(true);
                }
            }

            // Stage 2: Trim caches (with Shizuku) + Clear RAM (works WITH or WITHOUT Shizuku!)
            CacheTrimResult trim = trimAndClearCaches(thirdParty, protectedSet, gamePkg);
            protectedSkipped = trim.protectedSkipped;
            RamClearResult ramResult = clearRam
                    ? clearBackgroundRam(thirdParty, protectedSet, hasShizuku)
                    : new RamClearResult(0, 0L);

            if (capsuleGen >= 0) {
                final String stage2Title;
                final String stage2Detail;
                if (hasShizuku) {
                    if (clearRam) {
                        stage2Title = "Cache & RAM cleared";
                        stage2Detail = (trim.freedBytes >= 1024L ? formatBytesShort(trim.freedBytes) + " cache" : "Cache clean")
                                + " · " + (ramResult.freedBytes >= 1024L ? "+" + formatBytesShort(ramResult.freedBytes) + " RAM" : "RAM trimmed");
                    } else {
                        stage2Title = trim.freedBytes >= 1024L
                                ? "Cleared " + formatBytesShort(trim.freedBytes) + " cache"
                                : (trim.trimSucceeded ? "Cache trimmed · Already clean" : "External cache cleared");
                        stage2Detail = (trim.trimSucceeded ? "Internal + " : "")
                                + trim.externalAppsCleared + " ext. app(s)"
                                + (protectedSkipped > 0 ? " · " + protectedSkipped + " protected kept" : "");
                    }
                } else {
                    stage2Title = clearRam
                            ? (ramResult.freedBytes >= 1024L ? "Freed " + formatBytesShort(ramResult.freedBytes) + " RAM" : "RAM trimmed (Standalone)")
                            : "Booster active (Standalone)";
                    stage2Detail = "No-Shizuku mode · " + ramResult.killedApps + " BG app(s) trimmed";
                }
                mainHandler.post(() -> {
                    if (capsuleGen != capsuleGeneration.get()) return;
                    updateStagedBoostCapsule(stage2Title, stage2Detail, 1, Color.parseColor("#38BDF8"));
                });
            }

            // Stage 3: Force-stop running non-system apps & apply standby lock when Shizuku is running
            if (hasShizuku) {
                Set<String> runningProcs = fetchRunningProcesses();
                StringBuilder stopCmd = new StringBuilder();
                for (String appPkg : thirdParty) {
                    if (!SAFE_PKG.matcher(appPkg).matches()) continue;
                    if (protectedSet.contains(appPkg)) continue;
                    if (runningProcs.contains(appPkg)) {
                        stopCmd.append("am force-stop ").append(appPkg).append(" 2>/dev/null; ");
                        closedApps.add(shortAppLabel(appPkg));
                    }
                }

                // Also enforce game-time background restriction for user-selected apps (unless protected)
                List<String> restricted = readStringArrayPref(KEY_RESTRICTED_PACKAGES);
                for (String appPkg : restricted) {
                    if (protectedSet.contains(appPkg)) continue;
                    if (thirdParty.isEmpty() || thirdParty.contains(appPkg)) {
                        stopCmd.append("cmd appops set ").append(appPkg).append(" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null; ");
                        stopCmd.append("am set-standby-bucket ").append(appPkg).append(" restricted 2>/dev/null; ");
                        if (!runningProcs.contains(appPkg)) {
                            stopCmd.append("am force-stop ").append(appPkg).append(" 2>/dev/null; ");
                        }
                    }
                }
                if (stopCmd.length() > 0) {
                    ShizukuHolder.exec(this, stopCmd.toString());
                }
            }

            if (capsuleGen >= 0) {
                final int closedCount = closedApps.size();
                final int finalProtectedSkipped = protectedSkipped;
                final int trimmedCount = ramResult.killedApps;
                final String sampleText;
                if (!hasShizuku) {
                    sampleText = (clearRam ? "Trimmed " + trimmedCount + " app(s) · " : "") + "Swipe left edge for sidebar";
                } else if (closedCount == 0) {
                    sampleText = "No extra apps running" + (finalProtectedSkipped > 0 ? " · " + finalProtectedSkipped + " protected kept" : "");
                } else if (closedCount <= 2) {
                    sampleText = "Closed " + closedApps.get(0) + (closedCount == 2 ? ", " + closedApps.get(1) : "")
                            + (finalProtectedSkipped > 0 ? " · " + finalProtectedSkipped + " protected kept" : "");
                } else {
                    sampleText = "Closed " + closedApps.get(0) + ", " + closedApps.get(1) + " +" + (closedCount - 2)
                            + (finalProtectedSkipped > 0 ? " · " + finalProtectedSkipped + " kept" : "");
                }
                mainHandler.postDelayed(() -> {
                    if (capsuleGen != capsuleGeneration.get()) return;
                    updateStagedBoostCapsule(
                            !hasShizuku
                                    ? "Ready to play (No-Shizuku)"
                                    : (closedCount > 0
                                            ? "Closed " + closedCount + " background app" + (closedCount == 1 ? "" : "s")
                                            : "Background apps checked"),
                            sampleText,
                            2,
                            Color.parseColor("#10B981")
                    );
                    // Replace safety timer with crisp auto-hide 1.6s after Stage 3
                    cancelCapsuleTasks();
                    scheduleCapsuleTask(() -> {
                        if (capsuleGen == capsuleGeneration.get()) {
                            hideBoostCapsuleAnimated();
                        }
                    }, 1600L);
                }, hasShizuku ? 350L : 850L);
            }
        } finally {
            releaseWakeLock(wl);
        }
    }

    private Set<String> fetchRunningProcesses() {
        Set<String> runningProcs = new HashSet<>();
        String psOut = ShizukuHolder.exec(this, "ps -A -o ARGS=");
        if (psOut != null && !psOut.startsWith("ERROR:")) {
            for (String line : psOut.split("\n")) {
                String token = line.trim().split("\\s+")[0];
                int colonIdx = token.indexOf(':');
                if (colonIdx > 0) {
                    token = token.substring(0, colonIdx);
                }
                if (!token.isEmpty()) {
                    runningProcs.add(token);
                }
            }
        }
        return runningProcs;
    }

    private String shortAppLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Exception ignored) {
        }
        int lastDot = pkg.lastIndexOf('.');
        String tail = lastDot >= 0 && lastDot < pkg.length() - 1 ? pkg.substring(lastDot + 1) : pkg;
        return tail.substring(0, 1).toUpperCase(Locale.US) + tail.substring(1);
    }

    private void deactivateGameMode(String gamePkg) {
        if (!ShizukuHolder.hasPermission()) {
            // Standalone restore: revert hardware overlays and turn DND OFF without Shizuku
            applyGlobalSettingStandalone("disable_hw_overlays", 0);
            if (dndActivatedByBooster || prefs().getBoolean(KEY_BLOCK_DND, false)) {
                dndActivatedByBooster = false;
                applyDndStandalone(false);
            }
            return;
        }
        PowerManager.WakeLock wl = acquireShortWakeLock(10_000L);
        try {
            StringBuilder cmd = new StringBuilder();
            if (gamePkg != null && SAFE_PKG.matcher(gamePkg).matches()) {
                cmd.append("cmd game mode standard ").append(gamePkg).append(" 2>/dev/null; ");
            }
            cmd.append("cmd power set-fixed-performance-mode-enabled false 2>/dev/null; ");
            cmd.append("settings put global disable_hw_overlays 0; ");
            if (dndActivatedByBooster || prefs().getBoolean(KEY_BLOCK_DND, false)) {
                dndActivatedByBooster = false;
                cmd.append("cmd notification set_dnd off 2>/dev/null || settings put global zen_mode 0; ");
            }

            List<String> restricted = readStringArrayPref(KEY_RESTRICTED_PACKAGES);
            if (!restricted.isEmpty()) {
                Set<String> thirdParty = fetchThirdPartyPackages();
                for (String appPkg : restricted) {
                    if (thirdParty.isEmpty() || thirdParty.contains(appPkg)) {
                        cmd.append("cmd appops set ").append(appPkg).append(" RUN_ANY_IN_BACKGROUND allow 2>/dev/null; ");
                        cmd.append("am set-standby-bucket ").append(appPkg).append(" active 2>/dev/null; ");
                    }
                }
            }

            ShizukuHolder.exec(this, cmd.toString());
        } finally {
            releaseWakeLock(wl);
        }
    }

    private Set<String> fetchThirdPartyPackages() {
        Set<String> result = new HashSet<>();
        String raw = ShizukuHolder.exec(this, "pm list packages -3");
        if (raw != null && !raw.startsWith("ERROR:")) {
            for (String line : raw.split("\n")) {
                String clean = line.replace("package:", "").trim();
                if (SAFE_PKG.matcher(clean).matches()) {
                    result.add(clean);
                }
            }
        }
        return result;
    }

    private boolean canShowOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (Settings.canDrawOverlays(this)) {
                return true;
            }
            try {
                AppOpsManager appOps = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
                if (appOps != null) {
                    int mode = appOps.checkOpNoThrow(
                            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                            android.os.Process.myUid(),
                            getPackageName()
                    );
                    return mode == AppOpsManager.MODE_ALLOWED;
                }
            } catch (Exception ignored) {
            }
            return false;
        }
        return true;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    private void scheduleCapsuleTask(Runnable task, long delayMs) {
        capsuleCallbacks.add(task);
        mainHandler.postDelayed(task, delayMs);
    }

    private void cancelCapsuleTasks() {
        for (Runnable r : capsuleCallbacks) {
            mainHandler.removeCallbacks(r);
        }
        capsuleCallbacks.clear();
    }

    private void showStagedBoostCapsule(
            String title,
            String detail,
            int stageIndex,
            int accent,
            int gen
    ) {
        if (!canShowOverlay() || windowManager == null || gen != capsuleGeneration.get()) {
            return;
        }
        removeBoostCapsuleImmediate();

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(14), dp(8), dp(14), dp(6));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#EB0B1017"));
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), accent);
        outer.setBackground(bg);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        View iconDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dotLp.rightMargin = dp(10);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accent);
        iconDot.setBackground(dotBg);
        row.addView(iconDot, dotLp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        capsuleTitleView = new TextView(this);
        capsuleTitleView.setTextColor(Color.WHITE);
        capsuleTitleView.setTextSize(12);
        capsuleTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        capsuleTitleView.setText(title);
        capsuleTitleView.setSingleLine(true);
        textCol.addView(capsuleTitleView);

        capsuleDetailView = new TextView(this);
        capsuleDetailView.setTextColor(Color.parseColor("#CBD5E1"));
        capsuleDetailView.setTextSize(10);
        capsuleDetailView.setText(detail);
        capsuleDetailView.setSingleLine(true);
        textCol.addView(capsuleDetailView);

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        textLp.rightMargin = dp(12);
        row.addView(textCol, textLp);

        LinearLayout dotsRow = new LinearLayout(this);
        dotsRow.setOrientation(LinearLayout.HORIZONTAL);
        dotsRow.setGravity(Gravity.CENTER_VERTICAL);
        capsuleDot1 = makeStageDot(stageIndex >= 0 ? accent : Color.parseColor("#33FFFFFF"));
        capsuleDot2 = makeStageDot(stageIndex >= 1 ? accent : Color.parseColor("#33FFFFFF"));
        capsuleDot3 = makeStageDot(stageIndex >= 2 ? accent : Color.parseColor("#33FFFFFF"));
        dotsRow.addView(capsuleDot1, makeDotLp(true));
        dotsRow.addView(capsuleDot2, makeDotLp(true));
        dotsRow.addView(capsuleDot3, makeDotLp(false));
        row.addView(dotsRow);

        outer.addView(row);

        // Thin bottom progress bar inside capsule
        LinearLayout barTrack = new LinearLayout(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#1AFFFFFF"));
        trackBg.setCornerRadius(dp(2));
        barTrack.setBackground(trackBg);
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(2)
        );
        trackLp.topMargin = dp(5);
        capsuleProgressFill = new View(this);
        GradientDrawable fillBg = new GradientDrawable();
        fillBg.setColor(accent);
        fillBg.setCornerRadius(dp(2));
        capsuleProgressFill.setBackground(fillBg);
        barTrack.addView(
                capsuleProgressFill,
                new LinearLayout.LayoutParams(dp(48 * (stageIndex + 1)), LinearLayout.LayoutParams.MATCH_PARENT)
        );
        outer.addView(barTrack, trackLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(24);

        // Tap anywhere on the capsule to dismiss immediately
        outer.setOnClickListener(v -> hideBoostCapsuleAnimated());

        outer.setTranslationY(dp(24));
        outer.setAlpha(0f);

        try {
            windowManager.addView(outer, lp);
            boostToastView = outer;
            capsuleRoot = outer;
            outer.animate().translationY(0f).alpha(1f).setDuration(220).start();
        } catch (Exception ignored) {
        }
    }

    private void updateStagedBoostCapsule(String title, String detail, int stageIndex, int accent) {
        if (boostToastView == null || capsuleTitleView == null || capsuleDetailView == null) {
            return;
        }
        capsuleTitleView.setText(title);
        capsuleDetailView.setText(detail);
        if (capsuleRoot != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#EB0B1017"));
            bg.setCornerRadius(dp(26));
            bg.setStroke(dp(1), accent);
            capsuleRoot.setBackground(bg);
        }
        int dim = Color.parseColor("#33FFFFFF");
        setDotColor(capsuleDot1, stageIndex >= 0 ? accent : dim);
        setDotColor(capsuleDot2, stageIndex >= 1 ? accent : dim);
        setDotColor(capsuleDot3, stageIndex >= 2 ? accent : dim);
        if (capsuleProgressFill != null) {
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setColor(accent);
            fillBg.setCornerRadius(dp(2));
            capsuleProgressFill.setBackground(fillBg);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) capsuleProgressFill.getLayoutParams();
            lp.width = dp(60 * (stageIndex + 1));
            capsuleProgressFill.setLayoutParams(lp);
        }
    }

    private void hideBoostCapsuleAnimated() {
        if (boostToastView == null || windowManager == null) {
            return;
        }
        final View viewToRemove = boostToastView;
        viewToRemove.animate()
                .translationY(dp(28))
                .alpha(0f)
                .setDuration(220)
                .withEndAction(() -> {
                    if (boostToastView == viewToRemove) {
                        removeBoostCapsuleImmediate();
                    }
                })
                .start();
        // Backup removal in case system disables animator callbacks on Android Go
        mainHandler.postDelayed(() -> {
            if (boostToastView == viewToRemove) {
                removeBoostCapsuleImmediate();
            }
        }, 380L);
    }

    private void removeBoostCapsuleImmediate() {
        if (boostToastView != null && windowManager != null) {
            try {
                boostToastView.animate().cancel();
                windowManager.removeView(boostToastView);
            } catch (Exception ignored) {
            }
        }
        boostToastView = null;
        capsuleRoot = null;
        capsuleTitleView = null;
        capsuleDetailView = null;
        capsuleDot1 = null;
        capsuleDot2 = null;
        capsuleDot3 = null;
        capsuleProgressFill = null;
    }

    private View makeStageDot(int color) {
        View dot = new View(this);
        setDotColor(dot, color);
        return dot;
    }

    private void setDotColor(View dot, int color) {
        if (dot == null) return;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        dot.setBackground(d);
    }

    private LinearLayout.LayoutParams makeDotLp(boolean withMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(5), dp(5));
        if (withMargin) lp.rightMargin = dp(4);
        return lp;
    }

    private void attachEdgeHandle() {
        if (!canShowOverlay() || windowManager == null || edgeHandleView != null) {
            return;
        }

        LinearLayout handle = new LinearLayout(this);
        handle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        final boolean landscape = isLandscape();
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        final String handleMode = prefs().getString(KEY_MODE, "balanced");
        final int handleAccent = "monster".equals(handleMode)
                ? Color.parseColor("#10B981")
                : ("balanced".equals(handleMode) ? Color.parseColor("#3B82F6") : Color.parseColor("#38BDF8"));

        // Curved frosted Vivo side-hide pill (tucked flush on upper-left edge clear of landscape joysticks)
        LinearLayout pillTab = new LinearLayout(this);
        pillTab.setGravity(Gravity.CENTER);
        GradientDrawable tabBg = new GradientDrawable();
        tabBg.setColor(Color.parseColor("#D9121923"));
        tabBg.setCornerRadii(new float[]{0, 0, dp(10), dp(10), dp(10), dp(10), 0, 0});
        tabBg.setStroke(dp(1), Color.parseColor("#44FFFFFF"));
        pillTab.setBackground(tabBg);

        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(handleAccent);
        barBg.setCornerRadius(dp(4));
        bar.setBackground(barBg);
        pillTab.addView(bar, new LinearLayout.LayoutParams(dp(3), landscape ? dp(22) : dp(30)));

        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(dp(9), landscape ? dp(46) : dp(56));
        handle.addView(pillTab, tabLp);

        final float[] downX = new float[1];
        final boolean[] opened = new boolean[1];

        handle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = event.getRawX();
                    opened[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!opened[0] && (event.getRawX() - downX[0]) >= dp(28)) {
                        opened[0] = true;
                        openSidebar();
                    }
                    return true;
                default:
                    return true;
            }
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(26),
                landscape ? dp(76) : dp(88),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        // Upper-left edge: stays above Free Fire/BGMI left-thumb joystick in landscape
        lp.gravity = Gravity.START | Gravity.TOP;
        lp.y = Math.round(screenH * (landscape ? 0.22f : 0.25f));

        try {
            windowManager.addView(handle, lp);
            edgeHandleView = handle;
        } catch (Exception ignored) {
        }
    }

    private void openSidebar() {
        if (sidebarVisible || !canShowOverlay() || windowManager == null) {
            return;
        }
        sidebarVisible = true;

        final boolean landscape = isLandscape();
        final int screenW = getResources().getDisplayMetrics().widthPixels;
        final String mode = prefs().getString(KEY_MODE, "balanced");
        final int activeAccent = "monster".equals(mode)
                ? Color.parseColor("#10B981")
                : ("balanced".equals(mode) ? Color.parseColor("#3B82F6") : Color.parseColor("#38BDF8"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.parseColor("#66000000"));
        root.setOnClickListener(v -> closeSidebar());

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), landscape ? dp(10) : dp(14), dp(12), landscape ? dp(10) : dp(14));
        panel.setClickable(true);

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(Color.parseColor("#F20D131B"));
        panelBg.setCornerRadii(new float[]{0, 0, dp(16), dp(16), dp(16), dp(16), 0, 0});
        panelBg.setStroke(dp(1), activeAccent);
        panel.setBackground(panelBg);

        // Compact Vivo Header: A2 Badge | Game Name + Orientation | Live Time & Battery
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, landscape ? dp(6) : dp(8));

        TextView badge = new TextView(this);
        badge.setText("A2");
        badge.setTextColor(Color.parseColor("#0B0D10"));
        badge.setTextSize(10);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(activeAccent);
        badgeBg.setCornerRadius(dp(6));
        badge.setBackground(badgeBg);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        badgeLp.rightMargin = dp(8);
        headerRow.addView(badge, badgeLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(currentActiveGamePkg != null ? shortAppLabel(currentActiveGamePkg) : "Active Game");
        title.setTextColor(Color.WHITE);
        title.setTextSize(13);
        title.setSingleLine(true);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Game Sidebar · " + (landscape ? "Landscape" : "Portrait"));
        sub.setTextColor(Color.parseColor("#94A3B8"));
        sub.setTextSize(9);
        titleCol.addView(sub);
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final boolean showClock = prefs().getBoolean(KEY_SHOW_CLOCK, true);
        final boolean showBatteryStatus = prefs().getBoolean(KEY_SHOW_BATTERY_STATUS, true);
        final boolean showFps = prefs().getBoolean(KEY_SHOW_FPS, true);
        final boolean showRam = prefs().getBoolean(KEY_SHOW_RAM, true);
        final boolean showCpuTemp = prefs().getBoolean(KEY_SHOW_CPU_TEMP, true);
        final boolean showBatTemp = prefs().getBoolean(KEY_SHOW_BATTERY_TEMP, true);

        timeValueView = null;
        batteryValueView = null;
        fpsValueView = null;
        ramValueView = null;
        cpuTempValueView = null;
        batTempValueView = null;

        // Live Time & Battery chip (respects user visibility toggles)
        if (showClock || showBatteryStatus) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(7), dp(4), dp(7), dp(4));
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setColor(Color.parseColor("#18222E"));
            chipBg.setCornerRadius(dp(6));
            chipBg.setStroke(dp(1), Color.parseColor("#24FFFFFF"));
            chip.setBackground(chipBg);
            if (showClock) {
                timeValueView = new TextView(this);
                timeValueView.setText(getCurrentTimeText());
                timeValueView.setTextColor(Color.parseColor("#E2E8F0"));
                timeValueView.setTextSize(9);
                timeValueView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                chip.addView(timeValueView);
            }
            if (showClock && showBatteryStatus) {
                TextView sep = new TextView(this);
                sep.setText(" · ");
                sep.setTextColor(Color.parseColor("#64748B"));
                sep.setTextSize(9);
                chip.addView(sep);
            }
            if (showBatteryStatus) {
                batteryValueView = new TextView(this);
                batteryValueView.setText(getBatteryText());
                batteryValueView.setTextColor(Color.parseColor("#10B981"));
                batteryValueView.setTextSize(9);
                batteryValueView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                chip.addView(batteryValueView);
            }
            headerRow.addView(chip);
        }
        panel.addView(headerRow);

        // Telemetry Box: FPS centered above | CPU & GPU dials side-by-side (optional temps in between) | RAM centered below
        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.VERTICAL);
        metricsRow.setGravity(Gravity.CENTER_HORIZONTAL);
        metricsRow.setPadding(dp(7), dp(7), dp(7), dp(7));
        GradientDrawable metricsBg = new GradientDrawable();
        metricsBg.setColor(Color.parseColor("#090C11"));
        metricsBg.setCornerRadius(dp(10));
        metricsBg.setStroke(dp(1), Color.parseColor("#24FFFFFF"));
        metricsRow.setBackground(metricsBg);

        if (showFps) {
            fpsValueView = addInlineStatChip(metricsRow, "FPS", String.valueOf(latestFps), "#FFFFFF", "#121923", "#24FFFFFF", false);
        }

        LinearLayout dialsRow = new LinearLayout(this);
        dialsRow.setOrientation(LinearLayout.HORIZONTAL);
        dialsRow.setGravity(Gravity.CENTER_VERTICAL);
        dialsRow.setBaselineAligned(false);
        LinearLayout.LayoutParams dialsRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        dialsRowLp.topMargin = showFps ? dp(6) : 0;
        dialsRowLp.bottomMargin = showRam ? dp(6) : 0;

        int loadPct = "monster".equals(mode) ? 90 : ("balanced".equals(mode) ? 50 : 35);
        int cpuColor = "monster".equals(mode) ? Color.parseColor("#10B981") : Color.parseColor("#38BDF8");
        int gpuColor = "monster".equals(mode) ? Color.parseColor("#38BDF8") : Color.parseColor("#3B82F6");
        int batTempColor = "monster".equals(mode) ? Color.parseColor("#38BDF8") : Color.parseColor("#10B981");
        int dialSize = dp(60);
        int rowHeight = dialSize + dp(16);

        LinearLayout cpuBox = makeDialBox();
        cpuBox.addView(new CircularDialView(this, "CPU", loadPct, cpuColor), new LinearLayout.LayoutParams(dialSize, dialSize));
        LinearLayout.LayoutParams cpuBoxLp = new LinearLayout.LayoutParams(0, rowHeight, 1f);
        cpuBoxLp.rightMargin = dp(6);
        dialsRow.addView(cpuBox, cpuBoxLp);

        // Center column: Small CPU & Battery temperature circles (only rendered if at least one is enabled)
        if (showCpuTemp || showBatTemp) {
            LinearLayout tempCol = new LinearLayout(this);
            tempCol.setOrientation(LinearLayout.VERTICAL);
            tempCol.setGravity(Gravity.CENTER);
            int batTempC = getBatteryTempC();
            if (showCpuTemp) {
                int cpuTempC = getCpuTempC(mode, batTempC);
                cpuTempValueView = addTempCircle(tempCol, "CPU", cpuTempC + "°", cpuColor, showBatTemp);
            }
            if (showBatTemp) {
                batTempValueView = addTempCircle(tempCol, "BAT", batTempC + "°", batTempColor, false);
            }
            LinearLayout.LayoutParams tempColLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    rowHeight
            );
            tempColLp.rightMargin = dp(6);
            dialsRow.addView(tempCol, tempColLp);
        }

        LinearLayout gpuBox = makeDialBox();
        gpuBox.addView(new CircularDialView(this, "GPU", loadPct, gpuColor), new LinearLayout.LayoutParams(dialSize, dialSize));
        dialsRow.addView(gpuBox, new LinearLayout.LayoutParams(0, rowHeight, 1f));
        metricsRow.addView(dialsRow, dialsRowLp);

        if (showRam) {
            ramValueView = addInlineStatChip(metricsRow, "RAM", getFreeRamText(), "#10B981", "#0D1E1A", "#5510B981", true);
        }

        // 3-Box Vivo Performance Mode Selector
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] modeIds = new String[]{"normal", "balanced", "monster"};
        for (int i = 0; i < modeIds.length; i++) {
            final String m = modeIds[i];
            boolean active = m.equals(mode);
            String mColor = "monster".equals(m) ? "#10B981" : ("balanced".equals(m) ? "#3B82F6" : "#38BDF8");
            TextView btn = makeActionButton(
                    m.substring(0, 1).toUpperCase(Locale.US) + m.substring(1),
                    active ? "#14202D" : "#0C1219",
                    active ? mColor : "#22FFFFFF",
                    active ? mColor : "#CBD5E1"
            );
            btn.setOnClickListener(v -> {
                prefs().edit().putString(KEY_MODE, m).apply();
                if ("monster".equals(m)) {
                    prefs().edit().putFloat(KEY_DOWNSCALE, 0.70f).putInt(KEY_REFRESH_TARGET, 60).apply();
                } else if ("balanced".equals(m)) {
                    prefs().edit().putFloat(KEY_DOWNSCALE, 0.85f).putInt(KEY_REFRESH_TARGET, 45).apply();
                } else {
                    prefs().edit().putFloat(KEY_DOWNSCALE, 1.00f).putInt(KEY_REFRESH_TARGET, 60).apply();
                }
                final String activePkg = currentActiveGamePkg;
                if (activePkg != null) {
                    runWorker(() -> activateGameMode(activePkg));
                }
                closeSidebar();
                openSidebar();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < modeIds.length - 1) blp.rightMargin = dp(5);
            modeRow.addView(btn, blp);
        }

        // Refresh Cap Boxy Grid Selector (Render scale stays hidden at default)
        LinearLayout hzRow = new LinearLayout(this);
        hzRow.setOrientation(LinearLayout.HORIZONTAL);
        int curHz = prefs().getInt(KEY_REFRESH_TARGET, 45);
        int[] hzChoices = new int[]{30, 45, 60};
        for (int i = 0; i < hzChoices.length; i++) {
            final int hz = hzChoices[i];
            boolean active = curHz == hz;
            TextView btn = makeActionButton(
                    hz + " Hz",
                    active ? "#12263A" : "#0C1219",
                    active ? "#38BDF8" : "#22FFFFFF",
                    active ? "#BAE6FD" : "#94A3B8"
            );
            btn.setOnClickListener(v -> {
                prefs().edit().putInt(KEY_REFRESH_TARGET, hz).apply();
                final String activePkg = currentActiveGamePkg;
                if (activePkg != null) {
                    runWorker(() -> activateGameMode(activePkg));
                }
                closeSidebar();
                openSidebar();
            });
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < hzChoices.length - 1) hlp.rightMargin = dp(5);
            hzRow.addView(btn, hlp);
        }

        // 3 Boxy Vivo Quick Tool Tiles: Clear Cache | DND | Close BG
        LinearLayout tilesRow = new LinearLayout(this);
        tilesRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView clearBtn = makeActionButton("Cache\n+ RAM", "#0E1E1A", "#5510B981", "#34D399");
        clearBtn.setOnClickListener(v -> {
            if (statusNoteView != null) {
                statusNoteView.setText("Clearing cache & RAM...");
            }
            runWorker(() -> {
                boolean hasShizuku = ShizukuHolder.hasPermission();
                Set<String> thirdParty = hasShizuku ? fetchThirdPartyPackages() : fetchNonSystemPackagesNoShizuku();
                if (thirdParty.isEmpty()) {
                    thirdParty = fetchNonSystemPackagesNoShizuku();
                }
                Set<String> skip = new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES));
                skip.add(getPackageName());
                if (currentActiveGamePkg != null) skip.add(currentActiveGamePkg);
                CacheTrimResult trim = trimAndClearCaches(thirdParty, skip, currentActiveGamePkg);
                RamClearResult ram = clearBackgroundRam(thirdParty, skip, hasShizuku);
                final String msg;
                if (hasShizuku) {
                    String cachePart = trim.freedBytes >= 1024L
                            ? formatBytesShort(trim.freedBytes) + " cache"
                            : "Cache clean";
                    String ramPart = ram.freedBytes >= 1024L
                            ? "+" + formatBytesShort(ram.freedBytes) + " RAM"
                            : "RAM trimmed";
                    msg = cachePart + " · " + ramPart + " · Protected kept";
                } else {
                    msg = ram.freedBytes >= 1024L
                            ? "Freed " + formatBytesShort(ram.freedBytes) + " RAM (Standalone)"
                            : "RAM trimmed (" + ram.killedApps + " apps) · Start Shizuku for int. cache";
                }
                mainHandler.post(() -> {
                    if (ramValueView != null) ramValueView.setText(getFreeRamText());
                    if (statusNoteView != null) statusNoteView.setText(msg);
                });
            });
        });

        boolean dndOn = prefs().getBoolean(KEY_BLOCK_DND, false);
        TextView dndBtn = makeActionButton(
                dndOn ? "DND\nOn" : "DND\nOff",
                dndOn ? "#0C2A42" : "#0C1219",
                dndOn ? "#7738BDF8" : "#22FFFFFF",
                dndOn ? "#38BDF8" : "#CBD5E1"
        );
        dndBtn.setOnClickListener(v -> {
            boolean nextDnd = !prefs().getBoolean(KEY_BLOCK_DND, false);
            dndActivatedByBooster = nextDnd;
            prefs().edit().putBoolean(KEY_BLOCK_DND, nextDnd).apply();
            runWorker(() -> {
                if (ShizukuHolder.hasPermission()) {
                    String dndCmd = nextDnd
                            ? "cmd notification set_dnd on 2>/dev/null || settings put global zen_mode 1"
                            : "cmd notification set_dnd off 2>/dev/null || settings put global zen_mode 0";
                    ShizukuHolder.exec(this, dndCmd);
                } else {
                    applyDndStandalone(nextDnd);
                }
            });
            closeSidebar();
            openSidebar();
        });

        TextView stopBgBtn = makeActionButton("Close\nBG Apps", "#102033", "#553B82F6", "#60A5FA");
        stopBgBtn.setOnClickListener(v -> {
            if (statusNoteView != null) {
                statusNoteView.setText("Closing running background apps...");
            }
            runWorker(() -> {
                boolean hasShizuku = ShizukuHolder.hasPermission();
                Set<String> thirdParty = hasShizuku ? fetchThirdPartyPackages() : fetchNonSystemPackagesNoShizuku();
                if (thirdParty.isEmpty()) {
                    thirdParty = fetchNonSystemPackagesNoShizuku();
                }
                Set<String> skip = new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES));
                skip.add(getPackageName());
                if (currentActiveGamePkg != null) skip.add(currentActiveGamePkg);
                RamClearResult ram = clearBackgroundRam(thirdParty, skip, hasShizuku);
                final String msg = ram.freedBytes >= 1024L
                        ? "Trimmed " + ram.killedApps + " app(s) · +" + formatBytesShort(ram.freedBytes) + " RAM"
                        : "Trimmed " + ram.killedApps + " app(s) · Protected kept";
                mainHandler.post(() -> {
                    if (ramValueView != null) ramValueView.setText(getFreeRamText());
                    if (statusNoteView != null) {
                        statusNoteView.setText(msg);
                    }
                });
            });
        });

        LinearLayout.LayoutParams tLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp1.rightMargin = dp(5);
        LinearLayout.LayoutParams tLp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp2.rightMargin = dp(5);
        LinearLayout.LayoutParams tLp3 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tilesRow.addView(clearBtn, tLp1);
        tilesRow.addView(dndBtn, tLp2);
        tilesRow.addView(stopBgBtn, tLp3);

        // Slim Single-Column Vivo Box Grid: Telemetry -> Performance Mode -> Quick Tools -> Refresh Cap
        panel.addView(metricsRow);
        addSectionLabel(panel, "Performance Mode");
        panel.addView(modeRow);
        addSectionLabel(panel, "Quick Tools");
        panel.addView(tilesRow);
        addSectionLabel(panel, "Refresh Cap");
        panel.addView(hzRow);

        statusNoteView = new TextView(this);
        statusNoteView.setText("Protected & system apps skipped");
        statusNoteView.setTextColor(Color.parseColor("#94A3B8"));
        statusNoteView.setTextSize(9);
        statusNoteView.setPadding(0, dp(7), 0, 0);
        panel.addView(statusNoteView);

        scroll.addView(panel);

        int panelWidth = Math.min(dp(286), Math.round(screenW * 0.82f));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                panelWidth,
                WindowManager.LayoutParams.WRAP_CONTENT
        );
        panelLp.gravity = Gravity.CENTER_VERTICAL;
        root.addView(scroll, panelLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.START | Gravity.TOP;

        try {
            windowManager.addView(root, lp);
            scrimAndSidebarRoot = root;
            startChoreographerFpsLoop();
        } catch (Exception ignored) {
            sidebarVisible = false;
        }
    }

    private void closeSidebar() {
        sidebarVisible = false;
        choreographerActive = false;
        if (scrimAndSidebarRoot != null && windowManager != null) {
            try {
                windowManager.removeView(scrimAndSidebarRoot);
            } catch (Exception ignored) {
            }
            scrimAndSidebarRoot = null;
        }
    }

    private void removeAllOverlays() {
        capsuleGeneration.incrementAndGet();
        cancelCapsuleTasks();
        closeSidebar();
        if (edgeHandleView != null && windowManager != null) {
            try {
                windowManager.removeView(edgeHandleView);
            } catch (Exception ignored) {
            }
            edgeHandleView = null;
        }
        removeBoostCapsuleImmediate();
    }

    private void startChoreographerFpsLoop() {
        if (choreographerActive) return;
        choreographerActive = true;
        lastFpsSampleNs = System.nanoTime();
        frameCounter = 0;

        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (!choreographerActive || !sidebarVisible) return;
                frameCounter++;
                long elapsedNs = frameTimeNanos - lastFpsSampleNs;
                if (elapsedNs >= 500_000_000L) {
                    int cap = prefs().getInt(KEY_REFRESH_TARGET, 60);
                    int measured = Math.round((frameCounter * 1_000_000_000f) / elapsedNs);
                    latestFps = Math.min(cap, Math.max(1, measured));
                    frameCounter = 0;
                    lastFpsSampleNs = frameTimeNanos;
                    if (fpsValueView != null) {
                        fpsValueView.setText(String.valueOf(latestFps));
                    }
                    if (ramValueView != null) {
                        ramValueView.setText(getFreeRamText());
                    }
                    if (timeValueView != null) {
                        timeValueView.setText(getCurrentTimeText());
                    }
                    if (batteryValueView != null) {
                        batteryValueView.setText(getBatteryText());
                    }
                    int batTempNow = getBatteryTempC();
                    if (batTempValueView != null) {
                        batTempValueView.setText(batTempNow + "°");
                    }
                    if (cpuTempValueView != null) {
                        String curMode = prefs().getString(KEY_MODE, "balanced");
                        cpuTempValueView.setText(getCpuTempC(curMode, batTempNow) + "°");
                    }
                }
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }

    private LinearLayout makeDialBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(2), dp(4), dp(2), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0C1219"));
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), Color.parseColor("#18FFFFFF"));
        box.setBackground(bg);
        return box;
    }

    private TextView addTempCircle(
            LinearLayout parent,
            String label,
            String value,
            int accentColor,
            boolean addBottomGap
    ) {
        int size = dp(36);
        LinearLayout circle = new LinearLayout(this);
        circle.setOrientation(LinearLayout.VERTICAL);
        circle.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        int tint = Color.argb(36, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        int stroke = Color.argb(190, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        bg.setColor(tint);
        bg.setStroke(dp(1), stroke);
        circle.setBackground(bg);

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextColor(Color.WHITE);
        val.setTextSize(9.5f);
        val.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        val.setIncludeFontPadding(false);
        circle.addView(val);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(accentColor);
        lbl.setTextSize(6.5f);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setIncludeFontPadding(false);
        circle.addView(lbl);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        if (addBottomGap) lp.bottomMargin = dp(4);
        parent.addView(circle, lp);
        return val;
    }

    private int getBatteryTempC() {
        try {
            Intent status = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (status != null) {
                int tenths = status.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                if (tenths > 0) {
                    return Math.round(tenths / 10f);
                }
            }
        } catch (Exception ignored) {
        }
        return 34;
    }

    private int getCpuTempC(String mode, int batteryTempFallback) {
        String[] zones = new String[]{
                "/sys/class/thermal/thermal_zone0/temp",
                "/sys/class/thermal/thermal_zone1/temp"
        };
        for (String path : zones) {
            try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(path))) {
                String line = br.readLine();
                if (line != null) {
                    float raw = Float.parseFloat(line.trim());
                    float celsius = raw > 1000f ? raw / 1000f : raw;
                    if (celsius >= 20f && celsius <= 105f) {
                        return Math.round(celsius);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        int offset = "monster".equals(mode) ? 10 : ("balanced".equals(mode) ? 6 : 3);
        return batteryTempFallback + offset;
    }

    private TextView addInlineStatChip(
            LinearLayout parent,
            String label,
            String value,
            String fgHex,
            String bgHex,
            String borderHex,
            boolean isBottom
    ) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), dp(4), dp(12), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(6));
        bg.setStroke(dp(1), Color.parseColor(borderHex));
        chip.setBackground(bg);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(Color.parseColor(isBottom ? "#CBD5E1" : "#94A3B8"));
        lbl.setTextSize(8.5f);
        lbl.setAllCaps(true);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lblLp.rightMargin = dp(6);
        chip.addView(lbl, lblLp);

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextColor(Color.parseColor(fgHex));
        val.setTextSize(11.5f);
        val.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        chip.addView(val);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        parent.addView(chip, lp);
        return val;
    }

    private final class CircularDialView extends View {
        private final String label;
        private final int percent;
        private final int arcColor;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();

        CircularDialView(Context context, String label, int percent, int arcColor) {
            super(context);
            this.label = label;
            this.percent = Math.max(0, Math.min(100, percent));
            this.arcColor = arcColor;

            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeWidth(dp(4));
            trackPaint.setColor(Color.parseColor("#18FFFFFF"));

            tickPaint.setStyle(Paint.Style.STROKE);
            tickPaint.setStrokeWidth(dp(1));
            tickPaint.setColor(Color.parseColor("#2EFFFFFF"));
            tickPaint.setPathEffect(new DashPathEffect(new float[]{dp(2), dp(3)}, 0));

            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeWidth(dp(4));
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setColor(arcColor);

            valuePaint.setColor(Color.WHITE);
            valuePaint.setTextAlign(Paint.Align.CENTER);
            valuePaint.setTypeface(Typeface.MONOSPACE);
            valuePaint.setFakeBoldText(true);
            valuePaint.setTextSize(dp(11));

            labelPaint.setColor(Color.parseColor("#94A3B8"));
            labelPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(dp(8));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float pad = dp(4);
            float size = Math.min(w, h) - pad * 2f;
            float left = (w - size) / 2f;
            float top = (h - size) / 2f;
            oval.set(left, top, left + size, top + size);

            canvas.drawOval(oval, trackPaint);

            float innerInset = dp(6);
            canvas.drawOval(
                    left + innerInset,
                    top + innerInset,
                    left + size - innerInset,
                    top + size - innerInset,
                    tickPaint
            );

            float sweep = 360f * (percent / 100f);
            canvas.drawArc(oval, -90f, sweep, false, arcPaint);

            float cx = w / 2f;
            float cy = h / 2f;
            canvas.drawText(percent + "%", cx, cy + dp(1), valuePaint);
            canvas.drawText(label, cx, cy + dp(11), labelPaint);
        }
    }

    private void addSectionLabel(LinearLayout parent, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(Color.parseColor("#94A3B8"));
        label.setTextSize(10);
        label.setPadding(0, dp(9), 0, dp(5));
        parent.addView(label);
    }

    private TextView makeActionButton(String title, String bgHex, String borderHex, String fgHex) {
        TextView btn = new TextView(this);
        btn.setText(title);
        btn.setTextColor(Color.parseColor(fgHex));
        btn.setTextSize(10);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(6), dp(9), dp(6), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(9));
        bg.setStroke(dp(1), Color.parseColor(borderHex));
        btn.setBackground(bg);
        return btn;
    }

    private String getFreeRamText() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long mb = mi.availMem / (1024L * 1024L);
            return mb + "M";
        } catch (Exception e) {
            return "--";
        }
    }

    private String getCurrentTimeText() {
        return new SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date());
    }

    private String getBatteryText() {
        try {
            Intent status = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int pct = -1;
            boolean charging = false;
            if (status != null) {
                int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) {
                    pct = Math.round((level * 100f) / scale);
                }
                int plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                charging = plugged != 0;
            }
            if (pct < 0) {
                BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
                if (bm != null) {
                    pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                }
            }
            if (pct >= 0) {
                return pct + "%" + (charging ? "+" : "");
            }
        } catch (Exception ignored) {
        }
        return "--%";
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "A2 Tune Auto-Watcher",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            channel.setDescription("Keeps A2 Tune active in the background while gaming.");
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                        ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                        : PendingIntent.FLAG_UPDATE_CURRENT
        );
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setContentTitle("A2 Tune · Shizuku Watcher")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        } else {
            builder.setPriority(Notification.PRIORITY_HIGH);
        }
        return builder.build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(text));
        }
    }
}
