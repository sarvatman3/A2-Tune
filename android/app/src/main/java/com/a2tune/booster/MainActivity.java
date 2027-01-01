package com.a2tune.booster;

import android.content.ComponentCallbacks2;
import android.os.Bundle;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ShizukuBridgePlugin.class);
        super.onCreate(savedInstanceState);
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
