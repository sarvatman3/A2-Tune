package com.a2tune.booster;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

public class WatcherRestartReceiver extends BroadcastReceiver {
    public static final String ACTION_RESTART_WATCHER = "com.a2tune.booster.ACTION_RESTART_WATCHER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !Intent.ACTION_USER_PRESENT.equals(action)
                && !ACTION_RESTART_WATCHER.equals(action)) {
            return;
        }

        SharedPreferences prefs = context.getSharedPreferences(
                GameWatcherService.PREFS_NAME, Context.MODE_PRIVATE);
        boolean enabled = WatcherConfigStore.isWatcherEnabledFromFile(
                context,
                prefs.getBoolean(GameWatcherService.KEY_WATCHER_ENABLED, false)
        );
        if (!enabled) {
            WatcherKeepAliveJobService.cancelAll(context);
            return;
        }

        WatcherKeepAliveJobService.schedulePeriodic(context);

        if (ACTION_RESTART_WATCHER.equals(action) || !GameWatcherService.isServiceRunning()) {
            try {
                Intent serviceIntent = new Intent(context, GameWatcherService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent);
                } else {
                    context.startService(serviceIntent);
                }
            } catch (Exception ignored) {
                WatcherKeepAliveJobService.scheduleImmediateRevive(context, 1000L);
            }
        }
    }
}
