package com.a2tune.booster;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GameWatcherService extends Service {

    public static final String PREFS_NAME = "a2_tune_prefs";
    public static final String KEY_WATCHER_ENABLED = "watcher_enabled";
    public static final String KEY_LIBRARY_PACKAGES = "library_packages";
    public static final String KEY_RESTRICTED_PACKAGES = "restricted_packages";
    public static final String KEY_MODE = "mode";
    public static final String KEY_DOWNSCALE = "downscale";
    public static final String KEY_REFRESH_TARGET = "refresh_target";
    public static final String KEY_FORCE_GPU = "force_gpu";
    public static final String KEY_DISABLE_HW_OVERLAYS = "disable_hw_overlays";
    public static final String KEY_BLOCK_DND = "block_notifications_dnd";

    private static final String CHANNEL_ID = "a2_tune_watcher_channel";
    private static final int NOTIFICATION_ID = 4201;
    private static final Pattern PKG_PATTERN = Pattern.compile("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/");
    private static final Pattern SAFE_PKG = Pattern.compile("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$");

    private static volatile boolean running = false;
    private static volatile String currentActiveGamePkg = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScheduledExecutorService scheduler;
    private WindowManager windowManager;

    private View edgeHandleView;
    private View scrimAndSidebarRoot;
    private View boostToastView;
    private TextView fpsValueView;
    private TextView ramValueView;
    private TextView timeValueView;
    private TextView batteryValueView;
    private TextView statusNoteView;

    private boolean sidebarVisible = false;
    private boolean choreographerActive = false;
    private boolean dndActivatedByBooster = false;
    private long lastFpsSampleNs = 0L;
    private int frameCounter = 0;
    private int latestFps = 60;
    private int nullPollMisses = 0;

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
        startForeground(NOTIFICATION_ID, buildNotification("Standby · Booster inactive"));

        scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(this::pollForegroundGame, 1, 2, TimeUnit.SECONDS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        updateNotification(currentActiveGamePkg != null
                ? "Booster active · " + currentActiveGamePkg
                : "Standby · Booster inactive");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (currentActiveGamePkg != null) {
            final String pkg = currentActiveGamePkg;
            currentActiveGamePkg = null;
            Executors.newSingleThreadExecutor().execute(() -> deactivateGameMode(pkg));
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        mainHandler.post(this::removeAllOverlays);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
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
        if (!prefs().getBoolean(KEY_WATCHER_ENABLED, false)) {
            return;
        }
        if (!ShizukuHolder.hasPermission()) {
            return;
        }

        String out = ShizukuHolder.exec(
                this,
                "dumpsys activity activities | grep -m1 -E \"topResumedActivity|mResumedActivity\""
        );
        String topPkg = parseTopPackage(out);

        if (topPkg == null) {
            nullPollMisses++;
            if (nullPollMisses < 2) {
                return;
            }
        } else {
            nullPollMisses = 0;
        }

        if (getPackageName().equals(topPkg)) {
            return;
        }

        Set<String> library = new HashSet<>(readStringArrayPref(KEY_LIBRARY_PACKAGES));
        boolean inLibrary = topPkg != null && library.contains(topPkg);

        if (inLibrary && !topPkg.equals(currentActiveGamePkg)) {
            if (currentActiveGamePkg != null) {
                deactivateGameMode(currentActiveGamePkg);
            }
            currentActiveGamePkg = topPkg;
            activateGameMode(topPkg);
            updateNotification("Booster active · " + topPkg);
            mainHandler.post(() -> {
                showBoostToast(topPkg);
                attachEdgeHandle();
            });
        } else if (!inLibrary && currentActiveGamePkg != null) {
            String previousGame = currentActiveGamePkg;
            currentActiveGamePkg = null;
            deactivateGameMode(previousGame);
            updateNotification("Standby · Booster inactive");
            mainHandler.post(this::removeAllOverlays);
        }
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
        SharedPreferences p = prefs();
        String mode = p.getString(KEY_MODE, "balanced");
        float scale = p.getFloat(KEY_DOWNSCALE, 0.85f);
        int refresh = p.getInt(KEY_REFRESH_TARGET, 45);
        boolean forceGpu = p.getBoolean(KEY_FORCE_GPU, true);
        boolean disableHw = p.getBoolean(KEY_DISABLE_HW_OVERLAYS, false);
        boolean blockDnd = p.getBoolean(KEY_BLOCK_DND, false);

        StringBuilder cmd = new StringBuilder();
        cmd.append("pm trim-caches 512M 2>/dev/null; ");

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

        List<String> restricted = readStringArrayPref(KEY_RESTRICTED_PACKAGES);
        if (!restricted.isEmpty()) {
            Set<String> thirdParty = fetchThirdPartyPackages();
            for (String appPkg : restricted) {
                if (thirdParty.isEmpty() || thirdParty.contains(appPkg)) {
                    cmd.append("cmd appops set ").append(appPkg).append(" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null; ");
                    cmd.append("am set-standby-bucket ").append(appPkg).append(" restricted 2>/dev/null; ");
                    cmd.append("am force-stop ").append(appPkg).append(" 2>/dev/null; ");
                }
            }
        }

        ShizukuHolder.exec(this, cmd.toString());
    }

    private void deactivateGameMode(String gamePkg) {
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
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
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

    private void showBoostToast(String gamePkg) {
        if (!canShowOverlay() || windowManager == null) {
            return;
        }
        if (boostToastView != null) {
            try {
                windowManager.removeView(boostToastView);
            } catch (Exception ignored) {
            }
            boostToastView = null;
        }

        String mode = prefs().getString(KEY_MODE, "balanced");
        int accent = "monster".equals(mode) ? Color.parseColor("#10B981") : Color.parseColor("#3B82F6");

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(16), dp(10), dp(16), dp(10));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E60E1319"));
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), accent);
        pill.setBackground(bg);

        View dot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(10);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(accent);
        dot.setBackground(dotBg);
        pill.addView(dot, dotLp);

        TextView text = new TextView(this);
        text.setTextColor(Color.WHITE);
        text.setTextSize(12);
        text.setText("A2 Tune · Boosted · Cache cleared · " + mode.toUpperCase(Locale.US));
        pill.addView(text);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(34);

        try {
            windowManager.addView(pill, lp);
            boostToastView = pill;
            mainHandler.postDelayed(() -> {
                if (boostToastView != null && windowManager != null) {
                    try {
                        windowManager.removeView(boostToastView);
                    } catch (Exception ignored) {
                    }
                    boostToastView = null;
                }
            }, 2600);
        } catch (Exception ignored) {
        }
    }

    private void attachEdgeHandle() {
        if (!canShowOverlay() || windowManager == null || edgeHandleView != null) {
            return;
        }

        LinearLayout handle = new LinearLayout(this);
        handle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        handle.setPadding(dp(2), 0, 0, 0);

        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(Color.parseColor("#8838BDF8"));
        barBg.setCornerRadius(dp(4));
        bar.setBackground(barBg);
        handle.addView(bar, new LinearLayout.LayoutParams(dp(4), dp(52)));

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
                dp(22),
                dp(130),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;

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

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.parseColor("#55000000"));
        root.setOnClickListener(v -> closeSidebar());

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(16), dp(14), dp(16));
        panel.setClickable(true);

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(Color.parseColor("#F20D1117"));
        panelBg.setCornerRadii(new float[]{0, 0, dp(18), dp(18), dp(18), dp(18), 0, 0});
        panelBg.setStroke(dp(1), Color.parseColor("#3310B981"));
        panel.setBackground(panelBg);

        TextView title = new TextView(this);
        title.setText("A2 Tune · Game Sidebar");
        title.setTextColor(Color.WHITE);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        panel.addView(title);

        TextView sub = new TextView(this);
        sub.setText(currentActiveGamePkg != null ? currentActiveGamePkg : "Active Game");
        sub.setTextColor(Color.parseColor("#38BDF8"));
        sub.setTextSize(11);
        sub.setPadding(0, dp(2), 0, dp(10));
        panel.addView(sub);

        // 4-Column Telemetry Strip: FPS | CPU | GPU | RAM
        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.HORIZONTAL);
        metricsRow.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable metricsBg = new GradientDrawable();
        metricsBg.setColor(Color.parseColor("#131922"));
        metricsBg.setCornerRadius(dp(12));
        metricsRow.setBackground(metricsBg);

        String mode = prefs().getString(KEY_MODE, "balanced");
        String cpuTarget = "monster".equals(mode) ? "90%" : ("balanced".equals(mode) ? "50%" : "35%");
        String gpuTarget = cpuTarget;

        fpsValueView = addMetricCell(metricsRow, "FPS", String.valueOf(latestFps), "#10B981");
        addMetricCell(metricsRow, "CPU", cpuTarget, "#38BDF8");
        addMetricCell(metricsRow, "GPU", gpuTarget, "#3B82F6");
        ramValueView = addMetricCell(metricsRow, "FREE", getFreeRamText(), "#E2E8F0");
        panel.addView(metricsRow);

        // Current Time & Battery % Row
        LinearLayout clockBatRow = new LinearLayout(this);
        clockBatRow.setOrientation(LinearLayout.HORIZONTAL);
        clockBatRow.setPadding(dp(8), dp(6), dp(8), dp(8));
        GradientDrawable cbBg = new GradientDrawable();
        cbBg.setColor(Color.parseColor("#131922"));
        cbBg.setCornerRadius(dp(10));
        clockBatRow.setBackground(cbBg);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cbLp.topMargin = dp(6);
        timeValueView = addMetricCell(clockBatRow, "TIME", getCurrentTimeText(), "#38BDF8");
        batteryValueView = addMetricCell(clockBatRow, "BATTERY", getBatteryText(), "#10B981");
        panel.addView(clockBatRow, cbLp);

        // Mode Switcher
        addSectionLabel(panel, "Performance Mode");
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (final String m : new String[]{"normal", "balanced", "monster"}) {
            boolean active = m.equals(mode);
            TextView btn = makeActionButton(
                    m.substring(0, 1).toUpperCase(Locale.US) + m.substring(1),
                    active ? ("monster".equals(m) ? "#10B981" : "#3B82F6") : "#1A222C",
                    active ? "#0B0D10" : "#E2E8F0"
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
                    Executors.newSingleThreadExecutor().execute(() -> activateGameMode(activePkg));
                }
                closeSidebar();
                openSidebar();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(6);
            modeRow.addView(btn, blp);
        }
        panel.addView(modeRow);

        // Refresh Target Switcher
        addSectionLabel(panel, "Refresh Cap");
        LinearLayout hzRow = new LinearLayout(this);
        hzRow.setOrientation(LinearLayout.HORIZONTAL);
        int curHz = prefs().getInt(KEY_REFRESH_TARGET, 45);
        for (final int hz : new int[]{30, 45, 60}) {
            boolean active = curHz == hz;
            TextView btn = makeActionButton(
                    hz + " Hz",
                    active ? "#38BDF8" : "#1A222C",
                    active ? "#0B0D10" : "#E2E8F0"
            );
            btn.setOnClickListener(v -> {
                prefs().edit().putInt(KEY_REFRESH_TARGET, hz).apply();
                final String activePkg = currentActiveGamePkg;
                if (activePkg != null) {
                    Executors.newSingleThreadExecutor().execute(() -> activateGameMode(activePkg));
                }
                closeSidebar();
                openSidebar();
            });
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            hlp.rightMargin = dp(6);
            hzRow.addView(btn, hlp);
        }
        panel.addView(hzRow);

        // Quick Actions (No call rejection, no screenshot, no recorder, no animation toggle)
        addSectionLabel(panel, "Game Actions");
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView clearBtn = makeActionButton("Clear Cache", "#10B981", "#0B0D10");
        clearBtn.setOnClickListener(v -> {
            if (statusNoteView != null) {
                statusNoteView.setText("Trimming caches & sweeping RAM...");
            }
            Executors.newSingleThreadExecutor().execute(() -> {
                ShizukuHolder.exec(this, "pm trim-caches 512M 2>/dev/null");
                mainHandler.post(() -> {
                    if (ramValueView != null) ramValueView.setText(getFreeRamText());
                    if (statusNoteView != null) statusNoteView.setText("Cache cleared via Shizuku");
                });
            });
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = dp(6);
        actRow.addView(clearBtn, clp);

        TextView stopBgBtn = makeActionButton("Restrict BG", "#3B82F6", "#0B0D10");
        stopBgBtn.setOnClickListener(v -> {
            if (statusNoteView != null) {
                statusNoteView.setText("Restricting selected non-system apps...");
            }
            Executors.newSingleThreadExecutor().execute(() -> {
                List<String> restricted = readStringArrayPref(KEY_RESTRICTED_PACKAGES);
                StringBuilder c = new StringBuilder();
                for (String pkg : restricted) {
                    c.append("cmd appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND ignore 2>/dev/null; ");
                    c.append("am force-stop ").append(pkg).append(" 2>/dev/null; ");
                }
                if (c.length() > 0) {
                    ShizukuHolder.exec(this, c.toString());
                }
                mainHandler.post(() -> {
                    if (ramValueView != null) ramValueView.setText(getFreeRamText());
                    if (statusNoteView != null) {
                        statusNoteView.setText(restricted.size() + " selected app(s) restricted");
                    }
                });
            });
        });
        actRow.addView(stopBgBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        panel.addView(actRow);

        boolean dndOn = prefs().getBoolean(KEY_BLOCK_DND, false);
        TextView dndBtn = makeActionButton(
                dndOn ? "DND Notifications: Blocked (Tap to Unblock)" : "DND Notifications: Normal (Tap to Block)",
                dndOn ? "#10B981" : "#1A222C",
                dndOn ? "#0B0D10" : "#E2E8F0"
        );
        LinearLayout.LayoutParams dndLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        dndLp.topMargin = dp(8);
        dndBtn.setOnClickListener(v -> {
            boolean nextDnd = !prefs().getBoolean(KEY_BLOCK_DND, false);
            dndActivatedByBooster = nextDnd;
            prefs().edit().putBoolean(KEY_BLOCK_DND, nextDnd).apply();
            Executors.newSingleThreadExecutor().execute(() -> {
                String dndCmd = nextDnd
                        ? "cmd notification set_dnd on 2>/dev/null || settings put global zen_mode 1"
                        : "cmd notification set_dnd off 2>/dev/null || settings put global zen_mode 0";
                ShizukuHolder.exec(this, dndCmd);
            });
            closeSidebar();
            openSidebar();
        });
        panel.addView(dndBtn, dndLp);

        statusNoteView = new TextView(this);
        statusNoteView.setText("Tap outside sidebar to hide · System apps protected");
        statusNoteView.setTextColor(Color.parseColor("#94A3B8"));
        statusNoteView.setTextSize(10);
        statusNoteView.setPadding(0, dp(10), 0, 0);
        panel.addView(statusNoteView);

        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                dp(296),
                WindowManager.LayoutParams.WRAP_CONTENT
        );
        panelLp.gravity = Gravity.CENTER_VERTICAL;
        root.addView(panel, panelLp);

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
        closeSidebar();
        if (edgeHandleView != null && windowManager != null) {
            try {
                windowManager.removeView(edgeHandleView);
            } catch (Exception ignored) {
            }
            edgeHandleView = null;
        }
        if (boostToastView != null && windowManager != null) {
            try {
                windowManager.removeView(boostToastView);
            } catch (Exception ignored) {
            }
            boostToastView = null;
        }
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
                }
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }

    private TextView addMetricCell(LinearLayout parent, String label, String value, String colorHex) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextColor(Color.parseColor(colorHex));
        val.setTextSize(14);
        val.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        cell.addView(val);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(Color.parseColor("#94A3B8"));
        lbl.setTextSize(10);
        cell.addView(lbl);

        parent.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return val;
    }

    private void addSectionLabel(LinearLayout parent, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(Color.parseColor("#94A3B8"));
        label.setTextSize(11);
        label.setPadding(0, dp(10), 0, dp(6));
        parent.addView(label);
    }

    private TextView makeActionButton(String title, String bgHex, String fgHex) {
        TextView btn = new TextView(this);
        btn.setText(title);
        btn.setTextColor(Color.parseColor(fgHex));
        btn.setTextSize(11);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(8), dp(9), dp(8), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(10));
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
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Activates A2 Tune automatically when a library game opens.");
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
        return builder
                .setContentTitle("A2 Tune · Shizuku Watcher")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(text));
        }
    }
}
