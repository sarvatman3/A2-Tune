package com.a2tune.booster;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Lightweight crash/anomaly recorder that captures exact runtime mistakes
 * (Focus Mode failures, Don't keep activities failures, halfway watcher stops)
 * into a small JSON/TXT report with a ready-to-paste fix prompt.
 */
public final class BugReportStore {

    private static final String BUG_JSON_FILE = "bug_reports.json";
    private static final String BUG_TXT_FILE = "A2Tune_BugReport.txt";
    private static final int MAX_ENTRIES = 12;

    private BugReportStore() {
    }

    public static synchronized void recordBug(
            Context ctx,
            String category,
            String title,
            String detail,
            String mode,
            String activeGamePkg
    ) {
        if (ctx == null) return;
        try {
            JSONArray list = readJsonArray(ctx);
            long now = System.currentTimeMillis();
            String timeStr = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(now));

            // Deduplicate identical category within 20 seconds so logs stay compact
            if (list.length() > 0) {
                JSONObject last = list.optJSONObject(0);
                if (last != null
                        && category.equals(last.optString("category"))
                        && (now - last.optLong("timestampMs", 0L)) < 20_000L) {
                    last.put("timestampMs", now);
                    last.put("timeLabel", timeStr);
                    last.put("detail", detail);
                    writeText(new File(ctx.getFilesDir(), BUG_JSON_FILE), list.toString());
                    writeLatestTextFile(ctx, list, mode, activeGamePkg);
                    return;
                }
            }

            JSONObject entry = new JSONObject();
            entry.put("id", category + "_" + now);
            entry.put("timestampMs", now);
            entry.put("timeLabel", timeStr);
            entry.put("category", category);
            entry.put("title", title);
            entry.put("detail", detail);
            entry.put("mode", mode != null ? mode : "unknown");
            entry.put("activeGamePkg", activeGamePkg != null ? activeGamePkg : "");
            entry.put("freeRamMb", readFreeRamMb(ctx));
            entry.put("shizukuAvailable", ShizukuHolder.isAvailable());
            entry.put("shizukuGranted", ShizukuHolder.hasPermission(ctx));
            entry.put("alwaysFinishActivities", readAlwaysFinish(ctx));
            entry.put("device", Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + " SDK " + Build.VERSION.SDK_INT + ")");

            JSONArray next = new JSONArray();
            next.put(entry);
            for (int i = 0; i < list.length() && i < MAX_ENTRIES - 1; i++) {
                next.put(list.get(i));
            }
            writeText(new File(ctx.getFilesDir(), BUG_JSON_FILE), next.toString());
            writeLatestTextFile(ctx, next, mode, activeGamePkg);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized JSONArray getBugReports(Context ctx) {
        return readJsonArray(ctx);
    }

    public static synchronized void clearBugReports(Context ctx) {
        try {
            File j = new File(ctx.getFilesDir(), BUG_JSON_FILE);
            if (j.exists()) {
                //noinspection ResultOfMethodCallIgnored
                j.delete();
            }
            File t = new File(ctx.getFilesDir(), BUG_TXT_FILE);
            if (t.exists()) {
                //noinspection ResultOfMethodCallIgnored
                t.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized String buildPastePrompt(Context ctx, String mode, String activeGamePkg) {
        JSONArray list = readJsonArray(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("Fix these A2 Tune v2.6 runtime issues captured on my device:\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append(" | Android ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("State: Mode=").append(mode != null ? mode : "unknown")
                .append(" | FreeRAM=").append(readFreeRamMb(ctx)).append(" MB")
                .append(" | Shizuku=").append(ShizukuHolder.hasPermission(ctx) ? "granted" : (ShizukuHolder.isAvailable() ? "available_no_perm" : "stopped"))
                .append(" | always_finish_activities=").append(readAlwaysFinish(ctx))
                .append(" | Game=").append(activeGamePkg != null && !activeGamePkg.isEmpty() ? activeGamePkg : "none")
                .append("\n\n");

        if (list.length() == 0) {
            sb.append("No runtime failures recorded yet. Current diagnostic snapshot attached above.");
            return sb.toString();
        }

        int count = Math.min(list.length(), 6);
        for (int i = 0; i < count; i++) {
            JSONObject obj = list.optJSONObject(i);
            if (obj == null) continue;
            sb.append(i + 1).append(". [").append(obj.optString("category")).append(" @ ")
                    .append(obj.optString("timeLabel")).append("] ")
                    .append(obj.optString("title")).append("\n");
            sb.append("   Detail: ").append(obj.optString("detail")).append("\n");
            sb.append("   Snapshot: Shizuku=").append(obj.optBoolean("shizukuGranted"))
                    .append(", FreeRAM=").append(obj.optLong("freeRamMb")).append("MB")
                    .append(", DontKeep=").append(obj.optInt("alwaysFinishActivities"))
                    .append(", Mode=").append(obj.optString("mode")).append("\n");
        }
        return sb.toString().trim();
    }

    public static synchronized String exportReportToDownloads(Context ctx, String mode, String activeGamePkg) {
        String content = buildPastePrompt(ctx, mode, activeGamePkg) + "\n";
        String fileName = "A2Tune_BugReport_v2.6.txt";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            os.write(content.getBytes(StandardCharsets.UTF_8));
                            os.flush();
                            return "Downloads/" + fileName;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = ctx.getFilesDir();
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File out = new File(dir, fileName);
            writeText(out, content);
            return out.getAbsolutePath();
        } catch (Throwable e) {
            return "";
        }
    }

    private static void writeLatestTextFile(Context ctx, JSONArray list, String mode, String activeGamePkg) {
        try {
            String text = buildPastePrompt(ctx, mode, activeGamePkg);
            writeText(new File(ctx.getFilesDir(), BUG_TXT_FILE), text);
        } catch (Throwable ignored) {
        }
    }

    private static JSONArray readJsonArray(Context ctx) {
        File f = new File(ctx.getFilesDir(), BUG_JSON_FILE);
        if (!f.exists()) return new JSONArray();
        try {
            String raw = readText(f);
            if (raw == null || raw.isEmpty()) return new JSONArray();
            return new JSONArray(raw);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    private static long readFreeRamMb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return mi.availMem / (1024L * 1024L);
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }

    private static int readAlwaysFinish(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0);
        } catch (Throwable ignored) {
            return -1;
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
