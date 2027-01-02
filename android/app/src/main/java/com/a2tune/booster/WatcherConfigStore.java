package com.a2tune.booster;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Cross-process file store bridging the lightweight :watcher process,
 * CacheCleanerAccessibilityService, and MainActivity/ShizukuBridgePlugin.
 */
public final class WatcherConfigStore {

    private static final String CONFIG_FILE = "watcher_config.json";
    private static final String STATE_FILE = "watcher_state.json";
    private static final String CACHE_QUEUE_FILE = "cache_clean_queue.json";

    private WatcherConfigStore() {
    }

    public static final class WatcherRuntimeState {
        public final boolean running;
        public final String activeGamePkg;
        public final long updatedAtMs;

        public WatcherRuntimeState(boolean running, String activeGamePkg, long updatedAtMs) {
            this.running = running;
            this.activeGamePkg = activeGamePkg;
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class CacheCleanQueue {
        public final List<String> packages;
        public final int currentIndex;
        public final long expiresAtMs;
        public final int clearedCount;

        public CacheCleanQueue(List<String> packages, int currentIndex, long expiresAtMs, int clearedCount) {
            this.packages = packages;
            this.currentIndex = currentIndex;
            this.expiresAtMs = expiresAtMs;
            this.clearedCount = clearedCount;
        }

        public boolean isActive() {
            return !packages.isEmpty()
                    && currentIndex >= 0
                    && currentIndex < packages.size()
                    && System.currentTimeMillis() < expiresAtMs;
        }

        public String currentPackage() {
            return isActive() ? packages.get(currentIndex) : null;
        }
    }

    public static synchronized void syncPrefsToFile(Context ctx, SharedPreferences prefs) {
        try {
            JSONObject obj = new JSONObject();
            obj.put(GameWatcherService.KEY_WATCHER_ENABLED, prefs.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, false));
            obj.put(GameWatcherService.KEY_LIBRARY_PACKAGES, prefs.getString(GameWatcherService.KEY_LIBRARY_PACKAGES, "[]"));
            obj.put(GameWatcherService.KEY_RESTRICTED_PACKAGES, prefs.getString(GameWatcherService.KEY_RESTRICTED_PACKAGES, "[]"));
            obj.put(GameWatcherService.KEY_PROTECTED_PACKAGES, prefs.getString(GameWatcherService.KEY_PROTECTED_PACKAGES, "[]"));
            obj.put(GameWatcherService.KEY_MODE, prefs.getString(GameWatcherService.KEY_MODE, "balanced"));
            obj.put(GameWatcherService.KEY_DOWNSCALE, (double) prefs.getFloat(GameWatcherService.KEY_DOWNSCALE, 0.85f));
            obj.put(GameWatcherService.KEY_REFRESH_TARGET, prefs.getInt(GameWatcherService.KEY_REFRESH_TARGET, 45));
            obj.put(GameWatcherService.KEY_FORCE_GPU, prefs.getBoolean(GameWatcherService.KEY_FORCE_GPU, true));
            obj.put(GameWatcherService.KEY_DISABLE_HW_OVERLAYS, prefs.getBoolean(GameWatcherService.KEY_DISABLE_HW_OVERLAYS, false));
            obj.put(GameWatcherService.KEY_DISABLE_RAM_EXTENSION, prefs.getBoolean(GameWatcherService.KEY_DISABLE_RAM_EXTENSION, true));
            obj.put(GameWatcherService.KEY_BLOCK_DND, prefs.getBoolean(GameWatcherService.KEY_BLOCK_DND, false));
            obj.put(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST, prefs.getBoolean(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST, true));
            obj.put(GameWatcherService.KEY_RAM_GUARD, prefs.getBoolean(GameWatcherService.KEY_RAM_GUARD, true));
            obj.put(GameWatcherService.KEY_SHOW_FPS, prefs.getBoolean(GameWatcherService.KEY_SHOW_FPS, true));
            obj.put(GameWatcherService.KEY_SHOW_RAM, prefs.getBoolean(GameWatcherService.KEY_SHOW_RAM, true));
            obj.put(GameWatcherService.KEY_SHOW_CPU_TEMP, prefs.getBoolean(GameWatcherService.KEY_SHOW_CPU_TEMP, true));
            obj.put(GameWatcherService.KEY_SHOW_BATTERY_TEMP, prefs.getBoolean(GameWatcherService.KEY_SHOW_BATTERY_TEMP, true));
            obj.put(GameWatcherService.KEY_SHOW_BATTERY_STATUS, prefs.getBoolean(GameWatcherService.KEY_SHOW_BATTERY_STATUS, true));
            obj.put(GameWatcherService.KEY_SHOW_CLOCK, prefs.getBoolean(GameWatcherService.KEY_SHOW_CLOCK, true));
            writeText(new File(ctx.getFilesDir(), CONFIG_FILE), obj.toString());
        } catch (Exception ignored) {
        }
    }

    public static synchronized long getConfigLastModified(Context ctx) {
        File f = new File(ctx.getFilesDir(), CONFIG_FILE);
        return f.exists() ? f.lastModified() : 0L;
    }

    public static synchronized boolean applyFileToPrefs(Context ctx, SharedPreferences prefs) {
        File f = new File(ctx.getFilesDir(), CONFIG_FILE);
        if (!f.exists()) {
            return false;
        }
        try {
            String raw = readText(f);
            if (raw == null || raw.isEmpty()) return false;
            JSONObject obj = new JSONObject(raw);
            SharedPreferences.Editor ed = prefs.edit();
            if (obj.has(GameWatcherService.KEY_WATCHER_ENABLED)) {
                ed.putBoolean(GameWatcherService.KEY_WATCHER_ENABLED, obj.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED));
            }
            if (obj.has(GameWatcherService.KEY_LIBRARY_PACKAGES)) {
                ed.putString(GameWatcherService.KEY_LIBRARY_PACKAGES, obj.getString(GameWatcherService.KEY_LIBRARY_PACKAGES));
            }
            if (obj.has(GameWatcherService.KEY_RESTRICTED_PACKAGES)) {
                ed.putString(GameWatcherService.KEY_RESTRICTED_PACKAGES, obj.getString(GameWatcherService.KEY_RESTRICTED_PACKAGES));
            }
            if (obj.has(GameWatcherService.KEY_PROTECTED_PACKAGES)) {
                ed.putString(GameWatcherService.KEY_PROTECTED_PACKAGES, obj.getString(GameWatcherService.KEY_PROTECTED_PACKAGES));
            }
            if (obj.has(GameWatcherService.KEY_MODE)) {
                ed.putString(GameWatcherService.KEY_MODE, obj.getString(GameWatcherService.KEY_MODE));
            }
            if (obj.has(GameWatcherService.KEY_DOWNSCALE)) {
                ed.putFloat(GameWatcherService.KEY_DOWNSCALE, (float) obj.getDouble(GameWatcherService.KEY_DOWNSCALE));
            }
            if (obj.has(GameWatcherService.KEY_REFRESH_TARGET)) {
                ed.putInt(GameWatcherService.KEY_REFRESH_TARGET, obj.getInt(GameWatcherService.KEY_REFRESH_TARGET));
            }
            if (obj.has(GameWatcherService.KEY_FORCE_GPU)) {
                ed.putBoolean(GameWatcherService.KEY_FORCE_GPU, obj.getBoolean(GameWatcherService.KEY_FORCE_GPU));
            }
            if (obj.has(GameWatcherService.KEY_DISABLE_HW_OVERLAYS)) {
                ed.putBoolean(GameWatcherService.KEY_DISABLE_HW_OVERLAYS, obj.getBoolean(GameWatcherService.KEY_DISABLE_HW_OVERLAYS));
            }
            if (obj.has(GameWatcherService.KEY_DISABLE_RAM_EXTENSION)) {
                ed.putBoolean(GameWatcherService.KEY_DISABLE_RAM_EXTENSION, obj.getBoolean(GameWatcherService.KEY_DISABLE_RAM_EXTENSION));
            }
            if (obj.has(GameWatcherService.KEY_BLOCK_DND)) {
                ed.putBoolean(GameWatcherService.KEY_BLOCK_DND, obj.getBoolean(GameWatcherService.KEY_BLOCK_DND));
            }
            if (obj.has(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST)) {
                ed.putBoolean(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST, obj.getBoolean(GameWatcherService.KEY_CLEAR_RAM_ON_BOOST));
            }
            if (obj.has(GameWatcherService.KEY_RAM_GUARD)) {
                ed.putBoolean(GameWatcherService.KEY_RAM_GUARD, obj.getBoolean(GameWatcherService.KEY_RAM_GUARD));
            }
            if (obj.has(GameWatcherService.KEY_SHOW_FPS)) {
                ed.putBoolean(GameWatcherService.KEY_SHOW_FPS, obj.getBoolean(GameWatcherService.KEY_SHOW_FPS));
            }
            if (obj.has(GameWatcherService.KEY_SHOW_RAM)) {
                ed.putBoolean(GameWatcherService.KEY_SHOW_RAM, obj.getBoolean(GameWatcherService.KEY_SHOW_RAM));
            }
            if (obj.has(GameWatcherService.KEY_SHOW_CPU_TEMP)) {
                ed.putBoolean(GameWatcherService.KEY_SHOW_CPU_TEMP, obj.getBoolean(GameWatcherService.KEY_SHOW_CPU_TEMP));
            }
            if (obj.has(GameWatcherService.KEY_SHOW_BATTERY_TEMP)) {
                ed.putBoolean(GameWatcherService.KEY_SHOW_BATTERY_TEMP, obj.getBoolean(GameWatcherService.KEY_SHOW_BATTERY_TEMP));
            }
            if (obj.has(GameWatcherService.KEY_SHOW_BATTERY_STATUS)) {
                ed.putBoolean(GameWatcherService.KEY_SHOW_BATTERY_STATUS, obj.getBoolean(GameWatcherService.KEY_SHOW_BATTERY_STATUS));
            }
            if (obj.has(GameWatcherService.KEY_SHOW_CLOCK)) {
                ed.putBoolean(GameWatcherService.KEY_SHOW_CLOCK, obj.getBoolean(GameWatcherService.KEY_SHOW_CLOCK));
            }
            ed.apply();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static synchronized boolean isWatcherEnabledFromFile(Context ctx, boolean fallback) {
        File f = new File(ctx.getFilesDir(), CONFIG_FILE);
        if (!f.exists()) return fallback;
        try {
            String raw = readText(f);
            if (raw == null || raw.isEmpty()) return fallback;
            JSONObject obj = new JSONObject(raw);
            return obj.optBoolean(GameWatcherService.KEY_WATCHER_ENABLED, fallback);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    public static synchronized void writeRuntimeState(Context ctx, boolean running, String activeGamePkg) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("running", running);
            obj.put("activeGamePkg", activeGamePkg != null ? activeGamePkg : JSONObject.NULL);
            obj.put("updatedAtMs", System.currentTimeMillis());
            writeText(new File(ctx.getFilesDir(), STATE_FILE), obj.toString());
        } catch (Exception ignored) {
        }
    }

    public static synchronized WatcherRuntimeState readRuntimeState(Context ctx) {
        File f = new File(ctx.getFilesDir(), STATE_FILE);
        if (!f.exists()) {
            return new WatcherRuntimeState(false, null, 0L);
        }
        try {
            String raw = readText(f);
            if (raw == null || raw.isEmpty()) {
                return new WatcherRuntimeState(false, null, 0L);
            }
            JSONObject obj = new JSONObject(raw);
            boolean running = obj.optBoolean("running", false);
            String pkg = obj.isNull("activeGamePkg") ? null : obj.optString("activeGamePkg", null);
            long updated = obj.optLong("updatedAtMs", 0L);
            return new WatcherRuntimeState(running, pkg, updated);
        } catch (Exception ignored) {
            return new WatcherRuntimeState(false, null, 0L);
        }
    }

    public static synchronized void writeCacheCleanQueue(
            Context ctx,
            List<String> packages,
            int currentIndex,
            long expiresAtMs,
            int clearedCount
    ) {
        try {
            JSONObject obj = new JSONObject();
            JSONArray arr = new JSONArray();
            for (String p : packages) {
                arr.put(p);
            }
            obj.put("packages", arr);
            obj.put("currentIndex", currentIndex);
            obj.put("expiresAtMs", expiresAtMs);
            obj.put("clearedCount", clearedCount);
            writeText(new File(ctx.getFilesDir(), CACHE_QUEUE_FILE), obj.toString());
        } catch (Exception ignored) {
        }
    }

    public static synchronized CacheCleanQueue readCacheCleanQueue(Context ctx) {
        File f = new File(ctx.getFilesDir(), CACHE_QUEUE_FILE);
        if (!f.exists()) {
            return new CacheCleanQueue(new ArrayList<>(), 0, 0L, 0);
        }
        try {
            String raw = readText(f);
            if (raw == null || raw.isEmpty()) {
                return new CacheCleanQueue(new ArrayList<>(), 0, 0L, 0);
            }
            JSONObject obj = new JSONObject(raw);
            JSONArray arr = obj.optJSONArray("packages");
            List<String> pkgs = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "").trim();
                    if (!s.isEmpty()) pkgs.add(s);
                }
            }
            return new CacheCleanQueue(
                    pkgs,
                    obj.optInt("currentIndex", 0),
                    obj.optLong("expiresAtMs", 0L),
                    obj.optInt("clearedCount", 0)
            );
        } catch (Exception ignored) {
            return new CacheCleanQueue(new ArrayList<>(), 0, 0L, 0);
        }
    }

    public static synchronized void clearCacheCleanQueue(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), CACHE_QUEUE_FILE);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }

    private static void writeText(File file, String content) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file, false)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
    }

    private static String readText(File file) throws Exception {
        byte[] buf = new byte[(int) Math.min(file.length(), 131072)];
        try (FileInputStream fis = new FileInputStream(file)) {
            int n = fis.read(buf);
            if (n <= 0) return "";
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        }
    }
}
