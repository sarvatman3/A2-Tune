package com.a2tune.booster;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Persisted JobService watchdog that revives GameWatcherService if Android Go / MIUI LMK
 * terminates the :watcher process under memory pressure.
 */
public class WatcherKeepAliveJobService extends JobService {

    private static final int PERIODIC_JOB_ID = 4210;
    private static final int IMMEDIATE_JOB_ID = 4211;

    @Override
    public boolean onStartJob(JobParameters params) {
        SharedPreferences prefs = getSharedPreferences(
                GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        boolean enabled = WatcherConfigStore.isWatcherEnabledFromFile(
                this,
                prefs.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, false)
        );
        if (enabled && !GameWatcherService.isServiceRunning()) {
            try {
                Intent serviceIntent = new Intent(getApplicationContext(), GameWatcherService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    getApplicationContext().startForegroundService(serviceIntent);
                } else {
                    getApplicationContext().startService(serviceIntent);
                }
            } catch (Exception ignored) {
            }
        }
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }

    public static void schedulePeriodic(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            ComponentName cn = new ComponentName(context, WatcherKeepAliveJobService.class);
            JobInfo.Builder b = new JobInfo.Builder(PERIODIC_JOB_ID, cn)
                    .setPeriodic(15 * 60 * 1000L)
                    .setPersisted(true);
            js.schedule(b.build());
        } catch (Exception ignored) {
        }
    }

    public static void scheduleImmediateRevive(Context context, long delayMs) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            ComponentName cn = new ComponentName(context, WatcherKeepAliveJobService.class);
            JobInfo.Builder b = new JobInfo.Builder(IMMEDIATE_JOB_ID, cn)
                    .setMinimumLatency(Math.max(400L, delayMs))
                    .setOverrideDeadline(Math.max(1500L, delayMs + 1000L));
            js.schedule(b.build());
        } catch (Exception ignored) {
        }
    }

    public static void cancelAll(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) {
                js.cancel(PERIODIC_JOB_ID);
                js.cancel(IMMEDIATE_JOB_ID);
            }
        } catch (Exception ignored) {
        }
    }
}
