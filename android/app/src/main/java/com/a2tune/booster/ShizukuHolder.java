package com.a2tune.booster;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

public final class ShizukuHolder {
    private static volatile IShellService shellService = null;
    private static volatile boolean binding = false;
    private static volatile CountDownLatch bindLatch = null;
    private static volatile Method newProcessMethod = null;
    private static volatile boolean newProcessLookedUp = false;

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
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(false)
                .version(3);
    }

    public static void prewarmAsync(Context context) {
        // With direct Shizuku.newProcess() available, we don't eagerly spawn an extra ~25 MB :shell process
        // on 2 GB RAM devices; we only verify binder availability.
        final Context appCtx = context.getApplicationContext();
        Thread t = new Thread(() -> ensureBinderInSecondaryProcess(appCtx), "shizuku-prewarm");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Runs a shell command directly via Shizuku.newProcess() inside shizuku_server.
     * Avoids spawning a separate UserService (~25 MB PSS) and works instantaneously after LMK recovery.
     * Returns null if newProcess is unavailable on this Shizuku version.
     */
    private static String execViaNewProcess(String command) {
        try {
            if (!newProcessLookedUp) {
                synchronized (ShizukuHolder.class) {
                    if (!newProcessLookedUp) {
                        newProcessLookedUp = true;
                        try {
                            Method m = Shizuku.class.getDeclaredMethod(
                                    "newProcess", String[].class, String[].class, String.class);
                            m.setAccessible(true);
                            newProcessMethod = m;
                        } catch (Throwable ignored) {
                            newProcessMethod = null;
                        }
                    }
                }
            }
            Method m = newProcessMethod;
            if (m == null) {
                return null;
            }
            Object procObj = m.invoke(null, new String[]{"sh", "-c", command}, null, null);
            if (!(procObj instanceof Process)) {
                return null;
            }
            Process process = (Process) procObj;
            StringBuilder output = new StringBuilder();
            try {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        output.append(line).append('\n');
                    }
                }
                boolean finished = process.waitFor(12, TimeUnit.SECONDS);
                if (!finished) {
                    process.destroyForcibly();
                    output.append("\n[timeout after 12s]");
                }
                return output.toString().trim();
            } finally {
                try {
                    process.destroy();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
            return null;
        }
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
                latch.await(4500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        if (shellService == null) {
            binding = false;
            bindLatch = null;
        }
        return shellService;
    }

    public static String exec(Context context, String command) {
        if (command == null || command.trim().isEmpty()) {
            return "";
        }
        if (!hasPermission(context)) {
            return "ERROR: Shizuku permission missing or Shizuku stopped.";
        }
        // 1. Fast path: already-bound UserService
        IShellService existing = shellService;
        if (existing != null) {
            try {
                if (existing.asBinder().pingBinder()) {
                    String out = existing.runCommand(command);
                    return out != null ? out : "";
                }
            } catch (Throwable ignored) {
                shellService = null;
            }
        }
        // 2. Zero-extra-process direct Shizuku.newProcess() (instant, saves ~25 MB PSS on 2 GB RAM Go Edition)
        String directOut = execViaNewProcess(command);
        if (directOut != null) {
            return directOut;
        }
        // 3. Fallback: bind UserService with 4.5s timeout
        IShellService service = ensureBound(context);
        if (service == null) {
            return "ERROR: Shizuku service not bound or permission missing.";
        }
        try {
            String out = service.runCommand(command);
            return out != null ? out : "";
        } catch (Throwable t) {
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
