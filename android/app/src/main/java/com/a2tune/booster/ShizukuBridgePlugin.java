package com.a2tune.booster;

import android.Manifest;
import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.Process;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Display;
import android.view.WindowManager;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

@CapacitorPlugin(name = "ShizukuBridge")
public class ShizukuBridgePlugin extends Plugin {

    private static final int SHIZUKU_PERMISSION_REQUEST_CODE = 1001;
    private static final Pattern SAFE_PKG = Pattern.compile("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$");
    private static final String KEY_SHIZUKU_SETUP_DONE = "shizuku_setup_done";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private PluginCall pendingPermissionCall;
    private long lastCpuTotal = -1L;
    private long lastCpuIdle = -1L;
    private long lastGpuShizukuPollMs = 0L;
    private int lastGpuShizukuValue = -1;

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
            (requestCode, grantResult) -> {
                if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE && pendingPermissionCall != null) {
                    boolean granted = grantResult == PackageManager.PERMISSION_GRANTED;
                    JSObject res = new JSObject();
                    res.put("granted", granted);
                    if (granted) {
                        executor.execute(() -> {
                            Context ctx = getContext();
                            ShizukuHolder.ensureBound(ctx);
                            grantPermanentPermissionsInternal(ctx);
                        });
                    }
                    pendingPermissionCall.resolve(res);
                    pendingPermissionCall = null;
                }
            };

    @Override
    public void load() {
        super.load();
        Shizuku.addRequestPermissionResultListener(permissionResultListener);
        ShizukuHolder.prewarmAsync(getContext());
    }

    @Override
    protected void handleOnDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        executor.shutdownNow();
        super.handleOnDestroy();
    }

    private String grantPermanentPermissionsInternal(Context ctx) {
        String pkg = ctx.getPackageName();
        String accComponent = pkg + "/" + CacheCleanerAccessibilityService.class.getName();
        String out = ShizukuHolder.exec(
                ctx,
                "cmd appops set " + pkg + " SYSTEM_ALERT_WINDOW allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " GET_USAGE_STATS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " START_FOREGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " INSTANT_APP_START_FOREGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " SCHEDULE_EXACT_ALARM allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore 2>/dev/null; "
                        + "cmd appops set " + pkg + " ACCESS_NOTIFICATIONS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " WRITE_SECURE_SETTINGS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " 10008 allow 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.POST_NOTIFICATIONS 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.PACKAGE_USAGE_STATS 2>/dev/null; "
                        + "cmd notification allow_dnd " + pkg + " 2>/dev/null; "
                        + "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
                        + "dumpsys deviceidle whitelist +com.google.android.apps.wellbeing 2>/dev/null; "
                        + "dumpsys deviceidle whitelist +moe.shizuku.privileged.api 2>/dev/null; "
                        + "am set-inactive " + pkg + " false 2>/dev/null; "
                        + "am set-standby-bucket " + pkg + " active 2>/dev/null; "
                        + "cmd activity set-bg-restriction-level " + pkg + " unrestricted 2>/dev/null"
        );
        enableCacheAccessibilitySafely(ctx, accComponent);
        boolean writeSecureNow = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
        if (isOverlayAllowed(ctx) && isUsageStatsAllowed(ctx) && writeSecureNow) {
            ctx.getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_SHIZUKU_SETUP_DONE, true)
                    .commit();
        }
        return out;
    }

    private void enableCacheAccessibilitySafely(Context ctx, String accComponent) {
        if (isCacheAccessibilityEnabled(ctx)) {
            return;
        }
        try {
            String current = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            String nextVal;
            if (current == null || current.trim().isEmpty() || "null".equalsIgnoreCase(current.trim())) {
                nextVal = accComponent;
            } else if (!current.contains(accComponent)) {
                nextVal = current + ":" + accComponent;
            } else {
                nextVal = current;
            }
            if (ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
                Settings.Secure.putString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, nextVal);
                Settings.Secure.putInt(ctx.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            } else if (ShizukuHolder.hasPermission()) {
                ShizukuHolder.exec(
                        ctx,
                        "settings put secure enabled_accessibility_services '" + nextVal.replace("'", "") + "' 2>/dev/null; "
                                + "settings put secure accessibility_enabled 1 2>/dev/null"
                );
            }
        } catch (Exception ignored) {
        }
    }

    private int getMaxDisplayRefreshRate(Context ctx) {
        int maxHz = 60;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display display = wm.getDefaultDisplay();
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

    private boolean isOverlayAllowed(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        if (Settings.canDrawOverlays(ctx)) {
            return true;
        }
        try {
            AppOpsManager appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps != null) {
                int mode = appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        android.os.Process.myUid(),
                        ctx.getPackageName()
                );
                return mode == AppOpsManager.MODE_ALLOWED;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean isUsageStatsAllowed(Context ctx) {
        try {
            AppOpsManager appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps != null) {
                int mode = appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(),
                        ctx.getPackageName()
                );
                return mode == AppOpsManager.MODE_ALLOWED;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean isCacheAccessibilityEnabled(Context ctx) {
        try {
            int enabled = Settings.Secure.getInt(ctx.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            if (enabled != 1) return false;
            String settingVal = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (settingVal == null || settingVal.isEmpty()) return false;
            String target = ctx.getPackageName() + "/" + CacheCleanerAccessibilityService.class.getName();
            String shortTarget = ctx.getPackageName() + "/.CacheCleanerAccessibilityService";
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(settingVal);
            while (splitter.hasNext()) {
                String s = splitter.next();
                if (target.equalsIgnoreCase(s) || shortTarget.equalsIgnoreCase(s)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private boolean isWatcherServiceRunning(Context ctx) {
        WatcherConfigStore.WatcherRuntimeState state = WatcherConfigStore.readRuntimeState(ctx);
        if (state.running && (System.currentTimeMillis() - state.updatedAtMs) < 120_000L) {
            return true;
        }
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                for (ActivityManager.RunningServiceInfo rsi : am.getRunningServices(100)) {
                    if (rsi.service != null
                            && GameWatcherService.class.getName().equals(rsi.service.getClassName())) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return GameWatcherService.isServiceRunning();
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        Context ctx = getContext();
        JSObject res = new JSObject();
        boolean available = ShizukuHolder.isAvailable();
        boolean granted = ShizukuHolder.hasPermission();
        boolean overlayAllowed = isOverlayAllowed(ctx);
        boolean usageAllowed = isUsageStatsAllowed(ctx);
        boolean writeSecureAllowed = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
        SharedPreferences prefs = ctx.getSharedPreferences(
                GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        boolean setupDone = prefs.getBoolean(KEY_SHIZUKU_SETUP_DONE, false);

        if (granted && (!setupDone || !writeSecureAllowed)) {
            executor.execute(() -> grantPermanentPermissionsInternal(ctx));
        }

        WatcherConfigStore.applyFileToPrefs(ctx, prefs);
        WatcherConfigStore.WatcherRuntimeState rt = WatcherConfigStore.readRuntimeState(ctx);
        boolean watcherRunningNow = isWatcherServiceRunning(ctx);
        String activeGamePkg = watcherRunningNow
                ? (rt.activeGamePkg != null ? rt.activeGamePkg : GameWatcherService.getCurrentActiveGamePkg())
                : null;

        res.put("shizukuAvailable", available);
        res.put("shizukuGranted", granted);
        res.put("overlayGranted", overlayAllowed);
        res.put("usageStatsGranted", usageAllowed);
        res.put("writeSecureGranted", writeSecureAllowed);
        res.put("standaloneReady", overlayAllowed && usageAllowed);
        res.put("setupCompleted", setupDone || (overlayAllowed && usageAllowed && writeSecureAllowed));
        res.put("accessibilityEnabled", isCacheAccessibilityEnabled(ctx));
        res.put("versionName", "2.7");
        res.put("watcherEnabled", prefs.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, false));
        res.put("watcherRunning", watcherRunningNow);
        res.put("activeGamePackage", activeGamePkg);
        res.put("mode", prefs.getString(GameWatcherService.KEY_MODE, "balanced"));
        res.put("downscaleFactor", (double) prefs.getFloat(GameWatcherService.KEY_DOWNSCALE, 0.85f));
        res.put("forceGpuRendering", prefs.getBoolean(GameWatcherService.KEY_FORCE_GPU, true));
        res.put("disableHwOverlays", prefs.getBoolean(GameWatcherService.KEY_DISABLE_HW_OVERLAYS, false));
        res.put("disableRamExtension", prefs.getBoolean(GameWatcherService.KEY_DISABLE_RAM_EXTENSION, true));
        res.put("blockNotificationsDnd", prefs.getBoolean(GameWatcherService.KEY_BLOCK_DND, false));
        res.put("clearRamOnBoost", prefs.getBoolean(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST, true));
        res.put("ramGuardEnabled", prefs.getBoolean(GameWatcherService.KEY_RAM_GUARD, true));
        res.put("showFps", prefs.getBoolean(GameWatcherService.KEY_SHOW_FPS, true));
        res.put("showRam", prefs.getBoolean(GameWatcherService.KEY_SHOW_RAM, true));
        res.put("showCpuTemp", prefs.getBoolean(GameWatcherService.KEY_SHOW_CPU_TEMP, true));
        res.put("showBatteryTemp", prefs.getBoolean(GameWatcherService.KEY_SHOW_BATTERY_TEMP, true));
        res.put("showBatteryStatus", prefs.getBoolean(GameWatcherService.KEY_SHOW_BATTERY_STATUS, true));
        res.put("showClock", prefs.getBoolean(GameWatcherService.KEY_SHOW_CLOCK, true));
        call.resolve(res);
    }

    @PluginMethod
    public void getLiveMetrics(PluginCall call) {
        Context ctx = getContext();
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        long totalRamMb = 2048L;
        long availRamMb = 0L;
        boolean lowMemory = false;
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            totalRamMb = Math.max(1L, mi.totalMem / (1024L * 1024L));
            availRamMb = Math.max(0L, mi.availMem / (1024L * 1024L));
            lowMemory = mi.lowMemory;
        }
        long usedRamMb = Math.max(0L, totalRamMb - availRamMb);

        int cpuPercent = -1;
        String cpuSource = "profile";
        int cpuCurMhz = readFirstIntFile(
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq",
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"
        ) / 1000;

        int procCpu = readProcStatDelta();
        if (procCpu >= 0) {
            cpuPercent = procCpu;
            cpuSource = "proc";
        } else {
            int freqPct = readCpuFreqPercent();
            if (freqPct >= 0) {
                cpuPercent = freqPct;
                cpuSource = "cpufreq";
            }
        }

        int gpuPercent = readGpuUsagePercent();
        String gpuSource = gpuPercent >= 0 ? "sysfs" : "profile";

        JSObject res = new JSObject();
        res.put("availRamMb", availRamMb);
        res.put("totalRamMb", totalRamMb);
        res.put("usedRamMb", usedRamMb);
        res.put("lowMemory", lowMemory);
        res.put("cpuUsagePercent", cpuPercent);
        res.put("gpuUsagePercent", gpuPercent);
        res.put("cpuCurMhz", cpuCurMhz > 0 ? cpuCurMhz : -1);
        res.put("cpuSource", cpuSource);
        res.put("gpuSource", gpuSource);
        call.resolve(res);
    }

    private int readProcStatDelta() {
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/stat"))) {
            String line = br.readLine();
            if (line != null && line.startsWith("cpu ")) {
                String[] toks = line.trim().split("\\s+");
                if (toks.length >= 5) {
                    long user = Long.parseLong(toks[1]);
                    long nice = Long.parseLong(toks[2]);
                    long sys = Long.parseLong(toks[3]);
                    long idle = Long.parseLong(toks[4]);
                    long iowait = toks.length > 5 ? Long.parseLong(toks[5]) : 0L;
                    long irq = toks.length > 6 ? Long.parseLong(toks[6]) : 0L;
                    long softirq = toks.length > 7 ? Long.parseLong(toks[7]) : 0L;
                    long total = user + nice + sys + idle + iowait + irq + softirq;
                    long idleAll = idle + iowait;
                    if (lastCpuTotal > 0 && total > lastCpuTotal) {
                        long totalDiff = total - lastCpuTotal;
                        long idleDiff = Math.max(0L, idleAll - lastCpuIdle);
                        lastCpuTotal = total;
                        lastCpuIdle = idleAll;
                        return (int) Math.max(0, Math.min(100, Math.round(((totalDiff - idleDiff) * 100.0) / totalDiff)));
                    }
                    lastCpuTotal = total;
                    lastCpuIdle = idleAll;
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private int readCpuFreqPercent() {
        int cur = readFirstIntFile(
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq",
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"
        );
        int max = readFirstIntFile(
                "/sys/devices/system/cpu/cpu4/cpufreq/cpuinfo_max_freq",
                "/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq"
        );
        if (cur > 0 && max > 0) {
            return Math.max(5, Math.min(100, Math.round((cur * 100f) / max)));
        }
        return -1;
    }

    private int readGpuDevfreqPercent() {
        try {
            java.io.File devfreqDir = new java.io.File("/sys/class/devfreq");
            java.io.File[] children = devfreqDir.listFiles();
            if (children != null) {
                for (java.io.File sub : children) {
                    String low = sub.getName().toLowerCase(Locale.US);
                    if (low.contains("gpu") || low.contains("mali") || low.contains("pvr") || low.contains("13000000")) {
                        int cur = readFirstIntFile(new java.io.File(sub, "cur_freq").getAbsolutePath());
                        int max = readFirstIntFile(new java.io.File(sub, "max_freq").getAbsolutePath());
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

    private int readGpuUsagePercent() {
        int raw = readFirstIntFile(
                "/sys/module/pvrsrvkm/parameters/gpu_utilization",
                "/sys/module/ged/parameters/gpu_busy",
                "/sys/kernel/ged/hal/gpu_utilization",
                "/proc/mali/utilization",
                "/sys/class/misc/mali0/device/utilization"
        );
        if (raw >= 0 && raw <= 100) {
            return raw;
        }
        int devfreq = readGpuDevfreqPercent();
        if (devfreq >= 0 && devfreq <= 100) {
            return devfreq;
        }
        long now = System.currentTimeMillis();
        if ((now - lastGpuShizukuPollMs) >= 1500L && ShizukuHolder.hasPermission(getContext())) {
            lastGpuShizukuPollMs = now;
            String shRaw = ShizukuHolder.exec(
                    getContext(),
                    "cat /sys/module/pvrsrvkm/parameters/gpu_utilization /sys/module/ged/parameters/gpu_busy /sys/kernel/ged/hal/gpu_utilization 2>/dev/null | head -n 1"
            );
            if (shRaw != null && !shRaw.startsWith("ERROR:")) {
                String digits = shRaw.trim().replaceAll("[^0-9].*$", "");
                if (!digits.isEmpty()) {
                    try {
                        int val = Integer.parseInt(digits);
                        if (val >= 0 && val <= 100) {
                            lastGpuShizukuValue = val;
                            return val;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        } else if (lastGpuShizukuValue >= 0 && (now - lastGpuShizukuPollMs) < 4000L) {
            return lastGpuShizukuValue;
        }
        return -1;
    }

    private int readFirstIntFile(String... paths) {
        for (String path : paths) {
            try (BufferedReader br = new BufferedReader(new FileReader(path))) {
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

    @PluginMethod
    public void requestPermission(PluginCall call) {
        if (!ShizukuHolder.isAvailable()) {
            call.reject("Shizuku service is not running. Open Shizuku and tap Start first.");
            return;
        }
        if (ShizukuHolder.hasPermission()) {
            JSObject res = new JSObject();
            res.put("granted", true);
            executor.execute(() -> {
                Context ctx = getContext();
                ShizukuHolder.ensureBound(ctx);
                grantPermanentPermissionsInternal(ctx);
            });
            call.resolve(res);
            return;
        }
        if (Shizuku.isPreV11()) {
            call.reject("Shizuku version is too old (pre-v11). Please update Shizuku.");
            return;
        }
        pendingPermissionCall = call;
        Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE);
    }

    @PluginMethod
    public void grantOverlayViaShizuku(PluginCall call) {
        if (!ShizukuHolder.hasPermission()) {
            call.reject("Grant Shizuku permission first.");
            return;
        }
        executor.execute(() -> {
            Context ctx = getContext();
            String out = grantPermanentPermissionsInternal(ctx);
            boolean overlayAllowed = isOverlayAllowed(ctx);
            boolean usageAllowed = isUsageStatsAllowed(ctx);
            boolean writeSecureAllowed = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                    == PackageManager.PERMISSION_GRANTED;
            JSObject res = new JSObject();
            res.put("overlayGranted", overlayAllowed);
            res.put("usageStatsGranted", usageAllowed);
            res.put("writeSecureGranted", writeSecureAllowed);
            res.put("standaloneReady", overlayAllowed && usageAllowed);
            res.put("setupCompleted", overlayAllowed && usageAllowed && writeSecureAllowed);
            res.put("output", out);
            call.resolve(res);
        });
    }

    private void addCoreInfrastructureProtected(Context ctx, Set<String> skip) {
        skip.add(ctx.getPackageName());
        skip.add("moe.shizuku.privileged.api");
        skip.add("rikka.shizuku");
        skip.add("com.google.android.apps.wellbeing");
        skip.add("com.google.android.gms");
        skip.add("com.android.vending");
        skip.add("com.google.android.play.games");
        skip.add("com.google.android.webview");
        skip.add("com.android.webview");
        skip.add("com.android.systemui");
        skip.add("com.miui.securitycenter");
        try {
            String ime = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (ime != null && !ime.isEmpty()) {
                int slash = ime.indexOf('/');
                String pkg = slash > 0 ? ime.substring(0, slash) : ime;
                if (SAFE_PKG.matcher(pkg).matches()) skip.add(pkg);
            }
        } catch (Exception ignored) {
        }
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = ctx.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                String pkg = ri.activityInfo.packageName;
                if (SAFE_PKG.matcher(pkg).matches() && !"android".equals(pkg)) skip.add(pkg);
            }
        } catch (Exception ignored) {
        }
    }

    @PluginMethod
    public void clearRamAndCache(PluginCall call) {
        String activeGamePkg = call.getString("activeGamePackage", "");
        JSArray protectedArr = call.getArray("protectedPackages");
        Set<String> skip = new HashSet<>();
        addCoreInfrastructureProtected(getContext(), skip);
        if (activeGamePkg != null && SAFE_PKG.matcher(activeGamePkg.trim()).matches()) {
            skip.add(activeGamePkg.trim());
        }
        if (protectedArr != null) {
            for (int i = 0; i < protectedArr.length(); i++) {
                String p = protectedArr.optString(i, "").trim();
                if (SAFE_PKG.matcher(p).matches()) {
                    skip.add(p);
                }
            }
        }

        executor.execute(() -> {
            Context ctx = getContext();
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo miBefore = new ActivityManager.MemoryInfo();
            long beforeRam = 0L;
            if (am != null) {
                am.getMemoryInfo(miBefore);
                beforeRam = miBefore.availMem;
            }
            long beforeData = 0L;
            try {
                beforeData = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
            } catch (Exception ignored) {
            }

            boolean usedShizuku = ShizukuHolder.hasPermission();
            Set<String> thirdParty = new HashSet<>();
            PackageManager pm = ctx.getPackageManager();
            if (usedShizuku) {
                String pkgsOut = ShizukuHolder.exec(ctx, "pm list packages -3");
                if (pkgsOut != null && !pkgsOut.startsWith("ERROR:")) {
                    for (String line : pkgsOut.split("\n")) {
                        String clean = line.replace("package:", "").trim();
                        if (SAFE_PKG.matcher(clean).matches()) {
                            thirdParty.add(clean);
                        }
                    }
                }
            }
            try {
                Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                for (ResolveInfo ri : pm.queryIntentActivities(mainIntent, 0)) {
                    if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                        String pkg = ri.activityInfo.packageName;
                        try {
                            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0) {
                                thirdParty.add(pkg);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            } catch (Exception ignored) {
            }

            List<String> targets = new ArrayList<>();
            int stoppedCount = 0;
            for (String pkg : thirdParty) {
                if (skip.contains(pkg) || !SAFE_PKG.matcher(pkg).matches()) continue;
                targets.add(pkg);
                if (am != null) {
                    try {
                        am.killBackgroundProcesses(pkg);
                        stoppedCount++;
                    } catch (Exception ignored) {
                    }
                }
            }
            System.gc();
            try {
                if (ctx.getCacheDir() != null) deleteDirRecursively(ctx.getCacheDir());
                if (ctx.getExternalCacheDir() != null) deleteDirRecursively(ctx.getExternalCacheDir());
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && ctx.getCodeCacheDir() != null) {
                    deleteDirRecursively(ctx.getCodeCacheDir());
                }
            } catch (Exception ignored) {
            }

            if (usedShizuku) {
                StringBuilder targetList = new StringBuilder();
                for (String pkg : targets) {
                    if (targetList.length() > 0) targetList.append(' ');
                    targetList.append(pkg);
                }
                StringBuilder sh = new StringBuilder();
                sh.append("pm trim-caches 9223372036854775807 2>/dev/null; ");
                sh.append("cmd package trim-caches 9223372036854775807 2>/dev/null; ");
                sh.append("PM_HELP=$(pm help 2>&1); ");
                sh.append("HAS_CACHE_ONLY=0; case \"$PM_HELP\" in *--cache-only*) HAS_CACHE_ONLY=1 ;; esac; ");
                if (targetList.length() > 0) {
                    sh.append("for app in ").append(targetList).append("; do ");
                    sh.append("am force-stop \"$app\" 2>/dev/null; ");
                    sh.append("rm -rf \"/sdcard/Android/data/$app/cache/\"* \"/sdcard/Android/data/$app/code_cache/\"* ");
                    sh.append("\"/storage/emulated/0/Android/data/$app/cache/\"* \"/storage/emulated/0/Android/data/$app/code_cache/\"* 2>/dev/null; ");
                    sh.append("if [ \"$HAS_CACHE_ONLY\" = \"1\" ]; then ");
                    sh.append("(pm clear --cache-only --user 0 \"$app\" 2>/dev/null || pm clear --cache-only \"$app\" 2>/dev/null); ");
                    sh.append("fi; ");
                    sh.append("done; ");
                }
                sh.append("pm trim-caches 9223372036854775807 2>/dev/null");
                ShizukuHolder.exec(ctx, sh.toString());
            }

            try {
                Thread.sleep(240L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }

            long afterRam = beforeRam;
            if (am != null) {
                ActivityManager.MemoryInfo miAfter = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(miAfter);
                afterRam = miAfter.availMem;
            }
            long afterData = beforeData;
            try {
                afterData = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
            } catch (Exception ignored) {
            }

            List<HeavyCacheEntry> remainingHeavy = queryHeavyCachesInternal(ctx, targets, 20L * 1024L * 1024L);
            long remainingHeavyBytes = 0L;
            for (HeavyCacheEntry h : remainingHeavy) {
                remainingHeavyBytes += h.cacheBytes;
            }

            JSObject res = new JSObject();
            res.put("usedShizuku", usedShizuku);
            res.put("stoppedCount", stoppedCount);
            res.put("trimmedAppsCount", targets.size());
            res.put("freedRamMb", Math.max(0L, (afterRam - beforeRam) / (1024L * 1024L)));
            res.put("freedCacheMb", Math.max(0L, (afterData - beforeData) / (1024L * 1024L)));
            res.put("availableRamMb", afterRam / (1024L * 1024L));
            res.put("remainingHeavyCount", remainingHeavy.size());
            res.put("remainingHeavyCacheMb", remainingHeavyBytes / (1024L * 1024L));
            res.put("accessibilityEnabled", isCacheAccessibilityEnabled(ctx));
            call.resolve(res);
        });
    }

    private static final class HeavyCacheEntry {
        final String packageName;
        final String name;
        final long cacheBytes;
        final boolean isSystem;
        final boolean isActiveGame;
        final boolean isProtected;
        final String iconBase64;

        HeavyCacheEntry(
                String packageName,
                String name,
                long cacheBytes,
                boolean isSystem,
                boolean isActiveGame,
                boolean isProtected,
                String iconBase64
        ) {
            this.packageName = packageName;
            this.name = name;
            this.cacheBytes = cacheBytes;
            this.isSystem = isSystem;
            this.isActiveGame = isActiveGame;
            this.isProtected = isProtected;
            this.iconBase64 = iconBase64;
        }
    }

    private String formatCacheBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
        if (bytes >= 1024L * 1024L) {
            double mb = bytes / (1024.0 * 1024.0);
            return mb >= 100.0
                    ? String.format(Locale.US, "%.0f MB", mb)
                    : String.format(Locale.US, "%.1f MB", mb);
        }
        long kb = Math.max(1L, bytes / 1024L);
        return kb + " KB";
    }

    private String extractTinyAppIconBase64(PackageManager pm, ApplicationInfo ai) {
        try {
            Drawable d = pm.getApplicationIcon(ai);
            Bitmap src = null;
            boolean created = false;
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
                src = ((BitmapDrawable) d).getBitmap();
            } else {
                src = Bitmap.createBitmap(36, 36, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(src);
                d.setBounds(0, 0, 36, 36);
                d.draw(canvas);
                created = true;
            }
            Bitmap scaled = (src.getWidth() == 36 && src.getHeight() == 36)
                    ? src
                    : Bitmap.createScaledBitmap(src, 36, 36, true);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.PNG, 80, baos);
            if (scaled != src) scaled.recycle();
            if (created) src.recycle();
            return "data:image/png;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
        } catch (Exception ignored) {
            return "";
        }
    }

    private Set<String> collectThirdPartyPackages(Context ctx, boolean includeShizukuList) {
        Set<String> thirdParty = new HashSet<>();
        PackageManager pm = ctx.getPackageManager();
        if (includeShizukuList && ShizukuHolder.hasPermission()) {
            String pkgsOut = ShizukuHolder.exec(ctx, "pm list packages -3");
            if (pkgsOut != null && !pkgsOut.startsWith("ERROR:")) {
                for (String line : pkgsOut.split("\n")) {
                    String clean = line.replace("package:", "").trim();
                    if (SAFE_PKG.matcher(clean).matches()) {
                        thirdParty.add(clean);
                    }
                }
            }
        }
        try {
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (ai != null && ai.packageName != null
                        && (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                        && SAFE_PKG.matcher(ai.packageName).matches()) {
                    thirdParty.add(ai.packageName);
                }
            }
        } catch (Exception ignored) {
        }
        try {
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(mainIntent, 0)) {
                if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    String pkg = ri.activityInfo.packageName;
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && SAFE_PKG.matcher(pkg).matches()) {
                            thirdParty.add(pkg);
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return thirdParty;
    }

    private Set<String> collectCacheScannerPackages(Context ctx, boolean includeSystem) {
        if (!includeSystem) {
            return collectThirdPartyPackages(ctx, false);
        }
        Set<String> all = new HashSet<>();
        PackageManager pm = ctx.getPackageManager();
        try {
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (ai != null && ai.packageName != null && SAFE_PKG.matcher(ai.packageName).matches()) {
                    all.add(ai.packageName);
                }
            }
        } catch (Exception ignored) {
        }
        return all;
    }

    private List<HeavyCacheEntry> queryHeavyCachesInternal(Context ctx, List<String> packages, long minBytes) {
        return queryCachedAppsDetailed(ctx, packages, minBytes, "", new HashSet<>(), false);
    }

    private List<HeavyCacheEntry> queryCachedAppsDetailed(
            Context ctx,
            Iterable<String> packages,
            long minBytes,
            String activeGamePkg,
            Set<String> protectedSet,
            boolean includeIcons
    ) {
        List<HeavyCacheEntry> result = new ArrayList<>();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isUsageStatsAllowed(ctx)) {
            return result;
        }
        StorageStatsManager ssm = (StorageStatsManager) ctx.getSystemService(Context.STORAGE_STATS_SERVICE);
        if (ssm == null) return result;
        PackageManager pm = ctx.getPackageManager();
        String selfPkg = ctx.getPackageName();
        String cleanActiveGame = activeGamePkg != null ? activeGamePkg.trim() : "";

        for (String pkg : packages) {
            if (pkg == null || pkg.equals(selfPkg) || !SAFE_PKG.matcher(pkg).matches()) {
                continue;
            }
            try {
                StorageStats stats = ssm.queryStatsForPackage(
                        StorageManager.UUID_DEFAULT,
                        pkg,
                        Process.myUserHandle()
                );
                long cacheBytes = stats.getCacheBytes();
                if (cacheBytes >= minBytes) {
                    String label = pkg;
                    boolean isSystem = false;
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        CharSequence cs = pm.getApplicationLabel(ai);
                        if (cs != null && cs.length() > 0) {
                            label = cs.toString();
                        }
                    } catch (Exception ignored) {
                    }
                    boolean isActive = !cleanActiveGame.isEmpty() && cleanActiveGame.equals(pkg);
                    boolean isProtected = protectedSet != null && protectedSet.contains(pkg);
                    result.add(new HeavyCacheEntry(pkg, label, cacheBytes, isSystem, isActive, isProtected, ""));
                }
            } catch (Exception ignored) {
            }
        }
        result.sort((a, b) -> Long.compare(b.cacheBytes, a.cacheBytes));

        if (includeIcons && !result.isEmpty()) {
            int iconLimit = Math.min(result.size(), 60);
            List<HeavyCacheEntry> withIcons = new ArrayList<>(result.size());
            for (int i = 0; i < result.size(); i++) {
                HeavyCacheEntry e = result.get(i);
                String icon = "";
                if (i < iconLimit) {
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(e.packageName, 0);
                        icon = extractTinyAppIconBase64(pm, ai);
                    } catch (Exception ignored) {
                    }
                }
                withIcons.add(new HeavyCacheEntry(
                        e.packageName,
                        e.name,
                        e.cacheBytes,
                        e.isSystem,
                        e.isActiveGame,
                        e.isProtected,
                        icon
                ));
            }
            return withIcons;
        }
        return result;
    }

    private JSObject buildCacheScanPayload(
            Context ctx,
            List<HeavyCacheEntry> entries
    ) {
        JSArray arr = new JSArray();
        long totalBytes = 0L;
        for (HeavyCacheEntry e : entries) {
            totalBytes += e.cacheBytes;
            JSObject o = new JSObject();
            o.put("packageName", e.packageName);
            o.put("name", e.name);
            o.put("cacheMb", Math.round(e.cacheBytes / (1024.0 * 1024.0)));
            o.put("cacheBytes", e.cacheBytes);
            o.put("cacheLabel", formatCacheBytes(e.cacheBytes));
            o.put("isSystem", e.isSystem);
            o.put("isActiveGame", e.isActiveGame);
            o.put("isProtected", e.isProtected);
            o.put("iconBase64", e.iconBase64);
            arr.put(o);
        }
        JSObject res = new JSObject();
        res.put("apps", arr);
        res.put("totalCacheBytes", totalBytes);
        res.put("totalCacheMb", Math.round(totalBytes / (1024.0 * 1024.0)));
        res.put("totalCacheLabel", totalBytes > 0 ? formatCacheBytes(totalBytes) : "0 KB");
        res.put("usageStatsGranted", isUsageStatsAllowed(ctx));
        res.put("accessibilityEnabled", isCacheAccessibilityEnabled(ctx));
        res.put("shizukuGranted", ShizukuHolder.hasPermission());
        return res;
    }

    @PluginMethod
    public void getHeavyCacheApps(PluginCall call) {
        int minMb = call.getInt("minMb", 0);
        int minKb = call.getInt("minKb", minMb > 0 ? minMb * 1024 : 32);
        boolean includeSystem = Boolean.TRUE.equals(call.getBoolean("includeSystem", false));
        boolean includeIcons = !Boolean.FALSE.equals(call.getBoolean("includeIcons", true));
        String activeGamePkg = call.getString("activeGamePackage", "");
        JSArray protectedArr = call.getArray("protectedPackages");

        Set<String> protectedSet = new HashSet<>();
        if (protectedArr != null) {
            for (int i = 0; i < protectedArr.length(); i++) {
                String p = protectedArr.optString(i, "").trim();
                if (SAFE_PKG.matcher(p).matches()) {
                    protectedSet.add(p);
                }
            }
        }

        executor.execute(() -> {
            Context ctx = getContext();
            Set<String> scanPkgs = collectCacheScannerPackages(ctx, includeSystem);
            long thresholdBytes = Math.max(1L, (long) minKb) * 1024L;
            List<HeavyCacheEntry> entries = queryCachedAppsDetailed(
                    ctx,
                    scanPkgs,
                    thresholdBytes,
                    activeGamePkg,
                    protectedSet,
                    includeIcons
            );
            call.resolve(buildCacheScanPayload(ctx, entries));
        });
    }

    @PluginMethod
    public void fastTrimCacheShizuku(PluginCall call) {
        if (!ShizukuHolder.hasPermission()) {
            call.reject("Shizuku permission is not granted.");
            return;
        }
        boolean includeSystem = Boolean.TRUE.equals(call.getBoolean("includeSystem", false));
        boolean excludeActiveGame = !Boolean.FALSE.equals(call.getBoolean("excludeActiveGame", true));
        String activeGamePkg = call.getString("activeGamePackage", "");
        JSArray protectedArr = call.getArray("protectedPackages");

        Set<String> protectedSet = new HashSet<>();
        if (protectedArr != null) {
            for (int i = 0; i < protectedArr.length(); i++) {
                String p = protectedArr.optString(i, "").trim();
                if (SAFE_PKG.matcher(p).matches()) protectedSet.add(p);
            }
        }
        final String cleanActive = activeGamePkg != null ? activeGamePkg.trim() : "";

        executor.execute(() -> {
            Context ctx = getContext();
            Set<String> scanPkgs = collectCacheScannerPackages(ctx, includeSystem);
            long thresholdBytes = 32L * 1024L;

            List<HeavyCacheEntry> beforeEntries = queryCachedAppsDetailed(
                    ctx, scanPkgs, thresholdBytes, cleanActive, protectedSet, false
            );
            long beforeBytes = 0L;
            for (HeavyCacheEntry e : beforeEntries) {
                beforeBytes += e.cacheBytes;
            }

            // Mode A: Silent fast trim via Shizuku
            StringBuilder sh = new StringBuilder();
            sh.append("pm trim-caches 999999999999 2>/dev/null; ");
            sh.append("pm trim-caches 9223372036854775807 2>/dev/null; ");
            sh.append("cmd package trim-caches 999999999999 2>/dev/null; ");
            sh.append("cmd package trim-caches 9223372036854775807 2>/dev/null; ");

            for (HeavyCacheEntry e : beforeEntries) {
                if (e.isSystem || e.isProtected) continue;
                if (excludeActiveGame && e.isActiveGame) continue;
                sh.append("rm -rf \"/sdcard/Android/data/").append(e.packageName).append("/cache/\"* ")
                        .append("\"/storage/emulated/0/Android/data/").append(e.packageName).append("/cache/\"* 2>/dev/null; ");
            }
            ShizukuHolder.exec(ctx, sh.toString());

            try {
                Thread.sleep(320L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }

            List<HeavyCacheEntry> afterEntries = queryCachedAppsDetailed(
                    ctx, scanPkgs, thresholdBytes, cleanActive, protectedSet, true
            );
            long afterBytes = 0L;
            for (HeavyCacheEntry e : afterEntries) {
                afterBytes += e.cacheBytes;
            }
            long freedBytes = Math.max(0L, beforeBytes - afterBytes);

            JSObject res = buildCacheScanPayload(ctx, afterEntries);
            res.put("shizukuUsed", true);
            res.put("beforeCacheBytes", beforeBytes);
            res.put("afterCacheBytes", afterBytes);
            res.put("freedCacheBytes", freedBytes);
            res.put("freedCacheMb", Math.round(freedBytes / (1024.0 * 1024.0)));
            res.put("freedLabel", freedBytes > 0 ? formatCacheBytes(freedBytes) : "0 KB");
            call.resolve(res);
        });
    }

    @PluginMethod
    public void startAppInfoCacheClean(PluginCall call) {
        JSArray pkgArr = call.getArray("packages");
        String activeGamePkg = call.getString("activeGamePackage", "");
        boolean excludeActiveGame = !Boolean.FALSE.equals(call.getBoolean("excludeActiveGame", true));
        JSArray protectedArr = call.getArray("protectedPackages");
        int minMb = call.getInt("minMb", 1);

        Set<String> skip = new HashSet<>();
        addCoreInfrastructureProtected(getContext(), skip);
        if (excludeActiveGame && activeGamePkg != null && SAFE_PKG.matcher(activeGamePkg.trim()).matches()) {
            skip.add(activeGamePkg.trim());
        }
        if (protectedArr != null) {
            for (int i = 0; i < protectedArr.length(); i++) {
                String p = protectedArr.optString(i, "").trim();
                if (SAFE_PKG.matcher(p).matches()) skip.add(p);
            }
        }

        executor.execute(() -> {
            Context ctx = getContext();
            List<String> queue = new ArrayList<>();
            if (pkgArr != null && pkgArr.length() > 0) {
                for (int i = 0; i < pkgArr.length(); i++) {
                    String p = pkgArr.optString(i, "").trim();
                    if (SAFE_PKG.matcher(p).matches() && !skip.contains(p)) {
                        queue.add(p);
                    }
                }
            } else {
                Set<String> allPkgs = collectThirdPartyPackages(ctx, false);
                List<String> targets = new ArrayList<>();
                for (String p : allPkgs) {
                    if (!skip.contains(p)) targets.add(p);
                }
                List<HeavyCacheEntry> heavy = queryHeavyCachesInternal(ctx, targets, Math.max(1L, minMb) * 1024L * 1024L);
                for (HeavyCacheEntry h : heavy) {
                    queue.add(h.packageName);
                }
            }

            if (queue.isEmpty()) {
                JSObject res = new JSObject();
                res.put("started", false);
                res.put("count", 0);
                res.put("accessibilityEnabled", isCacheAccessibilityEnabled(ctx));
                call.resolve(res);
                return;
            }

            WatcherConfigStore.writeCacheCleanQueue(
                    ctx,
                    queue,
                    0,
                    System.currentTimeMillis() + 180_000L,
                    0
            );
            String first = queue.get(0);
            try {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.fromParts("package", first, null));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_HISTORY);
                ctx.startActivity(intent);
            } catch (Exception ignored) {
            }

            JSObject res = new JSObject();
            res.put("started", true);
            res.put("count", queue.size());
            res.put("firstPackage", first);
            res.put("accessibilityEnabled", isCacheAccessibilityEnabled(ctx));
            call.resolve(res);
        });
    }

    @PluginMethod
    public void stopAppInfoCacheClean(PluginCall call) {
        Context ctx = getContext();
        WatcherConfigStore.clearCacheCleanQueue(ctx);
        try {
            Intent stopIntent = new Intent(CacheCleanerAccessibilityService.ACTION_STOP_CACHE_CLEAN);
            stopIntent.setPackage(ctx.getPackageName());
            ctx.sendBroadcast(stopIntent);
        } catch (Exception ignored) {
        }
        JSObject res = new JSObject();
        res.put("stopped", true);
        call.resolve(res);
    }

    @PluginMethod
    public void openUsageAccessSettings(PluginCall call) {
        Context ctx = getContext();
        try {
            Intent intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            intent.setData(Uri.fromParts("package", ctx.getPackageName(), null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject res = new JSObject();
            res.put("opened", true);
            call.resolve(res);
        } catch (Exception e1) {
            try {
                Intent fallback = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                JSObject res = new JSObject();
                res.put("opened", true);
                call.resolve(res);
            } catch (Exception e2) {
                call.reject("Could not open Usage Access settings: " + e2.getMessage());
            }
        }
    }

    @PluginMethod
    public void openAppInfo(PluginCall call) {
        String pkg = call.getString("packageName", "").trim();
        if (!SAFE_PKG.matcher(pkg).matches()) {
            call.reject("Invalid packageName");
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", pkg, null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
            JSObject res = new JSObject();
            res.put("opened", true);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not open App Info: " + e.getMessage());
        }
    }

    @PluginMethod
    public void openAccessibilitySettings(PluginCall call) {
        Context ctx = getContext();
        if (ShizukuHolder.hasPermission()) {
            final String pkg = ctx.getPackageName();
            executor.execute(() -> {
                ShizukuHolder.exec(ctx, "cmd appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null");
                enableCacheAccessibilitySafely(ctx, pkg + "/" + CacheCleanerAccessibilityService.class.getName());
            });
        }
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject res = new JSObject();
            res.put("opened", true);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Could not open Accessibility Settings: " + e.getMessage());
        }
    }

    @PluginMethod
    public void openFocusModeSettings(PluginCall call) {
        Context ctx = getContext();
        try {
            Intent intent = new Intent();
            intent.setClassName(
                    "com.google.android.apps.wellbeing",
                    "com.google.android.apps.wellbeing.settings.TopLevelSettingsActivity"
            );
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            JSObject res = new JSObject();
            res.put("opened", true);
            call.resolve(res);
        } catch (Exception e1) {
            try {
                Intent intent2 = new Intent("com.google.android.apps.wellbeing.action.FOCUS_MODE");
                intent2.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent2);
                JSObject res = new JSObject();
                res.put("opened", true);
                call.resolve(res);
            } catch (Exception e2) {
                try {
                    Intent intent3 = new Intent(Settings.ACTION_SETTINGS);
                    intent3.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(intent3);
                    JSObject res = new JSObject();
                    res.put("opened", true);
                    call.resolve(res);
                } catch (Exception e3) {
                    call.reject("Could not open Digital Wellbeing / Focus Mode: " + e3.getMessage());
                }
            }
        }
    }

    @PluginMethod
    public void requestBatteryWhitelist(PluginCall call) {
        Context ctx = getContext();
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean ignoring = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    || (pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName()));
            if (!ignoring && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + ctx.getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            }
            JSObject res = new JSObject();
            res.put("ignoring", ignoring);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Battery optimization screen error: " + e.getMessage());
        }
    }

    private void deleteDirRecursively(java.io.File dir) {
        java.io.File[] files = dir.listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            if (f.isDirectory()) {
                deleteDirRecursively(f);
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    @PluginMethod
    public void runCommand(PluginCall call) {
        String cmd = call.getString("command");
        if (cmd == null || cmd.trim().isEmpty()) {
            call.reject("Missing command");
            return;
        }
        if (!ShizukuHolder.hasPermission()) {
            call.reject("Shizuku permission not granted.");
            return;
        }
        executor.execute(() -> {
            String output = ShizukuHolder.exec(getContext(), cmd);
            JSObject res = new JSObject();
            res.put("output", output);
            res.put("ok", !output.startsWith("ERROR:"));
            call.resolve(res);
        });
    }

    @PluginMethod
    public void listThirdPartyApps(PluginCall call) {
        executor.execute(() -> {
            PackageManager pm = getContext().getPackageManager();
            Set<String> runningProcs = new HashSet<>();
            Set<String> pkgSet = new HashSet<>();
            Map<String, String> labels = new HashMap<>();

            boolean shizukuOk = ShizukuHolder.hasPermission();
            if (shizukuOk) {
                String psOut = ShizukuHolder.exec(getContext(), "ps -A -o ARGS=");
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

                String pkgsOut = ShizukuHolder.exec(getContext(), "pm list packages -3");
                if (pkgsOut != null && !pkgsOut.startsWith("ERROR:")) {
                    for (String line : pkgsOut.split("\n")) {
                        String clean = line.replace("package:", "").trim();
                        if (SAFE_PKG.matcher(clean).matches() && !clean.equals(getContext().getPackageName())) {
                            pkgSet.add(clean);
                        }
                    }
                }
            }

            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            try {
                List<ResolveInfo> resolveList = pm.queryIntentActivities(mainIntent, 0);
                for (ResolveInfo ri : resolveList) {
                    if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                        String pkg = ri.activityInfo.packageName;
                        if (!pkg.equals(getContext().getPackageName())) {
                            try {
                                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0 || pkgSet.contains(pkg)) {
                                    pkgSet.add(pkg);
                                    CharSequence l = ri.loadLabel(pm);
                                    if (l != null && l.length() > 0) {
                                        labels.put(pkg, l.toString());
                                    }
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }

            for (String pkg : pkgSet) {
                if (!labels.containsKey(pkg)) {
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        CharSequence label = pm.getApplicationLabel(ai);
                        if (label != null && label.length() > 0) {
                            labels.put(pkg, label.toString());
                        }
                    } catch (Exception ignored) {
                        int lastDot = pkg.lastIndexOf('.');
                        String tail = lastDot >= 0 && lastDot < pkg.length() - 1 ? pkg.substring(lastDot + 1) : pkg;
                        labels.put(pkg, tail.substring(0, 1).toUpperCase(Locale.US) + tail.substring(1));
                    }
                }
            }

            List<String> sortedPkgs = new ArrayList<>(pkgSet);
            sortedPkgs.sort((a, b) -> {
                String la = labels.getOrDefault(a, a);
                String lb = labels.getOrDefault(b, b);
                return la.compareToIgnoreCase(lb);
            });

            JSArray apps = new JSArray();
            for (String pkg : sortedPkgs) {
                JSObject item = new JSObject();
                item.put("packageName", pkg);
                item.put("name", labels.getOrDefault(pkg, pkg));
                item.put("running", runningProcs.contains(pkg));
                apps.put(item);
            }

            JSObject res = new JSObject();
            res.put("apps", apps);
            call.resolve(res);
        });
    }

    @PluginMethod
    public void syncConfig(PluginCall call) {
        SharedPreferences currentPrefs = getContext()
                .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        String prevMode = currentPrefs.getString(GameWatcherService.KEY_MODE, "balanced");
        SharedPreferences.Editor ed = currentPrefs.edit();

        JSArray lib = call.getArray("libraryPackages");
        if (lib != null) {
            ed.putString(GameWatcherService.KEY_LIBRARY_PACKAGES, sanitizePackageArray(lib).toString());
        }
        JSArray restricted = call.getArray("restrictedPackages");
        if (restricted != null) {
            ed.putString(GameWatcherService.KEY_RESTRICTED_PACKAGES, sanitizePackageArray(restricted).toString());
        }
        JSArray protectedApps = call.getArray("protectedPackages");
        if (protectedApps != null) {
            ed.putString(GameWatcherService.KEY_PROTECTED_PACKAGES, sanitizePackageArray(protectedApps).toString());
        }

        final String mode = call.getString("mode", "balanced");
        ed.putString(GameWatcherService.KEY_MODE, mode);

        Double downscale = call.getDouble("downscaleFactor", 0.85);
        ed.putFloat(GameWatcherService.KEY_DOWNSCALE, downscale.floatValue());

        int maxHz = getMaxDisplayRefreshRate(getContext());
        ed.putInt(GameWatcherService.KEY_REFRESH_TARGET, maxHz);

        Boolean forceGpu = call.getBoolean("forceGpuRendering", true);
        ed.putBoolean(GameWatcherService.KEY_FORCE_GPU, Boolean.TRUE.equals(forceGpu));

        Boolean disableHw = call.getBoolean("disableHwOverlays", false);
        ed.putBoolean(GameWatcherService.KEY_DISABLE_HW_OVERLAYS, Boolean.TRUE.equals(disableHw));

        Boolean disableRamExt = call.getBoolean("disableRamExtension", true);
        ed.putBoolean(GameWatcherService.KEY_DISABLE_RAM_EXTENSION, !Boolean.FALSE.equals(disableRamExt));

        Boolean blockDnd = call.getBoolean("blockNotificationsDnd", false);
        ed.putBoolean(GameWatcherService.KEY_BLOCK_DND, Boolean.TRUE.equals(blockDnd));

        Boolean clearRam = call.getBoolean("clearRamOnBoost", true);
        ed.putBoolean(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST, !Boolean.FALSE.equals(clearRam));

        Boolean ramGuard = call.getBoolean("ramGuardEnabled", true);
        ed.putBoolean(GameWatcherService.KEY_RAM_GUARD, !Boolean.FALSE.equals(ramGuard));

        ed.putBoolean(GameWatcherService.KEY_SHOW_FPS, !Boolean.FALSE.equals(call.getBoolean("showFps", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_RAM, !Boolean.FALSE.equals(call.getBoolean("showRam", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_CPU_TEMP, !Boolean.FALSE.equals(call.getBoolean("showCpuTemp", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_BATTERY_TEMP, !Boolean.FALSE.equals(call.getBoolean("showBatteryTemp", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_BATTERY_STATUS, !Boolean.FALSE.equals(call.getBoolean("showBatteryStatus", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_CLOCK, !Boolean.FALSE.equals(call.getBoolean("showClock", true)));

        ed.commit();

        SharedPreferences allPrefs = getContext()
                .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        WatcherConfigStore.syncPrefsToFile(getContext(), allPrefs);

        if (!prevMode.equals(mode) || "monster".equals(mode)) {
            final Context appCtx = getContext().getApplicationContext();
            executor.execute(() -> GameWatcherService.syncDeveloperDontKeepActivities(
                    appCtx,
                    mode,
                    ShizukuHolder.hasPermission(appCtx)
            ));
        }

        boolean watcherEnabled = allPrefs.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, true);
        if (watcherEnabled) {
            try {
                Intent serviceIntent = new Intent(getContext(), GameWatcherService.class);
                serviceIntent.setAction(GameWatcherService.ACTION_RELOAD_CONFIG);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    getContext().startForegroundService(serviceIntent);
                } else {
                    getContext().startService(serviceIntent);
                }
            } catch (Exception ignored) {
            }
        }

        JSObject res = new JSObject();
        res.put("synced", true);
        call.resolve(res);
    }

    @PluginMethod
    public void launchApp(PluginCall call) {
        String pkg = call.getString("packageName");
        if (pkg == null || pkg.trim().isEmpty()) {
            call.reject("Missing packageName");
            return;
        }
        pkg = pkg.trim();
        if (!SAFE_PKG.matcher(pkg).matches()) {
            call.reject("Invalid packageName");
            return;
        }

        boolean launchedImmediately = false;
        String resolvedPkg = pkg;
        try {
            PackageManager pm = getContext().getPackageManager();
            Intent launchIntent = pm.getLaunchIntentForPackage(pkg);
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(launchIntent);
                launchedImmediately = true;
            } else if (pkg.contains("freefire") || pkg.equals("com.garena.game.ffi")) {
                String[] altPkgs = new String[]{"com.garena.game.ffi", "com.dts.freefiremax", "com.dts.freefireth"};
                for (String alt : altPkgs) {
                    if (!alt.equals(pkg)) {
                        Intent altIntent = pm.getLaunchIntentForPackage(alt);
                        if (altIntent != null) {
                            altIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            getContext().startActivity(altIntent);
                            launchedImmediately = true;
                            resolvedPkg = alt;
                            break;
                        }
                    }
                }
            }

            SharedPreferences prefs = getContext()
                    .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putBoolean(GameWatcherService.KEY_WATCHER_ENABLED, true).apply();
            WatcherConfigStore.syncPrefsToFile(getContext(), prefs);
            WatcherKeepAliveJobService.schedulePeriodic(getContext());

            try {
                Intent serviceIntent = new Intent(getContext(), GameWatcherService.class);
                serviceIntent.setAction(GameWatcherService.ACTION_RELOAD_CONFIG);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    getContext().startForegroundService(serviceIntent);
                } else {
                    getContext().startService(serviceIntent);
                }
            } catch (Exception ignored) {
            }

            if (launchedImmediately) {
                JSObject res = new JSObject();
                res.put("launched", true);
                res.put("packageName", resolvedPkg);
                call.resolve(res);
                // Reclaim ~120 MB WebView RAM after game opens, keeping only GameWatcherService alive
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        try {
                            getActivity().finish();
                        } catch (Throwable ignored) {
                        }
                    });
                }
                return;
            }

            if (ShizukuHolder.hasPermission()) {
                String out = ShizukuHolder.exec(
                        getContext(),
                        "monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1 2>/dev/null"
                );
                boolean ok = out != null && !out.contains("No activities found") && !out.startsWith("ERROR:");
                JSObject res = new JSObject();
                res.put("launched", ok);
                res.put("packageName", pkg);
                call.resolve(res);
                return;
            }

            JSObject res = new JSObject();
            res.put("launched", false);
            res.put("packageName", pkg);
            call.resolve(res);
        } catch (Exception e) {
            call.reject("Failed to launch app: " + e.getMessage());
        }
    }

    @PluginMethod
    public void setWatcherEnabled(PluginCall call) {
        boolean enabled = Boolean.TRUE.equals(call.getBoolean("enabled", false));
        SharedPreferences prefs = getContext()
                .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(GameWatcherService.KEY_WATCHER_ENABLED, enabled).apply();
        WatcherConfigStore.syncPrefsToFile(getContext(), prefs);

        Intent serviceIntent = new Intent(getContext(), GameWatcherService.class);
        if (enabled) {
            WatcherKeepAliveJobService.schedulePeriodic(getContext());
            serviceIntent.setAction(GameWatcherService.ACTION_RELOAD_CONFIG);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getContext().startForegroundService(serviceIntent);
            } else {
                getContext().startService(serviceIntent);
            }
            if (ShizukuHolder.hasPermission()) {
                final String pkg = getContext().getPackageName();
                executor.execute(() -> ShizukuHolder.exec(
                        getContext(),
                        "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
                                + "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
                                + "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
                                + "cmd appops set " + pkg + " START_FOREGROUND allow 2>/dev/null; "
                                + "cmd appops set " + pkg + " SCHEDULE_EXACT_ALARM allow 2>/dev/null; "
                                + "am set-inactive " + pkg + " false 2>/dev/null; "
                                + "am set-standby-bucket " + pkg + " active 2>/dev/null; "
                                + "cmd activity set-bg-restriction-level " + pkg + " unrestricted 2>/dev/null"
                ));
            }
        } else {
            WatcherKeepAliveJobService.cancelAll(getContext());
            getContext().stopService(serviceIntent);
        }

        JSObject res = new JSObject();
        res.put("watcherEnabled", enabled);
        call.resolve(res);
    }

    @PluginMethod
    public void getBugReports(PluginCall call) {
        executor.execute(() -> {
            Context ctx = getContext();
            SharedPreferences p = ctx.getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
            String mode = p.getString(GameWatcherService.KEY_MODE, "balanced");
            WatcherConfigStore.WatcherRuntimeState rt = WatcherConfigStore.readRuntimeState(ctx);
            String activePkg = rt.activeGamePkg != null ? rt.activeGamePkg : GameWatcherService.getCurrentActiveGamePkg();

            JSONArray rawArr = BugReportStore.getBugReports(ctx);
            JSArray reports = new JSArray();
            for (int i = 0; i < rawArr.length(); i++) {
                org.json.JSONObject item = rawArr.optJSONObject(i);
                if (item == null) continue;
                JSObject obj = new JSObject();
                obj.put("id", item.optString("id"));
                obj.put("timestampMs", item.optLong("timestampMs", 0L));
                obj.put("timeLabel", item.optString("timeLabel"));
                obj.put("category", item.optString("category"));
                obj.put("title", item.optString("title"));
                obj.put("detail", item.optString("detail"));
                obj.put("mode", item.optString("mode"));
                obj.put("activeGamePkg", item.optString("activeGamePkg"));
                obj.put("freeRamMb", item.optLong("freeRamMb", -1L));
                obj.put("shizukuAvailable", item.optBoolean("shizukuAvailable", false));
                obj.put("shizukuGranted", item.optBoolean("shizukuGranted", false));
                obj.put("alwaysFinishActivities", item.optInt("alwaysFinishActivities", -1));
                reports.put(obj);
            }

            JSObject res = new JSObject();
            res.put("reports", reports);
            res.put("pastePrompt", BugReportStore.buildPastePrompt(ctx, mode, activePkg));
            call.resolve(res);
        });
    }

    @PluginMethod
    public void exportBugReportFile(PluginCall call) {
        executor.execute(() -> {
            Context ctx = getContext();
            SharedPreferences p = ctx.getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
            String mode = p.getString(GameWatcherService.KEY_MODE, "balanced");
            WatcherConfigStore.WatcherRuntimeState rt = WatcherConfigStore.readRuntimeState(ctx);
            String activePkg = rt.activeGamePkg != null ? rt.activeGamePkg : GameWatcherService.getCurrentActiveGamePkg();
            String savedPath = BugReportStore.exportReportToDownloads(ctx, mode, activePkg);
            JSObject res = new JSObject();
            res.put("saved", savedPath != null && !savedPath.isEmpty());
            res.put("path", savedPath != null ? savedPath : "");
            res.put("pastePrompt", BugReportStore.buildPastePrompt(ctx, mode, activePkg));
            call.resolve(res);
        });
    }

    @PluginMethod
    public void clearBugReports(PluginCall call) {
        executor.execute(() -> {
            BugReportStore.clearBugReports(getContext());
            JSObject res = new JSObject();
            res.put("cleared", true);
            call.resolve(res);
        });
    }

    private JSONArray sanitizePackageArray(JSArray arr) {
        JSONArray clean = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            String pkg = arr.optString(i, "").trim();
            if (SAFE_PKG.matcher(pkg).matches()) {
                clean.put(pkg);
            }
        }
        return clean;
    }
}
