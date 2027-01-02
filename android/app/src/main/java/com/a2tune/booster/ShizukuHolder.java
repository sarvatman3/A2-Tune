package com.a2tune.booster;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

public final class ShizukuHolder {
    private static volatile IShellService shellService = null;
    private static volatile boolean binding = false;
    private static volatile CountDownLatch bindLatch = null;

    private ShizukuHolder() {
    }

    private static void ensureBinderInSecondaryProcess(Context context) {
        try {
            if (Shizuku.pingBinder()) {
                return;
            }
            if (!A2TuneApplication.isMainProcess() && context != null) {
                ShizukuProvider.requestBinderForNonProviderProcess(context.getApplicationContext());
                for (int i = 0; i < 12; i++) {
                    if (Shizuku.pingBinder()) {
                        return;
                    }
                    try {
                        Thread.sleep(45L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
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

    public static boolean hasPermission(Context context) {
        ensureBinderInSecondaryProcess(context);
        return hasPermission();
    }

    private static final ServiceConnection USER_SERVICE_CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder != null && binder.pingBinder()) {
                shellService = IShellService.Stub.asInterface(binder);
            }
            binding = false;
            CountDownLatch latch = bindLatch;
            if (latch != null) {
                latch.countDown();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            shellService = null;
            binding = false;
            CountDownLatch latch = bindLatch;
            if (latch != null) {
                latch.countDown();
            }
        }
    };

    private static Shizuku.UserServiceArgs buildArgs(Context context) {
        return new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), ShellUserService.class.getName()))
                .daemon(true)
                .processNameSuffix("shell")
                .debuggable(false)
                .version(2);
    }

    public static void prewarmAsync(Context context) {
        final Context appCtx = context.getApplicationContext();
        Thread t = new Thread(() -> {
            if (!hasPermission(appCtx)) {
                return;
            }
            ensureBound(appCtx);
        }, "shizuku-prewarm");
        t.setDaemon(true);
        t.start();
    }

    public static synchronized IShellService ensureBound(Context context) {
        if (!hasPermission(context)) {
            return null;
        }
        try {
            if (shellService != null && shellService.asBinder().pingBinder()) {
                return shellService;
            }
        } catch (Throwable ignored) {
            shellService = null;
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
                bindLatch = null;
                return null;
            }
        }

        CountDownLatch latch = bindLatch;
        if (latch != null) {
            try {
                latch.await(1500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        // Prevent permanent sticky binding=true deadlock if service failed to respond in time
        if (shellService == null) {
            binding = false;
            bindLatch = null;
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
            // Rebind once if binder died mid-session
            shellService = null;
            binding = false;
            bindLatch = null;
            IShellService rebound = ensureBound(context);
            if (rebound != null) {
                try {
                    String retryOut = rebound.runCommand(command);
                    return retryOut != null ? retryOut : "";
                } catch (Throwable t2) {
                    shellService = null;
                    return "ERROR: " + t2.getMessage();
                }
            }
            return "ERROR: " + t.getMessage();
        }
    }
}
