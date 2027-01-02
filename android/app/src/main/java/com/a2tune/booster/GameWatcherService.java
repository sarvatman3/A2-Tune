package com.a2tune.booster;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.ApplicationExitInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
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
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
    public static final String KEY_DISABLE_RAM_EXTENSION = "disable_ram_extension";
    public static final String KEY_BLOCK_DND = "block_notifications_dnd";
    public static final String KEY_CLEAR_RAM_ON_BOOST = "clear_ram_on_boost";
    public static final String KEY_RAM_GUARD = "ram_guard_enabled";
    public static final String KEY_SHOW_FPS = "show_fps";
    public static final String KEY_SHOW_RAM = "show_ram";
    public static final String KEY_SHOW_CPU_TEMP = "show_cpu_temp";
    public static final String KEY_SHOW_BATTERY_TEMP = "show_battery_temp";
    public static final String KEY_SHOW_BATTERY_STATUS = "show_battery_status";
    public static final String KEY_SHOW_CLOCK = "show_clock";
    private static final String KEY_MONSTER_APPLIED = "monster_tweaks_applied";
    private static final String KEY_SAVED_ALWAYS_FINISH = "saved_always_finish_activities";
    private static final String KEY_SAVED_MASTER_SYNC = "saved_master_sync";
    private static final String KEY_FOCUS_APPLIED = "focus_mode_applied";
    private static final String KEY_FOCUS_WELLBEING_TOGGLED = "focus_wellbeing_toggled";
    private static final String KEY_FOCUS_TEMP_TILE = "focus_wellbeing_temp_tile";
    private static final String KEY_FOCUS_SUSPENDED_PACKAGES = "focus_suspended_packages";
    private static final String KEY_SAVED_ZEN_MODE = "saved_zen_mode";
    private static final String KEY_SAVED_INTERRUPTION_FILTER = "saved_interruption_filter";
    private static final String KEY_SAVED_HEADS_UP = "saved_heads_up";

    private static final String WELLBEING_PACKAGE = "com.google.android.apps.wellbeing";
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final String WELLBEING_FOCUS_TILE =
            "com.google.android.apps.wellbeing/com.google.android.apps.wellbeing.focusmode.quicksettings.FocusModeTileService";

    public static final String ACTION_RELOAD_CONFIG = "com.a2tune.booster.ACTION_RELOAD_CONFIG";
    private static final String CHANNEL_ID = "a2_tune_watcher_v2";
    private static final int NOTIFICATION_ID = 4201;
    private static final int WATCHDOG_ALARM_REQ = 4203;
    private static final long MIN_LAUNCH_GRACE_MS = 4500L;
    private static final int EXIT_CONFIRM_REQUIRED = 4;
    private static final Pattern PKG_PATTERN = Pattern.compile("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/");
    private static final Pattern SAFE_PKG = Pattern.compile("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$");

    private static volatile boolean running = false;
    private static volatile String currentActiveGamePkg = null;
    private static volatile String lastBoostedGamePkg = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger capsuleGeneration = new AtomicInteger(0);
    private final AtomicLong activeSessionToken = new AtomicLong(0L);
    private final List<Runnable> capsuleCallbacks = new ArrayList<>();
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> pendingPhase2Future;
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
    private TempCircleView cpuTempValueView;
    private TempCircleView batTempValueView;
    private TextView statusNoteView;
    private CircularDialView cpuDialView;
    private CircularDialView gpuDialView;

    private boolean sidebarVisible = false;
    private boolean sidebarClosing = false;
    private View sidebarScrollView;
    private boolean choreographerActive = false;
    private boolean dndActivatedByBooster = false;
    private volatile boolean selfWhitelisted = false;
    private volatile boolean togglingFocusTile = false;
    private long lastFpsSampleNs = 0L;
    private int frameCounter = 0;
    private int latestFps = 60;
    private int nullInGamePolls = 0;
    private int exitConfirmPolls = 0;
    private long gameActivatedElapsedMs = 0L;
    private String lastUsageForegroundPkg = null;
    private boolean lastUsagePkgPaused = false;
    private long lastUsageEventTs = 0L;
    private String cachedLibraryRaw = null;
    private Set<String> cachedLibrarySet = new HashSet<>();
    private long lastSidebarCpuTotal = -1L;
    private long lastSidebarCpuIdle = -1L;
    private long lastConfigFileMod = -1L;
    private long lastRuntimeHeartbeatMs = 0L;
    private long lastWatchdogRefreshMs = 0L;
    private long lastDumpsysFallbackMs = 0L;
    private volatile long lastGpuShizukuPollMs = 0L;
    private volatile int lastGpuShizukuValue = -1;
    private volatile boolean gpuPollInFlight = false;
    private volatile boolean lastFocusTileSucceeded = false;
    private String lastTopNonGameCandidate = null;
    private boolean bgServicesExpanded = false;
    private LinearLayout bgServicesContainer = null;
    private TextView ramGuardToggleView = null;
    private volatile boolean startupRecoveryDone = false;
    private volatile long lastRamGuardCheckMs = 0L;
    private volatile long lastRamGuardTriggerMs = 0L;
    private volatile boolean ramGuardRunning = false;
    private volatile long ramGuardSessionFreedMb = 0L;
    private static final long RAM_GUARD_THRESHOLD_MB = 420L;
    private static final long RAM_GUARD_CHECK_INTERVAL_MS = 10_000L;
    private static final long RAM_GUARD_COOLDOWN_MS = 25_000L;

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
        startupRecoveryDone = false;
        WatcherConfigStore.applyFileToPrefs(this, prefs());
        lastConfigFileMod = WatcherConfigStore.getConfigLastModified(this);
        final WatcherConfigStore.WatcherRuntimeState prevRt = WatcherConfigStore.readRuntimeState(this);
        final long sessionAgeMs = prevRt.updatedAtMs > 0L
                ? Math.max(0L, System.currentTimeMillis() - prevRt.updatedAtMs)
                : Long.MAX_VALUE;
        final boolean recentActiveSession = prevRt.activeGamePkg != null && sessionAgeMs < 120_000L;

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createNotificationChannel();
        startForegroundCompat(
                recentActiveSession
                        ? "Checking session · " + prevRt.activeGamePkg
                        : "Standby · Booster ready"
        );
        // Mark :watcher alive immediately while recovery determines whether a game is still running
        WatcherConfigStore.writeRuntimeState(this, true, currentActiveGamePkg);
        lastRuntimeHeartbeatMs = System.currentTimeMillis();

        workerExecutor = Executors.newSingleThreadExecutor();
        ShizukuHolder.prewarmAsync(this);
        workerExecutor.execute(() -> {
            try {
                ensureSelfWhitelistedOnce();
                boolean hasShizuku = ShizukuHolder.hasPermission(this);
                Set<String> library = getCachedLibrarySet();
                String topPkg = getTopForegroundPackage();

                // Check if :watcher was restarted by Android 13 Go LMK while the game is still running
                String reattachPkg = null;
                if (isLibraryGame(topPkg, library)) {
                    reattachPkg = topPkg;
                } else if (recentActiveSession
                        && isLibraryGame(prevRt.activeGamePkg, library)
                        && isGameProcessStillAlive(prevRt.activeGamePkg)
                        && (topPkg == null
                        || isTransientInGamePackage(topPkg)
                        || isSameGameFamily(topPkg, prevRt.activeGamePkg))) {
                    reattachPkg = prevRt.activeGamePkg;
                }

                String exitInfoSummary = describeLastWatcherExitReason();
                long ageSec = sessionAgeMs < Long.MAX_VALUE ? (sessionAgeMs / 1000L) : -1L;

                if (reattachPkg != null) {
                    MainActivity.releaseWebViewIfBackground();
                    currentActiveGamePkg = reattachPkg;
                    lastBoostedGamePkg = reattachPkg;
                    lastUsageForegroundPkg = reattachPkg;
                    lastUsagePkgPaused = false;
                    gameActivatedElapsedMs = SystemClock.elapsedRealtime();
                    WatcherConfigStore.writeRuntimeState(this, true, reattachPkg);
                    BugReportStore.recordBug(
                            this,
                            "HALFWAY_STOP_LMK_RECOVERED",
                            "Watcher restarted by Android Go LMK mid-game and re-attached",
                            "Re-attached to " + reattachPkg + " (topPkg=" + topPkg + ", shizuku=" + hasShizuku
                                    + ", age=" + ageSec + "s, " + exitInfoSummary + ")",
                            prefs().getString(KEY_MODE, "balanced"),
                            reattachPkg
                    );
                    updateNotification("Booster active · " + reattachPkg);
                    mainHandler.post(this::attachEdgeHandle);
                    if (!prefs().getBoolean(KEY_FOCUS_APPLIED, false)
                            || (hasShizuku && !prefs().getBoolean(KEY_FOCUS_WELLBEING_TOGGLED, false))) {
                        Set<String> protectedSet = buildCoreProtectedSet(
                                new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES)),
                                reattachPkg
                        );
                        enableFocusModeAuto(reattachPkg, protectedSet, readStringArrayPref(KEY_RESTRICTED_PACKAGES), hasShizuku);
                    }
                } else if (currentActiveGamePkg == null) {
                    if (recentActiveSession && prevRt.activeGamePkg != null) {
                        boolean gameAlive = isGameProcessStillAlive(prevRt.activeGamePkg);
                        boolean userReturnedToApp = getPackageName().equals(topPkg);
                        boolean cleanExitReason = exitInfoSummary.contains("exit=EXIT_SELF")
                                || exitInfoSummary.contains("exit=USER_REQUESTED");
                        if (gameAlive || !cleanExitReason || !userReturnedToApp || ageSec < 30L) {
                            BugReportStore.recordBug(
                                    this,
                                    "HALFWAY_STOP_WATCHER_DIED",
                                    "Watcher process restarted while " + prevRt.activeGamePkg + " had been active",
                                    "On restart topPkg=" + topPkg + ", gameAlive=" + gameAlive
                                            + ", shizuku=" + hasShizuku + ", age=" + ageSec + "s, " + exitInfoSummary,
                                    prefs().getString(KEY_MODE, "balanced"),
                                    prevRt.activeGamePkg
                            );
                        }
                    }
                    WatcherConfigStore.writeRuntimeState(this, true, null);
                    updateNotification("Standby · Booster ready");
                    String currentMode = prefs().getString(KEY_MODE, "balanced");
                    if (prefs().getBoolean(KEY_MONSTER_APPLIED, false) && !"monster".equals(currentMode)) {
                        restoreMonsterActivityAndSyncTweaks(hasShizuku);
                    }
                    if (prefs().getBoolean(KEY_FOCUS_APPLIED, false)) {
                        disableFocusModeAuto(hasShizuku);
                    }
                }
            } finally {
                startupRecoveryDone = true;
            }
        });

        armWatchdogAlarm(50_000L);
        WatcherKeepAliveJobService.schedulePeriodic(this);
        scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(this::pollForegroundGame, 500, 750, TimeUnit.MILLISECONDS);
    }

    private void startForegroundCompat(String text) {
        Notification notification = buildNotification(text);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable ignored) {
            try {
                startForeground(NOTIFICATION_ID, notification);
            } catch (Throwable ignored2) {
            }
        }
    }

    private String describeLastWatcherExitReason() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return "exit=UNAVAILABLE(SDK<30)";
        }
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return "exit=NO_AM";
            }
            List<ApplicationExitInfo> reasons = am.getHistoricalProcessExitReasons(getPackageName(), 0, 8);
            if (reasons == null || reasons.isEmpty()) {
                return "exit=NONE";
            }
            String mainProc = getPackageName();
            ApplicationExitInfo match = null;
            for (ApplicationExitInfo info : reasons) {
                if (info == null) continue;
                String pn = info.getProcessName();
                if (mainProc.equals(pn) || (pn != null && pn.endsWith(":watcher"))) {
                    match = info;
                    break;
                }
            }
            if (match == null) {
                match = reasons.get(0);
            }
            String reasonLabel = mapExitReasonCode(match.getReason());
            long pssMb = match.getPss() / 1024L;
            long rssMb = match.getRss() / 1024L;
            String desc = match.getDescription();
            if (desc != null) {
                desc = desc.replace('\n', ' ').trim();
                if (desc.length() > 64) {
                    desc = desc.substring(0, 64);
                }
            }
            return "exit=" + reasonLabel
                    + "(pss=" + pssMb + "MB,rss=" + rssMb + "MB"
                    + (desc != null && !desc.isEmpty() ? ",desc=" + desc : "")
                    + ")";
        } catch (Throwable t) {
            return "exit=ERR(" + t.getClass().getSimpleName() + ")";
        }
    }

    private static String mapExitReasonCode(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "EXIT_SELF";
            case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY";
            case ApplicationExitInfo.REASON_CRASH: return "CRASH";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
            case ApplicationExitInfo.REASON_ANR: return "ANR";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INIT_FAILURE";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "PERM_CHANGE";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "EXCESSIVE_RESOURCE";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "USER_STOPPED";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "DEPENDENCY_DIED";
            case ApplicationExitInfo.REASON_OTHER: return "OTHER";
            case 14: return "FREEZER";
            default: return "UNKNOWN_" + reason;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String prevMode = prefs().getString(KEY_MODE, "balanced");
        WatcherConfigStore.applyFileToPrefs(this, prefs());
        lastConfigFileMod = WatcherConfigStore.getConfigLastModified(this);
        String nextMode = prefs().getString(KEY_MODE, "balanced");

        if (!isWatcherActive()) {
            cancelWatchdogAlarm();
            WatcherKeepAliveJobService.cancelAll(this);
            stopSelf();
            return START_NOT_STICKY;
        }

        WatcherConfigStore.writeRuntimeState(this, true, currentActiveGamePkg);
        lastRuntimeHeartbeatMs = System.currentTimeMillis();
        armWatchdogAlarm(45_000L);
        WatcherKeepAliveJobService.schedulePeriodic(this);
        updateNotification(currentActiveGamePkg != null
                ? "Booster active · " + currentActiveGamePkg
                : "Standby · Booster ready");

        if (intent != null && ACTION_RELOAD_CONFIG.equals(intent.getAction())
                && (!prevMode.equals(nextMode) || "monster".equals(nextMode))) {
            if (currentActiveGamePkg != null) {
                final String activePkg = currentActiveGamePkg;
                runWorker(() -> activateGameMode(activePkg, -1, activeSessionToken.get()));
            } else {
                final String targetMode = nextMode;
                runWorker(() -> syncDeveloperDontKeepActivities(this, targetMode, ShizukuHolder.hasPermission(this)));
            }
        }

        if (workerExecutor != null && !workerExecutor.isShutdown() && !selfWhitelisted) {
            workerExecutor.execute(() -> {
                try {
                    ensureSelfWhitelistedOnce();
                } catch (Throwable ignored) {
                }
            });
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (isWatcherActive()) {
            armWatchdogAlarm(500L);
            WatcherKeepAliveJobService.scheduleImmediateRevive(this, 600L);
            try {
                Intent revive = new Intent(getApplicationContext(), WatcherRestartReceiver.class);
                revive.setAction(WatcherRestartReceiver.ACTION_RESTART_WATCHER);
                sendBroadcast(revive);
            } catch (Exception ignored) {
            }
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Do NOT clear lastUsageForegroundPkg here: Android 13 Go Edition fires TRIM_MEMORY_RUNNING_LOW
        // continuously while Free Fire runs on 2 GB RAM, and clearing foreground tracking triggers false exits.
        if (!sidebarVisible && bgServicesContainer != null) {
            mainHandler.post(() -> {
                if (!sidebarVisible && bgServicesContainer != null) {
                    bgServicesContainer.removeAllViews();
                    bgServicesContainer = null;
                }
            });
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        activeSessionToken.incrementAndGet();
        cancelPendingPhase2();
        final boolean watcherWanted = isWatcherActive();
        final String pkg = currentActiveGamePkg;
        final boolean midGameRevive = watcherWanted && pkg != null && isGameProcessStillAlive(pkg);

        currentActiveGamePkg = null;
        if (!midGameRevive) {
            lastBoostedGamePkg = null;
            WatcherConfigStore.writeRuntimeState(this, false, null);
            if (pkg != null
                    || prefs().getBoolean(KEY_MONSTER_APPLIED, false)
                    || prefs().getBoolean(KEY_FOCUS_APPLIED, false)) {
                if (pkg != null) {
                    mainHandler.post(() -> Toast.makeText(
                            getApplicationContext(),
                            "Booster stopped · Focus Mode OFF",
                            Toast.LENGTH_SHORT
                    ).show());
                }
                ExecutorService cleanup = Executors.newSingleThreadExecutor();
                cleanup.execute(() -> {
                    try {
                        deactivateGameMode(pkg);
                    } finally {
                        cleanup.shutdown();
                    }
                });
            }
        } else {
            // Preserve Focus Mode and active session while Watchdog / JobService revives :watcher mid-game
            WatcherConfigStore.writeRuntimeState(this, true, pkg);
        }

        if (watcherWanted) {
            armWatchdogAlarm(midGameRevive ? 500L : 800L);
            WatcherKeepAliveJobService.scheduleImmediateRevive(this, midGameRevive ? 500L : 800L);
            try {
                Intent revive = new Intent(getApplicationContext(), WatcherRestartReceiver.class);
                revive.setAction(WatcherRestartReceiver.ACTION_RESTART_WATCHER);
                sendBroadcast(revive);
            } catch (Exception ignored) {
            }
        } else {
            cancelWatchdogAlarm();
            WatcherKeepAliveJobService.cancelAll(this);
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

    private boolean isWatcherActive() {
        return WatcherConfigStore.isWatcherEnabledFromFile(
                this,
                prefs().getBoolean(KEY_WATCHER_ENABLED, false)
        );
    }

    private void armWatchdogAlarm(long delayMs) {
        try {
            Intent restartIntent = new Intent(getApplicationContext(), WatcherRestartReceiver.class);
            restartIntent.setAction(WatcherRestartReceiver.ACTION_RESTART_WATCHER);
            PendingIntent pi = PendingIntent.getBroadcast(
                    getApplicationContext(),
                    WATCHDOG_ALARM_REQ,
                    restartIntent,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                            ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                            : PendingIntent.FLAG_UPDATE_CURRENT
            );
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                long triggerAt = SystemClock.elapsedRealtime() + Math.max(500L, delayMs);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (am.canScheduleExactAlarms()) {
                        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                    } else {
                        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void cancelWatchdogAlarm() {
        try {
            Intent restartIntent = new Intent(getApplicationContext(), WatcherRestartReceiver.class);
            restartIntent.setAction(WatcherRestartReceiver.ACTION_RESTART_WATCHER);
            PendingIntent pi = PendingIntent.getBroadcast(
                    getApplicationContext(),
                    WATCHDOG_ALARM_REQ,
                    restartIntent,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                            ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE
                            : PendingIntent.FLAG_NO_CREATE
            );
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null && pi != null) {
                am.cancel(pi);
            }
        } catch (Exception ignored) {
        }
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
                closeSidebarImmediate();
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

    private void cancelPendingPhase2() {
        ScheduledFuture<?> f = pendingPhase2Future;
        if (f != null) {
            try {
                f.cancel(false);
            } catch (Exception ignored) {
            }
            pendingPhase2Future = null;
        }
    }

    private String getDefaultInputMethodPackage() {
        try {
            String ime = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && !ime.isEmpty()) {
                int slash = ime.indexOf('/');
                String pkg = slash > 0 ? ime.substring(0, slash) : ime;
                if (SAFE_PKG.matcher(pkg).matches()) {
                    return pkg;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String getDefaultLauncherPackage() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                String pkg = ri.activityInfo.packageName;
                if (SAFE_PKG.matcher(pkg).matches() && !"android".equals(pkg)) {
                    return pkg;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private boolean isTransientInGamePackage(String pkg) {
        if (pkg == null) return false;
        if ("android".equals(pkg)
                || "com.android.systemui".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg)
                || "com.android.packageinstaller".equals(pkg)
                || "com.google.android.packageinstaller".equals(pkg)
                || "com.google.android.gms".equals(pkg)
                || "com.google.android.play.games".equals(pkg)
                || "com.android.vending".equals(pkg)
                || "com.google.android.webview".equals(pkg)
                || "com.android.webview".equals(pkg)
                || "com.miui.securitycenter".equals(pkg)
                || "com.miui.powerkeeper".equals(pkg)
                || "com.xiaomi.joyose".equals(pkg)
                || SHIZUKU_PACKAGE.equals(pkg)
                || WELLBEING_PACKAGE.equals(pkg)) {
            return true;
        }
        String imePkg = getDefaultInputMethodPackage();
        return imePkg != null && imePkg.equals(pkg);
    }

    @SuppressWarnings("deprecation")
    private boolean isGameProcessStillAlive(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null) {
                    for (ActivityManager.RunningAppProcessInfo pi : procs) {
                        if (pi.pkgList != null) {
                            for (String p : pi.pkgList) {
                                if (pkg.equals(p)) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (ShizukuHolder.hasPermission(this)) {
            String pid = ShizukuHolder.exec(this, "pidof " + pkg + " 2>/dev/null");
            if (pid == null || pid.startsWith("ERROR:") || pid.contains("[timeout")) {
                // During 100% CPU/GPU loading spikes pidof may stall/timeout; never falsely treat game as dead
                return true;
            }
            return !pid.trim().isEmpty();
        }
        return true;
    }

    private void pollForegroundGame() {
        try {
            if (!startupRecoveryDone) {
                return;
            }
            long nowMs = System.currentTimeMillis();
            if ((nowMs - lastRuntimeHeartbeatMs) >= 6_000L) {
                lastRuntimeHeartbeatMs = nowMs;
                WatcherConfigStore.writeRuntimeState(this, true, currentActiveGamePkg);
            }
            long watchdogIntervalMs = currentActiveGamePkg != null ? 20_000L : 35_000L;
            if ((nowMs - lastWatchdogRefreshMs) >= watchdogIntervalMs) {
                lastWatchdogRefreshMs = nowMs;
                armWatchdogAlarm(currentActiveGamePkg != null ? 28_000L : 50_000L);
            }
            long mod = WatcherConfigStore.getConfigLastModified(this);
            if (mod > 0L && mod != lastConfigFileMod) {
                WatcherConfigStore.applyFileToPrefs(this, prefs());
                lastConfigFileMod = mod;
            }
            if (!isWatcherActive()) {
                return;
            }
            if (currentActiveGamePkg != null
                    && !ramGuardRunning
                    && prefs().getBoolean(KEY_RAM_GUARD, true)
                    && (nowMs - lastRamGuardCheckMs) >= RAM_GUARD_CHECK_INTERVAL_MS) {
                lastRamGuardCheckMs = nowMs;
                long availMb = getAvailableRamBytes() / (1024L * 1024L);
                if (availMb > 0L
                        && availMb < RAM_GUARD_THRESHOLD_MB
                        && (nowMs - lastRamGuardTriggerMs) >= RAM_GUARD_COOLDOWN_MS) {
                    lastRamGuardTriggerMs = nowMs;
                    final String guardGamePkg = currentActiveGamePkg;
                    runWorker(() -> runRamGuardSweep(guardGamePkg));
                }
            }
            if (togglingFocusTile) {
                exitConfirmPolls = 0;
                nullInGamePolls = 0;
                return;
            }

            String topPkg = getTopForegroundPackage();

            if (topPkg == null) {
                if (currentActiveGamePkg != null) {
                    nullInGamePolls++;
                    // NEVER falsely stop Focus Mode/Booster on transient splash/Activity pause null gaps.
                    // Only recover if the game process itself is confirmed dead for ~8 seconds.
                    if (nullInGamePolls >= 12 && !isGameProcessStillAlive(currentActiveGamePkg)) {
                        triggerExitDeactivation(currentActiveGamePkg, "NULL_POLL_PROCESS_DEAD");
                    }
                }
                return;
            }
            nullInGamePolls = 0;

            if (currentActiveGamePkg != null && isTransientInGamePackage(topPkg)) {
                exitConfirmPolls = 0;
                return;
            }

            long sinceLaunchMs = SystemClock.elapsedRealtime() - gameActivatedElapsedMs;

            // If user explicitly returned to A2 Tune after launch settled, stop booster cleanly
            if (getPackageName().equals(topPkg)) {
                if (currentActiveGamePkg != null) {
                    if (sinceLaunchMs >= MIN_LAUNCH_GRACE_MS || exitConfirmPolls >= EXIT_CONFIRM_REQUIRED) {
                        triggerExitDeactivation(currentActiveGamePkg, "USER_RETURNED_A2TUNE");
                    } else {
                        exitConfirmPolls++;
                    }
                } else {
                    exitConfirmPolls = 0;
                }
                return;
            }

            Set<String> library = getCachedLibrarySet();
            boolean inLibrary = isLibraryGame(topPkg, library);

            if (inLibrary) {
                exitConfirmPolls = 0;
                if (!topPkg.equals(currentActiveGamePkg)) {
                    final boolean isSameGameRepeat = topPkg.equals(lastBoostedGamePkg);
                    final String previousGame = currentActiveGamePkg;
                    final long sessionToken = activeSessionToken.incrementAndGet();
                    cancelPendingPhase2();
                    currentActiveGamePkg = topPkg;
                    lastBoostedGamePkg = topPkg;
                    gameActivatedElapsedMs = SystemClock.elapsedRealtime();
                    WatcherConfigStore.writeRuntimeState(this, true, topPkg);
                    final String launchGamePkg = topPkg;
                    final String launchMode = prefs().getString(KEY_MODE, "balanced");
                    final int maxHz = getMaxSupportedRefreshRate();
                    final int gen = capsuleGeneration.incrementAndGet();
                    updateNotification("Booster active · Enabling Focus Mode · " + launchGamePkg);

                    mainHandler.post(() -> {
                        cancelCapsuleTasks();
                        if (!isSameGameRepeat) {
                            showStagedBoostCapsule(
                                    "A2 Tune activated · Applying tweaks...",
                                    shortAppLabel(launchGamePkg) + " · " + launchMode.toUpperCase(Locale.US) + " · Max " + maxHz + " Hz",
                                    0,
                                    Color.parseColor("#3B82F6"),
                                    gen
                            );
                            attachEdgeHandle();
                        }
                        scheduleCapsuleTask(() -> {
                            if (gen == capsuleGeneration.get()) {
                                hideBoostCapsuleAnimated();
                            }
                        }, 14000L);
                    });

                    runWorker(() -> {
                        if (sessionToken != activeSessionToken.get()) {
                            return;
                        }
                        if (previousGame != null && !previousGame.equals(launchGamePkg)) {
                            deactivateGameMode(previousGame);
                        }
                        if (sessionToken == activeSessionToken.get()) {
                            activateGameMode(launchGamePkg, isSameGameRepeat ? -1 : gen, sessionToken);
                        }
                    });
                }
            } else if (currentActiveGamePkg != null) {
                if (isSameGameFamily(topPkg, currentActiveGamePkg)) {
                    exitConfirmPolls = 0;
                    return;
                }
                lastTopNonGameCandidate = topPkg;
                exitConfirmPolls++;
                String launcherPkg = getDefaultLauncherPackage();
                boolean isHome = launcherPkg != null && launcherPkg.equals(topPkg);
                int requiredPolls = isHome ? EXIT_CONFIRM_REQUIRED : (EXIT_CONFIRM_REQUIRED + 4);
                if (exitConfirmPolls >= requiredPolls && sinceLaunchMs >= MIN_LAUNCH_GRACE_MS) {
                    // Double check Shizuku topResumedActivity / mResumedActivity before stopping if game process is still alive!
                    if (ShizukuHolder.hasPermission(this)) {
                        String actCheck = ShizukuHolder.exec(
                                this,
                                "dumpsys activity activities 2>/dev/null | grep -E \"topResumedActivity=|mResumedActivity=|mFocusedApp=\""
                        );
                        String confirmedTop = parseActivityTopPackage(actCheck);
                        if (confirmedTop != null && (confirmedTop.equals(currentActiveGamePkg)
                                || isSameGameFamily(confirmedTop, currentActiveGamePkg)
                                || isTransientInGamePackage(confirmedTop))) {
                            lastUsageForegroundPkg = confirmedTop;
                            lastUsagePkgPaused = false;
                            exitConfirmPolls = 0;
                            return;
                        }
                    }
                    if (!isHome && isGameProcessStillAlive(currentActiveGamePkg) && exitConfirmPolls < (EXIT_CONFIRM_REQUIRED + 8)) {
                        return;
                    }
                    triggerExitDeactivation(currentActiveGamePkg, "NON_GAME_FOREGROUND:" + topPkg);
                }
            } else {
                exitConfirmPolls = 0;
            }
        } catch (Throwable ignored) {
        }
    }

    private void triggerExitDeactivation(final String previousGame, final String reason) {
        final boolean stillAlive = previousGame != null && isGameProcessStillAlive(previousGame);
        final String launcherPkg = getDefaultLauncherPackage();
        final boolean expectedExit = "USER_RETURNED_A2TUNE".equals(reason)
                || (launcherPkg != null && ("NON_GAME_FOREGROUND:" + launcherPkg).equals(reason))
                || !stillAlive;
        if (!expectedExit) {
            BugReportStore.recordBug(
                    this,
                    "HALFWAY_STOP_EXIT",
                    "Booster deactivated while " + previousGame + " was still running",
                    "Reason=" + reason + ", lastNonGameTop=" + lastTopNonGameCandidate + ", launcher=" + launcherPkg,
                    prefs().getString(KEY_MODE, "balanced"),
                    previousGame
            );
        }
        activeSessionToken.incrementAndGet();
        cancelPendingPhase2();
        currentActiveGamePkg = null;
        lastBoostedGamePkg = null;
        exitConfirmPolls = 0;
        nullInGamePolls = 0;
        ramGuardSessionFreedMb = 0L;
        WatcherConfigStore.writeRuntimeState(this, true, null);
        showDeactivatedPrompt(previousGame);
        updateNotification("Standby · Booster ready");
        runWorker(() -> deactivateGameMode(previousGame));
    }

    private void showDeactivatedPrompt(String previousGamePkg) {
        final int gen = capsuleGeneration.incrementAndGet();
        final String label = previousGamePkg != null ? shortAppLabel(previousGamePkg) : "Game";
        mainHandler.post(() -> {
            cancelCapsuleTasks();
            removeInGameControlsOnly();
            showStagedBoostCapsule(
                    "Booster stopped · Focus Mode OFF",
                    label + " closed · Normal mode & notifications restored",
                    2,
                    Color.parseColor("#38BDF8"),
                    gen
            );
            scheduleCapsuleTask(() -> {
                if (gen == capsuleGeneration.get()) {
                    hideBoostCapsuleAnimated();
                }
            }, 2600L);
        });
    }

    private void runWorker(Runnable task) {
        if (workerExecutor != null && !workerExecutor.isShutdown()) {
            workerExecutor.execute(() -> {
                try {
                    task.run();
                } catch (Throwable ignored) {
                }
            });
        }
    }

    private void ensureSelfWhitelistedOnce() {
        if (selfWhitelisted || !ShizukuHolder.hasPermission(this)) {
            return;
        }
        String pkg = getPackageName();
        String out = ShizukuHolder.exec(
                this,
                "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
                        + "dumpsys deviceidle whitelist +" + WELLBEING_PACKAGE + " 2>/dev/null; "
                        + "dumpsys deviceidle whitelist +" + SHIZUKU_PACKAGE + " 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " START_FOREGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " INSTANT_APP_START_FOREGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " SCHEDULE_EXACT_ALARM allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore 2>/dev/null; "
                        + "cmd appops set " + pkg + " SYSTEM_ALERT_WINDOW allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " GET_USAGE_STATS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " ACCESS_NOTIFICATIONS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " WRITE_SECURE_SETTINGS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " 10008 allow 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.POST_NOTIFICATIONS 2>/dev/null; "
                        + "cmd notification allow_dnd " + pkg + " 2>/dev/null; "
                        + "am set-inactive " + pkg + " false 2>/dev/null; "
                        + "am set-standby-bucket " + pkg + " active 2>/dev/null; "
                        + "cmd activity set-bg-restriction-level " + pkg + " unrestricted 2>/dev/null"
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

    private boolean isSameGameFamily(String pkgA, String pkgB) {
        if (pkgA == null || pkgB == null) return false;
        if (pkgA.equals(pkgB)) return true;
        boolean aFf = pkgA.contains("freefire") || "com.garena.game.ffi".equals(pkgA);
        boolean bFf = pkgB.contains("freefire") || "com.garena.game.ffi".equals(pkgB);
        if (aFf && bFf) return true;
        boolean aBgmi = pkgA.contains("pubg") || pkgA.contains("imobile");
        boolean bBgmi = pkgB.contains("pubg") || pkgB.contains("imobile");
        return aBgmi && bBgmi;
    }

    private String getTopForegroundPackage() {
        long now = System.currentTimeMillis();
        // Method 1: UsageStatsManager with wide 25s window; ignore splash activity stops from the same package
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm != null) {
                long start = lastUsageEventTs > 0L
                        ? Math.max(now - 60_000L, Math.min(lastUsageEventTs - 2_500L, now - 25_000L))
                        : now - 120_000L;
                UsageEvents events = usm.queryEvents(start, now);
                if (events != null) {
                    UsageEvents.Event event = new UsageEvents.Event();
                    String lastResumed = null;
                    String lastResumedCls = null;
                    long lastResumedTs = 0L;
                    long maxTs = lastUsageEventTs;
                    while (events.hasNextEvent()) {
                        events.getNextEvent(event);
                        int type = event.getEventType();
                        long evTs = event.getTimeStamp();
                        String pkgName = event.getPackageName();
                        String clsName = event.getClassName();
                        if (pkgName == null || !SAFE_PKG.matcher(pkgName).matches()) {
                            continue;
                        }
                        if (evTs > maxTs && evTs <= now + 5_000L) {
                            maxTs = evTs;
                        }
                        if (type == UsageEvents.Event.ACTIVITY_RESUMED
                                || type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                            if (evTs >= lastResumedTs) {
                                lastResumed = pkgName;
                                lastResumedCls = clsName;
                                lastResumedTs = evTs;
                            }
                            if (pkgName.equals(lastUsageForegroundPkg)) {
                                lastUsagePkgPaused = false;
                            }
                        } else if (type == UsageEvents.Event.ACTIVITY_PAUSED
                                || type == UsageEvents.Event.MOVE_TO_BACKGROUND
                                || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                            String activePkg = lastResumed != null ? lastResumed : lastUsageForegroundPkg;
                            boolean sameActivityClass = lastResumedCls == null
                                    || clsName == null
                                    || clsName.equals(lastResumedCls);
                            if (pkgName.equals(activePkg) && evTs > lastResumedTs && sameActivityClass) {
                                lastUsagePkgPaused = true;
                            }
                        }
                    }
                    lastUsageEventTs = maxTs;
                    if (lastResumed != null) {
                        lastUsageForegroundPkg = lastResumed;
                        lastUsagePkgPaused = false;
                    }
                }

                if (lastUsageForegroundPkg == null && currentActiveGamePkg == null) {
                    List<UsageStats> stats = usm.queryUsageStats(
                            UsageStatsManager.INTERVAL_DAILY,
                            now - 10 * 60 * 1000L,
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
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        // Verify strictly via topResumedActivity= / mFocusedApp= (never mLastResumedActivity!) when paused or empty
        long cooldownMs = (lastUsagePkgPaused || lastUsageForegroundPkg == null) ? 1500L : 3500L;
        if (ShizukuHolder.hasPermission(this)
                && !togglingFocusTile
                && (lastUsagePkgPaused || lastUsageForegroundPkg == null)
                && (now - lastDumpsysFallbackMs) >= cooldownMs) {
            lastDumpsysFallbackMs = now;
            try {
                String out = ShizukuHolder.exec(
                        this,
                        "dumpsys activity activities 2>/dev/null | grep -E \"topResumedActivity=|mFocusedApp=\""
                );
                String pkg = parseActivityTopPackage(out);
                if (pkg == null) {
                    String winOut = ShizukuHolder.exec(
                            this,
                            "dumpsys window displays 2>/dev/null | grep -E \"mCurrentFocus=|mFocusedApp=\""
                    );
                    pkg = parseWindowFocusedPackage(winOut);
                }
                if (pkg != null) {
                    lastUsageForegroundPkg = pkg;
                    lastUsagePkgPaused = false;
                    return pkg;
                }
            } catch (Exception ignored) {
            }
        }

        if (lastUsageForegroundPkg != null) {
            return lastUsageForegroundPkg;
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

    private String parseActivityTopPackage(String dumpsysOutput) {
        if (dumpsysOutput == null || dumpsysOutput.isEmpty() || dumpsysOutput.startsWith("ERROR:")) {
            return null;
        }
        String focusedAppFallback = null;
        for (String line : dumpsysOutput.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.contains("LastResumed") || trimmed.endsWith("=null")) {
                continue;
            }
            if (trimmed.contains("topResumedActivity=") || trimmed.contains("mResumedActivity=")) {
                String p = parseTopPackage(trimmed);
                if (p != null) {
                    return p;
                }
            } else if (focusedAppFallback == null && trimmed.contains("mFocusedApp=")) {
                focusedAppFallback = parseTopPackage(trimmed);
            }
        }
        return focusedAppFallback;
    }

    private String parseWindowFocusedPackage(String dumpsysOutput) {
        if (dumpsysOutput == null || dumpsysOutput.isEmpty() || dumpsysOutput.startsWith("ERROR:")) {
            return null;
        }
        String fallback = null;
        for (String line : dumpsysOutput.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()
                    || trimmed.contains("=null")
                    || trimmed.contains("NotificationShade")
                    || trimmed.contains("StatusBar")
                    || trimmed.contains("ScreenDecor")) {
                continue;
            }
            if (trimmed.contains("mCurrentFocus=")) {
                String p = parseTopPackage(trimmed);
                if (p != null) {
                    return p;
                }
            } else if (fallback == null && trimmed.contains("mFocusedApp=")) {
                fallback = parseTopPackage(trimmed);
            }
        }
        return fallback;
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
        activateGameMode(gamePkg, -1, activeSessionToken.get());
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

    private static final class CleanupSummary {
        final int targetAppsCount;
        final int protectedSkipped;
        final int killedRamApps;
        final List<String> closedAppNames;
        final long freedCacheBytes;
        final long freedRamBytes;
        final boolean trimSucceeded;
        final boolean usedCacheOnly;

        CleanupSummary(
                int targetAppsCount,
                int protectedSkipped,
                int killedRamApps,
                List<String> closedAppNames,
                long freedCacheBytes,
                long freedRamBytes,
                boolean trimSucceeded,
                boolean usedCacheOnly
        ) {
            this.targetAppsCount = targetAppsCount;
            this.protectedSkipped = protectedSkipped;
            this.killedRamApps = killedRamApps;
            this.closedAppNames = closedAppNames;
            this.freedCacheBytes = freedCacheBytes;
            this.freedRamBytes = freedRamBytes;
            this.trimSucceeded = trimSucceeded;
            this.usedCacheOnly = usedCacheOnly;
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

    private void clearOwnAppCache() {
        try {
            if (getCacheDir() != null) {
                deleteDirContents(getCacheDir());
            }
            if (getExternalCacheDir() != null) {
                deleteDirContents(getExternalCacheDir());
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && getCodeCacheDir() != null) {
                deleteDirContents(getCodeCacheDir());
            }
        } catch (Exception ignored) {
        }
    }

    private Set<String> getRunningPackagesLocal() {
        Set<String> running = new HashSet<>();
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null) {
                    for (ActivityManager.RunningAppProcessInfo pi : procs) {
                        if (pi.pkgList != null) {
                            for (String p : pi.pkgList) {
                                if (SAFE_PKG.matcher(p).matches()) {
                                    running.add(p);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return running;
    }

    private int getMaxSupportedRefreshRate() {
        int maxHz = 60;
        try {
            if (windowManager != null) {
                Display display = windowManager.getDefaultDisplay();
                if (display != null) {
                    maxHz = Math.max(maxHz, Math.round(display.getRefreshRate()));
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        for (Display.Mode m : display.getSupportedModes()) {
                            maxHz = Math.max(maxHz, Math.round(m.getRefreshRate()));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return maxHz;
    }

    private CleanupSummary runUnifiedCacheAndRamCleanup(
            Set<String> thirdParty,
            Set<String> protectedSet,
            List<String> restrictedPackages,
            String activeGamePkg,
            boolean hasShizuku,
            boolean clearRam,
            boolean forceStopBgApps
    ) {
        return runUnifiedCacheAndRamCleanup(
                thirdParty,
                protectedSet,
                restrictedPackages,
                activeGamePkg,
                hasShizuku,
                clearRam,
                forceStopBgApps,
                false,
                true
        );
    }

    private CleanupSummary runUnifiedCacheAndRamCleanup(
            Set<String> thirdParty,
            Set<String> protectedSet,
            List<String> restrictedPackages,
            String activeGamePkg,
            boolean hasShizuku,
            boolean clearRam,
            boolean forceStopBgApps,
            boolean onlyStopRunningApps
    ) {
        return runUnifiedCacheAndRamCleanup(
                thirdParty,
                protectedSet,
                restrictedPackages,
                activeGamePkg,
                hasShizuku,
                clearRam,
                forceStopBgApps,
                onlyStopRunningApps,
                true
        );
    }

    private CleanupSummary runUnifiedCacheAndRamCleanup(
            Set<String> thirdParty,
            Set<String> protectedSet,
            List<String> restrictedPackages,
            String activeGamePkg,
            boolean hasShizuku,
            boolean clearRam,
            boolean forceStopBgApps,
            boolean onlyStopRunningApps,
            boolean runPerAppClearCache
    ) {
        long beforeRamBytes = getAvailableRamBytes();
        long beforeDataBytes = getAvailableDataBytes();

        int protectedSkipped = 0;
        List<String> targets = new ArrayList<>();
        for (String appPkg : thirdParty) {
            if (!SAFE_PKG.matcher(appPkg).matches()) continue;
            if (protectedSet.contains(appPkg)) {
                if (!appPkg.equals(getPackageName()) && (activeGamePkg == null || !appPkg.equals(activeGamePkg))) {
                    protectedSkipped++;
                }
                continue;
            }
            targets.add(appPkg);
        }

        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int killedRamApps = 0;
        if (clearRam && am != null) {
            for (String appPkg : targets) {
                try {
                    am.killBackgroundProcesses(appPkg);
                    killedRamApps++;
                } catch (Exception ignored) {
                }
            }
        }
        clearOwnAppCache();

        List<String> closedAppNames = new ArrayList<>();
        boolean trimOk = false;
        boolean usedCacheOnly = false;

        if (hasShizuku) {
            Set<String> runningBefore = new HashSet<>(getRunningPackagesLocal());
            if (forceStopBgApps) {
                runningBefore.addAll(fetchRunningProcesses());
            }
            for (String appPkg : targets) {
                if (runningBefore.contains(appPkg)) {
                    closedAppNames.add(shortAppLabel(appPkg));
                }
            }

            List<String> shizukuStopList = new ArrayList<>();
            for (String appPkg : targets) {
                if (!onlyStopRunningApps || runningBefore.contains(appPkg)) {
                    shizukuStopList.add(appPkg);
                }
            }

            StringBuilder targetSpaceList = new StringBuilder();
            for (String appPkg : shizukuStopList) {
                if (targetSpaceList.length() > 0) targetSpaceList.append(' ');
                targetSpaceList.append(appPkg);
            }

            StringBuilder restrictedSpaceList = new StringBuilder();
            if (restrictedPackages != null) {
                for (String appPkg : restrictedPackages) {
                    if (!SAFE_PKG.matcher(appPkg).matches() || protectedSet.contains(appPkg)) continue;
                    if (thirdParty.isEmpty() || thirdParty.contains(appPkg)) {
                        if (restrictedSpaceList.length() > 0) restrictedSpaceList.append(' ');
                        restrictedSpaceList.append(appPkg);
                    }
                }
            }

            StringBuilder sh = new StringBuilder();
            if (runPerAppClearCache) {
                sh.append("PM_HELP=$(pm help 2>&1); ");
                sh.append("HAS_CACHE_ONLY=0; case \"$PM_HELP\" in *--cache-only*) HAS_CACHE_ONLY=1 ;; esac; ");
            } else {
                sh.append("HAS_CACHE_ONLY=0; ");
            }

            if (targetSpaceList.length() > 0) {
                sh.append("TARGETS=\"").append(targetSpaceList).append("\"; ");
                sh.append("for app in $TARGETS; do ");
                if (forceStopBgApps || clearRam) {
                    sh.append("am force-stop \"$app\" 2>/dev/null; ");
                }
                sh.append("rm -rf \"/sdcard/Android/data/$app/cache/\"* \"/sdcard/Android/data/$app/code_cache/\"* ");
                sh.append("\"/storage/emulated/0/Android/data/$app/cache/\"* \"/storage/emulated/0/Android/data/$app/code_cache/\"* 2>/dev/null; ");
                if (runPerAppClearCache) {
                    sh.append("if [ \"$HAS_CACHE_ONLY\" = \"1\" ]; then ");
                    sh.append("(pm clear --cache-only --user 0 \"$app\" 2>/dev/null || pm clear --cache-only \"$app\" 2>/dev/null); ");
                    sh.append("fi; ");
                }
                sh.append("done; ");
            }

            if (restrictedSpaceList.length() > 0) {
                sh.append("for app in ").append(restrictedSpaceList).append("; do ");
                sh.append("cmd appops set \"$app\" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null; ");
                sh.append("am set-standby-bucket \"$app\" restricted 2>/dev/null; ");
                sh.append("am force-stop \"$app\" 2>/dev/null; ");
                sh.append("done; ");
            }

            // Single trim-caches call to avoid spiking system_server RAM/I/O while Free Fire loads on 2 GB Go Edition
            sh.append("(pm trim-caches 9223372036854775807 2>/dev/null || cmd package trim-caches 9223372036854775807 2>/dev/null); ");
            sh.append("echo \"A2_CACHE_ONLY=$HAS_CACHE_ONLY\"");

            String out = ShizukuHolder.exec(this, sh.toString());
            trimOk = out != null && !out.startsWith("ERROR:") && !out.toLowerCase(Locale.US).contains("exception");
            usedCacheOnly = out != null && out.contains("A2_CACHE_ONLY=1");
        }

        try {
            Thread.sleep(160L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }

        long afterDataBytes = getAvailableDataBytes();
        long afterRamBytes = getAvailableRamBytes();
        return new CleanupSummary(
                targets.size(),
                protectedSkipped,
                killedRamApps,
                closedAppNames,
                Math.max(0L, afterDataBytes - beforeDataBytes),
                Math.max(0L, afterRamBytes - beforeRamBytes),
                trimOk,
                usedCacheOnly
        );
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

    private Set<String> buildCoreProtectedSet(Set<String> userProtected, String activeGamePkg) {
        Set<String> core = new HashSet<>();
        if (userProtected != null) {
            core.addAll(userProtected);
        }
        core.add(getPackageName());
        if (activeGamePkg != null && SAFE_PKG.matcher(activeGamePkg).matches()) {
            core.add(activeGamePkg);
        }
        // CRITICAL: Never force-stop Shizuku (kills privileged channel mid-loop) or Digital Wellbeing (kills Focus Mode)
        core.add(SHIZUKU_PACKAGE);
        core.add("rikka.shizuku");
        core.add(WELLBEING_PACKAGE);
        core.add("com.google.android.gms");
        core.add("com.android.vending");
        core.add("com.google.android.play.games");
        core.add("com.google.android.webview");
        core.add("com.android.webview");
        core.add("com.android.systemui");
        core.add("com.miui.securitycenter");
        String imePkg = getDefaultInputMethodPackage();
        if (imePkg != null) core.add(imePkg);
        String launcherPkg = getDefaultLauncherPackage();
        if (launcherPkg != null) core.add(launcherPkg);
        return core;
    }

    private String toShortComponent(String comp) {
        if (comp == null) return "";
        int slash = comp.indexOf('/');
        if (slash <= 0 || slash >= comp.length() - 1) return comp;
        String pkg = comp.substring(0, slash);
        String cls = comp.substring(slash + 1);
        if (cls.startsWith(pkg + ".")) {
            return pkg + "/" + cls.substring(pkg.length());
        }
        return pkg + "/" + cls;
    }

    private String resolveWellbeingFocusTile() {
        try {
            PackageManager pm = getPackageManager();
            int flags = PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_ALL;
            Intent intent = new Intent("android.service.quicksettings.action.QS_TILE");
            intent.setPackage(WELLBEING_PACKAGE);
            List<ResolveInfo> list = pm.queryIntentServices(intent, flags);
            if (list == null || list.isEmpty()) {
                Intent anyIntent = new Intent("android.service.quicksettings.action.QS_TILE");
                list = pm.queryIntentServices(anyIntent, flags);
            }
            String disabledFallback = null;
            if (list != null) {
                for (ResolveInfo ri : list) {
                    if (ri.serviceInfo != null && ri.serviceInfo.packageName != null && ri.serviceInfo.name != null) {
                        String pkg = ri.serviceInfo.packageName;
                        String cls = ri.serviceInfo.name;
                        String lowPkg = pkg.toLowerCase(Locale.US);
                        String lowCls = cls.toLowerCase(Locale.US);
                        if ((WELLBEING_PACKAGE.equals(pkg) || lowPkg.contains("wellbeing") || lowPkg.contains("parent"))
                                && lowCls.contains("focus")) {
                            String comp = pkg + "/" + cls;
                            if (ri.serviceInfo.enabled) {
                                return comp;
                            }
                            if (disabledFallback == null) {
                                disabledFallback = comp;
                            }
                        }
                    }
                }
            }
            if (disabledFallback != null) {
                return disabledFallback;
            }
        } catch (Exception ignored) {
        }
        if (ShizukuHolder.hasPermission(this)) {
            String qsDump = ShizukuHolder.exec(
                    this,
                    "dumpsys package " + WELLBEING_PACKAGE + " 2>/dev/null | grep -i -E \"focus.*tile|FocusModeTile\""
            );
            if (qsDump != null && !qsDump.startsWith("ERROR:")) {
                Matcher m = Pattern.compile("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+/[a-zA-Z0-9_.$]+)").matcher(qsDump);
                if (m.find()) {
                    return m.group(1);
                }
            }
        }
        return WELLBEING_FOCUS_TILE;
    }

    /**
     * Parses `dumpsys statusbar` for the Digital Wellbeing Focus tile state.
     * Returns 2 = ACTIVE, 1 = INACTIVE, 0 = UNAVAILABLE, -1 = not present in Quick Settings.
     */
    private int queryWellbeingTileState(String tileComp) {
        String dump = ShizukuHolder.exec(this, "dumpsys statusbar 2>/dev/null");
        if (dump == null || dump.startsWith("ERROR:")) {
            return -1;
        }
        String classShort = "focusmodetileservice";
        if (tileComp != null) {
            int dot = tileComp.lastIndexOf('.');
            if (dot >= 0 && dot < tileComp.length() - 1) {
                classShort = tileComp.substring(dot + 1).toLowerCase(Locale.US);
            }
        }
        String[] lines = dump.split("\n");
        Pattern statePat = Pattern.compile("\\b(?:state)\\s*[:=]\\s*([012])\\b", Pattern.CASE_INSENSITIVE);
        for (int i = 0; i < lines.length; i++) {
            String low = lines[i].toLowerCase(Locale.US);
            if (low.contains(classShort) || low.contains("focusmodetile") || low.contains(".focusmode")) {
                int start = Math.max(0, i - 1);
                int end = Math.min(lines.length, i + 24);
                for (int j = start; j < end; j++) {
                    if (j > i && (lines[j].contains("Tile.QSTileImpl") || lines[j].contains("TileRecord"))) {
                        break;
                    }
                    Matcher m = statePat.matcher(lines[j]);
                    if (m.find()) {
                        try {
                            return Integer.parseInt(m.group(1));
                        } catch (Exception ignored) {
                        }
                    }
                    String lj = lines[j].toLowerCase(Locale.US);
                    if (lj.contains("value=true") || lj.contains("active=true") || lj.contains("state=active")) {
                        return 2;
                    }
                    if (lj.contains("value=false") || lj.contains("active=false") || lj.contains("state=inactive")) {
                        return 1;
                    }
                }
                return 0;
            }
        }
        return -1;
    }

    private boolean isFocusNotificationPresent() {
        String dump = ShizukuHolder.exec(
                this,
                "dumpsys notification --noredact 2>/dev/null | grep -i -E \"focus mode is on|com\\.google\\.android\\.apps\\.wellbeing.*focus\""
        );
        if (dump != null && !dump.startsWith("ERROR:")) {
            String low = dump.toLowerCase(Locale.US);
            return low.contains("focus mode is on")
                    || (low.contains(WELLBEING_PACKAGE) && low.contains("focus") && !low.contains("paused"));
        }
        return false;
    }

    private void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean enableFocusModeAuto(
            String activeGamePkg,
            Set<String> protectedSet,
            List<String> restrictedPackages,
            boolean hasShizuku
    ) {
        SharedPreferences p = prefs();
        if (!p.getBoolean(KEY_FOCUS_APPLIED, false)) {
            int savedZen = 0;
            try {
                savedZen = Settings.Global.getInt(getContentResolver(), "zen_mode", 0);
            } catch (Exception ignored) {
            }
            int savedHeadsUp = 1;
            try {
                savedHeadsUp = Settings.Global.getInt(getContentResolver(), "heads_up_notifications_enabled", 1);
            } catch (Exception ignored) {
            }
            int savedFilter = NotificationManager.INTERRUPTION_FILTER_ALL;
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    savedFilter = nm.getCurrentInterruptionFilter();
                }
            } catch (Exception ignored) {
            }
            p.edit()
                    .putBoolean(KEY_FOCUS_APPLIED, true)
                    .putInt(KEY_SAVED_ZEN_MODE, savedZen)
                    .putInt(KEY_SAVED_HEADS_UP, savedHeadsUp)
                    .putInt(KEY_SAVED_INTERRUPTION_FILTER, savedFilter)
                    .putBoolean(KEY_FOCUS_WELLBEING_TOGGLED, false)
                    .putString(KEY_FOCUS_TEMP_TILE, "")
                    .apply();
        }

        // Apply direct NotificationManager interruption filter on Android 13 Go Edition as well
        applyDndStandalone(true);

        if (!hasShizuku) {
            lastFocusTileSucceeded = false;
            BugReportStore.recordBug(
                    this,
                    "FOCUS_MODE_FAILED",
                    "Focus Mode QS tile could not turn on (Shizuku not bound in watcher)",
                    "Shizuku was unavailable/unpermitted inside :watcher process; only standalone DND fallback ran.",
                    p.getString(KEY_MODE, "balanced"),
                    activeGamePkg
            );
            return false;
        }

        Set<String> lib = getCachedLibrarySet();
        List<String> toSuspend = new ArrayList<>();
        if (restrictedPackages != null) {
            for (String pkg : restrictedPackages) {
                if (SAFE_PKG.matcher(pkg).matches()
                        && !protectedSet.contains(pkg)
                        && !lib.contains(pkg)
                        && !pkg.equals(activeGamePkg)
                        && !pkg.equals(getPackageName())) {
                    toSuspend.add(pkg);
                }
            }
        }

        StringBuilder cmd = new StringBuilder();
        JSONArray suspendedArr = new JSONArray();
        if (!toSuspend.isEmpty()) {
            cmd.append("THIRD_PARTY=$(pm list packages -3 2>/dev/null); ");
            for (String pkg : toSuspend) {
                cmd.append("case \"$THIRD_PARTY\" in *\"package:").append(pkg).append("\"* ) ")
                        .append("pm suspend --user 0 ").append(pkg).append(" 2>/dev/null || ")
                        .append("pm suspend ").append(pkg).append(" 2>/dev/null; ;; esac; ");
                suspendedArr.put(pkg);
            }
        }
        p.edit().putString(KEY_FOCUS_SUSPENDED_PACKAGES, suspendedArr.toString()).apply();

        cmd.append("cmd notification allow_dnd ").append(getPackageName()).append(" 2>/dev/null; ");
        cmd.append("dumpsys deviceidle whitelist +").append(WELLBEING_PACKAGE).append(" 2>/dev/null; ");
        cmd.append("am set-inactive ").append(WELLBEING_PACKAGE).append(" false 2>/dev/null; ");
        cmd.append("am set-standby-bucket ").append(WELLBEING_PACKAGE).append(" active 2>/dev/null; ");
        cmd.append("(cmd notification set_dnd priority 2>/dev/null || cmd notification set_dnd alarms 2>/dev/null || cmd notification set_dnd on 2>/dev/null); ");
        cmd.append("settings put global zen_mode 1 2>/dev/null; ");
        cmd.append("settings put global heads_up_notifications_enabled 0 2>/dev/null");
        ShizukuHolder.exec(this, cmd.toString());

        // Also apply Java NotificationManager priority filter right after allow_dnd
        applyDndStandalone(true);

        // Digital Wellbeing Focus Mode QS tile activation (short ComponentName + full ComponentName + bound QS shade fallback)
        String tileComp = resolveWellbeingFocusTile();
        String shortComp = toShortComponent(tileComp);
        int initialState = queryWellbeingTileState(tileComp);
        int tileState = initialState;
        StringBuilder trace = new StringBuilder();
        trace.append("tile=").append(shortComp).append(", initState=").append(initialState);

        if (tileState == -1) {
            String addOut = ShizukuHolder.exec(this, "cmd statusbar add-tile " + shortComp + " 2>&1");
            trace.append(", addOut=").append(compactTrace(addOut));
            p.edit().putString(KEY_FOCUS_TEMP_TILE, shortComp).apply();
            sleepQuiet(380L);
            tileState = queryWellbeingTileState(tileComp);
            if (tileState == -1) {
                String currentTiles = ShizukuHolder.exec(this, "settings get secure sysui_qs_tiles 2>/dev/null");
                String customSpec = "custom(" + shortComp + ")";
                if (currentTiles != null && !currentTiles.startsWith("ERROR:")
                        && !currentTiles.contains(shortComp)
                        && !currentTiles.contains(tileComp)) {
                    String trimmed = currentTiles.trim();
                    String nextTiles = (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed))
                            ? customSpec
                            : customSpec + "," + trimmed;
                    ShizukuHolder.exec(
                            this,
                            "settings put secure sysui_qs_tiles '" + nextTiles.replace("'", "") + "' 2>/dev/null"
                    );
                    sleepQuiet(380L);
                    tileState = queryWellbeingTileState(tileComp);
                }
            }
            trace.append(", afterAddState=").append(tileState);
        }

        boolean focusOn = tileState == 2 || isFocusNotificationPresent();
        if (!focusOn && tileState == 1) {
            String click1 = ShizukuHolder.exec(this, "cmd statusbar click-tile " + shortComp + " 2>&1");
            trace.append(", click1=").append(compactTrace(click1));
            sleepQuiet(360L);
            tileState = queryWellbeingTileState(tileComp);
            focusOn = tileState == 2 || isFocusNotificationPresent();
        }

        // On Android 13 / Go Edition, CustomTile stays STATE_UNAVAILABLE (0) until QS shade expands and binds TileService
        if (!focusOn) {
            togglingFocusTile = true;
            try {
                ShizukuHolder.exec(
                        this,
                        "cmd statusbar add-tile " + shortComp + " 2>/dev/null; "
                                + "cmd statusbar expand-settings 2>/dev/null"
                );
                sleepQuiet(450L);
                tileState = queryWellbeingTileState(tileComp);
                focusOn = tileState == 2 || isFocusNotificationPresent();
                trace.append(", expandedState=").append(tileState);
                if (!focusOn) {
                    String click2 = ShizukuHolder.exec(this, "cmd statusbar click-tile " + shortComp + " 2>&1");
                    trace.append(", clickShort=").append(compactTrace(click2));
                    sleepQuiet(420L);
                    tileState = queryWellbeingTileState(tileComp);
                    focusOn = tileState == 2 || isFocusNotificationPresent();
                }
                if (!focusOn) {
                    String click3 = ShizukuHolder.exec(this, "cmd statusbar click-tile " + tileComp + " 2>&1");
                    trace.append(", clickFull=").append(compactTrace(click3));
                    sleepQuiet(380L);
                    tileState = queryWellbeingTileState(tileComp);
                    focusOn = tileState == 2 || isFocusNotificationPresent();
                }
            } finally {
                ShizukuHolder.exec(this, "cmd statusbar collapse 2>/dev/null");
                sleepQuiet(150L);
                togglingFocusTile = false;
            }
        }

        // Final confirmation check for system notification / QS tile state
        if (focusOn) {
            p.edit().putBoolean(KEY_FOCUS_WELLBEING_TOGGLED, true).apply();
            lastFocusTileSucceeded = true;
            return true;
        }

        String statusDump = ShizukuHolder.exec(
                this,
                "dumpsys statusbar 2>/dev/null | grep -i -E \"focus|wellbeing\" | head -n 5"
        );
        trace.append(", finalState=").append(tileState)
                .append(", notif=").append(isFocusNotificationPresent())
                .append(", sb=").append(compactTrace(statusDump));
        lastFocusTileSucceeded = false;
        BugReportStore.recordBug(
                this,
                "FOCUS_MODE_FAILED",
                "Digital Wellbeing Focus Mode did not turn ON (tile state=" + tileState + ")",
                trace.toString(),
                p.getString(KEY_MODE, "balanced"),
                activeGamePkg
        );
        return false;
    }

    private String compactTrace(String raw) {
        if (raw == null) return "null";
        String clean = raw.replace('\n', ' ').replace('\r', ' ').trim();
        return clean.length() > 120 ? clean.substring(0, 120) : clean;
    }

    private void disableFocusModeAuto(boolean hasShizuku) {
        SharedPreferences p = prefs();
        if (!p.getBoolean(KEY_FOCUS_APPLIED, false)) {
            return;
        }
        int savedZen = p.getInt(KEY_SAVED_ZEN_MODE, 0);
        int savedHeadsUp = p.getInt(KEY_SAVED_HEADS_UP, 1);
        int savedFilter = p.getInt(KEY_SAVED_INTERRUPTION_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL);
        boolean wbToggled = p.getBoolean(KEY_FOCUS_WELLBEING_TOGGLED, false);
        String tempTile = p.getString(KEY_FOCUS_TEMP_TILE, "");
        List<String> suspended = readStringArrayPref(KEY_FOCUS_SUSPENDED_PACKAGES);

        if (hasShizuku) {
            String tileComp = !tempTile.isEmpty() ? tempTile : resolveWellbeingFocusTile();
            String shortComp = toShortComponent(tileComp);
            int tileState = queryWellbeingTileState(tileComp);
            boolean notifOn = isFocusNotificationPresent();
            if (tileState == 2 || notifOn || (wbToggled && tileState != 1)) {
                ShizukuHolder.exec(this, "cmd statusbar click-tile " + shortComp + " 2>/dev/null");
                sleepQuiet(260L);
                int afterState = queryWellbeingTileState(tileComp);
                if (afterState == 2 || isFocusNotificationPresent() || (wbToggled && afterState == 0)) {
                    togglingFocusTile = true;
                    try {
                        ShizukuHolder.exec(this, "cmd statusbar expand-settings 2>/dev/null");
                        sleepQuiet(360L);
                        int openState = queryWellbeingTileState(tileComp);
                        if (openState == 2 || isFocusNotificationPresent()) {
                            ShizukuHolder.exec(this, "cmd statusbar click-tile " + shortComp + " 2>/dev/null");
                            sleepQuiet(280L);
                        }
                    } finally {
                        ShizukuHolder.exec(this, "cmd statusbar collapse 2>/dev/null");
                        sleepQuiet(140L);
                        togglingFocusTile = false;
                    }
                }
            }
            if (!tempTile.isEmpty()) {
                String shortTemp = toShortComponent(tempTile);
                ShizukuHolder.exec(
                        this,
                        "cmd statusbar remove-tile " + shortTemp + " 2>/dev/null; "
                                + "cmd statusbar rem-tile " + shortTemp + " 2>/dev/null"
                );
                String currentTiles = ShizukuHolder.exec(this, "settings get secure sysui_qs_tiles 2>/dev/null");
                String customShort = "custom(" + shortTemp + ")";
                String customLong = "custom(" + tempTile + ")";
                if (currentTiles != null && (currentTiles.contains(customShort) || currentTiles.contains(customLong))) {
                    String cleaned = currentTiles.trim()
                            .replace(customShort + ",", "")
                            .replace("," + customShort, "")
                            .replace(customShort, "")
                            .replace(customLong + ",", "")
                            .replace("," + customLong, "")
                            .replace(customLong, "");
                    ShizukuHolder.exec(
                            this,
                            "settings put secure sysui_qs_tiles '" + cleaned.replace("'", "") + "' 2>/dev/null"
                    );
                }
            }

            StringBuilder cmd = new StringBuilder();
            for (String pkg : suspended) {
                cmd.append("pm unsuspend --user 0 ").append(pkg).append(" 2>/dev/null || ")
                        .append("pm unsuspend ").append(pkg).append(" 2>/dev/null; ");
            }
            cmd.append("settings put global heads_up_notifications_enabled ").append(savedHeadsUp).append(" 2>/dev/null; ");
            if (savedZen == 0) {
                cmd.append("cmd notification set_dnd off 2>/dev/null; settings put global zen_mode 0 2>/dev/null");
            } else {
                cmd.append("settings put global zen_mode ").append(savedZen).append(" 2>/dev/null");
            }
            ShizukuHolder.exec(this, cmd.toString());
        }

        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm.isNotificationPolicyAccessGranted()) {
                nm.setInterruptionFilter(savedFilter);
            }
        } catch (Exception ignored) {
        }
        applyGlobalSettingStandalone("zen_mode", savedZen);
        applyGlobalSettingStandalone("heads_up_notifications_enabled", savedHeadsUp);

        p.edit()
                .putBoolean(KEY_FOCUS_APPLIED, false)
                .putBoolean(KEY_FOCUS_WELLBEING_TOGGLED, false)
                .putString(KEY_FOCUS_TEMP_TILE, "")
                .putString(KEY_FOCUS_SUSPENDED_PACKAGES, "[]")
                .apply();
    }

    private void activateGameMode(String gamePkg, int capsuleGen, final long sessionToken) {
        PowerManager.WakeLock wl = acquireShortWakeLock(15_000L);
        try {
            if (sessionToken != activeSessionToken.get()) {
                return;
            }
            // Free the heavy Capacitor/WebView (~120 MB) if MainActivity is already behind the game
            MainActivity.releaseWebViewIfBackground();
            SharedPreferences p = prefs();
            String mode = p.getString(KEY_MODE, "balanced");
            float scale = p.getFloat(KEY_DOWNSCALE, 0.85f);
            int maxHz = getMaxSupportedRefreshRate();
            boolean forceGpu = p.getBoolean(KEY_FORCE_GPU, true);
            boolean disableHw = p.getBoolean(KEY_DISABLE_HW_OVERLAYS, false);
            boolean blockDnd = p.getBoolean(KEY_BLOCK_DND, false);
            boolean clearRam = p.getBoolean(KEY_CLEAR_RAM_ON_BOOST, true);

            Set<String> protectedSet = buildCoreProtectedSet(
                    new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES)),
                    gamePkg
            );
            List<String> restricted = readStringArrayPref(KEY_RESTRICTED_PACKAGES);

            boolean hasShizuku = ShizukuHolder.hasPermission(this);

            // Phase 1 (FAST, zero eMMC/PM thrashing during game cold start):
            // Apply mode, max refresh rate, Monster tweaks, and Focus Mode immediately
            if ("monster".equals(mode)) {
                applyMonsterActivityAndSyncTweaks(hasShizuku);
            } else {
                restoreMonsterActivityAndSyncTweaks(hasShizuku);
            }

            if (hasShizuku) {
                String pkg = getPackageName();
                StringBuilder cmd = new StringBuilder();
                if (!selfWhitelisted) {
                    cmd.append("dumpsys deviceidle whitelist +").append(pkg).append(" 2>/dev/null; ");
                    cmd.append("dumpsys deviceidle whitelist +").append(WELLBEING_PACKAGE).append(" 2>/dev/null; ");
                    cmd.append("dumpsys deviceidle whitelist +").append(SHIZUKU_PACKAGE).append(" 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" RUN_IN_BACKGROUND allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" START_FOREGROUND allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" INSTANT_APP_START_FOREGROUND allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" SCHEDULE_EXACT_ALARM allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" SYSTEM_ALERT_WINDOW allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" GET_USAGE_STATS allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" ACCESS_NOTIFICATIONS allow 2>/dev/null; ");
                    cmd.append("cmd appops set ").append(pkg).append(" ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null; ");
                    cmd.append("am set-inactive ").append(pkg).append(" false 2>/dev/null; ");
                    cmd.append("am set-standby-bucket ").append(pkg).append(" active 2>/dev/null; ");
                    cmd.append("cmd activity set-bg-restriction-level ").append(pkg).append(" unrestricted 2>/dev/null; ");
                    selfWhitelisted = true;
                }
                if ("monster".equals(mode)) {
                    cmd.append("cmd game mode performance ").append(gamePkg).append(" 2>/dev/null; ");
                    cmd.append("cmd power set-fixed-performance-mode-enabled true 2>/dev/null; ");
                    cmd.append(String.format(Locale.US,
                            "device_config put game_overlay %s mode=2,downscaleFactor=%.2f,fps=%d 2>/dev/null; ",
                            gamePkg, scale, maxHz));
                    cmd.append("settings put global always_finish_activities 1 2>/dev/null; ");
                } else if ("balanced".equals(mode)) {
                    cmd.append("cmd game mode standard ").append(gamePkg).append(" 2>/dev/null; ");
                    cmd.append("cmd power set-fixed-performance-mode-enabled false 2>/dev/null; ");
                    cmd.append(String.format(Locale.US,
                            "device_config put game_overlay %s mode=2,downscaleFactor=%.2f,fps=%d 2>/dev/null; ",
                            gamePkg, scale, maxHz));
                    cmd.append("settings put global always_finish_activities 0 2>/dev/null; ");
                } else {
                    cmd.append("cmd game mode standard ").append(gamePkg).append(" 2>/dev/null; ");
                    cmd.append("cmd power set-fixed-performance-mode-enabled false 2>/dev/null; ");
                    cmd.append(String.format(Locale.US,
                            "device_config put game_overlay %s mode=1,downscaleFactor=1.00,fps=%d 2>/dev/null; ",
                            gamePkg, maxHz));
                    cmd.append("settings put global always_finish_activities 0 2>/dev/null; ");
                }

                // Always keep display refresh rate as high as device panel supports
                cmd.append("settings put system peak_refresh_rate ").append(maxHz).append(" 2>/dev/null; ");
                cmd.append("settings put system min_refresh_rate ").append(maxHz).append(" 2>/dev/null; ");
                cmd.append("settings put system user_refresh_rate ").append(maxHz).append(" 2>/dev/null; ");
                cmd.append("settings put global force_gpu_rendering ").append(forceGpu ? "1" : "0").append("; ");
                cmd.append("settings put global disable_hw_overlays ").append(disableHw ? "1" : "0").append("; ");
                if (blockDnd) {
                    dndActivatedByBooster = true;
                    cmd.append("cmd notification set_dnd on 2>/dev/null || settings put global zen_mode 1; ");
                }
                ShizukuHolder.exec(this, cmd.toString());
            } else {
                applyGlobalSettingStandalone("force_gpu_rendering", forceGpu ? 1 : 0);
                applyGlobalSettingStandalone("disable_hw_overlays", disableHw ? 1 : 0);
                if (blockDnd) {
                    dndActivatedByBooster = true;
                    applyDndStandalone(true);
                }
            }

            if (sessionToken != activeSessionToken.get()) {
                return;
            }

            // Automatically turn ON Focus Mode (Android 13 Go DND + Wellbeing tile + suspended restricted apps)
            final boolean focusOk = enableFocusModeAuto(gamePkg, protectedSet, restricted, hasShizuku);
            updateNotification((focusOk ? "Booster active · Focus Mode ON · " : "Booster active · Focus tile issue · ") + gamePkg);

            // Phase 2: Defer heavy eMMC/disk cache & RAM cleanup 3.2s so game cold-start loads without flash I/O delay
            cancelPendingPhase2();
            if (scheduler != null && !scheduler.isShutdown() && sessionToken == activeSessionToken.get()) {
                pendingPhase2Future = scheduler.schedule(() -> runWorker(() -> {
                    if (sessionToken != activeSessionToken.get() || !gamePkg.equals(currentActiveGamePkg)) {
                        return;
                    }
                    PowerManager.WakeLock postWl = acquireShortWakeLock(12_000L);
                    try {
                        boolean shizukuNow = ShizukuHolder.hasPermission(this);
                        if (capsuleGen >= 0) {
                            mainHandler.post(() -> {
                                if (sessionToken != activeSessionToken.get()
                                        || capsuleGen != capsuleGeneration.get()
                                        || !gamePkg.equals(currentActiveGamePkg)) return;
                                updateStagedBoostCapsule(
                                        clearRam ? "Clearing cache & RAM..." : "Clearing app caches...",
                                        focusOk
                                                ? "Focus Mode ON · Skipping Shizuku & protected apps"
                                                : "Focus tile failed (Bug saved) · Skipping protected apps",
                                        1,
                                        Color.parseColor("#38BDF8"),
                                        capsuleGen
                                );
                            });
                        }

                        long freeRamBytesNow = getAvailableRamBytes();
                        int liveCpuNow = readRealCpuUsageRaw();
                        boolean underHeavyLoad = (liveCpuNow >= 92)
                                || (freeRamBytesNow > 0L && freeRamBytesNow < 340L * 1024L * 1024L);

                        Set<String> thirdParty = (!underHeavyLoad && shizukuNow)
                                ? fetchThirdPartyPackages()
                                : fetchNonSystemPackagesNoShizuku();
                        if (thirdParty.isEmpty()) {
                            thirdParty = fetchNonSystemPackagesNoShizuku();
                        }

                        // During 100% CPU/GPU loading spikes or <340 MB RAM on Android 13 Go, skip heavy pm/shell
                        // cache-trim bursts so system_server/lmkd doesn't kill :watcher mid-load.
                        CleanupSummary cleanup = runUnifiedCacheAndRamCleanup(
                                thirdParty,
                                protectedSet,
                                restricted,
                                gamePkg,
                                shizukuNow && !underHeavyLoad,
                                clearRam,
                                !underHeavyLoad,
                                true,
                                false
                        );

                        if (sessionToken != activeSessionToken.get()
                                || !gamePkg.equals(currentActiveGamePkg)
                                || capsuleGen < 0) {
                            return;
                        }

                        final String stage2Title;
                        final String stage2Detail;
                        if (shizukuNow) {
                            String cacheLabel = cleanup.freedCacheBytes >= 1024L
                                    ? formatBytesShort(cleanup.freedCacheBytes) + " cache"
                                    : cleanup.targetAppsCount + " app(s) trimmed";
                            String ramLabel = cleanup.freedRamBytes >= 1024L
                                    ? "+" + formatBytesShort(cleanup.freedRamBytes) + " RAM"
                                    : "RAM trimmed";
                            stage2Title = clearRam ? "Cache & RAM cleared" : "Cache trimmed";
                            stage2Detail = cacheLabel + " · " + ramLabel;
                        } else {
                            stage2Title = clearRam
                                    ? (cleanup.freedRamBytes >= 1024L ? "Freed " + formatBytesShort(cleanup.freedRamBytes) + " RAM" : "RAM trimmed")
                                    : (focusOk ? "Focus Mode ON" : "Focus tile failed");
                            stage2Detail = cleanup.killedRamApps + " app(s) trimmed · "
                                    + (focusOk ? "Focus active" : "Bug report saved");
                        }

                        mainHandler.post(() -> {
                            if (sessionToken != activeSessionToken.get() || capsuleGen != capsuleGeneration.get()) return;
                            updateStagedBoostCapsule(stage2Title, stage2Detail, 1, Color.parseColor("#38BDF8"), capsuleGen);
                        });

                        final int closedCount = cleanup.closedAppNames.size();
                        final int finalProtectedSkipped = cleanup.protectedSkipped;
                        final String sampleText;
                        if (!shizukuNow) {
                            sampleText = "Max " + maxHz + " Hz · Swipe left edge for sidebar";
                        } else if (closedCount == 0) {
                            sampleText = (focusOk ? "Focus active" : "Focus tile failed (see Bug Report)")
                                    + " · Max " + maxHz + " Hz"
                                    + (finalProtectedSkipped > 0 ? " · " + finalProtectedSkipped + " protected kept" : "");
                        } else if (closedCount <= 2) {
                            sampleText = "Closed " + cleanup.closedAppNames.get(0)
                                    + (closedCount == 2 ? ", " + cleanup.closedAppNames.get(1) : "")
                                    + (finalProtectedSkipped > 0 ? " · " + finalProtectedSkipped + " kept" : "");
                        } else {
                            sampleText = "Closed " + cleanup.closedAppNames.get(0) + ", " + cleanup.closedAppNames.get(1)
                                    + " +" + (closedCount - 2)
                                    + (finalProtectedSkipped > 0 ? " · " + finalProtectedSkipped + " kept" : "");
                        }

                        mainHandler.postDelayed(() -> {
                            if (sessionToken != activeSessionToken.get()
                                    || capsuleGen != capsuleGeneration.get()
                                    || !gamePkg.equals(currentActiveGamePkg)) return;
                            String prefix = focusOk ? "Focus Mode ON" : "Focus Mode failed";
                            updateStagedBoostCapsule(
                                    closedCount > 0
                                            ? prefix + " · Closed " + closedCount + " BG app" + (closedCount == 1 ? "" : "s")
                                            : prefix + (focusOk ? " · Ready to play" : " · Bug saved"),
                                    sampleText,
                                    2,
                                    focusOk ? Color.parseColor("#10B981") : Color.parseColor("#F59E0B"),
                                    capsuleGen
                            );
                            cancelCapsuleTasks();
                            scheduleCapsuleTask(() -> {
                                if (capsuleGen == capsuleGeneration.get()) {
                                    hideBoostCapsuleAnimated();
                                }
                            }, 2400L);
                        }, 600L);
                    } finally {
                        releaseWakeLock(postWl);
                    }
                }), 4500L, TimeUnit.MILLISECONDS);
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

    private Set<String> getCachedLibrarySet() {
        String raw = prefs().getString(KEY_LIBRARY_PACKAGES, "[]");
        if (raw.equals(cachedLibraryRaw)) {
            return cachedLibrarySet;
        }
        Set<String> fresh = new HashSet<>(readStringArrayPref(KEY_LIBRARY_PACKAGES));
        cachedLibraryRaw = raw;
        cachedLibrarySet = fresh;
        return fresh;
    }

    public static void syncDeveloperDontKeepActivities(Context ctx, String mode, boolean hasShizuku) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        hasShizuku = hasShizuku || ShizukuHolder.hasPermission(ctx);
        boolean writeSecure = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
        if ("monster".equals(mode)) {
            if (!p.getBoolean(KEY_MONSTER_APPLIED, false)) {
                int prevFinish = 0;
                try {
                    prevFinish = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0);
                } catch (Exception ignored) {
                }
                boolean prevSync = true;
                try {
                    prevSync = ContentResolver.getMasterSyncAutomatically();
                } catch (Exception ignored) {
                }
                p.edit()
                        .putBoolean(KEY_MONSTER_APPLIED, true)
                        .putInt(KEY_SAVED_ALWAYS_FINISH, prevFinish)
                        .putBoolean(KEY_SAVED_MASTER_SYNC, prevSync)
                        .apply();
            }
            if (hasShizuku && !writeSecure) {
                ShizukuHolder.exec(ctx, "pm grant " + ctx.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; cmd appops set " + ctx.getPackageName() + " WRITE_SECURE_SETTINGS allow 2>/dev/null");
                writeSecure = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                        == PackageManager.PERMISSION_GRANTED;
            }
            if (writeSecure) {
                try {
                    Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 1);
                } catch (Exception ignored) {
                }
            }
            String shOut = "";
            if (hasShizuku) {
                shOut = ShizukuHolder.exec(ctx, "settings put global always_finish_activities 1 2>&1");
            }
            try {
                ContentResolver.setMasterSyncAutomatically(false);
            } catch (Exception ignored) {
            }
            int verify = 0;
            try {
                verify = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0);
            } catch (Exception ignored) {
            }
            if (verify != 1 && hasShizuku) {
                String retry = ShizukuHolder.exec(ctx, "settings put global always_finish_activities 1 2>/dev/null; settings get global always_finish_activities 2>/dev/null");
                if (retry != null && retry.trim().endsWith("1")) {
                    verify = 1;
                }
            }
            if (verify != 1) {
                BugReportStore.recordBug(
                        ctx,
                        "DONT_KEEP_ACTIVITIES_FAILED",
                        "Monster Mode could not turn ON Don't keep activities (always_finish_activities=0)",
                        "writeSecure=" + writeSecure + ", hasShizuku=" + hasShizuku + ", shOut=" + shOut,
                        mode,
                        currentActiveGamePkg
                );
            }
        } else {
            int curFinish = 0;
            try {
                curFinish = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0);
            } catch (Exception ignored) {
            }
            boolean wasApplied = p.getBoolean(KEY_MONSTER_APPLIED, false);
            if (wasApplied || curFinish != 0) {
                if (writeSecure) {
                    try {
                        Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0);
                    } catch (Exception ignored) {
                    }
                }
                if (hasShizuku) {
                    ShizukuHolder.exec(ctx, "settings put global always_finish_activities 0 2>/dev/null");
                }
            }
            if (wasApplied) {
                boolean savedSync = p.getBoolean(KEY_SAVED_MASTER_SYNC, true);
                try {
                    ContentResolver.setMasterSyncAutomatically(savedSync);
                } catch (Exception ignored) {
                }
                p.edit().putBoolean(KEY_MONSTER_APPLIED, false).apply();
            }
        }
    }

    private void applyMonsterActivityAndSyncTweaks(boolean hasShizuku) {
        syncDeveloperDontKeepActivities(this, "monster", hasShizuku);
    }

    private void restoreMonsterActivityAndSyncTweaks(boolean hasShizuku) {
        SharedPreferences p = prefs();
        boolean wasApplied = p.getBoolean(KEY_MONSTER_APPLIED, false);
        int savedFinish = p.getInt(KEY_SAVED_ALWAYS_FINISH, 0);
        int curFinish = 0;
        try {
            curFinish = Settings.Global.getInt(getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0);
        } catch (Exception ignored) {
        }
        int targetFinish = wasApplied ? savedFinish : 0;
        if (wasApplied || curFinish != 0) {
            applyGlobalSettingStandalone(Settings.Global.ALWAYS_FINISH_ACTIVITIES, targetFinish);
            if (hasShizuku) {
                ShizukuHolder.exec(this, "settings put global always_finish_activities " + targetFinish + " 2>/dev/null");
            }
        }
        if (wasApplied) {
            boolean savedSync = p.getBoolean(KEY_SAVED_MASTER_SYNC, true);
            try {
                ContentResolver.setMasterSyncAutomatically(savedSync);
            } catch (Exception ignored) {
            }
            p.edit().putBoolean(KEY_MONSTER_APPLIED, false).apply();
        }
    }

    private void deactivateGameMode(String gamePkg) {
        boolean hasShizuku = ShizukuHolder.hasPermission(this);
        restoreMonsterActivityAndSyncTweaks(hasShizuku);
        disableFocusModeAuto(hasShizuku);
        if (!hasShizuku) {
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

    private void updateStagedBoostCapsule(String title, String detail, int stageIndex, int accent, int gen) {
        if (gen != capsuleGeneration.get()) {
            return;
        }
        if (boostToastView == null || capsuleTitleView == null || capsuleDetailView == null) {
            showStagedBoostCapsule(title, detail, stageIndex, accent, gen);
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
                    pillTab.animate().cancel();
                    bar.animate().cancel();
                    bar.animate().scaleY(1.18f).setDuration(90).start();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = Math.max(0f, event.getRawX() - downX[0]);
                    float clampedPull = Math.min(dp(16), dx * 0.55f);
                    pillTab.setTranslationX(clampedPull);
                    pillTab.setScaleX(1f + Math.min(0.45f, dx / dp(60)));
                    if (!opened[0] && dx >= dp(28)) {
                        opened[0] = true;
                        pillTab.setTranslationX(0f);
                        pillTab.setScaleX(1f);
                        bar.setScaleY(1f);
                        openSidebar();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!opened[0]) {
                        pillTab.animate()
                                .translationX(0f)
                                .scaleX(1f)
                                .setDuration(180)
                                .setInterpolator(new OvershootInterpolator(1.4f))
                                .start();
                        bar.animate().scaleY(1f).setDuration(160).start();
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
        sidebarClosing = false;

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
        cpuDialView = null;
        gpuDialView = null;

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

        int cpuPct = readLiveCpuUsage(mode);
        int gpuPct = readLiveGpuUsage(mode);
        int cpuColor = "monster".equals(mode) ? Color.parseColor("#10B981") : Color.parseColor("#38BDF8");
        int gpuColor = "monster".equals(mode) ? Color.parseColor("#38BDF8") : Color.parseColor("#3B82F6");
        int batTempColor = "monster".equals(mode) ? Color.parseColor("#38BDF8") : Color.parseColor("#10B981");
        int dialSize = dp(60);
        int rowHeight = dialSize + dp(16);

        LinearLayout cpuBox = makeDialBox();
        cpuDialView = new CircularDialView(this, "CPU", cpuPct, cpuColor);
        cpuBox.addView(cpuDialView, new LinearLayout.LayoutParams(dialSize, dialSize));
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
        gpuDialView = new CircularDialView(this, "GPU", gpuPct, gpuColor);
        gpuBox.addView(gpuDialView, new LinearLayout.LayoutParams(dialSize, dialSize));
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
                final int maxHz = getMaxSupportedRefreshRate();
                float nextScale = "monster".equals(m) ? 0.70f : ("balanced".equals(m) ? 0.85f : 1.00f);
                prefs().edit()
                        .putString(KEY_MODE, m)
                        .putInt(KEY_REFRESH_TARGET, maxHz)
                        .putFloat(KEY_DOWNSCALE, nextScale)
                        .commit();
                WatcherConfigStore.syncPrefsToFile(GameWatcherService.this, prefs());
                final String activePkg = currentActiveGamePkg;
                if (activePkg != null) {
                    runWorker(() -> activateGameMode(activePkg));
                }
                closeSidebarImmediate();
                openSidebar();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < modeIds.length - 1) blp.rightMargin = dp(5);
            modeRow.addView(btn, blp);
        }

        // 3 Boxy Vivo Quick Tool Tiles: Clear Cache | DND | Close BG
        LinearLayout tilesRow = new LinearLayout(this);
        tilesRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView clearBtn = makeActionButton("Cache\n+ RAM", "#0E1E1A", "#5510B981", "#34D399");
        clearBtn.setOnClickListener(v -> {
            if (statusNoteView != null) {
                statusNoteView.setText("Clearing non-system caches & RAM...");
            }
            runWorker(() -> {
                boolean hasShizuku = ShizukuHolder.hasPermission(this);
                Set<String> thirdParty = hasShizuku ? fetchThirdPartyPackages() : fetchNonSystemPackagesNoShizuku();
                if (thirdParty.isEmpty()) {
                    thirdParty = fetchNonSystemPackagesNoShizuku();
                }
                Set<String> skip = buildCoreProtectedSet(
                        new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES)),
                        currentActiveGamePkg
                );
                CleanupSummary res = runUnifiedCacheAndRamCleanup(
                        thirdParty,
                        skip,
                        readStringArrayPref(KEY_RESTRICTED_PACKAGES),
                        currentActiveGamePkg,
                        hasShizuku,
                        true,
                        true
                );
                final String msg;
                if (hasShizuku) {
                    String cachePart = res.freedCacheBytes >= 1024L
                            ? formatBytesShort(res.freedCacheBytes) + " cache"
                            : res.targetAppsCount + " app caches trimmed";
                    String ramPart = res.freedRamBytes >= 1024L
                            ? "+" + formatBytesShort(res.freedRamBytes) + " RAM"
                            : "RAM trimmed";
                    msg = cachePart + " · " + ramPart;
                } else {
                    msg = res.freedRamBytes >= 1024L
                            ? "Freed " + formatBytesShort(res.freedRamBytes) + " RAM · Start Shizuku for App Info cache"
                            : "RAM trimmed (" + res.killedRamApps + " apps) · Start Shizuku for App Info cache";
                }
                mainHandler.post(() -> {
                    if (ramValueView != null) ramValueView.setText(getFreeRamText());
                    if (statusNoteView != null) statusNoteView.setText(msg);
                    if (bgServicesExpanded) refreshSidebarBgServicesList();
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
                if (ShizukuHolder.hasPermission(this)) {
                    String dndCmd = nextDnd
                            ? "cmd notification set_dnd on 2>/dev/null || settings put global zen_mode 1"
                            : "cmd notification set_dnd off 2>/dev/null || settings put global zen_mode 0";
                    ShizukuHolder.exec(this, dndCmd);
                } else {
                    applyDndStandalone(nextDnd);
                }
            });
            closeSidebarImmediate();
            openSidebar();
        });

        TextView stopBgBtn = makeActionButton("Close\nBG Apps", "#102033", "#553B82F6", "#60A5FA");
        stopBgBtn.setOnClickListener(v -> {
            if (statusNoteView != null) {
                statusNoteView.setText("Closing running background apps...");
            }
            runWorker(() -> {
                boolean hasShizuku = ShizukuHolder.hasPermission(this);
                Set<String> thirdParty = hasShizuku ? fetchThirdPartyPackages() : fetchNonSystemPackagesNoShizuku();
                if (thirdParty.isEmpty()) {
                    thirdParty = fetchNonSystemPackagesNoShizuku();
                }
                Set<String> skip = buildCoreProtectedSet(
                        new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES)),
                        currentActiveGamePkg
                );
                CleanupSummary res = runUnifiedCacheAndRamCleanup(
                        thirdParty,
                        skip,
                        readStringArrayPref(KEY_RESTRICTED_PACKAGES),
                        currentActiveGamePkg,
                        hasShizuku,
                        true,
                        true
                );
                final String msg = res.freedRamBytes >= 1024L
                        ? "Closed " + res.closedAppNames.size() + " BG · +" + formatBytesShort(res.freedRamBytes) + " RAM"
                        : "Trimmed " + res.targetAppsCount + " app(s) · Protected kept";
                mainHandler.post(() -> {
                    if (ramValueView != null) ramValueView.setText(getFreeRamText());
                    if (statusNoteView != null) {
                        statusNoteView.setText(msg);
                    }
                    if (bgServicesExpanded) refreshSidebarBgServicesList();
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

        // Slim Single-Column Vivo Box Grid: Telemetry -> Performance Mode -> Quick Tools -> Running Non-System BG Services
        panel.addView(metricsRow);
        addSectionLabel(panel, "Performance Mode");
        panel.addView(modeRow);
        addSectionLabel(panel, "Quick Tools");
        panel.addView(tilesRow);

        boolean ramGuardOn = prefs().getBoolean(KEY_RAM_GUARD, true);
        ramGuardToggleView = makeActionButton(
                formatRamGuardLabel(ramGuardOn),
                ramGuardOn ? "#0E1F1A" : "#0F1722",
                ramGuardOn ? "#5510B981" : "#33FFFFFF",
                ramGuardOn ? "#34D399" : "#94A3B8"
        );
        LinearLayout.LayoutParams rgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        rgLp.topMargin = dp(7);
        ramGuardToggleView.setOnClickListener(v -> {
            boolean next = !prefs().getBoolean(KEY_RAM_GUARD, true);
            prefs().edit().putBoolean(KEY_RAM_GUARD, next).commit();
            WatcherConfigStore.syncPrefsToFile(GameWatcherService.this, prefs());
            applyRamGuardButtonStyle(next);
            if (statusNoteView != null) {
                statusNoteView.setText(next
                        ? "RAM Guard ON · Auto-stops BG hogs below " + RAM_GUARD_THRESHOLD_MB + " MB"
                        : "RAM Guard OFF · Manual BG Stop only");
            }
            if (next && currentActiveGamePkg != null && !ramGuardRunning) {
                long availMb = getAvailableRamBytes() / (1024L * 1024L);
                if (availMb > 0L && availMb < RAM_GUARD_THRESHOLD_MB) {
                    lastRamGuardTriggerMs = System.currentTimeMillis();
                    final String gPkg = currentActiveGamePkg;
                    runWorker(() -> runRamGuardSweep(gPkg));
                }
            }
        });
        panel.addView(ramGuardToggleView, rgLp);

        bgServicesExpanded = false;
        bgServicesContainer = new LinearLayout(this);
        bgServicesContainer.setOrientation(LinearLayout.VERTICAL);
        bgServicesContainer.setPadding(dp(8), dp(7), dp(8), dp(7));
        GradientDrawable bgListCard = new GradientDrawable();
        bgListCard.setColor(Color.parseColor("#090C11"));
        bgListCard.setCornerRadius(dp(9));
        bgListCard.setStroke(dp(1), Color.parseColor("#24FFFFFF"));
        bgServicesContainer.setBackground(bgListCard);
        bgServicesContainer.setVisibility(View.GONE);

        final TextView bgServicesToggleBtn = makeActionButton(
                "BG Services (Non-System) · RAM & Stop ▾",
                "#0F1722",
                "#4438BDF8",
                "#7DD3FC"
        );
        LinearLayout.LayoutParams bgToggleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        bgToggleLp.topMargin = dp(6);
        bgServicesToggleBtn.setOnClickListener(v -> {
            bgServicesExpanded = !bgServicesExpanded;
            bgServicesToggleBtn.setText(bgServicesExpanded
                    ? "BG Services (Non-System) · Hide ▴"
                    : "BG Services (Non-System) · RAM & Stop ▾");
            bgServicesContainer.setVisibility(bgServicesExpanded ? View.VISIBLE : View.GONE);
            if (bgServicesExpanded) {
                bgServicesContainer.animate().cancel();
                bgServicesContainer.setAlpha(0f);
                bgServicesContainer.setTranslationY(-dp(8));
                bgServicesContainer.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(210)
                        .setInterpolator(new DecelerateInterpolator(2.0f))
                        .start();
                refreshSidebarBgServicesList();
            }
        });
        panel.addView(bgServicesToggleBtn, bgToggleLp);

        LinearLayout.LayoutParams bgContLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        bgContLp.topMargin = dp(6);
        panel.addView(bgServicesContainer, bgContLp);

        statusNoteView = new TextView(this);
        statusNoteView.setText((lastFocusTileSucceeded ? "Focus Mode ON" : "Focus tile check saved")
                + " · Max " + getMaxSupportedRefreshRate() + " Hz · Protected skipped");
        statusNoteView.setTextColor(Color.parseColor(lastFocusTileSucceeded ? "#94A3B8" : "#FBBF24"));
        statusNoteView.setTextSize(9);
        statusNoteView.setSingleLine(true);
        statusNoteView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusNoteView.setPadding(0, dp(7), 0, 0);
        panel.addView(statusNoteView);

        scroll.addView(panel);

        final int panelWidth = Math.min(dp(286), Math.round(screenW * 0.82f));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                panelWidth,
                WindowManager.LayoutParams.WRAP_CONTENT
        );
        panelLp.gravity = Gravity.CENTER_VERTICAL;
        root.addView(scroll, panelLp);

        // Swipe-left gesture on header/telemetry card to smoothly slide sidebar closed
        final float[] closeDownX = new float[1];
        final float[] closeDownY = new float[1];
        final boolean[] draggingClose = new boolean[1];
        View.OnTouchListener swipeCloseListener = (v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    closeDownX[0] = event.getRawX();
                    closeDownY[0] = event.getRawY();
                    draggingClose[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - closeDownX[0];
                    float dy = Math.abs(event.getRawY() - closeDownY[0]);
                    if (!draggingClose[0] && dx < -dp(8) && Math.abs(dx) > dy * 1.2f) {
                        draggingClose[0] = true;
                        scroll.animate().cancel();
                    }
                    if (draggingClose[0]) {
                        float clamped = Math.max(-panelWidth, Math.min(0f, dx));
                        scroll.setTranslationX(clamped);
                        float frac = 1f - Math.abs(clamped) / Math.max(1f, panelWidth);
                        root.setAlpha(Math.max(0.25f, frac));
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (draggingClose[0]) {
                        draggingClose[0] = false;
                        float dx = event.getRawX() - closeDownX[0];
                        if (dx <= -dp(56)) {
                            closeSidebar();
                        } else {
                            scroll.animate()
                                    .translationX(0f)
                                    .setDuration(200)
                                    .setInterpolator(new DecelerateInterpolator(2.0f))
                                    .start();
                            root.animate()
                                    .alpha(1f)
                                    .setDuration(180)
                                    .start();
                        }
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        };
        headerRow.setOnTouchListener(swipeCloseListener);
        metricsRow.setOnTouchListener(swipeCloseListener);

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
            // Prepare initial off-screen state before attaching so entrance never flashes
            root.setAlpha(0f);
            scroll.setTranslationX(-panelWidth * 0.92f);
            scroll.setPivotX(0f);
            scroll.setScaleX(0.95f);
            scroll.setScaleY(0.96f);

            windowManager.addView(root, lp);
            scrimAndSidebarRoot = root;
            sidebarScrollView = scroll;

            final DecelerateInterpolator decel = new DecelerateInterpolator(2.4f);
            final OvershootInterpolator pop = new OvershootInterpolator(1.35f);

            root.animate()
                    .alpha(1f)
                    .setDuration(210)
                    .setInterpolator(decel)
                    .start();

            scroll.animate()
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(270)
                    .setInterpolator(decel)
                    .start();

            // Staggered section reveal inside the sidebar
            int childCount = panel.getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = panel.getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                child.setAlpha(0f);
                child.setTranslationX(-dp(14));
                child.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setStartDelay(Math.min(220L, 30L + i * 26L))
                        .setDuration(230)
                        .setInterpolator(decel)
                        .start();
            }

            // Dial pop-in + smooth sweep from 0% to current CPU/GPU load
            if (cpuDialView != null) {
                cpuDialView.setScaleX(0.84f);
                cpuDialView.setScaleY(0.84f);
                cpuDialView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setStartDelay(75L)
                        .setDuration(280)
                        .setInterpolator(pop)
                        .start();
                cpuDialView.animateFromZero(cpuPct, 85L);
            }
            if (gpuDialView != null) {
                gpuDialView.setScaleX(0.84f);
                gpuDialView.setScaleY(0.84f);
                gpuDialView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setStartDelay(130L)
                        .setDuration(280)
                        .setInterpolator(pop)
                        .start();
                gpuDialView.animateFromZero(gpuPct, 140L);
            }
            if (cpuTempValueView != null) {
                cpuTempValueView.setScaleX(0.75f);
                cpuTempValueView.setScaleY(0.75f);
                cpuTempValueView.setAlpha(0f);
                cpuTempValueView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setStartDelay(150L)
                        .setDuration(240)
                        .setInterpolator(pop)
                        .start();
            }
            if (batTempValueView != null) {
                batTempValueView.setScaleX(0.75f);
                batTempValueView.setScaleY(0.75f);
                batTempValueView.setAlpha(0f);
                batTempValueView.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setStartDelay(190L)
                        .setDuration(240)
                        .setInterpolator(pop)
                        .start();
            }

            startChoreographerFpsLoop();
        } catch (Exception ignored) {
            sidebarVisible = false;
            sidebarScrollView = null;
        }
    }

    private void closeSidebarImmediate() {
        sidebarVisible = false;
        sidebarClosing = false;
        choreographerActive = false;
        bgServicesExpanded = false;
        bgServicesContainer = null;
        ramGuardToggleView = null;
        if (cpuDialView != null) cpuDialView.cancelAnimation();
        if (gpuDialView != null) gpuDialView.cancelAnimation();
        if (scrimAndSidebarRoot != null && windowManager != null) {
            scrimAndSidebarRoot.animate().cancel();
            if (sidebarScrollView != null) {
                sidebarScrollView.animate().cancel();
            }
            try {
                windowManager.removeView(scrimAndSidebarRoot);
            } catch (Exception ignored) {
            }
            scrimAndSidebarRoot = null;
        }
        sidebarScrollView = null;
    }

    private void closeSidebar() {
        if (!sidebarVisible && scrimAndSidebarRoot == null) {
            return;
        }
        if (sidebarClosing) {
            return;
        }
        sidebarVisible = false;
        choreographerActive = false;
        bgServicesExpanded = false;
        bgServicesContainer = null;
        ramGuardToggleView = null;
        if (cpuDialView != null) cpuDialView.cancelAnimation();
        if (gpuDialView != null) gpuDialView.cancelAnimation();

        final View rootToRemove = scrimAndSidebarRoot;
        final View scrollToSlide = sidebarScrollView;
        if (rootToRemove == null || windowManager == null) {
            scrimAndSidebarRoot = null;
            sidebarScrollView = null;
            return;
        }
        sidebarClosing = true;
        final int slideOutX = scrollToSlide != null && scrollToSlide.getWidth() > 0
                ? -scrollToSlide.getWidth()
                : -dp(290);

        if (scrollToSlide != null) {
            scrollToSlide.animate().cancel();
            scrollToSlide.animate()
                    .translationX(slideOutX)
                    .scaleX(0.96f)
                    .scaleY(0.97f)
                    .setDuration(180)
                    .setInterpolator(new AccelerateInterpolator(1.6f))
                    .start();
        }
        rootToRemove.animate().cancel();
        rootToRemove.animate()
                .alpha(0f)
                .setDuration(185)
                .setInterpolator(new AccelerateInterpolator(1.2f))
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        sidebarClosing = false;
                        try {
                            if (windowManager != null) {
                                windowManager.removeView(rootToRemove);
                            }
                        } catch (Exception ignored) {
                        }
                        if (scrimAndSidebarRoot == rootToRemove) {
                            scrimAndSidebarRoot = null;
                            sidebarScrollView = null;
                        }
                    }
                })
                .start();
    }

    private String formatRamGuardLabel(boolean enabled) {
        if (!enabled) {
            return "RAM Guard: OFF · Tap to auto-free below " + RAM_GUARD_THRESHOLD_MB + " MB";
        }
        if (ramGuardSessionFreedMb > 0L) {
            return "RAM Guard: ON · <" + RAM_GUARD_THRESHOLD_MB + " MB (+" + ramGuardSessionFreedMb + " MB freed)";
        }
        return "RAM Guard: ON · Auto-free below " + RAM_GUARD_THRESHOLD_MB + " MB";
    }

    private void applyRamGuardButtonStyle(boolean enabled) {
        TextView btn = ramGuardToggleView;
        if (btn == null) return;
        btn.setText(formatRamGuardLabel(enabled));
        btn.setTextColor(Color.parseColor(enabled ? "#34D399" : "#94A3B8"));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(enabled ? "#0E1F1A" : "#0F1722"));
        gd.setCornerRadius(dp(9));
        gd.setStroke(dp(1), Color.parseColor(enabled ? "#5510B981" : "#33FFFFFF"));
        btn.setBackground(gd);
    }

    private void runRamGuardSweep(String activeGamePkg) {
        if (ramGuardRunning || activeGamePkg == null || !activeGamePkg.equals(currentActiveGamePkg)) {
            return;
        }
        ramGuardRunning = true;
        try {
            long beforeBytes = getAvailableRamBytes();
            boolean hasShizuku = ShizukuHolder.hasPermission(this);
            List<RunningBgServiceRow> rows = scanRunningNonSystemBgServices(hasShizuku);
            if (rows.isEmpty()) {
                return;
            }
            int liveCpu = readRealCpuUsageRaw();
            boolean cpuCritical = liveCpu >= 95;
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            int limit = Math.min(rows.size(), 5);
            StringBuilder sh = new StringBuilder();
            int stopped = 0;
            for (int i = 0; i < limit; i++) {
                RunningBgServiceRow r = rows.get(i);
                if (!SAFE_PKG.matcher(r.packageName).matches()) continue;
                if (am != null) {
                    try {
                        am.killBackgroundProcesses(r.packageName);
                    } catch (Exception ignored) {
                    }
                }
                if (hasShizuku && !cpuCritical) {
                    sh.append("am force-stop ").append(r.packageName).append(" 2>/dev/null; ");
                }
                stopped++;
            }
            if (hasShizuku && !cpuCritical && sh.length() > 0) {
                ShizukuHolder.exec(this, sh.toString());
            }
            sleepQuiet(150L);
            long afterBytes = getAvailableRamBytes();
            long gainedMb = Math.max(0L, (afterBytes - beforeBytes) / (1024L * 1024L));
            if (gainedMb > 0L) {
                ramGuardSessionFreedMb += gainedMb;
            }
            final int finalStopped = stopped;
            final long finalGainedMb = gainedMb;
            mainHandler.post(() -> {
                if (ramValueView != null) {
                    ramValueView.setText(getFreeRamText());
                }
                applyRamGuardButtonStyle(prefs().getBoolean(KEY_RAM_GUARD, true));
                String msg = finalGainedMb > 0L
                        ? "RAM Guard freed +" + finalGainedMb + " MB · Stopped " + finalStopped + " app(s)"
                        : "RAM Guard stopped " + finalStopped + " BG app(s)";
                if (statusNoteView != null) {
                    statusNoteView.setText(msg);
                }
                Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
                if (bgServicesExpanded) {
                    refreshSidebarBgServicesList();
                }
            });
        } catch (Throwable ignored) {
        } finally {
            ramGuardRunning = false;
        }
    }

    private static final class RunningBgServiceRow {
        final String packageName;
        final String appLabel;
        final int serviceCount;
        final long ramMb;

        RunningBgServiceRow(String packageName, String appLabel, int serviceCount, long ramMb) {
            this.packageName = packageName;
            this.appLabel = appLabel;
            this.serviceCount = serviceCount;
            this.ramMb = ramMb;
        }
    }

    /**
     * Fast per-package RAM map in KB using `ps -A -o RSS=,ARGS=` (direct /proc read, zero dumpsys meminfo stall).
     * Sums RSS across all sub-processes (e.g. com.instagram.android + com.instagram.android:mqtt).
     */
    private Map<String, Long> fetchRunningRamMapKb(boolean hasShizuku) {
        Map<String, Long> ramKbMap = new HashMap<>();
        if (hasShizuku) {
            String psOut = ShizukuHolder.exec(this, "ps -A -o RSS=,ARGS= 2>/dev/null");
            if (psOut != null && !psOut.startsWith("ERROR:") && !psOut.contains("[timeout")) {
                for (String rawLine : psOut.split("\n")) {
                    String line = rawLine.trim();
                    if (line.isEmpty()) continue;
                    String[] parts = line.split("\\s+", 2);
                    if (parts.length < 2) continue;
                    long rssKb;
                    try {
                        rssKb = Long.parseLong(parts[0].trim());
                    } catch (Exception ignored) {
                        continue;
                    }
                    if (rssKb <= 0L) continue;
                    String procName = parts[1].trim().split("\\s+")[0];
                    int colonIdx = procName.indexOf(':');
                    String pkg = colonIdx > 0 ? procName.substring(0, colonIdx) : procName;
                    if (!SAFE_PKG.matcher(pkg).matches()) continue;
                    ramKbMap.put(pkg, ramKbMap.getOrDefault(pkg, 0L) + rssKb);
                }
            }
        }
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null && !procs.isEmpty()) {
                    for (ActivityManager.RunningAppProcessInfo pi : procs) {
                        if (pi.pid <= 0 || pi.pkgList == null || pi.pkgList.length == 0) continue;
                        String pkg = pi.pkgList[0];
                        if (!SAFE_PKG.matcher(pkg).matches() || ramKbMap.containsKey(pkg)) continue;
                        try {
                            android.os.Debug.MemoryInfo[] mis = am.getProcessMemoryInfo(new int[]{pi.pid});
                            if (mis != null && mis.length > 0 && mis[0] != null) {
                                long pssKb = mis[0].getTotalPss();
                                if (pssKb > 0L) {
                                    ramKbMap.put(pkg, pssKb);
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return ramKbMap;
    }

    @SuppressWarnings("deprecation")
    private List<RunningBgServiceRow> scanRunningNonSystemBgServices(boolean hasShizuku) {
        Set<String> protectedSet = buildCoreProtectedSet(
                new HashSet<>(readStringArrayPref(KEY_PROTECTED_PACKAGES)),
                currentActiveGamePkg
        );
        Set<String> thirdParty = hasShizuku ? fetchThirdPartyPackages() : fetchNonSystemPackagesNoShizuku();
        if (thirdParty.isEmpty()) {
            thirdParty = fetchNonSystemPackagesNoShizuku();
        }
        Map<String, Integer> svcCounts = new HashMap<>();
        Map<String, Long> ramKbMap = fetchRunningRamMapKb(hasShizuku);

        if (hasShizuku) {
            String svcDump = ShizukuHolder.exec(this, "dumpsys activity services 2>/dev/null | grep -E \"ServiceRecord\\{\"");
            if (svcDump != null && !svcDump.startsWith("ERROR:")) {
                for (String line : svcDump.split("\n")) {
                    Matcher m = PKG_PATTERN.matcher(line);
                    if (m.find()) {
                        String pkg = m.group(1);
                        if (thirdParty.contains(pkg) && !protectedSet.contains(pkg)) {
                            svcCounts.put(pkg, svcCounts.getOrDefault(pkg, 0) + 1);
                        }
                    }
                }
            }
            for (String pkg : ramKbMap.keySet()) {
                if (thirdParty.contains(pkg) && !protectedSet.contains(pkg) && !svcCounts.containsKey(pkg)) {
                    svcCounts.put(pkg, 1);
                }
            }
        }

        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                for (ActivityManager.RunningServiceInfo rsi : am.getRunningServices(150)) {
                    if (rsi.service != null && rsi.service.getPackageName() != null) {
                        String pkg = rsi.service.getPackageName();
                        if (thirdParty.contains(pkg) && !protectedSet.contains(pkg)) {
                            svcCounts.put(pkg, svcCounts.getOrDefault(pkg, 0) + 1);
                        }
                    }
                }
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null) {
                    for (ActivityManager.RunningAppProcessInfo pi : procs) {
                        if (pi.pkgList != null) {
                            for (String pkg : pi.pkgList) {
                                if (thirdParty.contains(pkg) && !protectedSet.contains(pkg) && !svcCounts.containsKey(pkg)) {
                                    svcCounts.put(pkg, 1);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        List<RunningBgServiceRow> rows = new ArrayList<>();
        PackageManager pm = getPackageManager();
        for (Map.Entry<String, Integer> entry : svcCounts.entrySet()) {
            String pkg = entry.getKey();
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                    continue;
                }
            } catch (Exception ignored) {
            }
            long kb = ramKbMap.getOrDefault(pkg, 0L);
            long mb = kb > 0L ? Math.max(1L, Math.round(kb / 1024.0)) : 0L;
            rows.add(new RunningBgServiceRow(pkg, shortAppLabel(pkg), entry.getValue(), mb));
        }
        // Sort highest RAM usage first (like GG Mouse Pro) so the biggest lag culprits sit on top
        rows.sort((a, b) -> {
            int ramCmp = Long.compare(b.ramMb, a.ramMb);
            if (ramCmp != 0) return ramCmp;
            int svcCmp = Integer.compare(b.serviceCount, a.serviceCount);
            return svcCmp != 0 ? svcCmp : a.packageName.compareToIgnoreCase(b.packageName);
        });
        return rows;
    }

    private void forceCloseSingleBgApp(String pkg, long estRamMb) {
        if (!SAFE_PKG.matcher(pkg).matches()) return;
        if (statusNoteView != null) {
            statusNoteView.setText("Stopping " + pkg + "...");
        }
        runWorker(() -> {
            long beforeBytes = getAvailableRamBytes();
            boolean hasShizuku = ShizukuHolder.hasPermission(this);
            try {
                ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
                if (am != null) {
                    am.killBackgroundProcesses(pkg);
                }
            } catch (Exception ignored) {
            }
            if (hasShizuku) {
                ShizukuHolder.exec(this, "am force-stop " + pkg + " 2>/dev/null; am kill " + pkg + " 2>/dev/null");
            }
            sleepQuiet(120L);
            long freedMb = Math.max(0L, (getAvailableRamBytes() - beforeBytes) / (1024L * 1024L));
            final long displayMb = freedMb > 0L ? freedMb : estRamMb;
            mainHandler.post(() -> {
                if (ramValueView != null) ramValueView.setText(getFreeRamText());
                if (statusNoteView != null) {
                    statusNoteView.setText(hasShizuku
                            ? "Stopped " + pkg + (displayMb > 0L ? " (+" + displayMb + " MB RAM)" : "")
                            : "Trimmed " + pkg + " (start Shizuku for force-stop)");
                }
                if (bgServicesExpanded) refreshSidebarBgServicesList();
            });
        });
    }

    private void forceCloseAllListedBgApps(List<RunningBgServiceRow> rows) {
        if (rows == null || rows.isEmpty()) return;
        if (statusNoteView != null) {
            statusNoteView.setText("Stopping " + rows.size() + " BG service app(s)...");
        }
        runWorker(() -> {
            long beforeBytes = getAvailableRamBytes();
            boolean hasShizuku = ShizukuHolder.hasPermission(this);
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            StringBuilder sh = new StringBuilder();
            for (RunningBgServiceRow r : rows) {
                if (!SAFE_PKG.matcher(r.packageName).matches()) continue;
                if (am != null) {
                    try {
                        am.killBackgroundProcesses(r.packageName);
                    } catch (Exception ignored) {
                    }
                }
                sh.append("am force-stop ").append(r.packageName).append(" 2>/dev/null; ");
            }
            if (hasShizuku && sh.length() > 0) {
                ShizukuHolder.exec(this, sh.toString());
            }
            sleepQuiet(150L);
            long freedMb = Math.max(0L, (getAvailableRamBytes() - beforeBytes) / (1024L * 1024L));
            mainHandler.post(() -> {
                if (ramValueView != null) ramValueView.setText(getFreeRamText());
                if (statusNoteView != null) {
                    statusNoteView.setText("Stopped " + rows.size() + " BG app(s)"
                            + (freedMb > 0L ? " (+" + freedMb + " MB freed)" : ""));
                }
                if (bgServicesExpanded) refreshSidebarBgServicesList();
            });
        });
    }

    private void refreshSidebarBgServicesList() {
        final LinearLayout container = bgServicesContainer;
        if (container == null || !sidebarVisible) return;
        container.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("Scanning package RAM usage...");
        loading.setTextColor(Color.parseColor("#94A3B8"));
        loading.setTextSize(9.5f);
        container.addView(loading);

        runWorker(() -> {
            boolean hasShizuku = ShizukuHolder.hasPermission(this);
            List<RunningBgServiceRow> rows = scanRunningNonSystemBgServices(hasShizuku);
            long totalMb = 0L;
            for (RunningBgServiceRow r : rows) {
                totalMb += r.ramMb;
            }
            final long finalTotalMb = totalMb;
            mainHandler.post(() -> {
                LinearLayout target = bgServicesContainer;
                if (target == null || !sidebarVisible || !bgServicesExpanded) return;
                target.removeAllViews();

                LinearLayout topBar = new LinearLayout(this);
                topBar.setOrientation(LinearLayout.HORIZONTAL);
                topBar.setGravity(Gravity.CENTER_VERTICAL);
                topBar.setPadding(0, 0, 0, dp(5));

                TextView countTv = new TextView(this);
                countTv.setText(rows.isEmpty()
                        ? "No unprotected non-system BG apps"
                        : rows.size() + " running" + (finalTotalMb > 0L ? " · " + finalTotalMb + " MB" : ""));
                countTv.setTextColor(Color.parseColor("#CBD5E1"));
                countTv.setTextSize(9.5f);
                countTv.setTypeface(Typeface.DEFAULT_BOLD);
                topBar.addView(countTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                if (!rows.isEmpty()) {
                    TextView killAllBtn = makeActionButton("Stop All", "#2A1215", "#77EF4444", "#FCA5A5");
                    killAllBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
                    killAllBtn.setTextSize(8.5f);
                    killAllBtn.setOnClickListener(v -> forceCloseAllListedBgApps(rows));
                    topBar.addView(killAllBtn);
                }
                target.addView(topBar);

                int limit = Math.min(rows.size(), 15);
                for (int i = 0; i < limit; i++) {
                    final RunningBgServiceRow row = rows.get(i);
                    LinearLayout itemRow = new LinearLayout(this);
                    itemRow.setOrientation(LinearLayout.HORIZONTAL);
                    itemRow.setGravity(Gravity.CENTER_VERTICAL);
                    itemRow.setPadding(0, dp(4), 0, dp(4));

                    LinearLayout infoCol = new LinearLayout(this);
                    infoCol.setOrientation(LinearLayout.VERTICAL);

                    // GG Mouse Pro style: exact package name prominently on top
                    TextView pkgTv = new TextView(this);
                    pkgTv.setText(row.packageName);
                    pkgTv.setTextColor(Color.WHITE);
                    pkgTv.setTextSize(9.2f);
                    pkgTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                    pkgTv.setSingleLine(true);
                    pkgTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                    infoCol.addView(pkgTv);

                    // Live RAM usage MB + app label + service count
                    TextView metaTv = new TextView(this);
                    String ramStr = row.ramMb > 0L ? (row.ramMb + " MB") : "-- MB";
                    metaTv.setText(ramStr + " · " + row.appLabel + " · " + row.serviceCount + " svc");
                    String ramColor = row.ramMb >= 100L ? "#F87171" : (row.ramMb >= 50L ? "#FBBF24" : "#34D399");
                    metaTv.setTextColor(Color.parseColor(row.ramMb > 0L ? ramColor : "#64748B"));
                    metaTv.setTextSize(8.5f);
                    metaTv.setTypeface(Typeface.DEFAULT_BOLD);
                    metaTv.setSingleLine(true);
                    metaTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    infoCol.addView(metaTv);

                    LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    infoLp.rightMargin = dp(6);
                    itemRow.addView(infoCol, infoLp);

                    TextView stopBtn = makeActionButton("Stop", "#2A1215", "#77EF4444", "#FCA5A5");
                    stopBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
                    stopBtn.setTextSize(9f);
                    stopBtn.setOnClickListener(v -> forceCloseSingleBgApp(row.packageName, row.ramMb));
                    itemRow.addView(stopBtn);

                    target.addView(itemRow);
                }
            });
        });
    }

    private void removeInGameControlsOnly() {
        closeSidebar();
        if (edgeHandleView != null && windowManager != null) {
            try {
                windowManager.removeView(edgeHandleView);
            } catch (Exception ignored) {
            }
            edgeHandleView = null;
        }
    }

    private void removeAllOverlays() {
        capsuleGeneration.incrementAndGet();
        cancelCapsuleTasks();
        closeSidebarImmediate();
        removeInGameControlsOnly();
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
                if (elapsedNs >= 1_000_000_000L) {
                    int cap = getMaxSupportedRefreshRate();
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
                    String curMode = prefs().getString(KEY_MODE, "balanced");
                    if (cpuDialView != null) {
                        cpuDialView.setPercent(readLiveCpuUsage(curMode));
                    }
                    if (gpuDialView != null) {
                        gpuDialView.setPercent(readLiveGpuUsage(curMode));
                    }
                    int batTempNow = getBatteryTempC();
                    if (batTempValueView != null) {
                        batTempValueView.setValueText(batTempNow + "°");
                    }
                    if (cpuTempValueView != null) {
                        cpuTempValueView.setValueText(getCpuTempC(curMode, batTempNow) + "°");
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

    private TempCircleView addTempCircle(
            LinearLayout parent,
            String label,
            String value,
            int accentColor,
            boolean addBottomGap
    ) {
        int size = dp(36);
        TempCircleView circle = new TempCircleView(this, label, value, accentColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        if (addBottomGap) lp.bottomMargin = dp(4);
        parent.addView(circle, lp);
        return circle;
    }

    private final class TempCircleView extends View {
        private final String label;
        private String valueText;
        private final int accentColor;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();

        TempCircleView(Context context, String label, String valueText, int accentColor) {
            super(context);
            this.label = label;
            this.valueText = valueText;
            this.accentColor = accentColor;

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(Color.argb(36, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));

            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(1));
            strokePaint.setColor(Color.argb(195, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));

            valuePaint.setColor(Color.WHITE);
            valuePaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, getResources().getDisplayMetrics()));
            valuePaint.setTypeface(Typeface.MONOSPACE);
            valuePaint.setFakeBoldText(true);
            valuePaint.setTextAlign(Paint.Align.CENTER);

            labelPaint.setColor(accentColor);
            labelPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 6.2f, getResources().getDisplayMetrics()));
            labelPaint.setTypeface(Typeface.DEFAULT_BOLD);
            labelPaint.setTextAlign(Paint.Align.CENTER);
        }

        void setValueText(String next) {
            if (next != null && !next.equals(this.valueText)) {
                this.valueText = next;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float size = Math.min(w, h) - dp(2);
            float left = (w - size) / 2f;
            float top = (h - size) / 2f;
            oval.set(left, top, left + size, top + size);
            canvas.drawOval(oval, fillPaint);
            canvas.drawOval(oval, strokePaint);

            float cx = w / 2f;
            float cy = h / 2f;
            Paint.FontMetrics vFm = valuePaint.getFontMetrics();
            float valBaseline = (cy - dp(3)) - (vFm.ascent + vFm.descent) / 2f;
            canvas.drawText(valueText, cx, valBaseline, valuePaint);

            Paint.FontMetrics lFm = labelPaint.getFontMetrics();
            float lblBaseline = (cy + dp(7)) - (lFm.ascent + lFm.descent) / 2f;
            canvas.drawText(label, cx, lblBaseline, labelPaint);
        }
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
        val.setTextSize(isBottom ? 10.5f : 11.5f);
        val.setSingleLine(true);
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
        private int targetPercent;
        private float animatedPercent;
        private final int arcColor;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private ValueAnimator sweepAnimator;

        CircularDialView(Context context, String label, int percent, int arcColor) {
            super(context);
            this.label = label;
            this.targetPercent = Math.max(0, Math.min(100, percent));
            this.animatedPercent = this.targetPercent;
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

            float sweep = 360f * (Math.max(0f, Math.min(100f, animatedPercent)) / 100f);
            canvas.drawArc(oval, -90f, sweep, false, arcPaint);

            float cx = w / 2f;
            float cy = h / 2f;
            canvas.drawText(Math.round(animatedPercent) + "%", cx, cy + dp(1), valuePaint);
            canvas.drawText(label, cx, cy + dp(11), labelPaint);
        }

        void animateFromZero(int toPercent, long startDelayMs) {
            int clamped = Math.max(0, Math.min(100, toPercent));
            targetPercent = clamped;
            animatedPercent = 0f;
            cancelAnimation();
            invalidate();
            sweepAnimator = ValueAnimator.ofFloat(0f, clamped);
            sweepAnimator.setStartDelay(startDelayMs);
            sweepAnimator.setDuration(620L);
            sweepAnimator.setInterpolator(new DecelerateInterpolator(2.4f));
            sweepAnimator.addUpdateListener(anim -> {
                animatedPercent = (Float) anim.getAnimatedValue();
                invalidate();
            });
            sweepAnimator.start();
        }

        void setPercent(int nextPercent) {
            int clamped = Math.max(0, Math.min(100, nextPercent));
            if (clamped == targetPercent) {
                return;
            }
            float from = animatedPercent;
            targetPercent = clamped;
            cancelAnimation();
            sweepAnimator = ValueAnimator.ofFloat(from, clamped);
            sweepAnimator.setDuration(380L);
            sweepAnimator.setInterpolator(new DecelerateInterpolator(2.0f));
            sweepAnimator.addUpdateListener(anim -> {
                animatedPercent = (Float) anim.getAnimatedValue();
                invalidate();
            });
            sweepAnimator.start();
        }

        void cancelAnimation() {
            if (sweepAnimator != null) {
                sweepAnimator.cancel();
                sweepAnimator = null;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            cancelAnimation();
            super.onDetachedFromWindow();
        }
    }

    private int readSysInt(String... paths) {
        for (String path : paths) {
            try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(path))) {
                String line = br.readLine();
                if (line != null) {
                    String digits = line.trim().replaceAll("[^0-9].*$", "");
                    if (!digits.isEmpty()) {
                        return Integer.parseInt(digits);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    private int readRealCpuUsageRaw() {
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("/proc/stat"))) {
            String line = br.readLine();
            if (line != null && line.startsWith("cpu ")) {
                String[] toks = line.trim().split("\\s+");
                if (toks.length >= 5) {
                    long total = Long.parseLong(toks[1]) + Long.parseLong(toks[2])
                            + Long.parseLong(toks[3]) + Long.parseLong(toks[4])
                            + (toks.length > 5 ? Long.parseLong(toks[5]) : 0L);
                    long idle = Long.parseLong(toks[4]) + (toks.length > 5 ? Long.parseLong(toks[5]) : 0L);
                    if (lastSidebarCpuTotal > 0 && total > lastSidebarCpuTotal) {
                        long tDiff = total - lastSidebarCpuTotal;
                        long iDiff = Math.max(0L, idle - lastSidebarCpuIdle);
                        lastSidebarCpuTotal = total;
                        lastSidebarCpuIdle = idle;
                        return (int) Math.max(1, Math.min(100, Math.round(((tDiff - iDiff) * 100.0) / tDiff)));
                    }
                    lastSidebarCpuTotal = total;
                    lastSidebarCpuIdle = idle;
                }
            }
        } catch (Exception ignored) {
        }
        int cur = readSysInt(
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq",
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"
        );
        int max = readSysInt(
                "/sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq",
                "/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq"
        );
        if (cur > 0 && max > 0) {
            return Math.max(5, Math.min(100, Math.round((cur * 100f) / max)));
        }
        return -1;
    }

    private int readLiveCpuUsage(String mode) {
        int raw = readRealCpuUsageRaw();
        if (raw >= 0) {
            return raw;
        }
        return "monster".equals(mode) ? 100 : ("balanced".equals(mode) ? 50 : 35);
    }

    private int readGpuDevfreqPercent() {
        try {
            java.io.File devfreqDir = new java.io.File("/sys/class/devfreq");
            java.io.File[] children = devfreqDir.listFiles();
            if (children != null) {
                for (java.io.File sub : children) {
                    String low = sub.getName().toLowerCase(Locale.US);
                    if (low.contains("gpu") || low.contains("mali") || low.contains("pvr") || low.contains("13000000")) {
                        int cur = readSysInt(new java.io.File(sub, "cur_freq").getAbsolutePath());
                        int max = readSysInt(new java.io.File(sub, "max_freq").getAbsolutePath());
                        if (cur > 0 && max > 0) {
                            return Math.max(5, Math.min(100, Math.round((cur * 100f) / max)));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private int readLiveGpuUsage(String mode) {
        int raw = readSysInt(
                "/sys/module/pvrsrvkm/parameters/gpu_utilization",
                "/sys/module/ged/parameters/gpu_busy",
                "/sys/kernel/ged/hal/gpu_utilization",
                "/proc/mali/utilization",
                "/sys/class/misc/mali0/device/utilization"
        );
        if (raw >= 0 && raw <= 100) {
            return raw;
        }
        int devfreqPct = readGpuDevfreqPercent();
        if (devfreqPct >= 0 && devfreqPct <= 100) {
            return devfreqPct;
        }
        long now = System.currentTimeMillis();
        if (sidebarVisible && !gpuPollInFlight && (now - lastGpuShizukuPollMs) >= 3000L) {
            int curCpu = readRealCpuUsageRaw();
            if (curCpu >= 95) {
                if ("monster".equals(mode)) {
                    return 100;
                }
                return lastGpuShizukuValue >= 0 ? lastGpuShizukuValue : ("balanced".equals(mode) ? 50 : 35);
            }
            lastGpuShizukuPollMs = now;
            gpuPollInFlight = true;
            runWorker(() -> {
                try {
                    if (!ShizukuHolder.hasPermission(GameWatcherService.this)) {
                        return;
                    }
                    String shRaw = ShizukuHolder.exec(
                            GameWatcherService.this,
                            "cat /sys/module/pvrsrvkm/parameters/gpu_utilization /sys/module/ged/parameters/gpu_busy /sys/kernel/ged/hal/gpu_utilization 2>/dev/null | head -n 1"
                    );
                    if (shRaw != null && !shRaw.startsWith("ERROR:")) {
                        String digits = shRaw.trim().replaceAll("[^0-9].*$", "");
                        if (!digits.isEmpty()) {
                            int val = Integer.parseInt(digits);
                            if (val >= 0 && val <= 100) {
                                lastGpuShizukuValue = val;
                            }
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    gpuPollInFlight = false;
                }
            });
        }
        if (lastGpuShizukuValue >= 0 && (now - lastGpuShizukuPollMs) < 4000L) {
            return lastGpuShizukuValue;
        }
        if ("monster".equals(mode)) {
            int cpuPct = readLiveCpuUsage(mode);
            return Math.min(100, Math.max(88, Math.round(cpuPct * 0.25f + 75f)));
        }
        return "balanced".equals(mode) ? 50 : 35;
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
            long availMb = mi.availMem / (1024L * 1024L);
            long totalMb = Math.max(1L, mi.totalMem / (1024L * 1024L));
            return availMb + "/" + totalMb + "M";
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
