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
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.Process;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.text.TextUtils;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;

import java.io.BufferedReader;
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
    }

    @Override
    protected void handleOnDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        executor.shutdownNow();
        super.handleOnDestroy();
    }

    private String grantPermanentPermissionsInternal(Context ctx) {
        String pkg = ctx.getPackageName();
        String out = ShizukuHolder.exec(
                ctx,
                "cmd appops set " + pkg + " SYSTEM_ALERT_WINDOW allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " GET_USAGE_STATS allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow 2>/dev/null; "
                        + "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.POST_NOTIFICATIONS 2>/dev/null; "
                        + "pm grant " + pkg + " android.permission.PACKAGE_USAGE_STATS 2>/dev/null; "
                        + "cmd notification allow_dnd " + pkg + " 2>/dev/null; "
                        + "dumpsys deviceidle whitelist +" + pkg + " 2>/dev/null; "
                        + "am set-standby-bucket " + pkg + " active 2>/dev/null"
        );
        if (isOverlayAllowed(ctx) && isUsageStatsAllowed(ctx)) {
            ctx.getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_SHIZUKU_SETUP_DONE, true)
                    .apply();
        }
        return out;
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

        if (granted && !setupDone) {
            executor.execute(() -> grantPermanentPermissionsInternal(ctx));
        }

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
        res.put("versionName", "1.9");
        res.put("watcherEnabled", prefs.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, false));
        res.put("watcherRunning", watcherRunningNow);
        res.put("activeGamePackage", activeGamePkg);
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

    private int readGpuUsagePercent() {
        int raw = readFirstIntFile(
                "/sys/module/ged/parameters/gpu_busy",
                "/sys/kernel/ged/hal/gpu_utilization",
                "/proc/mali/utilization",
                "/sys/class/misc/mali0/device/utilization"
        );
        if (raw >= 0 && raw <= 100) {
            return raw;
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

    @PluginMethod
    public void clearRamAndCache(PluginCall call) {
        String activeGamePkg = call.getString("activeGamePackage", "");
        JSArray protectedArr = call.getArray("protectedPackages");
        Set<String> skip = new HashSet<>();
        skip.add(getContext().getPackageName());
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
                sh.append("pm trim-caches 40000000000 2>/dev/null; ");
                sh.append("pm trim-caches 999999999999 2>/dev/null; ");
                sh.append("pm trim-caches 999G 2>/dev/null; ");
                sh.append("cmd package trim-caches 40000000000 2>/dev/null; ");
                sh.append("cmd package trim-caches 999G 2>/dev/null");
                ShizukuHolder.exec(ctx, sh.toString());
            }

            try {
                Thread.sleep(280L);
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
            call.resolve(res);
        });
    }

    private static final class HeavyCacheEntry {
        final String packageName;
        final String name;
        final long cacheBytes;

        HeavyCacheEntry(String packageName, String name, long cacheBytes) {
            this.packageName = packageName;
            this.name = name;
            this.cacheBytes = cacheBytes;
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

    private List<HeavyCacheEntry> queryHeavyCachesInternal(Context ctx, List<String> packages, long minBytes) {
        List<HeavyCacheEntry> result = new ArrayList<>();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isUsageStatsAllowed(ctx)) {
            return result;
        }
        StorageStatsManager ssm = (StorageStatsManager) ctx.getSystemService(Context.STORAGE_STATS_SERVICE);
        if (ssm == null) return result;
        PackageManager pm = ctx.getPackageManager();
        for (String pkg : packages) {
            try {
                StorageStats stats = ssm.queryStatsForPackage(
                        StorageManager.UUID_DEFAULT,
                        pkg,
                        Process.myUserHandle()
                );
                long cacheBytes = stats.getCacheBytes();
                if (cacheBytes >= minBytes) {
                    String label = pkg;
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                        CharSequence cs = pm.getApplicationLabel(ai);
                        if (cs != null && cs.length() > 0) {
                            label = cs.toString();
                        }
                    } catch (Exception ignored) {
                    }
                    result.add(new HeavyCacheEntry(pkg, label, cacheBytes));
                }
            } catch (Exception ignored) {
            }
        }
        result.sort((a, b) -> Long.compare(b.cacheBytes, a.cacheBytes));
        return result;
    }

    @PluginMethod
    public void getHeavyCacheApps(PluginCall call) {
        int minMb = call.getInt("minMb", 20);
        String activeGamePkg = call.getString("activeGamePackage", "");
        JSArray protectedArr = call.getArray("protectedPackages");
        Set<String> skip = new HashSet<>();
        skip.add(getContext().getPackageName());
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
            Set<String> allPkgs = collectThirdPartyPackages(ctx, false);
            List<String> targets = new ArrayList<>();
            for (String p : allPkgs) {
                if (!skip.contains(p)) targets.add(p);
            }
            long thresholdBytes = Math.max(1L, minMb) * 1024L * 1024L;
            List<HeavyCacheEntry> entries = queryHeavyCachesInternal(ctx, targets, thresholdBytes);

            JSArray arr = new JSArray();
            long totalBytes = 0L;
            for (HeavyCacheEntry e : entries) {
                totalBytes += e.cacheBytes;
                JSObject o = new JSObject();
                o.put("packageName", e.packageName);
                o.put("name", e.name);
                o.put("cacheMb", Math.round(e.cacheBytes / (1024.0 * 1024.0)));
                o.put("cacheBytes", e.cacheBytes);
                arr.put(o);
            }

            JSObject res = new JSObject();
            res.put("apps", arr);
            res.put("totalCacheMb", Math.round(totalBytes / (1024.0 * 1024.0)));
            res.put("usageStatsGranted", isUsageStatsAllowed(ctx));
            res.put("accessibilityEnabled", isCacheAccessibilityEnabled(ctx));
            call.resolve(res);
        });
    }

    @PluginMethod
    public void startAppInfoCacheClean(PluginCall call) {
        JSArray pkgArr = call.getArray("packages");
        String activeGamePkg = call.getString("activeGamePackage", "");
        JSArray protectedArr = call.getArray("protectedPackages");
        int minMb = call.getInt("minMb", 20);

        Set<String> skip = new HashSet<>();
        skip.add(getContext().getPackageName());
        if (activeGamePkg != null && SAFE_PKG.matcher(activeGamePkg.trim()).matches()) {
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
                    System.currentTimeMillis() + 90_000L,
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
        SharedPreferences.Editor ed = getContext()
                .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit();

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

        String mode = call.getString("mode", "balanced");
        ed.putString(GameWatcherService.KEY_MODE, mode);

        Double downscale = call.getDouble("downscaleFactor", 0.85);
        ed.putFloat(GameWatcherService.KEY_DOWNSCALE, downscale.floatValue());

        Integer refresh = call.getInt("refreshTarget", 45);
        ed.putInt(GameWatcherService.KEY_REFRESH_TARGET, refresh != null ? refresh : 45);

        Boolean forceGpu = call.getBoolean("forceGpuRendering", true);
        ed.putBoolean(GameWatcherService.KEY_FORCE_GPU, Boolean.TRUE.equals(forceGpu));

        Boolean disableHw = call.getBoolean("disableHwOverlays", false);
        ed.putBoolean(GameWatcherService.KEY_DISABLE_HW_OVERLAYS, Boolean.TRUE.equals(disableHw));

        Boolean blockDnd = call.getBoolean("blockNotificationsDnd", false);
        ed.putBoolean(GameWatcherService.KEY_BLOCK_DND, Boolean.TRUE.equals(blockDnd));

        Boolean clearRam = call.getBoolean("clearRamOnBoost", true);
        ed.putBoolean(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST, !Boolean.FALSE.equals(clearRam));

        ed.putBoolean(GameWatcherService.KEY_SHOW_FPS, !Boolean.FALSE.equals(call.getBoolean("showFps", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_RAM, !Boolean.FALSE.equals(call.getBoolean("showRam", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_CPU_TEMP, !Boolean.FALSE.equals(call.getBoolean("showCpuTemp", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_BATTERY_TEMP, !Boolean.FALSE.equals(call.getBoolean("showBatteryTemp", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_BATTERY_STATUS, !Boolean.FALSE.equals(call.getBoolean("showBatteryStatus", true)));
        ed.putBoolean(GameWatcherService.KEY_SHOW_CLOCK, !Boolean.FALSE.equals(call.getBoolean("showClock", true)));

        ed.apply();

        SharedPreferences allPrefs = getContext()
                .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        WatcherConfigStore.syncPrefsToFile(getContext(), allPrefs);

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

        SharedPreferences prefs = getContext()
                .getSharedPreferences(GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean(GameWatcherService.KEY_WATCHER_ENABLED, true).apply();
        WatcherConfigStore.syncPrefsToFile(getContext(), prefs);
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

        try {
            PackageManager pm = getContext().getPackageManager();
            Intent launchIntent = pm.getLaunchIntentForPackage(pkg);
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(launchIntent);
                JSObject res = new JSObject();
                res.put("launched", true);
                res.put("packageName", pkg);
                call.resolve(res);
                return;
            }

            if (pkg.contains("freefire") || pkg.equals("com.garena.game.ffi")) {
                String[] altPkgs = new String[]{"com.garena.game.ffi", "com.dts.freefiremax", "com.dts.freefireth"};
                for (String alt : altPkgs) {
                    if (!alt.equals(pkg)) {
                        Intent altIntent = pm.getLaunchIntentForPackage(alt);
                        if (altIntent != null) {
                            altIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            getContext().startActivity(altIntent);
                            JSObject res = new JSObject();
                            res.put("launched", true);
                            res.put("packageName", alt);
                            call.resolve(res);
                            return;
                        }
                    }
                }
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
                                + "am set-standby-bucket " + pkg + " active 2>/dev/null"
                ));
            }
        } else {
            getContext().stopService(serviceIntent);
        }

        JSObject res = new JSObject();
        res.put("watcherEnabled", enabled);
        call.resolve(res);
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
