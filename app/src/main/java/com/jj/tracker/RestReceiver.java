package com.jj.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles the rest alarm and the +30s / Skip buttons on the notification. */
public class RestReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        if (RestTimer.ACTION_DONE.equals(a)) RestTimer.finished(c);
        else if (RestTimer.ACTION_PLUS.equals(a)) RestTimer.plus30(c);
        else if (RestTimer.ACTION_SKIP.equals(a)) RestTimer.stop(c);
        else if (RestTimer.ACTION_DISMISS.equals(a)) RestTimer.dismiss(c);
    }
}
