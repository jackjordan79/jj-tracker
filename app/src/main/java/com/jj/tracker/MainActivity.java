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

import com.google.firebase.messaging.FirebaseMessaging;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import org.json.JSONObject;

import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String HOME = "file:///android_asset/index.html";
    private WebView web;
    private HealthBridge health;
    private static final int FILE_CODE = 4711;
    private static final int SAVE_CODE = 4712;
    private String saveText;
    private ValueCallback<Uri[]> fileCb;
    private static final ExecutorService NET = Executors.newFixedThreadPool(3);

    /** The only servers the app may talk to: Friends (group database, sign-in, notification Worker) and Open Food Facts for food lookups. */
    static boolean allowedHost(String host) {
        if (host == null) return false;
        return host.equals("firestore.googleapis.com")
                || host.equals("identitytoolkit.googleapis.com")
                || host.equals("securetoken.googleapis.com")
                || host.equals("gym-tracker-push.jack-jordan.workers.dev")
                || host.equals("world.openfoodfacts.org");
    }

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
                String accept = params != null && params.getAcceptTypes() != null ? String.join(",", params.getAcceptTypes()) : "";
                boolean photo = accept.contains("image/");
                boolean table = accept.contains("csv") || accept.contains("sheet");
                i.setType(photo ? "image/*" : "*/*");
                if (table) // Backups are shown without a filter: file apps label them in different ways.
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream"});
                try {
                    startActivityForResult(Intent.createChooser(i, photo ? "Choose a photo" : table ? "Choose your export file" : "Choose your backup"), FILE_CODE);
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
        String route = getIntent() != null ? getIntent().getStringExtra("route") : null;
        web.loadUrl("friends".equals(route) ? HOME + "#friends" : HOME);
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

        /** Friends tab network requests, limited to the servers in allowedHost(). Answers via window.__jjNet. */
        @JavascriptInterface
        public void http(final String id, final String method, final String url, final String headersJson, final String body) {
            NET.execute(new Runnable() {
                @Override
                public void run() {
                    int status = 0;
                    String text = "";
                    HttpURLConnection c = null;
                    try {
                        URL u = new URL(url);
                        String m = method == null ? "GET" : method.toUpperCase();
                        if (!"https".equals(u.getProtocol()) || !allowedHost(u.getHost())) throw new Exception("blocked");
                        if (!m.equals("GET") && !m.equals("POST") && !m.equals("DELETE")) throw new Exception("method");
                        c = (HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(15000);
                        c.setReadTimeout(45000); // Open Food Facts' name search can be slow
                        c.setRequestMethod(m);
                        JSONObject h = new JSONObject(headersJson == null || headersJson.isEmpty() ? "{}" : headersJson);
                        Iterator<String> it = h.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            c.setRequestProperty(k, h.getString(k));
                        }
                        if (body != null && !body.isEmpty()) {
                            byte[] b = body.getBytes(StandardCharsets.UTF_8);
                            c.setDoOutput(true);
                            c.setFixedLengthStreamingMode(b.length);
                            try (OutputStream os = c.getOutputStream()) {
                                os.write(b);
                            }
                        }
                        status = c.getResponseCode();
                        InputStream is = status >= 400 ? c.getErrorStream() : c.getInputStream();
                        if (is != null) {
                            ByteArrayOutputStream out = new ByteArrayOutputStream();
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                            is.close();
                            text = out.toString("UTF-8");
                        }
                    } catch (Exception e) {
                        status = 0;
                        text = "";
                    } finally {
                        if (c != null) c.disconnect();
                    }
                    final String js = "window.__jjNet&&window.__jjNet(" + JSONObject.quote(id) + "," + status + "," + JSONObject.quote(text) + ")";
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (web != null) web.evaluateJavascript(js, null);
                        }
                    });
                }
            });
        }

        /** The phone's notification address for Friends. Returns the saved one now and sends a fresh one via window.__jjPushTok. */
        @JavascriptInterface
        public String pushToken() {
            final android.content.SharedPreferences p = getSharedPreferences("gt", MODE_PRIVATE);
            try {
                FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
                    if (!task.isSuccessful() || task.getResult() == null) return;
                    final String tok = task.getResult();
                    p.edit().putString("fcm", tok).apply();
                    runOnUiThread(() -> {
                        if (web != null) web.evaluateJavascript("window.__jjPushTok&&window.__jjPushTok(" + JSONObject.quote(tok) + ")", null);
                    });
                });
            } catch (Exception ignored) {
            }
            return p.getString("fcm", "");
        }

        /** Keeps a readable copy (without Friends) that Android's own Google backup can include. Written to a new file first, so it's never half-saved. */
        @JavascriptInterface
        public synchronized boolean keepCopy(final String text) {
            File tmp = new File(getFilesDir(), "gt-backup.tmp");
            try {
                try (FileOutputStream os = new FileOutputStream(tmp)) {
                    os.write(text.getBytes(StandardCharsets.UTF_8));
                    os.getFD().sync();
                }
                return tmp.renameTo(new File(getFilesDir(), "gt-backup.json"));
            } catch (Exception e) {
                tmp.delete();
                return false;
            }
        }

        /** The copy above, which Android may have brought over from an old phone. Empty if there isn't one. */
        @JavascriptInterface
        public synchronized String readCopy() {
            File f = new File(getFilesDir(), "gt-backup.json");
            if (!f.exists()) return "";
            try (InputStream is = new FileInputStream(f)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString("UTF-8");
            } catch (Exception e) {
                return "";
            }
        }

        /** Saves a backup file wherever you choose, such as Google Drive or Downloads. Answers via window.__jjSaved. */
        @JavascriptInterface
        public void saveFile(final String name, final String text) {
            runOnUiThread(() -> {
                saveText = text;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/json");
                i.putExtra(Intent.EXTRA_TITLE, name);
                try {
                    startActivityForResult(i, SAVE_CODE);
                } catch (Exception e) {
                    saveText = null;
                    saved("err");
                }
            });
        }

        /** Scans a food barcode with Google's scanner (no camera permission; images stay on the phone). Answers via window.__jjScan. */
        @JavascriptInterface
        public void scanBarcode() {
            runOnUiThread(() -> {
                try {
                    GmsBarcodeScannerOptions opts = new GmsBarcodeScannerOptions.Builder()
                            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E)
                            .enableAutoZoom()
                            .build();
                    GmsBarcodeScanner scanner = GmsBarcodeScanning.getClient(MainActivity.this, opts);
                    scanner.startScan()
                            .addOnSuccessListener(b -> scanResult(b.getRawValue() == null ? "" : b.getRawValue()))
                            .addOnCanceledListener(() -> scanResult(""))
                            .addOnFailureListener(e -> scanResult("!"));
                } catch (Exception e) {
                    scanResult("!");
                }
            });
        }

        /** Asks for notification permission (Android 13+) when Friends notifications are turned on. */
        @JavascriptInterface
        public void notifAsk() {
            askedNotifications = false;
            askForNotifications();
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

    private void saved(String r) {
        if (web != null) web.evaluateJavascript("window.__jjSaved&&window.__jjSaved(" + JSONObject.quote(r) + ")", null);
    }

    /** Writes the backup off the main thread, then tells the page whether it worked. */
    private void writeBackup(final Uri to, final String text) {
        NET.execute(() -> {
            boolean ok = false;
            for (String mode : new String[]{"wt", "w"}) { // some file apps don't support "wt"
                try (OutputStream os = getContentResolver().openOutputStream(to, mode)) {
                    if (os != null) {
                        os.write(text.getBytes(StandardCharsets.UTF_8));
                        os.flush();
                        ok = true;
                    }
                } catch (Exception ignored) {
                }
                if (ok) break;
            }
            final String r = ok ? "ok" : "err";
            runOnUiThread(() -> saved(r));
        });
    }

    private void scanResult(String v) {
        if (web != null) web.evaluateJavascript("window.__jjScan&&window.__jjScan(" + JSONObject.quote(v) + ")", null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Tapped a Friends notification while the app was open: go to the Friends tab.
        if (web != null && intent != null && "friends".equals(intent.getStringExtra("route"))) {
            web.evaluateJavascript("location.hash='friends'", null);
        }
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
        // Back first closes a pop-up or steps back inside Friends, then moves between tabs; from the first screen it leaves the app.
        web.evaluateJavascript("!!(window.__jjBack&&window.__jjBack())", handled -> {
            if ("true".equals(handled)) return;
            if (web.canGoBack()) {
                web.goBack();
            } else {
                MainActivity.super.onBackPressed();
            }
        });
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
        if (requestCode == SAVE_CODE) {
            Uri to = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            String text = saveText;
            saveText = null;
            if (to != null) {
                if (text != null) writeBackup(to, text);
                else saved("err");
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
