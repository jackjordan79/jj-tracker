package com.jj.tracker;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONObject;

/**
 * Rest timer that keeps running outside the app.
 * Two looks: "big" (Clock-style: logo, large countdown, pill buttons) or "live"
 * (Android 16+ Live Update: countdown chip in the status bar, top of the lock screen).
 * An exact alarm buzzes when the rest is over.
 */
public final class RestTimer {
    static final String ACTION_DONE = "com.jj.tracker.REST_DONE";
    static final String ACTION_PLUS = "com.jj.tracker.REST_PLUS";
    static final String ACTION_SKIP = "com.jj.tracker.REST_SKIP";
    static final String ACTION_DISMISS = "com.jj.tracker.REST_DISMISS";
    private static final String CH_LIVE = "rest_countdown"; // default importance so the icon shows in the status bar
    private static final String OLD_CH_LIVE = "rest_live";
    private static final String CH_DONE = "rest_done";
    private static final int NOTIF_ID = 7001;
    private static final int ACCENT = 0xFFFF7A3D;

    private RestTimer() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("rest_timer", Context.MODE_PRIVATE);
    }

    private static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(OLD_CH_LIVE) != null) nm.deleteNotificationChannel(OLD_CH_LIVE);
        if (nm.getNotificationChannel(CH_LIVE) == null) {
            // Default importance (not low) so Android shows the icon in the status bar; silent and no buzz.
            NotificationChannel live = new NotificationChannel(CH_LIVE, "Rest timer countdown", NotificationManager.IMPORTANCE_DEFAULT);
            live.setDescription("Shows the rest countdown in the notification bar and on the lock screen.");
            live.setSound(null, null);
            live.enableVibration(false);
            live.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            live.setShowBadge(false);
            nm.createNotificationChannel(live);
        }
        if (nm.getNotificationChannel(CH_DONE) == null) {
            NotificationChannel done = new NotificationChannel(CH_DONE, "Rest finished", NotificationManager.IMPORTANCE_HIGH);
            done.setDescription("Buzzes when it is time for your next set.");
            done.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            done.enableVibration(true);
            done.setVibrationPattern(new long[]{0, 350, 150, 350, 150, 350});
            done.setShowBadge(false);
            nm.createNotificationChannel(done);
        }
    }

    static boolean canNotify(Context c) {
        return c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    /** Live Updates exist from Android 16 (API 36). */
    private static boolean liveSupported() {
        return Build.VERSION.SDK_INT >= 36;
    }

    private static PendingIntent broadcast(Context c, String action, int code) {
        Intent i = new Intent(c, RestReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Starts (or moves) the countdown so it ends at endMs. style is "big" or "live". */
    static void start(Context c, long endMs, int totalSec, String name, String style) {
        prefs(c).edit().putLong("end", endMs).putInt("total", totalSec).putString("name", name)
                .putString("style", style == null ? "big" : style).apply();
        schedule(c, endMs);
        showCountdown(c, endMs, name, style);
    }

    static void stop(Context c) {
        prefs(c).edit().remove("end").remove("total").remove("name").apply();
        c.getSystemService(AlarmManager.class).cancel(broadcast(c, ACTION_DONE, 10));
        c.getSystemService(NotificationManager.class).cancel(NOTIF_ID);
    }

    static void plus30(Context c) {
        SharedPreferences p = prefs(c);
        long end = p.getLong("end", 0);
        String name = p.getString("name", null);
        if (name == null) name = p.getString("lastName", "Exercise");
        start(c, Math.max(end, System.currentTimeMillis()) + 30000, Math.max(30, p.getInt("total", 0) + 30), name, p.getString("style", "big"));
    }

    /** JSON {end,total,name} while a rest is running, otherwise an empty string. */
    static String state(Context c) {
        SharedPreferences p = prefs(c);
        long end = p.getLong("end", 0);
        if (end <= System.currentTimeMillis()) return "";
        try {
            return new JSONObject().put("end", end).put("total", p.getInt("total", 0)).put("name", p.getString("name", "Exercise")).toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static void schedule(Context c, long endMs) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = broadcast(c, ACTION_DONE, 10);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMs, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMs, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMs, pi);
        }
    }

    /** Clock-style layout: logo, title, subtitle, big countdown (or "Go"), two pill buttons. */
    private static RemoteViews views(Context c, int layout, String title, String sub, long endMs, boolean done) {
        RemoteViews v = new RemoteViews(c.getPackageName(), layout);
        boolean buttons = layout == R.layout.notif_rest;
        v.setTextViewText(R.id.title, title);
        v.setTextViewText(R.id.sub, sub);
        if (done) {
            v.setViewVisibility(R.id.chrono, View.GONE);
            v.setViewVisibility(R.id.go, View.VISIBLE);
            if (buttons) {
                v.setTextViewText(R.id.btn_left, "+30s rest");
                v.setTextViewText(R.id.btn_right, "Done");
                v.setOnClickPendingIntent(R.id.btn_left, broadcast(c, ACTION_PLUS, 11));
                v.setOnClickPendingIntent(R.id.btn_right, broadcast(c, ACTION_DISMISS, 13));
            }
        } else {
            long base = SystemClock.elapsedRealtime() + Math.max(0, endMs - System.currentTimeMillis());
            v.setChronometer(R.id.chrono, base, null, true);
            v.setChronometerCountDown(R.id.chrono, true);
            v.setViewVisibility(R.id.chrono, View.VISIBLE);
            v.setViewVisibility(R.id.go, View.GONE);
            if (buttons) {
                v.setOnClickPendingIntent(R.id.btn_left, broadcast(c, ACTION_PLUS, 11));
                v.setOnClickPendingIntent(R.id.btn_right, broadcast(c, ACTION_SKIP, 12));
            }
        }
        return v;
    }

    private static void showCountdown(Context c, long endMs, String name, String style) {
        if (!canNotify(c)) return;
        channels(c);
        Notification.Builder b = new Notification.Builder(c, CH_LIVE)
                .setSmallIcon(R.drawable.ic_stat_rest)
                .setColor(ACCENT)
                .setContentTitle("Rest · " + name)
                .setContentText("Next set when the timer reaches zero")
                .setWhen(endMs)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STOPWATCH)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openApp(c));
        if ("live".equals(style) && liveSupported()) {
            // Android 16 Live Update: countdown chip in the status bar, promoted on the lock screen.
            Icon icon = Icon.createWithResource(c, R.drawable.ic_stat_rest);
            b.setShowWhen(true)
                    .setLargeIcon(Icon.createWithResource(c, R.mipmap.ic_launcher_round))
                    .addAction(new Notification.Action.Builder(icon, "+30s", broadcast(c, ACTION_PLUS, 11)).build())
                    .addAction(new Notification.Action.Builder(icon, "Skip", broadcast(c, ACTION_SKIP, 12)).build());
            android.os.Bundle extras = new android.os.Bundle();
            extras.putBoolean("android.requestPromotedOngoing", true); // Notification.EXTRA_REQUEST_PROMOTED_ONGOING (Android 16)
            b.addExtras(extras);
        } else {
            b.setShowWhen(false)
                    .setStyle(new Notification.DecoratedCustomViewStyle())
                    .setCustomContentView(views(c, R.layout.notif_rest_small, "Rest", name, endMs, false))
                    .setCustomBigContentView(views(c, R.layout.notif_rest, "Rest", name, endMs, false))
                    .setCustomHeadsUpContentView(views(c, R.layout.notif_rest_small, "Rest", name, endMs, false));
        }
        c.getSystemService(NotificationManager.class).notify(NOTIF_ID, b.build());
    }

    /** Called by the alarm when the rest is over. */
    static void finished(Context c) {
        SharedPreferences p = prefs(c);
        String name = p.getString("name", "your next exercise");
        String style = p.getString("style", "big");
        p.edit().remove("end").remove("total").remove("name").putString("lastName", name).apply();
        if (!canNotify(c)) return;
        channels(c);
        Notification.Builder b = new Notification.Builder(c, CH_DONE)
                .setSmallIcon(R.drawable.ic_stat_rest)
                .setColor(ACCENT)
                .setContentTitle("Rest done — start your next set")
                .setContentText(name)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setTimeoutAfter(120000)
                .setContentIntent(openApp(c));
        if ("live".equals(style) && liveSupported()) {
            b.setLargeIcon(Icon.createWithResource(c, R.mipmap.ic_launcher_round));
        } else {
            String sub = "Start your next set · " + name;
            b.setStyle(new Notification.DecoratedCustomViewStyle())
                    .setCustomContentView(views(c, R.layout.notif_rest_small, "Rest done", sub, 0, true))
                    .setCustomBigContentView(views(c, R.layout.notif_rest, "Rest done", sub, 0, true))
                    .setCustomHeadsUpContentView(views(c, R.layout.notif_rest_small, "Rest done", sub, 0, true));
        }
        c.getSystemService(NotificationManager.class).notify(NOTIF_ID, b.build());
    }

    static void dismiss(Context c) {
        c.getSystemService(NotificationManager.class).cancel(NOTIF_ID);
    }
}
