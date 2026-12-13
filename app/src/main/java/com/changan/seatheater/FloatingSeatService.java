package com.changan.seatheater;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

public class FloatingSeatService extends Service {
    public static final String EXTRA_FROM_BOOT = "from_boot";
    public static final String PREF_FLOATING_ENABLED = "floating_enabled";

    private static volatile boolean overlayShowing = false;

    public static boolean isOverlayShowing() {
        return overlayShowing;
    }

    private WindowManager windowManager;
    private View floatingView;
    private ImageView ivFloatingIcon;
    private TextView tvFloatingLevel;

    private ChanganClimateController climateController;
    private ClimateState currentState = new ClimateState();
    private boolean handledPassengerAutoOff = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable autoOffRunnable;

    private final ChanganClimateController.Listener climateListener = state -> {
        currentState = state;
        if (!handledPassengerAutoOff && state.passengerAutoHeatTriggered) {
            handledPassengerAutoOff = true;
            scheduleAutoOff();
        }
        updateFloatingBadge();
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotification();
        try {
            climateController = ChanganClimateController.getInstance(this);
            climateController.retain(climateListener);
        } catch (Throwable ignored) {
        }
        ensureOverlayState();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean fromBoot = intent != null && intent.getBooleanExtra(EXTRA_FROM_BOOT, false);
        ensureOverlayState();
        if (fromBoot) {
            scheduleBootAutoStart();
        }
        updateFloatingBadge();
        return START_STICKY;
    }

    private void ensureOverlayState() {
        SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        boolean enabled = prefs.getBoolean(PREF_FLOATING_ENABLED, true);
        boolean canDraw = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);

        if (enabled && canDraw) {
            if (floatingView == null) {
                setupFloatingButton();
            }
        } else {
            detachFloatingButton();
        }
    }

    private void detachFloatingButton() {
        if (floatingView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Exception ignored) {
            }
        }
        floatingView = null;
        ivFloatingIcon = null;
        tvFloatingLevel = null;
        overlayShowing = false;
    }

    private void scheduleBootAutoStart() {
        SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        if (!prefs.getBoolean("auto_start", false)) {
            if (!overlayShowing && !prefs.getBoolean(PREF_FLOATING_ENABLED, true)) {
                stopSelf();
            }
            return;
        }
        attemptBootAutoStart(0, 12000L);
    }

    private void attemptBootAutoStart(int attempt, long delayMs) {
        handler.postDelayed(() -> {
            SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
            if (!prefs.getBoolean("auto_start", false)) return;

            Float outside = currentState.getEffectiveOutsideTemp();
            boolean waitingCar = currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTING
                    || currentState.connectionStatus == ClimateState.ConnectionStatus.DISCONNECTED;
            boolean waitingTemp = currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED
                    && outside == null;

            if ((waitingCar || waitingTemp) && attempt < 5) {
                attemptBootAutoStart(attempt + 1, 3000L);
                return;
            }

            int threshold = prefs.getInt("temp_threshold", 5);
            if (outside != null && outside > threshold) {
                return;
            }
            int targetLevel = Math.max(1, Math.min(3, prefs.getInt("auto_start_level", 3)));
            if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED && climateController != null) {
                climateController.setSeatHeat(ChanganVehicleProperties.AREA_DRIVER, targetLevel);
                prefs.edit().putInt("driver_level", targetLevel).apply();
                scheduleAutoOff();
            } else {
                SeatAccessibilityService svc = SeatAccessibilityService.getInstance();
                if (svc != null) {
                    int cur = prefs.getInt("driver_level", 0);
                    int taps = MainActivity.computeTaps(cur, targetLevel, true);
                    if (taps > 0) {
                        prefs.edit().putInt("driver_level", targetLevel).apply();
                        svc.triggerSeatHeat(SeatAccessibilityService.ZONE_DRIVER, taps, 0, true);
                        scheduleAutoOff();
                    }
                }
            }
            updateFloatingBadge();
        }, delayMs);
    }

    private void scheduleAutoOff() {
        if (autoOffRunnable != null) handler.removeCallbacks(autoOffRunnable);
        SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        int mins = prefs.getInt("timer_minutes", 15);
        if (mins <= 0) return;

        autoOffRunnable = () -> {
            if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED && climateController != null) {
                climateController.turnOffAllSeats();
                prefs.edit()
                        .putInt("driver_level", 0)
                        .putInt("passenger_level", 0)
                        .putInt("rear_left_level", 0)
                        .putInt("rear_right_level", 0)
                        .apply();
            } else {
                SeatAccessibilityService svc = SeatAccessibilityService.getInstance();
                if (svc != null) {
                    int curD = prefs.getInt("driver_level", 0);
                    int curP = prefs.getInt("passenger_level", 0);
                    int tapsD = MainActivity.computeTaps(curD, 0, true);
                    int tapsP = MainActivity.computeTaps(curP, 0, true);
                    prefs.edit()
                            .putInt("driver_level", 0)
                            .putInt("passenger_level", 0)
                            .putInt("rear_left_level", 0)
                            .putInt("rear_right_level", 0)
                            .apply();
                    if (tapsD > 0 || tapsP > 0) {
                        svc.triggerSeatHeat(SeatAccessibilityService.ZONE_BOTH, tapsD, tapsP, true);
                    }
                }
            }
            updateFloatingBadge();
        };
        handler.postDelayed(autoOffRunnable, mins * 60 * 1000L);
    }

    private boolean isAnySeatHeatActive(SharedPreferences prefs) {
        if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED) {
            return currentState.hasAnySeatHeatOn();
        }
        return prefs.getInt("driver_level", 0) > 0
                || prefs.getInt("passenger_level", 0) > 0
                || prefs.getInt("rear_left_level", 0) > 0
                || prefs.getInt("rear_right_level", 0) > 0;
    }

    private void handleFloatingTap() {
        SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        boolean anyOn = isAnySeatHeatActive(prefs);

        if (anyOn) {
            if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED && climateController != null) {
                climateController.turnOffAllSeats();
                prefs.edit()
                        .putInt("driver_level", 0)
                        .putInt("passenger_level", 0)
                        .putInt("rear_left_level", 0)
                        .putInt("rear_right_level", 0)
                        .apply();
            } else {
                SeatAccessibilityService svc = SeatAccessibilityService.getInstance();
                if (svc != null) {
                    int curD = prefs.getInt("driver_level", 0);
                    int curP = prefs.getInt("passenger_level", 0);
                    int tapsD = MainActivity.computeTaps(curD, 0, true);
                    int tapsP = MainActivity.computeTaps(curP, 0, true);
                    prefs.edit()
                            .putInt("driver_level", 0)
                            .putInt("passenger_level", 0)
                            .putInt("rear_left_level", 0)
                            .putInt("rear_right_level", 0)
                            .apply();
                    if (tapsD > 0 || tapsP > 0) {
                        svc.triggerSeatHeat(SeatAccessibilityService.ZONE_BOTH, tapsD, tapsP, true);
                    }
                } else {
                    openMainScreen();
                    Toast.makeText(this, "Нет прав CarService — откройте штатный климат", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            if (autoOffRunnable != null) handler.removeCallbacks(autoOffRunnable);
            updateFloatingBadge();
            Toast.makeText(this, "Подогрев всех сидений: ВЫКЛ", Toast.LENGTH_SHORT).show();
            return;
        }

        if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED && climateController != null) {
            climateController.setSeatHeat(ChanganVehicleProperties.AREA_DRIVER, 3);
            prefs.edit().putInt("driver_level", 3).apply();
        } else {
            SeatAccessibilityService svc = SeatAccessibilityService.getInstance();
            if (svc != null) {
                int curD = prefs.getInt("driver_level", 0);
                int taps = MainActivity.computeTaps(curD, 3, true);
                prefs.edit().putInt("driver_level", 3).apply();
                if (taps > 0) {
                    svc.triggerSeatHeat(SeatAccessibilityService.ZONE_DRIVER, taps, 0, true);
                }
            } else {
                openMainScreen();
                Toast.makeText(this, "Нет прав CarService — откройте штатный климат", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        updateFloatingBadge();
        scheduleAutoOff();
        Toast.makeText(this, "Подогрев сиденья: ВКЛ", Toast.LENGTH_SHORT).show();
    }

    private void updateFloatingBadge() {
        if (ivFloatingIcon == null || tvFloatingLevel == null) return;
        SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        boolean isOn = isAnySeatHeatActive(prefs);
        ivFloatingIcon.setColorFilter(Color.parseColor(isOn ? "#FF3D28" : "#8C93A2"));
        if (isOn) {
            tvFloatingLevel.setText("ON");
            tvFloatingLevel.setVisibility(View.VISIBLE);
        } else {
            tvFloatingLevel.setVisibility(View.GONE);
        }
    }

    private void openMainScreen() {
        Intent intent = new Intent(FloatingSeatService.this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private void setupFloatingButton() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) {
            overlayShowing = false;
            return;
        }

        floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_button, null);
        ivFloatingIcon = floatingView.findViewById(R.id.ivFloatingIcon);
        tvFloatingLevel = floatingView.findViewById(R.id.tvFloatingLevel);
        updateFloatingBadge();

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);

        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 40;
        params.y = 200;

        floatingView.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private long touchStartTime;
            private boolean moved;
            private final Runnable longPressRunnable = () -> {
                if (!moved) {
                    openMainScreen();
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        touchStartTime = System.currentTimeMillis();
                        moved = false;
                        handler.postDelayed(longPressRunnable, 550L);
                        return true;
                    case MotionEvent.ACTION_UP:
                        handler.removeCallbacks(longPressRunnable);
                        long dt = System.currentTimeMillis() - touchStartTime;
                        if (!moved && dt < 260) {
                            v.performClick();
                            handleFloatingTap();
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - initialTouchX);
                        int dy = (int) (event.getRawY() - initialTouchY);
                        if (Math.abs(dx) > 12 || Math.abs(dy) > 12) {
                            moved = true;
                            handler.removeCallbacks(longPressRunnable);
                            params.x = initialX + dx;
                            params.y = initialY + dy;
                            try {
                                windowManager.updateViewLayout(floatingView, params);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        handler.removeCallbacks(longPressRunnable);
                        return true;
                }
                return false;
            }
        });

        try {
            windowManager.addView(floatingView, params);
            overlayShowing = true;
        } catch (Exception ignored) {
            overlayShowing = false;
            floatingView = null;
            ivFloatingIcon = null;
            tvFloatingLevel = null;
        }
    }

    private void startForegroundNotification() {
        String channelId = "seat_heater_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId,
                    "UNI-S Климат",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
        Notification notification = new Notification.Builder(this, channelId)
                .setContentTitle("UNI-S Климат активен")
                .setContentText("Тап: подогрев · Удержание: панель климата")
                .setSmallIcon(R.drawable.ic_seat)
                .build();
        startForeground(101, notification);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (climateController != null) {
            climateController.release(climateListener);
        }
        detachFloatingButton();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
