package com.changan.seatheater;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    private static final String ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON";
    private static final String ACTION_HTC_QUICKBOOT = "com.htc.intent.action.QUICKBOOT_POWERON";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !ACTION_QUICKBOOT_POWERON.equals(action)
                && !ACTION_HTC_QUICKBOOT.equals(action)) {
            return;
        }

        SharedPreferences prefs = context.getSharedPreferences("seat_prefs", Context.MODE_PRIVATE);
        boolean floatingEnabled = prefs.getBoolean("floating_enabled", true);
        boolean autoStart = prefs.getBoolean("auto_start", false);
        if (!floatingEnabled && !autoStart) {
            return;
        }

        Intent serviceIntent = new Intent(context, FloatingSeatService.class);
        serviceIntent.putExtra(FloatingSeatService.EXTRA_FROM_BOOT, true);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent);
            } else {
                context.startService(serviceIntent);
            }
        } catch (Throwable ignored) {
        }
    }
}
