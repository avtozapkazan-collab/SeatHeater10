package com.changan.seatheater;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends AppCompatActivity {
    private TextView tvStatus, tvSensorsTemp, tvAirQuality, tvLastEvent, tvFallbackReason;
    private TextView tvBoardVoltage, tvBoardVoltageRaw, tvPassengerOccupancy;
    private TextView tvTempSet, tvFanSpeed, tvWheelHeat;
    private TextView tvDriverLevel, tvPassengerLevel, tvDriverVentLevel, tvPassengerVentLevel;
    private TextView tvRearLeftLevel, tvRearRightLevel;
    private TextView tvTempThreshold, tvAutoLevel, tvTimer, tvFloatingStatus;

    private LinearLayout bannerFallback, rowFloatingToggle;
    private Button btnEnableAccessibility, btnClimateMap, btnBackgroundSettings;
    private ImageView ivDriverHeatWaves, ivPassengerHeatWaves;
    private View vDriverBar1, vDriverBar2, vDriverBar3;
    private View vPassengerBar1, vPassengerBar2, vPassengerBar3;

    private SeekBar sbFanSpeed, sbDriver, sbPassenger, sbDriverVent, sbPassengerVent;
    private SeekBar sbTempThreshold, sbAutoLevel, sbTimer;
    private Switch swAutoStart, swFloating;

    private Button btnPower, btnAc, btnMaxAc, btnAuto, btnRecirc, btnAutoRecirc;
    private Button btnDirFace, btnDirFaceFloor, btnDirFloor, btnDirDefrostFloor;
    private Button btnFrontDefrost, btnRearDefrost, btnMaxDefrost, btnFrontWindshieldHeat, btnIonizer, btnAutoDefog;
    private Button btnRearLeft0, btnRearLeft1, btnRearLeft2;
    private Button btnRearRight0, btnRearRight1, btnRearRight2;
    private Button btnCheckUpdate, btnChangelog, btnCleanLauncher;

    private ChanganClimateController climateController;
    private ClimateState currentState = new ClimateState();
    private SharedPreferences prefs;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private Runnable turnOffRunnable;
    private final Runnable liveSyncRunnable = new Runnable() {
        @Override
        public void run() {
            if (!startupFailed && climateController != null && !isCarServiceBlocked()) {
                climateController.refreshLiveClimateState();
            }
            timerHandler.postDelayed(this, 1200L);
        }
    };
    private final int[] timerOptions = {0, 5, 10, 15, 20, 30, 45};
    private boolean isSyncingUi = false;
    private boolean isSyncingFloatingSwitch = false;
    private boolean handledPassengerAutoOff = false;
    private boolean startupFailed = false;

    private final ChanganClimateController.Listener climateListener = this::renderClimateState;

    public static int computeTaps(int current, int target, boolean reverseCycle) {
        if (current == target) return 0;
        if (!reverseCycle) {
            return (target - current + 4) % 4;
        }
        int[] order = {0, 3, 2, 1};
        int curIdx = 0;
        int tgtIdx = 0;
        for (int i = 0; i < order.length; i++) {
            if (order[i] == current) curIdx = i;
            if (order[i] == target) tgtIdx = i;
        }
        return (tgtIdx - curIdx + 4) % 4;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        try {
            setContentView(R.layout.activity_main);
            climateController = ChanganClimateController.getInstance(this);

            bindViews();
            initSavedSettings();
            bindClimateActions();
            bindSeatActions();
            ensureFloatingServiceOnStartup();
            updateFloatingSwitchUi();

            String lastCrash = prefs.getString(SeatHeaterApp.KEY_LAST_CRASH, null);
            if (lastCrash != null && !lastCrash.isEmpty()) {
                tvLastEvent.setText("Предыдущий сбой: " + lastCrash.replace('\n', ' '));
            }
            AppChangelog.showIfUpdated(this);
            OtaUpdater.checkForUpdate(this, false);
        } catch (Throwable t) {
            startupFailed = true;
            SeatHeaterApp.saveCrashTrace(getApplication(), "MainActivity.onCreate", t);
            showFallbackCrashScreen(t);
        }
    }

    private void showFallbackCrashScreen(Throwable t) {
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#0B0C10"));
        sv.setPadding(32, 96, 32, 32);
        TextView tv = new TextView(this);
        tv.setTextColor(Color.parseColor("#FFAB91"));
        tv.setTextSize(14f);
        tv.setText("Ошибка запуска интерфейса:\n\n" + sw.toString());
        sv.addView(tv);
        setContentView(sv);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!startupFailed && climateController != null) {
            try {
                climateController.retain(climateListener);
            } catch (Throwable t) {
                SeatHeaterApp.saveCrashTrace(getApplication(), "MainActivity.onStart", t);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!startupFailed) {
            ensureFloatingServiceOnStartup();
            updateFloatingSwitchUi();
            if (currentState != null) {
                renderClimateState(currentState);
            }
            if (climateController != null) {
                climateController.refreshLiveClimateState();
            }
            timerHandler.postDelayed(this::updateFloatingSwitchUi, 350L);
            timerHandler.removeCallbacks(liveSyncRunnable);
            timerHandler.postDelayed(liveSyncRunnable, 1200L);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        timerHandler.removeCallbacks(liveSyncRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        timerHandler.removeCallbacks(liveSyncRunnable);
        if (climateController != null) {
            try {
                climateController.release(climateListener);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        timerHandler.removeCallbacks(liveSyncRunnable);
        if (turnOffRunnable != null) {
            timerHandler.removeCallbacks(turnOffRunnable);
        }
    }

    private void bindViews() {
        tvStatus = findViewById(R.id.tvStatus);
        tvSensorsTemp = findViewById(R.id.tvSensorsTemp);
        tvBoardVoltage = findViewById(R.id.tvBoardVoltage);
        tvBoardVoltageRaw = findViewById(R.id.tvBoardVoltageRaw);
        tvAirQuality = findViewById(R.id.tvAirQuality);
        tvLastEvent = findViewById(R.id.tvLastEvent);
        tvFallbackReason = findViewById(R.id.tvFallbackReason);
        bannerFallback = findViewById(R.id.bannerFallback);
        btnEnableAccessibility = findViewById(R.id.btnEnableAccessibility);
        btnClimateMap = findViewById(R.id.btnClimateMap);

        tvTempSet = findViewById(R.id.tvTempSet);
        tvFanSpeed = findViewById(R.id.tvFanSpeed);
        tvWheelHeat = findViewById(R.id.tvWheelHeat);

        tvDriverLevel = findViewById(R.id.tvDriverLevel);
        tvPassengerLevel = findViewById(R.id.tvPassengerLevel);
        tvDriverVentLevel = findViewById(R.id.tvDriverVentLevel);
        tvPassengerVentLevel = findViewById(R.id.tvPassengerVentLevel);
        tvRearLeftLevel = findViewById(R.id.tvRearLeftLevel);
        tvRearRightLevel = findViewById(R.id.tvRearRightLevel);
        tvPassengerOccupancy = findViewById(R.id.tvPassengerOccupancy);
        tvTempThreshold = findViewById(R.id.tvTempThreshold);
        tvAutoLevel = findViewById(R.id.tvAutoLevel);
        tvTimer = findViewById(R.id.tvTimer);
        tvFloatingStatus = findViewById(R.id.tvFloatingStatus);

        ivDriverHeatWaves = findViewById(R.id.ivDriverHeatWaves);
        ivPassengerHeatWaves = findViewById(R.id.ivPassengerHeatWaves);
        vDriverBar1 = findViewById(R.id.vDriverBar1);
        vDriverBar2 = findViewById(R.id.vDriverBar2);
        vDriverBar3 = findViewById(R.id.vDriverBar3);
        vPassengerBar1 = findViewById(R.id.vPassengerBar1);
        vPassengerBar2 = findViewById(R.id.vPassengerBar2);
        vPassengerBar3 = findViewById(R.id.vPassengerBar3);

        sbFanSpeed = findViewById(R.id.sbFanSpeed);
        sbDriver = findViewById(R.id.sbDriver);
        sbPassenger = findViewById(R.id.sbPassenger);
        sbDriverVent = findViewById(R.id.sbDriverVent);
        sbPassengerVent = findViewById(R.id.sbPassengerVent);
        sbTempThreshold = findViewById(R.id.sbTempThreshold);
        sbAutoLevel = findViewById(R.id.sbAutoLevel);
        sbTimer = findViewById(R.id.sbTimer);
        swAutoStart = findViewById(R.id.swAutoStart);
        rowFloatingToggle = findViewById(R.id.rowFloatingToggle);
        swFloating = findViewById(R.id.swFloating);
        btnBackgroundSettings = findViewById(R.id.btnBackgroundSettings);

        btnPower = findViewById(R.id.btnPower);
        btnAc = findViewById(R.id.btnAc);
        btnMaxAc = findViewById(R.id.btnMaxAc);
        btnAuto = findViewById(R.id.btnAuto);
        btnRecirc = findViewById(R.id.btnRecirc);
        btnAutoRecirc = findViewById(R.id.btnAutoRecirc);

        btnDirFace = findViewById(R.id.btnDirFace);
        btnDirFaceFloor = findViewById(R.id.btnDirFaceFloor);
        btnDirFloor = findViewById(R.id.btnDirFloor);
        btnDirDefrostFloor = findViewById(R.id.btnDirDefrostFloor);

        btnFrontDefrost = findViewById(R.id.btnFrontDefrost);
        btnRearDefrost = findViewById(R.id.btnRearDefrost);
        btnMaxDefrost = findViewById(R.id.btnMaxDefrost);
        btnFrontWindshieldHeat = findViewById(R.id.btnFrontWindshieldHeat);
        btnIonizer = findViewById(R.id.btnIonizer);
        btnAutoDefog = findViewById(R.id.btnAutoDefog);

        btnRearLeft0 = findViewById(R.id.btnRearLeft0);
        btnRearLeft1 = findViewById(R.id.btnRearLeft1);
        btnRearLeft2 = findViewById(R.id.btnRearLeft2);
        btnRearRight0 = findViewById(R.id.btnRearRight0);
        btnRearRight1 = findViewById(R.id.btnRearRight1);
        btnRearRight2 = findViewById(R.id.btnRearRight2);

        btnCheckUpdate = findViewById(R.id.btnCheckUpdate);
        btnChangelog = findViewById(R.id.btnChangelog);
        btnCleanLauncher = findViewById(R.id.btnCleanLauncher);

        attachSeekBarTouchHelper(sbFanSpeed);
        attachSeekBarTouchHelper(sbDriver);
        attachSeekBarTouchHelper(sbPassenger);
        attachSeekBarTouchHelper(sbDriverVent);
        attachSeekBarTouchHelper(sbPassengerVent);
        attachSeekBarTouchHelper(sbTempThreshold);
        attachSeekBarTouchHelper(sbAutoLevel);
        attachSeekBarTouchHelper(sbTimer);
    }

    private void attachSeekBarTouchHelper(SeekBar sb) {
        if (sb == null) return;
        sb.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
            }
            return false;
        });
    }

    private void bindClimateActions() {
        Button btnOpenStockClimate = findViewById(R.id.btnOpenStockClimate);
        btnOpenStockClimate.setOnClickListener(v -> {
            if (!ChanganClimateController.openStockClimateDeepLink(this)) {
                Toast.makeText(this, "Не найдено окно штатного климата", Toast.LENGTH_SHORT).show();
            }
        });

        if (btnCleanLauncher != null) {
            btnCleanLauncher.setOnClickListener(v -> cleanStockLauncher());
            btnCleanLauncher.setOnLongClickListener(v -> {
                openStockLauncherAppSettings();
                return true;
            });
        }

        btnEnableAccessibility.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                Toast.makeText(this, "Включите «UNI-S Климат (Дублёр)»", Toast.LENGTH_LONG).show();
            } catch (Throwable e) {
                Toast.makeText(this, "Откройте Настройки -> Спецвозможности", Toast.LENGTH_LONG).show();
            }
        });

        btnClimateMap.setOnClickListener(v -> showClimateMapDialog());

        findViewById(R.id.btnTempMinus).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Температура −", null,
                        new String[]{"temp_down", "temp_minus", "minus", "−", "-"}, true);
                return;
            }
            float cur = currentState.targetTempSet != null ? currentState.targetTempSet : 22.0f;
            climateController.setClimateTemp(cur - ChanganVehicleProperties.TEMP_STEP_C);
        });

        findViewById(R.id.btnTempPlus).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Температура +", null,
                        new String[]{"temp_up", "temp_plus", "plus", "+"}, true);
                return;
            }
            float cur = currentState.targetTempSet != null ? currentState.targetTempSet : 22.0f;
            climateController.setClimateTemp(cur + ChanganVehicleProperties.TEMP_STEP_C);
        });

        findViewById(R.id.btnFanMinus).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Вентилятор −", null,
                        new String[]{"fan_down", "fan_minus", "wind_down"}, true);
                return;
            }
            climateController.stepFanSpeed(false);
        });

        findViewById(R.id.btnFanPlus).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Вентилятор +", null,
                        new String[]{"fan_up", "fan_plus", "wind_up"}, true);
                return;
            }
            climateController.stepFanSpeed(true);
        });

        sbFanSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!isSyncingUi && fromUser) {
                    tvFanSpeed.setText("Вентилятор: " + progress + " (ACK: " + currentState.fanSpeedAck + ")");
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (isSyncingUi) return;
                if (isCarServiceBlocked()) {
                    int prev = currentState.getEffectiveFanSpeed();
                    boolean up = seekBar.getProgress() >= prev;
                    boolean ok = dispatchFallbackClimate(
                            up ? "Вентилятор +" : "Вентилятор −",
                            null,
                            up ? new String[]{"fan_up", "fan_plus", "wind_up"} : new String[]{"fan_down", "fan_minus", "wind_down"},
                            true
                    );
                    if (!ok) {
                        renderClimateState(currentState);
                    }
                    return;
                }
                climateController.setFanSpeed(seekBar.getProgress());
            }
        });

        btnPower.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("POWER", null, new String[]{"power", "выкл", "вкл", "off", "on"}, true);
                return;
            }
            climateController.setPower(!currentState.powerOn);
        });

        btnAc.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("A/C", null, new String[]{"a/c", "ac", "кондиц"}, true);
                return;
            }
            climateController.setAc(!currentState.acOn);
        });

        btnMaxAc.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("MAX A/C", null, new String[]{"max a/c", "max_ac", "maxac"}, true);
                return;
            }
            climateController.setMaxAc(!currentState.maxAcOn);
        });

        btnAuto.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("AUTO", null, new String[]{"auto", "авто"}, true);
                return;
            }
            climateController.setAuto(!currentState.autoOn);
        });

        btnRecirc.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Рециркуляция", null, new String[]{"recirc", "рецирк", "циркул", "loop"}, true);
                return;
            }
            climateController.setRecirc(!currentState.recircOn);
        });

        btnAutoRecirc.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Авто-рециркуляция", null, new String[]{"auto_recirc", "autorecirc", "авто рец"}, true);
                return;
            }
            climateController.setAutoRecirc(!currentState.autoRecircOn);
        });

        btnDirFace.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Обдув: Лицо", null, new String[]{"face", "лицо", "head"}, true);
                return;
            }
            climateController.setFanDirection(ChanganVehicleProperties.FAN_DIR_FACE);
        });

        btnDirFaceFloor.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Обдув: Лицо+Ноги", null, new String[]{"face_foot", "face_floor", "лицо+ноги"}, true);
                return;
            }
            climateController.setFanDirection(ChanganVehicleProperties.FAN_DIR_FACE_FLOOR);
        });

        btnDirFloor.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Обдув: Ноги", null, new String[]{"foot", "floor", "ноги"}, true);
                return;
            }
            climateController.setFanDirection(ChanganVehicleProperties.FAN_DIR_FLOOR);
        });

        btnDirDefrostFloor.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Обдув: Лобовое+Ноги", null, new String[]{"defrost_foot", "defrost_floor", "лоб.+ноги"}, true);
                return;
            }
            climateController.setFanDirection(ChanganVehicleProperties.FAN_DIR_DEFROST_FLOOR);
        });

        btnFrontDefrost.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Обдув лобового", null, new String[]{"front_defrost", "defrost", "обдув лоб", "windshield"}, true);
                return;
            }
            climateController.setFrontDefrost(!currentState.frontDefrostOn);
        });

        btnFrontWindshieldHeat.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate(
                        "Подогрев лобового",
                        null,
                        new String[]{"front_windshield_heating", "подогрев лоб", "обогрев лоб", "windshield_heat"},
                        true
                );
                return;
            }
            climateController.setFrontWindshieldHeat(!currentState.windshieldHeatOn);
        });

        btnRearDefrost.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Обогрев заднего", null, new String[]{"rear_defrost", "задн", "mirror"}, true);
                return;
            }
            climateController.setRearDefrost(!currentState.rearDefrostOn);
        });

        btnMaxDefrost.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("MAX лобовое", null, new String[]{"max_defrost", "maxdefrost", "max лоб"}, true);
                return;
            }
            climateController.setMaxDefrost(!currentState.maxDefrostOn);
        });

        btnIonizer.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Ионизатор", null, new String[]{"ion", "иониз", "pm25", "purify"}, true);
                return;
            }
            climateController.setIonizer(!currentState.ionizerOn);
        });

        btnAutoDefog.setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Автоотпотевание", null, new String[]{"defog", "отпотев"}, true);
                return;
            }
            climateController.setAutoDefog(!currentState.autoDefogOn);
        });

        findViewById(R.id.btnWheelMinus).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Подогрев руля",
                        new String[]{"Сиденья", "Сиденье", "Seats", "Seat"},
                        new String[]{"steering", "wheel", "руль"}, true);
                return;
            }
            climateController.setSteeringWheelHeat(currentState.steeringWheelHeat - 1);
        });

        findViewById(R.id.btnWheelPlus).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                dispatchFallbackClimate("Подогрев руля",
                        new String[]{"Сиденья", "Сиденье", "Seats", "Seat"},
                        new String[]{"steering", "wheel", "руль"}, true);
                return;
            }
            climateController.setSteeringWheelHeat(currentState.steeringWheelHeat + 1);
        });
    }

    private void bindSeatActions() {
        sbDriver.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!isSyncingUi && fromUser) {
                    updateDriverVisual(progress, getDisplayedVent(true));
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (!isSyncingUi) {
                    if (applyDriverSeatHeat(seekBar.getProgress())) {
                        scheduleAutoOff();
                    }
                }
            }
        });

        sbPassenger.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!isSyncingUi && fromUser) {
                    updatePassengerVisual(progress, getDisplayedVent(false));
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (!isSyncingUi) {
                    if (applyPassengerSeatHeat(seekBar.getProgress())) {
                        scheduleAutoOff();
                    }
                }
            }
        });

        sbDriverVent.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!isSyncingUi && fromUser) {
                    updateDriverVisual(getDisplayedHeat(true), progress);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (!isSyncingUi) {
                    applyDriverSeatVent(seekBar.getProgress());
                }
            }
        });

        sbPassengerVent.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!isSyncingUi && fromUser) {
                    updatePassengerVisual(getDisplayedHeat(false), progress);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (!isSyncingUi) {
                    applyPassengerSeatVent(seekBar.getProgress());
                }
            }
        });

        findViewById(R.id.btnDriverMax).setOnClickListener(v -> {
            if (applyDriverSeatHeat(3)) {
                scheduleAutoOff();
            }
        });

        findViewById(R.id.btnPassengerMax).setOnClickListener(v -> {
            if (applyPassengerSeatHeat(3)) {
                scheduleAutoOff();
            }
        });

        bindRearSeatButtons(true, btnRearLeft0, btnRearLeft1, btnRearLeft2);
        bindRearSeatButtons(false, btnRearRight0, btnRearRight1, btnRearRight2);

        findViewById(R.id.btnTurnOnAllMax).setOnClickListener(v -> {
            if (isCarServiceBlocked()) {
                int curD = prefs.getInt("driver_level", 0);
                int curP = prefs.getInt("passenger_level", 0);
                int tapsD = computeTaps(curD, 3, true);
                int tapsP = computeTaps(curP, 3, true);
                if (!dispatchFallbackSeat(false, SeatAccessibilityService.ZONE_BOTH, tapsD, tapsP)) {
                    return;
                }
                prefs.edit().putInt("driver_level", 3).putInt("passenger_level", 3).apply();
                renderClimateState(currentState);
            } else {
                prefs.edit().putInt("driver_level", 3).putInt("passenger_level", 3).apply();
                climateController.setSeatHeat(ChanganVehicleProperties.AREA_DRIVER, 3);
                climateController.setSeatHeat(ChanganVehicleProperties.AREA_PASSENGER, 3);
            }
            scheduleAutoOff();
            Toast.makeText(this, "Передние сиденья включены на максимум (3)", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnTurnOffAll).setOnClickListener(v -> {
            if (turnOffRunnable != null) timerHandler.removeCallbacks(turnOffRunnable);
            if (isCarServiceBlocked()) {
                int curD = prefs.getInt("driver_level", 0);
                int curP = prefs.getInt("passenger_level", 0);
                int tapsD = computeTaps(curD, 0, true);
                int tapsP = computeTaps(curP, 0, true);
                if (!dispatchFallbackSeat(false, SeatAccessibilityService.ZONE_BOTH, tapsD, tapsP)) {
                    return;
                }
                prefs.edit()
                        .putInt("driver_level", 0)
                        .putInt("passenger_level", 0)
                        .putInt("rear_left_level", 0)
                        .putInt("rear_right_level", 0)
                        .putInt("driver_vent", 0)
                        .putInt("passenger_vent", 0)
                        .apply();
                renderClimateState(currentState);
            } else {
                prefs.edit()
                        .putInt("driver_level", 0)
                        .putInt("passenger_level", 0)
                        .putInt("rear_left_level", 0)
                        .putInt("rear_right_level", 0)
                        .putInt("driver_vent", 0)
                        .putInt("passenger_vent", 0)
                        .apply();
                climateController.turnOffAllSeats();
                climateController.setSeatVent(ChanganVehicleProperties.AREA_DRIVER, 0);
                climateController.setSeatVent(ChanganVehicleProperties.AREA_PASSENGER, 0);
            }
            Toast.makeText(this, "Все 4 сиденья и вентиляция выключены", Toast.LENGTH_SHORT).show();
        });

        if (rowFloatingToggle != null) {
            rowFloatingToggle.setOnClickListener(v -> handleFloatingRowClick());
        }
        if (swFloating != null) {
            swFloating.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (!isSyncingFloatingSwitch) {
                    applyFloatingToggle(isChecked);
                }
            });
        }
        if (btnBackgroundSettings != null) {
            btnBackgroundSettings.setOnClickListener(v -> openBackgroundAutostartSettings());
        }

        btnCheckUpdate.setText(OtaUpdater.formatButtonLabel(this));
        btnCheckUpdate.setOnClickListener(v -> OtaUpdater.checkForUpdate(this, true));
        btnCheckUpdate.setOnLongClickListener(v -> {
            OtaUpdater.showRepoDialog(this, () -> btnCheckUpdate.setText(OtaUpdater.formatButtonLabel(this)));
            return true;
        });

        if (btnChangelog != null) {
            btnChangelog.setOnClickListener(v -> AppChangelog.showDialog(this, false));
        }
    }

    private void bindRearSeatButtons(boolean isLeft, Button b0, Button b1, Button b2) {
        if (b0 != null) b0.setOnClickListener(v -> applyRearSeatHeat(isLeft, 0));
        if (b1 != null) b1.setOnClickListener(v -> applyRearSeatHeat(isLeft, 1));
        if (b2 != null) b2.setOnClickListener(v -> applyRearSeatHeat(isLeft, 2));
    }

    private void applyRearSeatHeat(boolean isLeft, int level) {
        int clamped = Math.max(0, Math.min(2, level));
        int areaId = isLeft ? ChanganVehicleProperties.AREA_REAR_LEFT : ChanganVehicleProperties.AREA_REAR_RIGHT;
        String prefKey = isLeft ? "rear_left_level" : "rear_right_level";
        prefs.edit().putInt(prefKey, clamped).apply();
        if (isCarServiceBlocked()) {
            Toast.makeText(this, "Задние сиденья недоступны без прав CarService", Toast.LENGTH_SHORT).show();
            renderClimateState(currentState);
            return;
        }
        climateController.setSeatHeat(areaId, clamped);
        if (clamped > 0) {
            scheduleAutoOff();
        }
    }

    private boolean applyDriverSeatHeat(int target) {
        if (isCarServiceBlocked()) {
            int cur = prefs.getInt("driver_level", 0);
            int taps = computeTaps(cur, target, true);
            if (!dispatchFallbackSeat(false, SeatAccessibilityService.ZONE_DRIVER, taps, 0)) {
                return false;
            }
            prefs.edit().putInt("driver_level", target).apply();
            updateDriverVisual(target, getDisplayedVent(true));
            return true;
        }
        prefs.edit().putInt("driver_level", target).apply();
        climateController.setSeatHeat(ChanganVehicleProperties.AREA_DRIVER, target);
        return true;
    }

    private boolean applyPassengerSeatHeat(int target) {
        if (isCarServiceBlocked()) {
            int cur = prefs.getInt("passenger_level", 0);
            int taps = computeTaps(cur, target, true);
            if (!dispatchFallbackSeat(false, SeatAccessibilityService.ZONE_PASSENGER, 0, taps)) {
                return false;
            }
            prefs.edit().putInt("passenger_level", target).apply();
            updatePassengerVisual(target, getDisplayedVent(false));
            return true;
        }
        prefs.edit().putInt("passenger_level", target).apply();
        climateController.setSeatHeat(ChanganVehicleProperties.AREA_PASSENGER, target);
        return true;
    }

    private void applyDriverSeatVent(int target) {
        if (isCarServiceBlocked()) {
            int cur = prefs.getInt("driver_vent", 0);
            int taps = computeTaps(cur, target, true);
            if (!dispatchFallbackSeat(true, SeatAccessibilityService.ZONE_DRIVER, taps, 0)) {
                return;
            }
            prefs.edit().putInt("driver_vent", target).apply();
            updateDriverVisual(getDisplayedHeat(true), target);
            return;
        }
        prefs.edit().putInt("driver_vent", target).apply();
        climateController.setSeatVent(ChanganVehicleProperties.AREA_DRIVER, target);
    }

    private void applyPassengerSeatVent(int target) {
        if (isCarServiceBlocked()) {
            int cur = prefs.getInt("passenger_vent", 0);
            int taps = computeTaps(cur, target, true);
            if (!dispatchFallbackSeat(true, SeatAccessibilityService.ZONE_PASSENGER, 0, taps)) {
                return;
            }
            prefs.edit().putInt("passenger_vent", target).apply();
            updatePassengerVisual(getDisplayedHeat(false), target);
            return;
        }
        prefs.edit().putInt("passenger_vent", target).apply();
        climateController.setSeatVent(ChanganVehicleProperties.AREA_PASSENGER, target);
    }

    private boolean isCarServiceBlocked() {
        return currentState.connectionStatus == ClimateState.ConnectionStatus.SECURITY_ERROR
                || currentState.connectionStatus == ClimateState.ConnectionStatus.UNAVAILABLE;
    }

    private boolean dispatchFallbackClimate(String label, String[] tabKeywords, String[] nodeKeywords, boolean returnBack) {
        SeatAccessibilityService svc = SeatAccessibilityService.getInstance();
        if (svc == null) {
            tvLastEvent.setText("Дублёр выкл: включите «Спецвозможности» для команды «" + label + "»");
            Toast.makeText(
                    this,
                    "Нет root-прав CarService. Включите «Спецвозможности -> UNI-S Климат (Дублёр)»",
                    Toast.LENGTH_LONG
            ).show();
            return false;
        }
        svc.triggerClimateAction(label, tabKeywords, nodeKeywords, returnBack);
        tvLastEvent.setText("Дублёр: " + label + " (через штатный климат)");
        return true;
    }

    private boolean dispatchFallbackSeat(boolean isVent, int zone, int tapsDriver, int tapsPassenger) {
        SeatAccessibilityService svc = SeatAccessibilityService.getInstance();
        if (svc == null) {
            tvLastEvent.setText("Дублёр выкл: включите «Спецвозможности» для управления сиденьями");
            Toast.makeText(
                    this,
                    "Нет root-прав CarService. Включите «Спецвозможности -> UNI-S Климат (Дублёр)»",
                    Toast.LENGTH_LONG
            ).show();
            renderClimateState(currentState);
            return false;
        }
        if (tapsDriver > 0 || tapsPassenger > 0) {
            if (isVent) {
                svc.triggerSeatVent(zone, tapsDriver, tapsPassenger, true);
                tvLastEvent.setText("Дублёр: вентиляция сидений -> тапов Д:" + tapsDriver + " П:" + tapsPassenger);
            } else {
                svc.triggerSeatHeat(zone, tapsDriver, tapsPassenger, true);
                tvLastEvent.setText("Дублёр: подогрев сидений -> тапов Д:" + tapsDriver + " П:" + tapsPassenger);
            }
        }
        return true;
    }

    private void showClimateMapDialog() {
        String dump = SeatAccessibilityService.getLastWindowDump();
        ScrollView sv = new ScrollView(this);
        sv.setPadding(24, 16, 24, 16);
        TextView tv = new TextView(this);
        tv.setText(dump);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(Color.parseColor("#D0D5DF"));
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("Карта элементов штатного климата")
                .setView(sv)
                .setPositiveButton("Копировать", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("ClimateMap", dump));
                        Toast.makeText(this, "Карта климата скопирована", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Открыть климат", (d, w) ->
                        ChanganClimateController.openStockClimateDeepLink(this))
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private int getDisplayedHeat(boolean isDriver) {
        if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED) {
            return isDriver ? currentState.driverSeatHeat : currentState.passengerSeatHeat;
        }
        return prefs.getInt(isDriver ? "driver_level" : "passenger_level", 0);
    }

    private int getDisplayedVent(boolean isDriver) {
        if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED) {
            return isDriver ? currentState.driverSeatVent : currentState.passengerSeatVent;
        }
        return prefs.getInt(isDriver ? "driver_vent" : "passenger_vent", 0);
    }

    private int getDisplayedRearHeat(boolean isLeft) {
        if (currentState.connectionStatus == ClimateState.ConnectionStatus.CONNECTED) {
            return isLeft ? currentState.rearLeftSeatHeat : currentState.rearRightSeatHeat;
        }
        return prefs.getInt(isLeft ? "rear_left_level" : "rear_right_level", 0);
    }

    private void renderClimateState(ClimateState state) {
        currentState = state;
        isSyncingUi = true;
        try {
            boolean accessibilityReady = SeatAccessibilityService.isConnected();
            switch (state.connectionStatus) {
                case CONNECTED:
                    tvStatus.setText(state.canSensorsActive
                            ? "CarService: Подключён · CAN активен"
                            : "CarService: Подключён · Стенд (датчики 255)");
                    tvStatus.setTextColor(Color.parseColor("#7AE0C4"));
                    bannerFallback.setVisibility(View.GONE);
                    break;
                case SECURITY_ERROR:
                    if (accessibilityReady) {
                        tvStatus.setText("Режим дублёра (Спецвозможности ВКЛ) · без root");
                        tvStatus.setTextColor(Color.parseColor("#7AE0C4"));
                        tvFallbackReason.setText("Прямой доступ к CarService закрыт прошивкой, но служба дублёра активна. "
                                + "Нажатия передаются в штатный климат.");
                        bannerFallback.setBackgroundColor(Color.parseColor("#132521"));
                        btnEnableAccessibility.setText("Дублёр: ВКЛ");
                        btnEnableAccessibility.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#1F473E")));
                        btnEnableAccessibility.setTextColor(Color.parseColor("#7AE0C4"));
                    } else {
                        tvStatus.setText("CarService: SecurityException · Включите Спецвозможности");
                        tvStatus.setTextColor(Color.parseColor("#FF7043"));
                        tvFallbackReason.setText("Прошивка блокирует прямое чтение/запись CAN без root. "
                                + "Нажмите «Спецвозможности» -> включите «UNI-S Климат (Дублёр)».");
                        bannerFallback.setBackgroundColor(Color.parseColor("#261A16"));
                        btnEnableAccessibility.setText("Спецвозможности");
                        btnEnableAccessibility.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#E64A19")));
                        btnEnableAccessibility.setTextColor(Color.parseColor("#FFFFFF"));
                    }
                    bannerFallback.setVisibility(View.VISIBLE);
                    break;
                case UNAVAILABLE:
                    tvStatus.setText("CarService: Недоступен на этом устройстве");
                    tvStatus.setTextColor(Color.parseColor("#FFB74D"));
                    tvFallbackReason.setText(accessibilityReady
                            ? "CarService недоступен, активен режим дублёра через штатный климат."
                            : state.statusMessage + ". Включите «Спецвозможности» или нажмите «Штатный климат».");
                    bannerFallback.setVisibility(View.VISIBLE);
                    break;
                case CONNECTING:
                    tvStatus.setText("CarService: Подключение...");
                    tvStatus.setTextColor(Color.parseColor("#FFB74D"));
                    bannerFallback.setVisibility(View.GONE);
                    break;
                default:
                    tvStatus.setText("CarService: Отключён");
                    tvStatus.setTextColor(Color.parseColor("#8C93A2"));
                    bannerFallback.setVisibility(View.GONE);
                    break;
            }

            tvSensorsTemp.setText("Салон: "
                    + ChanganVehicleProperties.formatSensorTemp(state.cabinTemp)
                    + "  ·  Улица: "
                    + ChanganVehicleProperties.formatSensorTemp(state.getEffectiveOutsideTemp()));

            if (tvBoardVoltage != null) {
                tvBoardVoltage.setText(ChanganVehicleProperties.formatBoardVoltage(state.boardVoltage));
                tvBoardVoltage.setTextColor(Color.parseColor(
                        state.boardVoltage != null
                                ? (state.boardVoltage >= 13.0f ? "#7AE0C4" : "#FFB74D")
                                : "#8C93A2"
                ));
            }
            if (tvBoardVoltageRaw != null) {
                tvBoardVoltageRaw.setText(state.boardVoltageRaw != null
                        ? "raw: " + state.boardVoltageRaw
                        : "raw: --");
            }

            tvAirQuality.setText("Мотор: "
                    + ChanganVehicleProperties.formatTempInt(state.coolantTemp)
                    + "  ·  Воздух (салон / улица): "
                    + ChanganVehicleProperties.formatAirQuality(state.airQualityIn)
                    + " / "
                    + ChanganVehicleProperties.formatAirQuality(state.airQualityOut));

            if (tvPassengerOccupancy != null) {
                String occStr;
                if (state.frontPassengerOccupancy == null) {
                    occStr = "--";
                } else if (state.frontPassengerOccupancy == 1) {
                    occStr = "1 (пассажир)";
                } else {
                    occStr = "0 (свободно)";
                }
                if (state.passengerAutoHeatTriggered) {
                    occStr += " · автоподогрев сработал";
                }
                tvPassengerOccupancy.setText("Датчик присутствия переднего пассажира (557855997): " + occStr);
                tvPassengerOccupancy.setTextColor(Color.parseColor(
                        state.frontPassengerOccupancy != null && state.frontPassengerOccupancy == 1
                                ? "#7AE0C4"
                                : "#8C93A2"
                ));
            }

            if (!handledPassengerAutoOff && state.passengerAutoHeatTriggered) {
                handledPassengerAutoOff = true;
                scheduleAutoOff();
            }

            if (isCarServiceBlocked() && accessibilityReady) {
                tvLastEvent.setText("Дублёр: " + SeatAccessibilityService.getLastActionLog());
            } else {
                tvLastEvent.setText("HAL: " + state.lastEventLog);
            }

            tvTempSet.setText(ChanganVehicleProperties.formatTempSet(state.targetTempSet));

            int fanDisplay = state.getEffectiveFanSpeed();
            tvFanSpeed.setText(fanDisplay != state.fanSpeedAck
                    ? "Вентилятор: " + fanDisplay + " -> ACK: " + state.fanSpeedAck
                    : "Вентилятор: " + fanDisplay + " (ACK: " + state.fanSpeedAck + ")");
            sbFanSpeed.setProgress(fanDisplay);

            tvWheelHeat.setText("Руль: " + (state.steeringWheelHeat > 0 ? "+" + state.steeringWheelHeat : state.steeringWheelHeat));

            styleToggleButton(btnPower, state.powerOn, "#7AE0C4", "#15171D");
            styleToggleButton(btnAc, state.acOn, "#42A5F5", "#FFFFFF");
            styleToggleButton(btnMaxAc, state.maxAcOn, "#29B6F6", "#15171D");
            styleToggleButton(btnAuto, state.autoOn, "#7AE0C4", "#15171D");
            styleToggleButton(btnRecirc, state.recircOn, "#FFB74D", "#15171D");
            styleToggleButton(btnAutoRecirc, state.autoRecircOn, "#FFB74D", "#15171D");

            styleToggleButton(btnDirFace, state.fanDirection == ChanganVehicleProperties.FAN_DIR_FACE, "#7AE0C4", "#15171D");
            styleToggleButton(btnDirFaceFloor, state.fanDirection == ChanganVehicleProperties.FAN_DIR_FACE_FLOOR, "#7AE0C4", "#15171D");
            styleToggleButton(btnDirFloor, state.fanDirection == ChanganVehicleProperties.FAN_DIR_FLOOR, "#7AE0C4", "#15171D");
            styleToggleButton(btnDirDefrostFloor, state.fanDirection == ChanganVehicleProperties.FAN_DIR_DEFROST_FLOOR, "#7AE0C4", "#15171D");

            styleToggleButton(btnFrontDefrost, state.frontDefrostOn, "#FF7043", "#FFFFFF");
            styleToggleButton(btnFrontWindshieldHeat, state.windshieldHeatOn, "#FF7043", "#FFFFFF");
            styleToggleButton(btnRearDefrost, state.rearDefrostOn, "#FF7043", "#FFFFFF");
            styleToggleButton(btnMaxDefrost, state.maxDefrostOn, "#E64A19", "#FFFFFF");
            styleToggleButton(btnIonizer, state.ionizerOn, "#66BB6A", "#15171D");
            styleToggleButton(btnAutoDefog, state.autoDefogOn, "#7AE0C4", "#15171D");

            int driverHeat = getDisplayedHeat(true);
            int passengerHeat = getDisplayedHeat(false);
            int driverVent = getDisplayedVent(true);
            int passengerVent = getDisplayedVent(false);
            int rearLeftHeat = getDisplayedRearHeat(true);
            int rearRightHeat = getDisplayedRearHeat(false);

            sbDriver.setProgress(driverHeat);
            sbPassenger.setProgress(passengerHeat);
            sbDriverVent.setProgress(driverVent);
            sbPassengerVent.setProgress(passengerVent);

            updateDriverVisual(driverHeat, driverVent);
            updatePassengerVisual(passengerHeat, passengerVent);
            updateRearSeatVisual(tvRearLeftLevel, rearLeftHeat, btnRearLeft0, btnRearLeft1, btnRearLeft2);
            updateRearSeatVisual(tvRearRightLevel, rearRightHeat, btnRearRight0, btnRearRight1, btnRearRight2);
            updateFloatingSwitchUi();
        } catch (Throwable t) {
            SeatHeaterApp.saveCrashTrace(getApplication(), "renderClimateState", t);
        } finally {
            isSyncingUi = false;
        }
    }

    private void styleToggleButton(Button btn, boolean active, String activeBgHex, String activeTextHex) {
        if (active) {
            btn.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor(activeBgHex)));
            btn.setTextColor(Color.parseColor(activeTextHex));
        } else {
            btn.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#232732")));
            btn.setTextColor(Color.parseColor("#D0D5DF"));
        }
    }

    private void initSavedSettings() {
        swAutoStart.setChecked(prefs.getBoolean("auto_start", false));
        swAutoStart.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean("auto_start", isChecked).apply());

        int threshold = prefs.getInt("temp_threshold", 5);
        int thresholdProgress = Math.max(0, Math.min(50, threshold + 30));
        sbTempThreshold.setProgress(thresholdProgress);
        updateThresholdLabel(threshold);
        sbTempThreshold.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int t = progress - 30;
                updateThresholdLabel(t);
                prefs.edit().putInt("temp_threshold", t).apply();
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        int autoLvl = Math.max(1, Math.min(3, prefs.getInt("auto_start_level", 3)));
        sbAutoLevel.setProgress(autoLvl - 1);
        updateAutoLevelLabel(autoLvl);
        sbAutoLevel.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int lvl = Math.max(1, Math.min(3, progress + 1));
                updateAutoLevelLabel(lvl);
                prefs.edit().putInt("auto_start_level", lvl).apply();
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        int savedTimerIdx = Math.max(0, Math.min(timerOptions.length - 1, prefs.getInt("timer_idx", 3)));
        sbTimer.setProgress(savedTimerIdx);
        updateTimerLabel(timerOptions[savedTimerIdx]);
        sbTimer.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int idx = Math.max(0, Math.min(timerOptions.length - 1, progress));
                int mins = timerOptions[idx];
                updateTimerLabel(mins);
                prefs.edit().putInt("timer_idx", idx).putInt("timer_minutes", mins).apply();
                scheduleAutoOff();
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void updateDriverVisual(int heat, int vent) {
        updateSeatVisual(
                ivDriverHeatWaves,
                vDriverBar1,
                vDriverBar2,
                vDriverBar3,
                tvDriverLevel,
                tvDriverVentLevel,
                heat,
                vent
        );
    }

    private void updatePassengerVisual(int heat, int vent) {
        updateSeatVisual(
                ivPassengerHeatWaves,
                vPassengerBar1,
                vPassengerBar2,
                vPassengerBar3,
                tvPassengerLevel,
                tvPassengerVentLevel,
                heat,
                vent
        );
    }

    private void updateSeatVisual(
            ImageView waves,
            View bar1,
            View bar2,
            View bar3,
            TextView heatLabel,
            TextView ventLabel,
            int heat,
            int vent
    ) {
        int waveColor;
        float waveAlpha;
        int labelColor;
        String heatText;

        switch (heat) {
            case 1:
                waveColor = Color.parseColor("#FF9E44");
                waveAlpha = 0.85f;
                labelColor = Color.parseColor("#FF9E44");
                heatText = "Подогрев: Ур. 1 (Слабый)";
                break;
            case 2:
                waveColor = Color.parseColor("#FF6D3B");
                waveAlpha = 0.95f;
                labelColor = Color.parseColor("#FF6D3B");
                heatText = "Подогрев: Ур. 2 (Средний)";
                break;
            case 3:
                waveColor = Color.parseColor("#FF3D28");
                waveAlpha = 1.0f;
                labelColor = Color.parseColor("#FF4530");
                heatText = "Подогрев: Ур. 3 (Максимум)";
                break;
            default:
                if (vent > 0) {
                    waveColor = Color.parseColor("#42A5F5");
                    waveAlpha = 0.85f;
                } else {
                    waveColor = Color.parseColor("#6D7380");
                    waveAlpha = 0.40f;
                }
                labelColor = Color.parseColor("#8C93A2");
                heatText = "Подогрев: Выкл (0)";
                break;
        }

        waves.setColorFilter(waveColor);
        waves.setAlpha(waveAlpha);
        heatLabel.setText(heatText);
        heatLabel.setTextColor(labelColor);

        if (vent > 0) {
            ventLabel.setText("Вентиляция: Ур. " + vent);
            ventLabel.setTextColor(Color.parseColor("#42A5F5"));
        } else {
            ventLabel.setText("Вентиляция: Выкл (0)");
            ventLabel.setTextColor(Color.parseColor("#8C93A2"));
        }

        int barLevel = heat > 0 ? heat : vent;
        int activeBar = heat > 0 ? Color.parseColor("#FF4530") : Color.parseColor("#42A5F5");
        int inactiveBar = Color.parseColor("#2E323E");
        bar1.setBackgroundColor(barLevel >= 1 ? activeBar : inactiveBar);
        bar2.setBackgroundColor(barLevel >= 2 ? activeBar : inactiveBar);
        bar3.setBackgroundColor(barLevel >= 3 ? activeBar : inactiveBar);
    }

    private void updateThresholdLabel(int threshold) {
        String sign = threshold > 0 ? "+" + threshold : String.valueOf(threshold);
        tvTempThreshold.setText("Порог температуры на улице: ≤ " + sign + " °C");
    }

    private void updateAutoLevelLabel(int level) {
        String suffix = level == 1 ? "(Слабый)" : (level == 2 ? "(Средний)" : "(Максимум)");
        tvAutoLevel.setText("Уровень при автозапуске: " + level + " " + suffix);
    }

    private void updateTimerLabel(int mins) {
        tvTimer.setText(mins == 0 ? "Таймер автоотключения: Выкл" : "Таймер автоотключения: " + mins + " мин");
    }

    private void updateRearSeatVisual(TextView label, int level, Button b0, Button b1, Button b2) {
        int clamped = Math.max(0, Math.min(2, level));
        if (label != null) {
            switch (clamped) {
                case 1:
                    label.setText("Ур. 1");
                    label.setTextColor(Color.parseColor("#FF9E44"));
                    break;
                case 2:
                    label.setText("Ур. 2");
                    label.setTextColor(Color.parseColor("#FF6D3B"));
                    break;
                default:
                    label.setText("Выкл (0)");
                    label.setTextColor(Color.parseColor("#8C93A2"));
                    break;
            }
        }
        if (b0 != null) styleToggleButton(b0, clamped == 0, "#374151", "#FFFFFF");
        if (b1 != null) styleToggleButton(b1, clamped == 1, "#FF9E44", "#15171D");
        if (b2 != null) styleToggleButton(b2, clamped == 2, "#FF6D3B", "#FFFFFF");
    }

    private void ensureFloatingServiceOnStartup() {
        boolean enabledPref = prefs.getBoolean(FloatingSeatService.PREF_FLOATING_ENABLED, true);
        boolean canDraw = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        if (enabledPref && canDraw && !FloatingSeatService.isOverlayShowing()) {
            startFloatingOverlayService();
        }
    }

    private void startFloatingOverlayService() {
        Intent serviceIntent = new Intent(this, FloatingSeatService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleFloatingRowClick() {
        boolean canDraw = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        if (!canDraw) {
            applyFloatingToggle(true);
            return;
        }
        boolean currentlyActive = FloatingSeatService.isOverlayShowing();
        applyFloatingToggle(!currentlyActive);
    }

    private void applyFloatingToggle(boolean turnOn) {
        boolean canDraw = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        if (!canDraw) {
            prefs.edit().putBoolean(FloatingSeatService.PREF_FLOATING_ENABLED, true).apply();
            updateFloatingSwitchUi();
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            startActivity(intent);
            Toast.makeText(this, "Разрешите показ поверх других окон", Toast.LENGTH_LONG).show();
            return;
        }

        prefs.edit().putBoolean(FloatingSeatService.PREF_FLOATING_ENABLED, turnOn).apply();
        if (turnOn) {
            startFloatingOverlayService();
            Toast.makeText(this, "Плавающая кнопка включена", Toast.LENGTH_SHORT).show();
            timerHandler.postDelayed(this::updateFloatingSwitchUi, 350L);
        } else {
            try {
                stopService(new Intent(this, FloatingSeatService.class));
            } catch (Throwable ignored) {
            }
            Toast.makeText(this, "Плавающая кнопка выключена", Toast.LENGTH_SHORT).show();
            timerHandler.postDelayed(this::updateFloatingSwitchUi, 150L);
        }
        updateFloatingSwitchUi();
    }

    private void updateFloatingSwitchUi() {
        if (tvFloatingStatus == null || swFloating == null) return;
        boolean canDraw = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        boolean showing = FloatingSeatService.isOverlayShowing();

        isSyncingFloatingSwitch = true;
        try {
            if (!canDraw) {
                tvFloatingStatus.setText("Плавающая кнопка: нет разрешения");
                tvFloatingStatus.setTextColor(Color.parseColor("#FFB74D"));
                swFloating.setChecked(false);
                swFloating.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#8C93A2")));
                swFloating.setTrackTintList(ColorStateList.valueOf(Color.parseColor("#2A2E39")));
            } else if (showing) {
                tvFloatingStatus.setText("Плавающая кнопка: активна (поверх окон)");
                tvFloatingStatus.setTextColor(Color.parseColor("#FFFFFF"));
                swFloating.setChecked(true);
                swFloating.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#FF9800")));
                swFloating.setTrackTintList(ColorStateList.valueOf(Color.parseColor("#6E440E")));
            } else {
                tvFloatingStatus.setText("Плавающая кнопка: выключена");
                tvFloatingStatus.setTextColor(Color.parseColor("#D0D5DF"));
                swFloating.setChecked(false);
                swFloating.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#8C93A2")));
                swFloating.setTrackTintList(ColorStateList.valueOf(Color.parseColor("#2A2E39")));
            }
        } finally {
            isSyncingFloatingSwitch = false;
        }
    }

    private void openBackgroundAutostartSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            Toast.makeText(this, "Разрешите работу в фоне и автозапуск для UNI-S Климат", Toast.LENGTH_LONG).show();
            return;
        } catch (Throwable ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "Откройте Настройки -> Приложения -> UNI-S Климат", Toast.LENGTH_LONG).show();
        }
    }

    private void scheduleAutoOff() {
        if (turnOffRunnable != null) timerHandler.removeCallbacks(turnOffRunnable);
        int idx = Math.max(0, Math.min(timerOptions.length - 1, sbTimer.getProgress()));
        int mins = timerOptions[idx];
        boolean anyHeat = sbDriver.getProgress() > 0
                || sbPassenger.getProgress() > 0
                || getDisplayedRearHeat(true) > 0
                || getDisplayedRearHeat(false) > 0;
        if (mins > 0 && anyHeat) {
            turnOffRunnable = () -> {
                if (isCarServiceBlocked()) {
                    int curD = prefs.getInt("driver_level", 0);
                    int curP = prefs.getInt("passenger_level", 0);
                    int tapsD = computeTaps(curD, 0, true);
                    int tapsP = computeTaps(curP, 0, true);
                    if (dispatchFallbackSeat(false, SeatAccessibilityService.ZONE_BOTH, tapsD, tapsP)) {
                        prefs.edit()
                                .putInt("driver_level", 0)
                                .putInt("passenger_level", 0)
                                .putInt("rear_left_level", 0)
                                .putInt("rear_right_level", 0)
                                .apply();
                        renderClimateState(currentState);
                    }
                } else {
                    prefs.edit()
                            .putInt("driver_level", 0)
                            .putInt("passenger_level", 0)
                            .putInt("rear_left_level", 0)
                            .putInt("rear_right_level", 0)
                            .apply();
                    climateController.turnOffAllSeats();
                }
            };
            timerHandler.postDelayed(turnOffRunnable, mins * 60 * 1000L);
        }
    }

    private List<String> findInstalledStockLaunchers() {
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add("com.incall.apps.launcher");
        candidates.add("com.incall.apps.launchertechnology");
        candidates.add("com.changan.launcher");
        candidates.add("com.changan.apps.launcher");

        PackageManager pm = getPackageManager();
        try {
            Intent homeIntent = new Intent(Intent.ACTION_MAIN);
            homeIntent.addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> homes = pm.queryIntentActivities(homeIntent, 0);
            if (homes != null) {
                for (ResolveInfo ri : homes) {
                    if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                        String pkg = ri.activityInfo.packageName;
                        if (pkg.startsWith("com.incall.") || pkg.startsWith("com.changan.")) {
                            candidates.add(pkg);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        List<String> installed = new ArrayList<>();
        for (String pkg : candidates) {
            if (pkg.equals(getPackageName())) continue;
            try {
                pm.getPackageInfo(pkg, 0);
                installed.add(pkg);
            } catch (Throwable ignored) {
            }
        }
        return installed;
    }

    private void cleanStockLauncher() {
        List<String> targets = findInstalledStockLaunchers();
        if (targets.isEmpty()) {
            Toast.makeText(this, "Штатный лаунчер Changan не найден", Toast.LENGTH_SHORT).show();
            return;
        }
        btnCleanLauncher.setEnabled(false);
        btnCleanLauncher.setText("Очистка...");

        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        long beforeAvailMb = getAvailableMemoryMb(am);

        new Thread(() -> {
            boolean forceStopped = false;
            for (String pkg : targets) {
                if (am != null) {
                    try {
                        am.killBackgroundProcesses(pkg);
                    } catch (Throwable ignored) {
                    }
                    try {
                        Method m = am.getClass().getMethod("forceStopPackage", String.class);
                        m.invoke(am, pkg);
                        forceStopped = true;
                    } catch (Throwable ignored) {
                    }
                }
                if (runShellCommand(new String[]{"am", "force-stop", pkg})) {
                    forceStopped = true;
                } else if (hasSuBinary() && runShellCommand(new String[]{"su", "-c", "am force-stop " + pkg})) {
                    forceStopped = true;
                }
            }

            try {
                Thread.sleep(260L);
            } catch (InterruptedException ignored) {
            }
            long afterAvailMb = getAvailableMemoryMb(am);
            long freedMb = Math.max(0L, afterAvailMb - beforeAvailMb);
            final boolean finalForce = forceStopped;

            runOnUiThread(() -> {
                btnCleanLauncher.setEnabled(true);
                btnCleanLauncher.setText("Очистить лаунчер");
                String msg = finalForce
                        ? (freedMb > 0
                        ? "Штатный лаунчер очищен (+" + freedMb + " МБ RAM)"
                        : "Штатный лаунчер выгружен из памяти")
                        : (freedMb > 0
                        ? "Фон штатного лаунчера очищен (+" + freedMb + " МБ RAM)"
                        : "Фон штатного лаунчера очищен (удержание -> Настройки)");
                if (tvLastEvent != null) {
                    tvLastEvent.setText("Лаунчер: " + String.join(", ", targets) + " -> " + msg);
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private void openStockLauncherAppSettings() {
        List<String> targets = findInstalledStockLaunchers();
        String pkg = targets.isEmpty() ? "com.incall.apps.launcher" : targets.get(0);
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + pkg));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "Не удалось открыть настройки " + pkg, Toast.LENGTH_SHORT).show();
        }
    }

    private static long getAvailableMemoryMb(ActivityManager am) {
        if (am == null) return 0L;
        try {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.availMem / (1024L * 1024L);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean hasSuBinary() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su"};
        for (String p : paths) {
            if (new File(p).exists()) return true;
        }
        return false;
    }

    private static boolean runShellCommand(String[] cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(cmd);
            int code = p.waitFor();
            return code == 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
