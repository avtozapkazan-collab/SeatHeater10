package com.changan.seatheater;

import android.app.Application;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.PrintWriter;
import java.io.StringWriter;

public class SeatHeaterApp extends Application {
    private static final String TAG = "SeatHeaterApp";
    public static final String PREF_NAME = "seat_prefs";
    public static final String KEY_LAST_CRASH = "last_crash_trace";

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler defaultHandler =
                Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            saveCrashTrace(this, thread.getName(), throwable);
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable);
            }
        });
    }

    public static void saveCrashTrace(Application app, String threadName, Throwable t) {
        try {
            StringWriter sw = new StringWriter();
            sw.append("Thread: ").append(threadName).append('\n');
            t.printStackTrace(new PrintWriter(sw));
            String trace = sw.toString();
            Log.e(TAG, trace);
            SharedPreferences prefs = app.getSharedPreferences(PREF_NAME, MODE_PRIVATE);
            prefs.edit().putString(KEY_LAST_CRASH, trace).commit();
        } catch (Throwable ignored) {
        }
    }
}
