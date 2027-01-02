package com.a2tune.booster;

import android.content.ComponentCallbacks2;
import android.os.Bundle;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    private static volatile boolean activityVisible = false;
    private static volatile MainActivity liveInstance = null;

    public static boolean isActivityVisible() {
        return activityVisible;
    }

    /**
     * Releases the heavy Capacitor/Chromium WebView (~120 MB) when a game launches
     * and MainActivity is already in the background, leaving only the tiny
     * GameWatcherService foreground service alive inside the process.
     */
    public static void releaseWebViewIfBackground() {
        final MainActivity inst = liveInstance;
        if (inst == null || activityVisible) {
            return;
        }
        inst.runOnUiThread(() -> {
            try {
                if (!activityVisible && !inst.isFinishing() && !inst.isDestroyed()) {
                    inst.finish();
                }
            } catch (Throwable ignored) {
            }
        });
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ShizukuBridgePlugin.class);
        liveInstance = this;
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onResume() {
        super.onResume();
        activityVisible = true;
        liveInstance = this;
        try {
            if (getBridge() != null && getBridge().getWebView() != null) {
                WebView wv = getBridge().getWebView();
                wv.onResume();
                wv.resumeTimers();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPause() {
        activityVisible = false;
        try {
            if (getBridge() != null && getBridge().getWebView() != null) {
                WebView wv = getBridge().getWebView();
                wv.onPause();
            }
        } catch (Throwable ignored) {
        }
        super.onPause();
    }

    @Override
    public void onDestroy() {
        activityVisible = false;
        if (liveInstance == this) {
            liveInstance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            runOnUiThread(() -> {
                try {
                    if (getBridge() != null) {
                        WebView webView = getBridge().getWebView();
                        if (webView != null) {
                            webView.clearCache(false);
                        }
                    }
                } catch (Exception ignored) {
                }
            });
        }
    }
}
