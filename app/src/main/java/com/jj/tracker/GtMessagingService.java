package com.jj.tracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

/**
 * Shows Friends notifications. They only ever say who did what ("New message from Jake");
 * the message itself is end-to-end encrypted and only readable inside the app.
 */
public class GtMessagingService extends FirebaseMessagingService {
    static final String CHANNEL = "friends";

    @Override
    public void onNewToken(String token) {
        getSharedPreferences("gt", MODE_PRIVATE).edit().putString("fcm", token).apply();
    }

    @Override
    public void onMessageReceived(RemoteMessage msg) {
        Map<String, String> d = msg.getData();
        String title = d.get("title"), body = d.get("body");
        if (title == null || body == null) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Friends", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Messages, PBs and join requests from your group");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class)
                .putExtra("route", "friends")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 5, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_friends)
                .setColor(0xFF2F6BFF)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        String tag = d.get("tag");
        nm.notify(tag == null ? "gt" : tag, (int) (System.currentTimeMillis() % 100000), n);
    }
}
