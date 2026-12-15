package com.jj.tracker;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.graphics.Color;
import android.os.Bundle;
import android.net.Uri;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private static final String HOME = "file:///android_asset/index.html";
    private WebView web;
    private HealthBridge health;
    private static final int FILE_CODE = 4711;
    private ValueCallback<Uri[]> fileCb;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        // Matches the page so there is no flash while it loads.
        web.setBackgroundColor(Color.parseColor(night ? "#000000" : "#F2F2F7"));
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);      // workouts are kept in local storage on the phone
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                // Stay inside the app; never open anything outside it.
                return !req.getUrl().toString().startsWith("file:///android_asset/");
            }
        });

        // Lets "Import from Hevy" open the phone's file picker. The file is read on the phone only.
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel", "application/octet-stream"});
                try {
                    startActivityForResult(Intent.createChooser(i, "Choose your Hevy export"), FILE_CODE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "JJ");
        health = new HealthBridge(this, web);
        web.addJavascriptInterface(health, "JJH");

        setContentView(web);
        web.loadUrl(HOME);
    }

    /** Small helpers the page calls during the rest timer. */
    private class Bridge {
        @JavascriptInterface
        public void vibrate(int ms) {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(Math.max(50, Math.min(ms, 2000)), VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(Math.max(50, Math.min(ms, 2000)));
            }
        }

        /** "dark" or "light", from the phone's real setting. */
        @JavascriptInterface
        public String theme() {
            return isNight() ? "dark" : "light";
        }

        /** Starts or moves the lock-screen countdown. Returns "ok" when notifications can show. */
        @JavascriptInterface
        public String restStart(String endMs, String totalSec, String name, String style) {
            askForNotifications();
            try {
                RestTimer.start(MainActivity.this, Long.parseLong(endMs.split("\\.")[0]),
                        (int) Double.parseDouble(totalSec), name == null ? "Exercise" : name, style);
            } catch (Exception e) {
                return "error";
            }
            return RestTimer.canNotify(MainActivity.this) ? "ok" : "no";
        }

        /** True on Android 16+, where the status bar countdown chip is available. */
        @JavascriptInterface
        public boolean liveUpdates() {
            return Build.VERSION.SDK_INT >= 36;
        }

        @JavascriptInterface
        public void restStop() {
            RestTimer.stop(MainActivity.this);
        }

        @JavascriptInterface
        public String restState() {
            return RestTimer.state(MainActivity.this);
        }

        @JavascriptInterface
        public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void keepAwake(final boolean on) {
            // Keeps the screen on while a rest timer is counting down.
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            });
        }
    }

    private boolean askedNotifications = false;

    /** Android 13+: ask once for permission to show the rest countdown. */
    private void askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !askedNotifications
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askedNotifications = true;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);
                }
            });
        }
    }

    private boolean isNight() {
        return (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Coming back from another screen (such as Health Connect): re-apply the phone's light/dark mode.
        if (web != null) {
            web.evaluateJavascript("window.__jjTheme&&window.__jjTheme('" + (isNight() ? "dark" : "light") + "')", null);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // Back moves between tabs; from the first screen it leaves the app.
        if (web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CODE) {
            if (fileCb != null) {
                Uri u = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
                fileCb.onReceiveValue(u != null ? new Uri[]{u} : null);
                fileCb = null;
            }
            return;
        }
        if (requestCode == HealthBridge.REQUEST_CODE && health != null) {
            health.onPermissionResult(resultCode, data);
        }
    }

    @Override
    protected void onDestroy() {
        if (health != null) {
            health.destroy();
        }
        if (web != null) {
            web.destroy();
        }
        super.onDestroy();
    }
}
