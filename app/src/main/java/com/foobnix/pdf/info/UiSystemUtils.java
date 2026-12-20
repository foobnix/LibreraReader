package com.foobnix.pdf.info;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.text.format.DateFormat;

import java.sql.Date;

public class UiSystemUtils {

    private static java.text.DateFormat timeFormat;
    private static String timeFormatKey;

    /**
     * The clock on the reader's bars, asked for again and again. The system's time format is made
     * once per locale and 12/24-hour setting: making it builds ICU's date patterns, which took long
     * enough on the main thread to freeze the reader (ANR in DocumentWrapperUI's clock).
     */
    public static synchronized String getSystemTime(Activity a) {
        boolean is24 = DateFormat.is24HourFormat(a);
        final String key = java.util.Locale.getDefault() + "|" + is24;
        if (timeFormat == null || !key.equals(timeFormatKey)) {
            timeFormat = android.text.format.DateFormat.getTimeFormat(a);
            timeFormatKey = key;
        }
        String dateTime = timeFormat.format(new Date(System.currentTimeMillis()));

        if (is24) {
            dateTime = dateTime.replace("AM", "").replace("PM", "");
        }
        return dateTime.trim();
    }

    public static int getPowerLevel(Activity a) {
        try {
            final Intent batteryIntent = a.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            final int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            final int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);

            return level * 100 / scale;
        } catch (final Exception e) {
            return -1;
        }
    }
}
