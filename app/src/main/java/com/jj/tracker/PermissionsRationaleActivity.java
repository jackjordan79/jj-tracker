package com.jj.tracker;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shown by Health Connect when you tap "privacy policy" on the permission screen. */
public class PermissionsRationaleActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int pad = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24, getResources().getDisplayMetrics());
        TextView t = new TextView(this);
        t.setPadding(pad, pad, pad, pad);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setLineSpacing(0, 1.3f);
        t.setTextColor(night ? Color.parseColor("#F2F2F7") : Color.parseColor("#111111"));
        t.setText("How Gym Tracker uses your health data\n\n"
                + "Gym Tracker reads heart rate, resting heart rate, heart rate variability, sleep, exercise sessions "
                + "and active calories from Health Connect.\n\n"
                + "• Heart rate and calories are matched to the time you log a workout, so you can see them in History.\n"
                + "• Sleep, resting heart rate and heart rate variability are used to suggest when a lighter session or a rest day may help.\n"
                + "• Exercise sessions from your watch, such as runs, are taken into account when suggesting rest days.\n\n"
                + "The app only reads this data; it never writes to Health Connect. It has no internet access, so nothing "
                + "is sent anywhere — everything stays on this phone. You can remove access at any time in Health Connect settings.");
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(night ? Color.parseColor("#000000") : Color.parseColor("#F2F2F7"));
        sv.addView(t);
        setContentView(sv);
    }
}
