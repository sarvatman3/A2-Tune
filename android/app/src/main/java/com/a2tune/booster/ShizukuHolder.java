package com.a2tune.booster;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

public final class ShizukuHolder {
    private static volatile IShellService shellService = null;
    private static volatile boolean binding = false;
    private static volatile CountDownLatch bindLatch = null;

    private ShizukuHolder() {
    }

    public static boolean isAvailable() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                return false;
            }
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final ServiceConnection USER_SERVICE_CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder != null && binder.pingBinder()) {
                shellService = IShellService.Stub.asInterface(binder);
            }
            binding = false;
            if (bindLatch != null) {
                bindLatch.countDown();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            shellService = null;
            binding = false;
        }
    };

    private static Shizuku.UserServiceArgs buildArgs(Context context) {
        return new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), ShellUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(false)
                .version(1);
    }

    public static synchronized IShellService ensureBound(Context context) {
        if (!hasPermission()) {
            return null;
        }
        if (shellService != null && shellService.asBinder().pingBinder()) {
            return shellService;
        }
        if (!binding) {
            binding = true;
            bindLatch = new CountDownLatch(1);
            try {
                Shizuku.bindUserService(buildArgs(context.getApplicationContext()), USER_SERVICE_CONNECTION);
            } catch (Throwable t) {
                binding = false;
                if (bindLatch != null) {
                    bindLatch.countDown();
                }
                return null;
            }
        }
        if (bindLatch != null) {
            try {
                bindLatch.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        return shellService;
    }

    public static String exec(Context context, String command) {
        IShellService service = ensureBound(context);
        if (service == null) {
            return "ERROR: Shizuku service not bound or permission missing.";
        }
        try {
            String out = service.runCommand(command);
            return out != null ? out : "";
        } catch (Throwable t) {
            shellService = null;
            return "ERROR: " + t.getMessage();
        }
    }
}
