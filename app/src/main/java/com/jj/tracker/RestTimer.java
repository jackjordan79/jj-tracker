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

import org.json.JSONObject;

/**
 * Rest timer that keeps running outside the app: a live countdown in the notification
 * bar and on the lock screen, and an exact alarm that buzzes when the rest is over.
 */
public final class RestTimer {
    static final String ACTION_DONE = "com.jj.tracker.REST_DONE";
    static final String ACTION_PLUS = "com.jj.tracker.REST_PLUS";
    static final String ACTION_SKIP = "com.jj.tracker.REST_SKIP";
    private static final String CH_LIVE = "rest_live";
    private static final String CH_DONE = "rest_done";
    private static final int NOTIF_ID = 7001;
    private static final int ACCENT = 0xFFFF7A3D;

    private RestTimer() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("rest_timer", Context.MODE_PRIVATE);
    }

    private static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH_LIVE) == null) {
            NotificationChannel live = new NotificationChannel(CH_LIVE, "Rest timer countdown", NotificationManager.IMPORTANCE_LOW);
            live.setDescription("Shows the rest countdown in the notification bar and on the lock screen.");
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

    private static PendingIntent broadcast(Context c, String action, int code) {
        Intent i = new Intent(c, RestReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Starts (or moves) the countdown so it ends at endMs. */
    static void start(Context c, long endMs, int totalSec, String name) {
        prefs(c).edit().putLong("end", endMs).putInt("total", totalSec).putString("name", name).apply();
        schedule(c, endMs);
        showCountdown(c, endMs, name);
    }

    static void stop(Context c) {
        prefs(c).edit().clear().apply();
        c.getSystemService(AlarmManager.class).cancel(broadcast(c, ACTION_DONE, 10));
        c.getSystemService(NotificationManager.class).cancel(NOTIF_ID);
    }

    static void plus30(Context c) {
        SharedPreferences p = prefs(c);
        long end = p.getLong("end", 0);
        if (end == 0) return;
        start(c, Math.max(end, System.currentTimeMillis()) + 30000, p.getInt("total", 0) + 30, p.getString("name", "Exercise"));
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

    private static void showCountdown(Context c, long endMs, String name) {
        if (!canNotify(c)) return;
        channels(c);
        Icon icon = Icon.createWithResource(c, R.drawable.ic_stat_rest);
        Notification n = new Notification.Builder(c, CH_LIVE)
                .setSmallIcon(R.drawable.ic_stat_rest)
                .setColor(ACCENT)
                .setContentTitle("Rest · " + name)
                .setContentText("Next set when the timer reaches zero")
                .setWhen(endMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openApp(c))
                .addAction(new Notification.Action.Builder(icon, "+30s", broadcast(c, ACTION_PLUS, 11)).build())
                .addAction(new Notification.Action.Builder(icon, "Skip", broadcast(c, ACTION_SKIP, 12)).build())
                .build();
        c.getSystemService(NotificationManager.class).notify(NOTIF_ID, n);
    }

    /** Called by the alarm when the rest is over. */
    static void finished(Context c) {
        String name = prefs(c).getString("name", "your next exercise");
        prefs(c).edit().clear().apply();
        if (!canNotify(c)) return;
        channels(c);
        Notification n = new Notification.Builder(c, CH_DONE)
                .setSmallIcon(R.drawable.ic_stat_rest)
                .setColor(ACCENT)
                .setContentTitle("Rest done — start your next set")
                .setContentText(name)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setTimeoutAfter(120000)
                .setContentIntent(openApp(c))
                .build();
        c.getSystemService(NotificationManager.class).notify(NOTIF_ID, n);
    }
}
