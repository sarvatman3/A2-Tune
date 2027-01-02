package com.a2tune.booster;

import android.app.Application;
import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.FileReader;

import rikka.shizuku.ShizukuProvider;

/**
 * Initializes Shizuku multi-process binder forwarding so the lightweight :watcher
 * process receives the privileged Shizuku binder independently of MainActivity.
 */
public class A2TuneApplication extends Application {

    private static volatile boolean isMainProc = true;

    public static boolean isMainProcess() {
        return isMainProc;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        String procName = resolveProcessName(base);
        String mainPkg = base.getPackageName();
        isMainProc = (procName == null || procName.isEmpty() || procName.equals(mainPkg));
        try {
            ShizukuProvider.enableMultiProcessSupport(isMainProc);
            if (!isMainProc) {
                ShizukuProvider.requestBinderForNonProviderProcess(base);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String resolveProcessName(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                String p = Application.getProcessName();
                if (p != null && !p.isEmpty()) {
                    return p;
                }
            } catch (Throwable ignored) {
            }
        }
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
            String raw = br.readLine();
            if (raw != null) {
                return raw.replace("\u0000", "").trim();
            }
        } catch (Throwable ignored) {
        }
        return context != null ? context.getPackageName() : "";
    }
}
