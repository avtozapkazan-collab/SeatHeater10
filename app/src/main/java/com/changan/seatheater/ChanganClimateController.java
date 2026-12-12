package com.changan.seatheater;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChanganClimateController {
    private static final String TAG = "ChanganClimateCtrl";
    private static final int STATUS_AVAILABLE = 0;

    public interface Listener {
        void onClimateStateChanged(ClimateState state);
    }

    private static volatile ChanganClimateController instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final Object lock = new Object();

    private final ClimateState state = new ClimateState();
    private int retainCount = 0;

    private Object carObj;

    // 1. CarHvacManager ("hvac") — основной канал, как в рабочем Seatheat.apk
    private Object hvacManagerObj;
    private Object hvacCallbackProxy;
    private Method mHvacRegisterCallback;
    private Method mHvacUnregisterCallback;
    private Method mHvacGetPropertyList;
    private Method mHvacGetInt;
    private Method mHvacGetFloat;
    private Method mHvacGetBoolean;
    private Method mHvacSetInt;
    private Method mHvacSetFloat;
    private Method mHvacSetBoolean;

    // 2. CarVendorExtensionManager ("vendor_extension")
    private Object vendorManagerObj;
    private Object vendorCallbackProxy;
    private Method mVendorRegisterCallback;
    private Method mVendorUnregisterCallback;
    private Method mVendorGetProperties;

    // 3. CarSensorManager ("sensor")
    private Object sensorManagerObj;
    private Object sensorListenerProxy;
    private Method mSensorRegisterListener;
    private Method mSensorUnregisterListener;
    private Method mSensorGetLatestEvent;
    private Field fSensorType;
    private Field fSensorFloatValues;
    private Field fSensorIntValues;

    // 4. CarPropertyManager ("property") — резервный канал, если CarHvacManager не подключился
    private Object propertyManagerObj;
    private Object propertyCallbackProxy;
    private Method mPropRegisterCallback;
    private Method mPropUnregisterCallback;
    private Method mPropGetPropertyList;
    private Method mPropGetProperty;
    private Method mPropSetIntProperty;
    private Method mPropSetFloatProperty;
    private Method mPropSetBooleanProperty;

    private boolean callbacksRegistered = false;
    private int singleZoneTempArea = ChanganVehicleProperties.AREA_DRIVER;
    private Float maxAcPrevTemp = null;
    private int maxAcPrevFan = 2;
    private int maxAcPrevDir = ChanganVehicleProperties.FAN_DIR_FACE;
    private boolean maxAcPrevAc = false;
    private boolean maxAcPrevRecirc = false;
    private boolean maxAcCompositeApplied = false;
    private int fanAdjustGeneration = 0;

    // Кэш reflection-методов android.car.Car и CarPropertyValue
    private Method mCarConnect;
    private Method mCarDisconnect;
    private Method mCarIsConnected;
    private Method mCarGetCarManager;

    private Method mValGetPropId;
    private Method mValGetAreaId;
    private Method mValGetStatus;
    private Method mValGetValue;

    private ChanganClimateController(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public static ChanganClimateController getInstance(Context context) {
        if (instance == null) {
            synchronized (ChanganClimateController.class) {
                if (instance == null) {
                    instance = new ChanganClimateController(context);
                }
            }
        }
        return instance;
    }

    public ClimateState getCurrentState() {
        synchronized (lock) {
            return state.copy();
        }
    }

    public void retain(Listener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
        boolean shouldConnect;
        synchronized (lock) {
            retainCount++;
            shouldConnect = (retainCount == 1) || (carObj == null);
        }
        if (shouldConnect) {
            connect();
        } else {
            notifyListener(listener);
        }
    }

    public void release(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
        boolean shouldDisconnect;
        synchronized (lock) {
            if (retainCount > 0) retainCount--;
            shouldDisconnect = (retainCount == 0);
        }
        if (shouldDisconnect) {
            disconnect();
        }
    }

    private final ServiceConnection carConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            ioExecutor.execute(() -> {
                Object currentCar;
                synchronized (lock) {
                    currentCar = carObj;
                }
                if (currentCar == null || mCarGetCarManager == null) return;

                try {
                    initCarPropertyValueReflection();
                } catch (Throwable t) {
                    Log.e(TAG, "CarPropertyValue reflection error", t);
                    updateConnection(
                            ClimateState.ConnectionStatus.UNAVAILABLE,
                            "Ошибка android.car.hardware.CarPropertyValue",
                            safeMsg(unwrapCause(t))
                    );
                    return;
                }

                String hvacError = null;
                boolean hvacConnected = false;

                // 1) Основной канал: CarHvacManager ("hvac") — изолированный try/catch
                try {
                    Object hvacMgr = invokeUnwrapped(mCarGetCarManager, currentCar, "hvac");
                    if (hvacMgr != null) {
                        initHvacManagerReflection(hvacMgr);
                        synchronized (lock) {
                            hvacManagerObj = hvacMgr;
                        }
                        if (hvacCallbackProxy != null && mHvacRegisterCallback != null) {
                            invokeUnwrapped(mHvacRegisterCallback, hvacMgr, hvacCallbackProxy);
                        }
                        int hvacProps = detectHvacProperties(hvacMgr);
                        hvacConnected = true;
                        synchronized (lock) {
                            callbacksRegistered = true;
                            state.connectionStatus = ClimateState.ConnectionStatus.CONNECTED;
                            state.statusMessage = "CarHvacManager подключён";
                            state.lastEventLog = "CarHvacManager: свойств " + hvacProps;
                        }
                        notifyAllListeners();
                    }
                } catch (Throwable t) {
                    Throwable cause = unwrapCause(t);
                    hvacError = safeMsg(cause);
                    Log.w(TAG, "CarHvacManager init failed: " + hvacError, cause);
                    synchronized (lock) {
                        hvacManagerObj = null;
                    }
                }

                // 2) Канал внешних датчиков: CarSensorManager ("sensor") — изолированный try/catch
                try {
                    Object sensorMgr = invokeUnwrapped(mCarGetCarManager, currentCar, "sensor");
                    if (sensorMgr != null) {
                        initSensorManagerReflection(sensorMgr);
                        synchronized (lock) {
                            sensorManagerObj = sensorMgr;
                        }
                        registerOutsideTempSensor(sensorMgr);
                    }
                } catch (Throwable t) {
                    Log.d(TAG, "CarSensorManager skip: " + safeMsg(unwrapCause(t)));
                }

                // 3) Канал расширений Changan: CarVendorExtensionManager ("vendor_extension") — изолированный try/catch
                try {
                    Object vendorMgr = invokeUnwrapped(mCarGetCarManager, currentCar, "vendor_extension");
                    if (vendorMgr != null) {
                        initVendorManagerReflection(vendorMgr);
                        synchronized (lock) {
                            vendorManagerObj = vendorMgr;
                        }
                        if (vendorCallbackProxy != null && mVendorRegisterCallback != null) {
                            invokeUnwrapped(mVendorRegisterCallback, vendorMgr, vendorCallbackProxy);
                        }
                    }
                } catch (Throwable t) {
                    Log.d(TAG, "CarVendorExtensionManager skip: " + safeMsg(unwrapCause(t)));
                }

                // 4) Резерв: CarPropertyManager ("property"), если CarHvacManager не поднялся
                if (!hvacConnected) {
                    try {
                        Object propMgr = invokeUnwrapped(mCarGetCarManager, currentCar, "property");
                        if (propMgr != null) {
                            initPropertyManagerReflection(propMgr);
                            synchronized (lock) {
                                propertyManagerObj = propMgr;
                                state.connectionStatus = ClimateState.ConnectionStatus.CONNECTED;
                                state.statusMessage = "CarPropertyManager подключён";
                                state.lastEventLog = "Подписка на свойства Changan HVAC...";
                            }
                            detectTempAreaIdFromPropertyManager(propMgr);
                            notifyAllListeners();
                            registerAllPropertyCallbacks(propMgr);
                            syncAllInitialValues();
                            return;
                        }
                    } catch (Throwable t) {
                        Throwable cause = unwrapCause(t);
                        if (cause instanceof SecurityException) {
                            handleSecurityException("CarHvac + CarPropertyManager", (SecurityException) cause);
                            return;
                        }
                        updateConnection(
                                ClimateState.ConnectionStatus.UNAVAILABLE,
                                "Ошибка CarService: " + safeMsg(cause),
                                (hvacError != null ? "HVAC: " + hvacError + " | " : "") + safeMsg(cause)
                        );
                        return;
                    }

                    if (hvacError != null) {
                        handleSecurityException("CarHvacManager", new SecurityException(hvacError));
                    } else {
                        updateConnection(
                                ClimateState.ConnectionStatus.UNAVAILABLE,
                                "CarHvacManager и CarPropertyManager недоступны",
                                "getCarManager(\"hvac\") вернул null"
                        );
                    }
                    return;
                }

                // Чтение начальных значений через CarHvacManager + CarSensorManager
                syncAllInitialValues();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (lock) {
                hvacManagerObj = null;
                vendorManagerObj = null;
                sensorManagerObj = null;
                propertyManagerObj = null;
                hvacCallbackProxy = null;
                vendorCallbackProxy = null;
                sensorListenerProxy = null;
                propertyCallbackProxy = null;
                callbacksRegistered = false;
                state.connectionStatus = ClimateState.ConnectionStatus.DISCONNECTED;
                state.statusMessage = "CarService отключён";
            }
            notifyAllListeners();
        }
    };

    private void connect() {
        synchronized (lock) {
            if (carObj != null) {
                return;
            }
            state.connectionStatus = ClimateState.ConnectionStatus.CONNECTING;
            state.statusMessage = "Подключение к CarService...";
        }
        notifyAllListeners();

        ioExecutor.execute(() -> {
            try {
                Class<?> carClass = Class.forName("android.car.Car");
                mCarConnect = carClass.getMethod("connect");
                mCarDisconnect = carClass.getMethod("disconnect");
                mCarIsConnected = carClass.getMethod("isConnected");
                mCarGetCarManager = carClass.getMethod("getCarManager", String.class);

                Method createCarWithConn = carClass.getMethod("createCar", Context.class, ServiceConnection.class);
                Object created = invokeUnwrapped(createCarWithConn, null, appContext, carConnection);
                if (created == null) {
                    updateConnection(
                            ClimateState.ConnectionStatus.UNAVAILABLE,
                            "Car.createCar() недоступен на этом устройстве",
                            "Системный android.car.jar вернул null"
                    );
                    return;
                }
                synchronized (lock) {
                    carObj = created;
                }
                invokeUnwrapped(mCarConnect, created);
            } catch (ClassNotFoundException cnfe) {
                updateConnection(
                        ClimateState.ConnectionStatus.UNAVAILABLE,
                        "Нет системной библиотеки android.car",
                        "Устройство без android.car.jar"
                );
            } catch (Throwable t) {
                Throwable cause = unwrapCause(t);
                if (cause instanceof SecurityException) {
                    handleSecurityException("Car.createCar", (SecurityException) cause);
                } else {
                    Log.e(TAG, "Car connect failed", cause);
                    updateConnection(
                            ClimateState.ConnectionStatus.UNAVAILABLE,
                            "Не удалось подключиться к CarService",
                            safeMsg(cause)
                    );
                }
            }
        });
    }

    private void disconnect() {
        Object hvacMgr;
        Object hvacProxy;
        Method hvacUnreg;

        Object vendorMgr;
        Object vendorProxy;
        Method vendorUnreg;

        Object sensorMgr;
        Object sensorProxy;
        Method sensorUnreg;

        Object propMgr;
        Object propProxy;
        Method propUnreg;

        Object currentCar;
        Method disconn;
        Method isConn;

        synchronized (lock) {
            hvacMgr = hvacManagerObj;
            hvacProxy = hvacCallbackProxy;
            hvacUnreg = mHvacUnregisterCallback;

            vendorMgr = vendorManagerObj;
            vendorProxy = vendorCallbackProxy;
            vendorUnreg = mVendorUnregisterCallback;

            sensorMgr = sensorManagerObj;
            sensorProxy = sensorListenerProxy;
            sensorUnreg = mSensorUnregisterListener;

            propMgr = propertyManagerObj;
            propProxy = propertyCallbackProxy;
            propUnreg = mPropUnregisterCallback;

            currentCar = carObj;
            disconn = mCarDisconnect;
            isConn = mCarIsConnected;

            hvacManagerObj = null;
            vendorManagerObj = null;
            sensorManagerObj = null;
            propertyManagerObj = null;
            hvacCallbackProxy = null;
            vendorCallbackProxy = null;
            sensorListenerProxy = null;
            propertyCallbackProxy = null;
            carObj = null;
            callbacksRegistered = false;
            state.connectionStatus = ClimateState.ConnectionStatus.DISCONNECTED;
            state.statusMessage = "CarService отключён";
        }

        safeInvoke(hvacUnreg, hvacMgr, hvacProxy);
        safeInvoke(vendorUnreg, vendorMgr, vendorProxy);
        safeInvoke(sensorUnreg, sensorMgr, sensorProxy);
        safeInvoke(propUnreg, propMgr, propProxy);

        if (currentCar != null && disconn != null) {
            try {
                boolean connected = isConn == null || Boolean.TRUE.equals(isConn.invoke(currentCar));
                if (connected) {
                    disconn.invoke(currentCar);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void initCarPropertyValueReflection() throws Exception {
        if (mValGetPropId != null) return;
        Class<?> valClass = Class.forName("android.car.hardware.CarPropertyValue");
        mValGetPropId = valClass.getMethod("getPropertyId");
        mValGetAreaId = valClass.getMethod("getAreaId");
        mValGetStatus = valClass.getMethod("getStatus");
        mValGetValue = valClass.getMethod("getValue");
    }

    private void initHvacManagerReflection(Object hvacMgr) throws Exception {
        Class<?> cls = hvacMgr.getClass();
        mHvacGetPropertyList = findMethodOrNull(cls, "getPropertyList");
        mHvacGetInt = findMethodOrNull(cls, "getIntProperty", int.class, int.class);
        mHvacGetFloat = findMethodOrNull(cls, "getFloatProperty", int.class, int.class);
        mHvacGetBoolean = findMethodOrNull(cls, "getBooleanProperty", int.class, int.class);
        mHvacSetInt = findMethodOrNull(cls, "setIntProperty", int.class, int.class, int.class);
        mHvacSetFloat = findMethodOrNull(cls, "setFloatProperty", int.class, int.class, float.class);
        mHvacSetBoolean = findMethodOrNull(cls, "setBooleanProperty", int.class, int.class, boolean.class);

        Class<?> cbIface = findInterfaceOrNull("android.car.hardware.hvac.CarHvacManager$CarHvacEventCallback");
        if (cbIface != null) {
            mHvacRegisterCallback = findMethodOrNull(cls, "registerCallback", cbIface);
            mHvacUnregisterCallback = findMethodOrNull(cls, "unregisterCallback", cbIface);
            hvacCallbackProxy = Proxy.newProxyInstance(
                    cbIface.getClassLoader(),
                    new Class<?>[]{cbIface},
                    (proxy, method, args) -> {
                        String mName = method.getName();
                        if ("onChangeEvent".equals(mName) && args != null && args.length >= 1 && args[0] != null) {
                            applyPropertyValue(args[0]);
                        } else if ("onErrorEvent".equals(mName) && args != null && args.length >= 2) {
                            int propId = ((Number) args[0]).intValue();
                            int zone = ((Number) args[1]).intValue();
                            recordErrorEvent("HVAC", propId, zone);
                        }
                        return null;
                    }
            );
        }
    }

    private void initVendorManagerReflection(Object vendorMgr) {
        Class<?> cls = vendorMgr.getClass();
        mVendorGetProperties = findMethodOrNull(cls, "getProperties");
        Class<?> cbIface = findInterfaceOrNull("android.car.hardware.CarVendorExtensionManager$CarVendorExtensionCallback");
        if (cbIface != null) {
            mVendorRegisterCallback = findMethodOrNull(cls, "registerCallback", cbIface);
            mVendorUnregisterCallback = findMethodOrNull(cls, "unregisterCallback", cbIface);
            vendorCallbackProxy = Proxy.newProxyInstance(
                    cbIface.getClassLoader(),
                    new Class<?>[]{cbIface},
                    (proxy, method, args) -> {
                        String mName = method.getName();
                        if ("onChangeEvent".equals(mName) && args != null && args.length >= 1 && args[0] != null) {
                            applyPropertyValue(args[0]);
                        } else if ("onErrorEvent".equals(mName) && args != null && args.length >= 2) {
                            int propId = ((Number) args[0]).intValue();
                            int zone = ((Number) args[1]).intValue();
                            recordErrorEvent("Vendor", propId, zone);
                        }
                        return null;
                    }
            );
        }
    }

    private void initSensorManagerReflection(Object sensorMgr) {
        Class<?> cls = sensorMgr.getClass();
        mSensorGetLatestEvent = findMethodOrNull(cls, "getLatestSensorEvent", int.class);
        Class<?> listenerIface = findInterfaceOrNull("android.car.hardware.CarSensorManager$OnSensorChangedListener");
        if (listenerIface != null) {
            mSensorRegisterListener = findMethodOrNull(cls, "registerListener", listenerIface, int.class, int.class);
            mSensorUnregisterListener = findMethodOrNull(cls, "unregisterListener", listenerIface);
            sensorListenerProxy = Proxy.newProxyInstance(
                    listenerIface.getClassLoader(),
                    new Class<?>[]{listenerIface},
                    (proxy, method, args) -> {
                        if ("onSensorChanged".equals(method.getName()) && args != null && args.length >= 1 && args[0] != null) {
                            applySensorEvent(args[0]);
                        }
                        return null;
                    }
            );
        }
        try {
            Class<?> evtClass = Class.forName("android.car.hardware.CarSensorEvent");
            fSensorType = evtClass.getField("sensorType");
            fSensorFloatValues = evtClass.getField("floatValues");
            fSensorIntValues = evtClass.getField("intValues");
        } catch (Throwable ignored) {
        }
    }

    private void registerOutsideTempSensor(Object sensorMgr) {
        if (mSensorRegisterListener != null && sensorListenerProxy != null) {
            try {
                invokeUnwrapped(mSensorRegisterListener, sensorMgr, sensorListenerProxy,
                        ChanganVehicleProperties.ID_OUTSIDE_AIR_TEMP, 1);
            } catch (Throwable ignored) {
            }
            // Стандартный SENSOR_TYPE_ENV_OUTSIDE_TEMPERATURE (12) в Android CarSensorManager
            try {
                invokeUnwrapped(mSensorRegisterListener, sensorMgr, sensorListenerProxy, 12, 1);
            } catch (Throwable ignored) {
            }
        }
    }

    private void initPropertyManagerReflection(Object mgr) {
        Class<?> mgrClass = mgr.getClass();
        mPropGetPropertyList = findMethodOrNull(mgrClass, "getPropertyList");
        mPropGetProperty = findMethodOrNull(mgrClass, "getProperty", int.class, int.class);
        mPropSetIntProperty = findMethodOrNull(mgrClass, "setIntProperty", int.class, int.class, int.class);
        mPropSetFloatProperty = findMethodOrNull(mgrClass, "setFloatProperty", int.class, int.class, float.class);
        mPropSetBooleanProperty = findMethodOrNull(mgrClass, "setBooleanProperty", int.class, int.class, boolean.class);

        Class<?> callbackIface = findInterfaceOrNull("android.car.hardware.property.CarPropertyManager$CarPropertyEventCallback");
        if (callbackIface != null) {
            mPropRegisterCallback = findMethodOrNull(mgrClass, "registerCallback", callbackIface, int.class, float.class);
            mPropUnregisterCallback = findMethodOrNull(mgrClass, "unregisterCallback", callbackIface);
        }
        if (mPropRegisterCallback == null) {
            Class<?> listenerIface = findInterfaceOrNull("android.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
            if (listenerIface != null) {
                callbackIface = listenerIface;
                mPropRegisterCallback = findMethodOrNull(mgrClass, "registerListener", listenerIface, int.class, float.class);
                mPropUnregisterCallback = findMethodOrNull(mgrClass, "unregisterListener", listenerIface);
            }
        }

        if (callbackIface != null) {
            propertyCallbackProxy = Proxy.newProxyInstance(
                    callbackIface.getClassLoader(),
                    new Class<?>[]{callbackIface},
                    (proxy, method, args) -> {
                        String mName = method.getName();
                        if ("onChangeEvent".equals(mName) && args != null && args.length >= 1 && args[0] != null) {
                            applyPropertyValue(args[0]);
                        } else if ("onErrorEvent".equals(mName) && args != null && args.length >= 2) {
                            int propId = ((Number) args[0]).intValue();
                            int zone = ((Number) args[1]).intValue();
                            recordErrorEvent("HAL", propId, zone);
                        }
                        return null;
                    }
            );
        }
    }

    private int detectHvacProperties(Object hvacMgr) {
        if (mHvacGetPropertyList == null) return 0;
        try {
            Object rawList = invokeUnwrapped(mHvacGetPropertyList, hvacMgr);
            if (!(rawList instanceof List)) return 0;
            List<?> configs = (List<?>) rawList;
            Method mGetPropId = null;
            Method mGetAreaIds = null;
            for (Object cfg : configs) {
                if (cfg == null) continue;
                if (mGetPropId == null) {
                    mGetPropId = cfg.getClass().getMethod("getPropertyId");
                    mGetAreaIds = cfg.getClass().getMethod("getAreaIds");
                }
                int propId = ((Number) mGetPropId.invoke(cfg)).intValue();
                if (propId == ChanganVehicleProperties.HVAC_TEMPERATURE_SET) {
                    int[] areas = (int[]) mGetAreaIds.invoke(cfg);
                    chooseBestTempArea(areas);
                }
            }
            return configs.size();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private void detectTempAreaIdFromPropertyManager(Object mgr) {
        if (mPropGetPropertyList == null) return;
        try {
            Object rawList = invokeUnwrapped(mPropGetPropertyList, mgr);
            if (!(rawList instanceof List)) return;
            List<?> configs = (List<?>) rawList;
            Method mGetPropId = null;
            Method mGetAreaIds = null;
            for (Object cfg : configs) {
                if (cfg == null) continue;
                if (mGetPropId == null) {
                    mGetPropId = cfg.getClass().getMethod("getPropertyId");
                    mGetAreaIds = cfg.getClass().getMethod("getAreaIds");
                }
                int propId = ((Number) mGetPropId.invoke(cfg)).intValue();
                if (propId == ChanganVehicleProperties.HVAC_TEMPERATURE_SET) {
                    int[] areas = (int[]) mGetAreaIds.invoke(cfg);
                    chooseBestTempArea(areas);
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void chooseBestTempArea(int[] areas) {
        if (areas == null || areas.length == 0) return;
        int chosen = areas[0];
        for (int a : areas) {
            if (a == ChanganVehicleProperties.AREA_DRIVER) {
                chosen = a;
                break;
            }
            if (a == ChanganVehicleProperties.AREA_FRONT_ROW) {
                chosen = a;
            }
        }
        synchronized (lock) {
            singleZoneTempArea = chosen;
        }
    }

    private void registerAllPropertyCallbacks(Object mgr) {
        synchronized (lock) {
            if (callbacksRegistered) return;
        }
        if (mPropRegisterCallback == null || propertyCallbackProxy == null) {
            synchronized (lock) {
                callbacksRegistered = true;
                state.lastEventLog = "CarPropertyManager подключён (режим опроса)";
            }
            notifyAllListeners();
            return;
        }

        int registeredCount = 0;
        int securityDeniedCount = 0;
        for (int propId : ChanganVehicleProperties.ALL_OBSERVED_PROPERTIES) {
            try {
                Object res = invokeUnwrapped(mPropRegisterCallback, mgr, propertyCallbackProxy, propId, 0.0f);
                if (res == null || Boolean.TRUE.equals(res)) {
                    registeredCount++;
                }
            } catch (Throwable t) {
                Throwable cause = unwrapCause(t);
                if (cause instanceof SecurityException) {
                    securityDeniedCount++;
                }
                Log.d(TAG, "Skip callback " + ChanganVehicleProperties.hex(propId) + ": " + safeMsg(cause));
            }
        }
        if (registeredCount == 0 && securityDeniedCount > 0) {
            handleSecurityException("registerCallback", new SecurityException("All properties denied"));
            return;
        }
        synchronized (lock) {
            callbacksRegistered = true;
            state.lastEventLog = "Подписано свойств: " + registeredCount
                    + "/" + ChanganVehicleProperties.ALL_OBSERVED_PROPERTIES.length;
        }
        notifyAllListeners();
    }

    public void syncAllInitialValues() {
        ioExecutor.execute(() -> {
            Object hvacMgr;
            Object propMgr;
            Object sensorMgr;
            int tempArea;
            synchronized (lock) {
                hvacMgr = hvacManagerObj;
                propMgr = propertyManagerObj;
                sensorMgr = sensorManagerObj;
                tempArea = singleZoneTempArea;
            }

            if (sensorMgr != null && mSensorGetLatestEvent != null) {
                readLatestSensorSafe(sensorMgr, ChanganVehicleProperties.ID_OUTSIDE_AIR_TEMP);
                readLatestSensorSafe(sensorMgr, 12);
            }

            if (hvacMgr != null) {
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_IN_OUT_TEMP, ChanganVehicleProperties.AREA_CABIN);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_IN_OUT_TEMP, ChanganVehicleProperties.AREA_OUTSIDE);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_AIR_QUALITY_IN_OUT_CAR, ChanganVehicleProperties.AREA_CABIN);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_AIR_QUALITY_IN_OUT_CAR, ChanganVehicleProperties.AREA_OUTSIDE);
                readHvacIntWithFallback(hvacMgr, ChanganVehicleProperties.ENGINE_COOLAN_TEMPERATURE,
                        ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, ChanganVehicleProperties.AREA_GLOBAL);

                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_POWER_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_MAX_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_AUTO_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_RECIRC_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacBooleanSafe(hvacMgr, ChanganVehicleProperties.HVAC_AUTO_RECIRC_ON, ChanganVehicleProperties.AREA_ALL_HVAC);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_FAN_SPEED, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_FAN_SPEED_ADJUST, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_FAN_SPEED_ACK, ChanganVehicleProperties.AREA_FRONT_ROW);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_FAN_DIRECTION, ChanganVehicleProperties.AREA_FRONT_ROW);

                readHvacFloatSafe(hvacMgr, ChanganVehicleProperties.HVAC_TEMPERATURE_SET, tempArea);
                if (tempArea != ChanganVehicleProperties.AREA_DRIVER) {
                    readHvacFloatSafe(hvacMgr, ChanganVehicleProperties.HVAC_TEMPERATURE_SET, ChanganVehicleProperties.AREA_DRIVER);
                }

                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_DEFROSTER, ChanganVehicleProperties.AREA_WINDSHIELD_FRONT);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_DEFROSTER, ChanganVehicleProperties.AREA_WINDSHIELD_REAR);
                readHvacBooleanSafe(hvacMgr, ChanganVehicleProperties.HVAC_MAX_DEFROST_ON, ChanganVehicleProperties.AREA_ALL_HVAC);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_SEAT_TEMPERATURE, ChanganVehicleProperties.AREA_DRIVER);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_SEAT_TEMPERATURE, ChanganVehicleProperties.AREA_PASSENGER);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_SEAT_VENTILATION, ChanganVehicleProperties.AREA_DRIVER);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_SEAT_VENTILATION, ChanganVehicleProperties.AREA_PASSENGER);
                readHvacIntSafe(hvacMgr, ChanganVehicleProperties.HVAC_STEERING_WHEEL_HEAT, ChanganVehicleProperties.AREA_GLOBAL);
                readHvacIntWithFallback(hvacMgr, ChanganVehicleProperties.HVAC_ION_GENERATOR_ON,
                        ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, ChanganVehicleProperties.AREA_GLOBAL);
                readHvacIntWithFallback(hvacMgr, ChanganVehicleProperties.HVAC_AUTO_DEFOG_SWITCH,
                        ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, ChanganVehicleProperties.AREA_GLOBAL);
                return;
            }

            if (propMgr == null || mPropGetProperty == null) return;

            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_IN_OUT_TEMP, ChanganVehicleProperties.AREA_CABIN);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_IN_OUT_TEMP, ChanganVehicleProperties.AREA_OUTSIDE);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_AIR_QUALITY_IN_OUT_CAR, ChanganVehicleProperties.AREA_CABIN);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_AIR_QUALITY_IN_OUT_CAR, ChanganVehicleProperties.AREA_OUTSIDE);
            readPropWithFallback(propMgr, ChanganVehicleProperties.ENGINE_COOLAN_TEMPERATURE,
                    ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, ChanganVehicleProperties.AREA_GLOBAL);

            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_POWER_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_MAX_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_AUTO_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_RECIRC_ON, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_AUTO_RECIRC_ON, ChanganVehicleProperties.AREA_ALL_HVAC);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_FAN_SPEED, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_FAN_SPEED_ADJUST, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_FAN_SPEED_ACK, ChanganVehicleProperties.AREA_FRONT_ROW);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_FAN_DIRECTION, ChanganVehicleProperties.AREA_FRONT_ROW);

            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_TEMPERATURE_SET, tempArea);
            if (tempArea != ChanganVehicleProperties.AREA_DRIVER) {
                readPropSafe(propMgr, ChanganVehicleProperties.HVAC_TEMPERATURE_SET, ChanganVehicleProperties.AREA_DRIVER);
            }

            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_DEFROSTER, ChanganVehicleProperties.AREA_WINDSHIELD_FRONT);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_DEFROSTER, ChanganVehicleProperties.AREA_WINDSHIELD_REAR);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_MAX_DEFROST_ON, ChanganVehicleProperties.AREA_ALL_HVAC);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_SEAT_TEMPERATURE, ChanganVehicleProperties.AREA_DRIVER);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_SEAT_TEMPERATURE, ChanganVehicleProperties.AREA_PASSENGER);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_SEAT_VENTILATION, ChanganVehicleProperties.AREA_DRIVER);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_SEAT_VENTILATION, ChanganVehicleProperties.AREA_PASSENGER);
            readPropSafe(propMgr, ChanganVehicleProperties.HVAC_STEERING_WHEEL_HEAT, ChanganVehicleProperties.AREA_GLOBAL);
            readPropWithFallback(propMgr, ChanganVehicleProperties.HVAC_ION_GENERATOR_ON,
                    ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, ChanganVehicleProperties.AREA_GLOBAL);
            readPropWithFallback(propMgr, ChanganVehicleProperties.HVAC_AUTO_DEFOG_SWITCH,
                    ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, ChanganVehicleProperties.AREA_GLOBAL);
        });
    }

    private void readHvacIntWithFallback(Object hvacMgr, int propId, int primaryArea, int fallbackArea) {
        if (!readHvacIntSafe(hvacMgr, propId, primaryArea) && fallbackArea != primaryArea) {
            readHvacIntSafe(hvacMgr, propId, fallbackArea);
        }
    }

    private boolean readHvacIntSafe(Object hvacMgr, int propId, int areaId) {
        if (mHvacGetInt == null) return false;
        try {
            Object raw = invokeUnwrapped(mHvacGetInt, hvacMgr, propId, areaId);
            if (raw != null) {
                applyDirectValue(propId, areaId, true, raw);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void readHvacFloatSafe(Object hvacMgr, int propId, int areaId) {
        if (mHvacGetFloat == null) return;
        try {
            Object raw = invokeUnwrapped(mHvacGetFloat, hvacMgr, propId, areaId);
            if (raw != null) {
                applyDirectValue(propId, areaId, true, raw);
            }
        } catch (Throwable ignored) {
        }
    }

    private void readHvacBooleanSafe(Object hvacMgr, int propId, int areaId) {
        if (mHvacGetBoolean != null) {
            try {
                Object raw = invokeUnwrapped(mHvacGetBoolean, hvacMgr, propId, areaId);
                if (raw != null) {
                    applyDirectValue(propId, areaId, true, raw);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        readHvacIntSafe(hvacMgr, propId, areaId);
    }

    private void readLatestSensorSafe(Object sensorMgr, int sensorType) {
        try {
            Object evt = invokeUnwrapped(mSensorGetLatestEvent, sensorMgr, sensorType);
            if (evt != null) {
                applySensorEvent(evt);
            }
        } catch (Throwable ignored) {
        }
    }

    private void applySensorEvent(Object sensorEvent) {
        try {
            if (fSensorType == null) return;
            int type = ((Number) fSensorType.get(sensorEvent)).intValue();
            if (type != ChanganVehicleProperties.ID_OUTSIDE_AIR_TEMP && type != 12) {
                return;
            }
            Float outside = null;
            if (fSensorFloatValues != null) {
                float[] floats = (float[]) fSensorFloatValues.get(sensorEvent);
                if (floats != null && floats.length > 0) {
                    outside = parseValidAmbientFloat(floats[0]);
                }
            }
            if (outside == null && fSensorIntValues != null) {
                int[] ints = (int[]) fSensorIntValues.get(sensorEvent);
                if (ints != null && ints.length > 0) {
                    outside = parseValidAmbientFloat(ints[0]);
                }
            }
            if (outside != null) {
                synchronized (lock) {
                    state.outsideTemp = outside;
                    state.canSensorsActive = true;
                }
                notifyAllListeners();
            }
        } catch (Throwable ignored) {
        }
    }

    private void readPropWithFallback(Object mgr, int propId, int primaryArea, int fallbackArea) {
        if (!readPropSafe(mgr, propId, primaryArea) && fallbackArea != primaryArea) {
            readPropSafe(mgr, propId, fallbackArea);
        }
    }

    private boolean readPropSafe(Object mgr, int propId, int areaId) {
        try {
            Object val = invokeUnwrapped(mPropGetProperty, mgr, propId, areaId);
            if (val != null) {
                applyPropertyValue(val);
                return true;
            }
        } catch (Throwable t) {
            Log.d(TAG, "Skip readProp " + ChanganVehicleProperties.hex(propId) + ": " + safeMsg(unwrapCause(t)));
        }
        return false;
    }

    private void applyPropertyValue(Object propValue) {
        try {
            int propId = ((Number) mValGetPropId.invoke(propValue)).intValue();
            int areaId = ((Number) mValGetAreaId.invoke(propValue)).intValue();
            int status = ((Number) mValGetStatus.invoke(propValue)).intValue();
            boolean isAvailable = (status == STATUS_AVAILABLE);
            Object raw = mValGetValue.invoke(propValue);
            applyDirectValue(propId, areaId, isAvailable, raw);
        } catch (Throwable ignored) {
        }
    }

    private void applyDirectValue(int propId, int areaId, boolean isAvailable, Object raw) {
        synchronized (lock) {
            switch (propId) {
                case ChanganVehicleProperties.HVAC_IN_OUT_TEMP: {
                    Float temp = isAvailable
                            ? ChanganVehicleProperties.decodeInOutTemp(asInt(raw, ChanganVehicleProperties.INVALID_TEMP_SENTINEL))
                            : null;
                    if (areaId == ChanganVehicleProperties.AREA_CABIN) {
                        state.cabinTemp = temp;
                    } else if (areaId == ChanganVehicleProperties.AREA_OUTSIDE
                            || areaId == ChanganVehicleProperties.AREA_OUTSIDE_ALT) {
                        if (temp != null || state.outsideTemp == null) {
                            state.outsideTemp = temp;
                        }
                    }
                    state.canSensorsActive = (state.cabinTemp != null || state.outsideTemp != null || state.coolantTemp != null);
                    break;
                }
                case ChanganVehicleProperties.ENGINE_COOLAN_TEMPERATURE: {
                    Integer coolant = isAvailable
                            ? ChanganVehicleProperties.decodeCoolantTemp(asInt(raw, ChanganVehicleProperties.INVALID_TEMP_SENTINEL))
                            : null;
                    if (coolant != null || state.coolantTemp == null) {
                        state.coolantTemp = coolant;
                    }
                    state.canSensorsActive = (state.cabinTemp != null || state.outsideTemp != null || state.coolantTemp != null);
                    break;
                }
                case ChanganVehicleProperties.ID_OUTSIDE_AIR_TEMP: {
                    Float temp = isAvailable ? parseValidAmbientFloat(raw) : null;
                    if (temp != null) {
                        state.outsideTemp = temp;
                        state.canSensorsActive = true;
                    }
                    break;
                }
                case ChanganVehicleProperties.HVAC_AIR_QUALITY_IN_OUT_CAR: {
                    Integer aq = isAvailable ? parseValidAirQuality(raw) : null;
                    if (areaId == ChanganVehicleProperties.AREA_CABIN) {
                        state.airQualityIn = aq;
                    } else if (areaId == ChanganVehicleProperties.AREA_OUTSIDE
                            || areaId == ChanganVehicleProperties.AREA_OUTSIDE_ALT) {
                        state.airQualityOut = aq;
                    }
                    break;
                }
                case ChanganVehicleProperties.HU_ENVIRONMENTAL_TEMP:
                    // Игнорируем HU_ENVIRONMENTAL_TEMP, чтобы сырые значения не портили температуру улицы
                    break;
                case ChanganVehicleProperties.HVAC_DISPLAY_REQ:
                    if (isAvailable && asInt(raw, 0) == 1) {
                        state.lastEventLog = "Табло штатного климата синхронизировано";
                    }
                    break;
                case ChanganVehicleProperties.HVAC_POWER_ON:
                    if (isAvailable) {
                        state.powerOn = (asInt(raw, 0) == 2) || (state.fanSpeedAck > 0);
                    }
                    break;
                case ChanganVehicleProperties.HVAC_AC_ON:
                    if (isAvailable) state.acOn = (asInt(raw, 0) == 2);
                    break;
                case ChanganVehicleProperties.HVAC_MAX_AC_ON:
                    if (isAvailable) state.maxAcOn = (asInt(raw, 0) == 2);
                    break;
                case ChanganVehicleProperties.HVAC_AUTO_ON:
                    if (isAvailable) state.autoOn = (asInt(raw, 0) == 2);
                    break;
                case ChanganVehicleProperties.HVAC_RECIRC_ON:
                    // В Changan: 0 = внутренняя рециркуляция ВКЛ, 1 = забор снаружи
                    if (isAvailable) state.recircOn = (asInt(raw, 1) == 0);
                    break;
                case ChanganVehicleProperties.HVAC_AUTO_RECIRC_ON:
                    if (isAvailable) state.autoRecircOn = asBoolean(raw, false);
                    break;
                case ChanganVehicleProperties.HVAC_FAN_SPEED:
                    if (isAvailable) state.fanSpeedTarget = clamp(asInt(raw, 0), 0, ChanganVehicleProperties.FAN_SPEED_MAX);
                    break;
                case ChanganVehicleProperties.HVAC_FAN_SPEED_ADJUST: {
                    if (isAvailable) {
                        int val = asInt(raw, -1);
                        if (val >= 0 && val <= ChanganVehicleProperties.FAN_SPEED_MAX) {
                            state.fanSpeedTarget = val;
                        }
                    }
                    break;
                }
                case ChanganVehicleProperties.HVAC_FAN_SPEED_ACK:
                    if (isAvailable) {
                        state.fanSpeedAck = clamp(asInt(raw, 0), 0, ChanganVehicleProperties.FAN_SPEED_MAX);
                        state.powerOn = (state.fanSpeedAck > 0);
                    }
                    break;
                case ChanganVehicleProperties.HVAC_FAN_DIRECTION:
                    if (isAvailable) state.fanDirection = asInt(raw, ChanganVehicleProperties.FAN_DIR_FACE);
                    break;
                case ChanganVehicleProperties.HVAC_TEMPERATURE_SET: {
                    if (isAvailable) {
                        Float t = parseValidSetTemp(raw);
                        if (t != null) state.targetTempSet = t;
                    }
                    break;
                }
                case ChanganVehicleProperties.HVAC_DEFROSTER:
                    if (isAvailable) {
                        boolean on = (asInt(raw, 0) == 2);
                        if (areaId == ChanganVehicleProperties.AREA_WINDSHIELD_FRONT) {
                            state.frontDefrostOn = on;
                        } else if (areaId == ChanganVehicleProperties.AREA_WINDSHIELD_REAR) {
                            state.rearDefrostOn = on;
                        }
                    }
                    break;
                case ChanganVehicleProperties.HVAC_MAX_DEFROST_ON:
                    if (isAvailable) state.maxDefrostOn = asBoolean(raw, false);
                    break;
                case ChanganVehicleProperties.HVAC_SEAT_TEMPERATURE:
                    if (isAvailable) {
                        int lvl = clamp(asInt(raw, 0), 0, 3);
                        if (areaId == ChanganVehicleProperties.AREA_DRIVER) {
                            state.driverSeatHeat = lvl;
                        } else if (areaId == ChanganVehicleProperties.AREA_PASSENGER) {
                            state.passengerSeatHeat = lvl;
                        }
                    }
                    break;
                case ChanganVehicleProperties.HVAC_SEAT_VENTILATION:
                    if (isAvailable) {
                        int lvl = clamp(asInt(raw, 0), 0, 3);
                        if (areaId == ChanganVehicleProperties.AREA_DRIVER) {
                            state.driverSeatVent = lvl;
                        } else if (areaId == ChanganVehicleProperties.AREA_PASSENGER) {
                            state.passengerSeatVent = lvl;
                        }
                    }
                    break;
                case ChanganVehicleProperties.HVAC_STEERING_WHEEL_HEAT:
                    if (isAvailable) state.steeringWheelHeat = clamp(asInt(raw, 0), -2, 2);
                    break;
                case ChanganVehicleProperties.HVAC_ION_GENERATOR_ON:
                    if (isAvailable) state.ionizerOn = (asInt(raw, 0) == 2);
                    break;
                case ChanganVehicleProperties.HVAC_AUTO_DEFOG_SWITCH:
                    if (isAvailable) state.autoDefogOn = (asInt(raw, 0) == 2);
                    break;
                default:
                    break;
            }
        }
        notifyAllListeners();
    }

    public void setPower(boolean on) {
        boolean curPower;
        int curAck;
        synchronized (lock) {
            curPower = state.powerOn;
            curAck = state.fanSpeedAck;
        }
        if (!on) {
            synchronized (lock) {
                fanAdjustGeneration++;
            }
            if (curAck > 0) {
                sendInt(ChanganVehicleProperties.HVAC_FAN_SPEED_ACK, ChanganVehicleProperties.AREA_FRONT_ROW, 0,
                        () -> {
                            state.fanSpeedTarget = 0;
                            state.fanSpeedAck = 0;
                            state.powerOn = false;
                        });
            }
            sendInt(ChanganVehicleProperties.HVAC_POWER_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 3,
                    () -> state.powerOn = false);
        } else if (!curPower) {
            sendInt(ChanganVehicleProperties.HVAC_POWER_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 3,
                    () -> state.powerOn = true);
        }
    }

    public void setAc(boolean on) {
        boolean cur;
        synchronized (lock) {
            cur = state.acOn;
        }
        if (on != cur) {
            sendInt(ChanganVehicleProperties.HVAC_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 3,
                    () -> state.acOn = on);
        }
    }

    public void setMaxAc(boolean on) {
        if (on) {
            synchronized (lock) {
                maxAcPrevTemp = state.targetTempSet != null ? state.targetTempSet : 22.0f;
                maxAcPrevFan = state.getEffectiveFanSpeed();
                maxAcPrevDir = state.fanDirection;
                maxAcPrevAc = state.acOn;
                maxAcPrevRecirc = state.recircOn;
                maxAcCompositeApplied = false;
            }
            sendInt(ChanganVehicleProperties.HVAC_MAX_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 2,
                    () -> state.maxAcOn = true);
            mainHandler.postDelayed(() -> {
                boolean needComposite;
                boolean needAc;
                boolean needRecirc;
                synchronized (lock) {
                    if (!state.maxAcOn) return;
                    needComposite = (state.fanSpeedAck < ChanganVehicleProperties.FAN_SPEED_MAX)
                            || (state.targetTempSet == null || state.targetTempSet > 18.0f);
                    needAc = !state.acOn;
                    needRecirc = !state.recircOn;
                    if (needComposite) {
                        maxAcCompositeApplied = true;
                    }
                }
                if (needComposite) {
                    setClimateTemp(ChanganVehicleProperties.TEMP_MIN_C);
                    setFanSpeed(ChanganVehicleProperties.FAN_SPEED_MAX);
                    setFanDirection(ChanganVehicleProperties.FAN_DIR_FACE);
                    if (needAc) setAc(true);
                    if (needRecirc) setRecirc(true);
                }
            }, 220L);
        } else {
            boolean shouldRestore;
            float prevTemp;
            int prevFan;
            int prevDir;
            boolean prevAc;
            boolean prevRecirc;
            synchronized (lock) {
                shouldRestore = maxAcCompositeApplied && maxAcPrevTemp != null;
                prevTemp = maxAcPrevTemp != null ? maxAcPrevTemp : 22.0f;
                prevFan = maxAcPrevFan;
                prevDir = maxAcPrevDir;
                prevAc = maxAcPrevAc;
                prevRecirc = maxAcPrevRecirc;
                maxAcCompositeApplied = false;
            }
            sendInt(ChanganVehicleProperties.HVAC_MAX_AC_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 1,
                    () -> state.maxAcOn = false);
            if (shouldRestore) {
                setClimateTemp(prevTemp);
                setFanSpeed(prevFan);
                setFanDirection(prevDir);
                setAc(prevAc);
                setRecirc(prevRecirc);
            }
        }
    }

    public void setAuto(boolean on) {
        boolean cur;
        synchronized (lock) {
            cur = state.autoOn;
        }
        if (on != cur) {
            sendInt(ChanganVehicleProperties.HVAC_AUTO_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 3,
                    () -> state.autoOn = on);
        }
    }

    public void setRecirc(boolean on) {
        boolean cur;
        synchronized (lock) {
            cur = state.recircOn;
        }
        if (on != cur) {
            sendInt(ChanganVehicleProperties.HVAC_RECIRC_ON, ChanganVehicleProperties.AREA_FRONT_ROW, 3,
                    () -> state.recircOn = on);
        }
    }

    public void setAutoRecirc(boolean on) {
        sendBoolean(ChanganVehicleProperties.HVAC_AUTO_RECIRC_ON, ChanganVehicleProperties.AREA_ALL_HVAC, on,
                () -> state.autoRecircOn = on);
    }

    public void stepFanSpeed(boolean up) {
        int nextTarget;
        synchronized (lock) {
            fanAdjustGeneration++;
            int cur = state.getEffectiveFanSpeed();
            if (!up && cur <= 0) {
                return;
            }
            nextTarget = clamp(cur + (up ? 1 : -1), ChanganVehicleProperties.FAN_SPEED_MIN, ChanganVehicleProperties.FAN_SPEED_MAX);
        }
        int opcode = up ? ChanganVehicleProperties.FAN_ADJUST_STEP_UP : ChanganVehicleProperties.FAN_ADJUST_STEP_DOWN;
        sendInt(ChanganVehicleProperties.HVAC_FAN_SPEED_ADJUST, ChanganVehicleProperties.AREA_FRONT_ROW, opcode,
                () -> {
                    state.fanSpeedTarget = nextTarget;
                    state.powerOn = (nextTarget > 0);
                });
    }

    public void setFanSpeed(int speed) {
        int clamped = clamp(speed, ChanganVehicleProperties.FAN_SPEED_MIN, ChanganVehicleProperties.FAN_SPEED_MAX);
        if (clamped == 0) {
            setPower(false);
            return;
        }
        final int gen;
        synchronized (lock) {
            gen = ++fanAdjustGeneration;
        }
        sendInt(ChanganVehicleProperties.HVAC_FAN_SPEED_ADJUST, ChanganVehicleProperties.AREA_FRONT_ROW, clamped,
                () -> {
                    state.fanSpeedTarget = clamped;
                    state.powerOn = true;
                });
        mainHandler.postDelayed(() -> runFanStepFallback(clamped, gen, ChanganVehicleProperties.FAN_SPEED_MAX), 220L);
    }

    private void runFanStepFallback(int target, int gen, int remainingSteps) {
        if (remainingSteps <= 0) return;
        int currentAck;
        synchronized (lock) {
            if (gen != fanAdjustGeneration) return;
            currentAck = state.fanSpeedAck;
        }
        if (currentAck == target) return;
        boolean up = target > currentAck;
        int opcode = up ? ChanganVehicleProperties.FAN_ADJUST_STEP_UP : ChanganVehicleProperties.FAN_ADJUST_STEP_DOWN;
        sendInt(ChanganVehicleProperties.HVAC_FAN_SPEED_ADJUST, ChanganVehicleProperties.AREA_FRONT_ROW, opcode,
                () -> {
                    state.fanSpeedTarget = target;
                    state.powerOn = true;
                });
        if (remainingSteps > 1) {
            mainHandler.postDelayed(() -> runFanStepFallback(target, gen, remainingSteps - 1), 95L);
        }
    }

    public void setFanDirection(int direction) {
        sendInt(ChanganVehicleProperties.HVAC_FAN_DIRECTION, ChanganVehicleProperties.AREA_FRONT_ROW, direction,
                () -> state.fanDirection = direction);
    }

    public void setClimateTemp(float temp) {
        float clamped = clampTemp(temp);
        int targetArea;
        synchronized (lock) {
            targetArea = singleZoneTempArea;
        }
        sendFloat(ChanganVehicleProperties.HVAC_TEMPERATURE_SET, targetArea, clamped,
                () -> state.targetTempSet = clamped);
    }

    public void setFrontDefrost(boolean on) {
        sendInt(ChanganVehicleProperties.HVAC_DEFROSTER, ChanganVehicleProperties.AREA_WINDSHIELD_FRONT, on ? 2 : 1,
                () -> state.frontDefrostOn = on);
    }

    public void setRearDefrost(boolean on) {
        sendInt(ChanganVehicleProperties.HVAC_DEFROSTER, ChanganVehicleProperties.AREA_WINDSHIELD_REAR, on ? 2 : 1,
                () -> state.rearDefrostOn = on);
    }

    public void setMaxDefrost(boolean on) {
        sendBoolean(ChanganVehicleProperties.HVAC_MAX_DEFROST_ON, ChanganVehicleProperties.AREA_ALL_HVAC, on,
                () -> state.maxDefrostOn = on);
    }

    public void setSeatHeat(int areaId, int level) {
        int clamped = clamp(level, 0, 3);
        sendInt(ChanganVehicleProperties.HVAC_SEAT_TEMPERATURE, areaId, clamped, () -> {
            if (areaId == ChanganVehicleProperties.AREA_DRIVER) {
                state.driverSeatHeat = clamped;
            } else if (areaId == ChanganVehicleProperties.AREA_PASSENGER) {
                state.passengerSeatHeat = clamped;
            }
        });
    }

    public void setSeatVent(int areaId, int level) {
        int clamped = clamp(level, 0, 3);
        sendInt(ChanganVehicleProperties.HVAC_SEAT_VENTILATION, areaId, clamped, () -> {
            if (areaId == ChanganVehicleProperties.AREA_DRIVER) {
                state.driverSeatVent = clamped;
            } else if (areaId == ChanganVehicleProperties.AREA_PASSENGER) {
                state.passengerSeatVent = clamped;
            }
        });
    }

    public void setSteeringWheelHeat(int level) {
        int clamped = clamp(level, -2, 2);
        sendInt(ChanganVehicleProperties.HVAC_STEERING_WHEEL_HEAT, ChanganVehicleProperties.AREA_GLOBAL, clamped,
                () -> state.steeringWheelHeat = clamped);
    }

    public void setIonizer(boolean on) {
        boolean cur;
        synchronized (lock) {
            cur = state.ionizerOn;
        }
        if (on != cur) {
            sendInt(ChanganVehicleProperties.HVAC_ION_GENERATOR_ON, ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, 3,
                    () -> state.ionizerOn = on);
        }
    }

    public void setAutoDefog(boolean on) {
        sendInt(ChanganVehicleProperties.HVAC_AUTO_DEFOG_SWITCH, ChanganVehicleProperties.AREA_VEHICLE_GLOBAL, on ? 2 : 1,
                () -> state.autoDefogOn = on);
    }

    private void sendInt(int propId, int areaId, int value, Runnable optimisticUpdate) {
        synchronized (lock) {
            if (optimisticUpdate != null) optimisticUpdate.run();
            state.lastEventLog = "Отправка " + ChanganVehicleProperties.hex(propId)
                    + " [Area " + ChanganVehicleProperties.hex(areaId) + "] = " + value;
        }
        notifyAllListeners();

        ioExecutor.execute(() -> {
            Object mgr;
            Method setter;
            synchronized (lock) {
                if (hvacManagerObj != null && mHvacSetInt != null) {
                    mgr = hvacManagerObj;
                    setter = mHvacSetInt;
                } else {
                    mgr = propertyManagerObj;
                    setter = mPropSetIntProperty;
                }
            }
            if (mgr == null || setter == null) return;
            try {
                invokeUnwrapped(setter, mgr, propId, areaId, value);
            } catch (Throwable t) {
                Throwable cause = unwrapCause(t);
                if (cause instanceof SecurityException) {
                    handleSecurityException("setIntProperty " + ChanganVehicleProperties.hex(propId), (SecurityException) cause);
                    return;
                }
                if (areaId == ChanganVehicleProperties.AREA_VEHICLE_GLOBAL) {
                    try {
                        invokeUnwrapped(setter, mgr, propId, ChanganVehicleProperties.AREA_GLOBAL, value);
                        return;
                    } catch (Throwable ignored) {
                    }
                }
                recordWriteError(propId, areaId, cause);
            }
        });
    }

    private void sendFloat(int propId, int areaId, float value, Runnable optimisticUpdate) {
        synchronized (lock) {
            if (optimisticUpdate != null) optimisticUpdate.run();
            state.lastEventLog = "Отправка " + ChanganVehicleProperties.hex(propId)
                    + " [Area " + ChanganVehicleProperties.hex(areaId) + "] = " + value;
        }
        notifyAllListeners();

        ioExecutor.execute(() -> {
            Object mgr;
            Method setter;
            synchronized (lock) {
                if (hvacManagerObj != null && mHvacSetFloat != null) {
                    mgr = hvacManagerObj;
                    setter = mHvacSetFloat;
                } else {
                    mgr = propertyManagerObj;
                    setter = mPropSetFloatProperty;
                }
            }
            if (mgr == null || setter == null) return;
            try {
                invokeUnwrapped(setter, mgr, propId, areaId, value);
            } catch (Throwable t) {
                Throwable cause = unwrapCause(t);
                if (cause instanceof SecurityException) {
                    handleSecurityException("setFloatProperty " + ChanganVehicleProperties.hex(propId), (SecurityException) cause);
                    return;
                }
                if (propId == ChanganVehicleProperties.HVAC_TEMPERATURE_SET
                        && areaId != ChanganVehicleProperties.AREA_DRIVER) {
                    try {
                        invokeUnwrapped(setter, mgr, propId, ChanganVehicleProperties.AREA_DRIVER, value);
                        synchronized (lock) {
                            singleZoneTempArea = ChanganVehicleProperties.AREA_DRIVER;
                        }
                        return;
                    } catch (Throwable ignored) {
                    }
                }
                recordWriteError(propId, areaId, cause);
            }
        });
    }

    private void sendBoolean(int propId, int areaId, boolean value, Runnable optimisticUpdate) {
        synchronized (lock) {
            if (optimisticUpdate != null) optimisticUpdate.run();
            state.lastEventLog = "Отправка " + ChanganVehicleProperties.hex(propId)
                    + " [Area " + ChanganVehicleProperties.hex(areaId) + "] = " + value;
        }
        notifyAllListeners();

        ioExecutor.execute(() -> {
            Object mgr;
            Method setterBool;
            Method setterInt;
            synchronized (lock) {
                if (hvacManagerObj != null) {
                    mgr = hvacManagerObj;
                    setterBool = mHvacSetBoolean;
                    setterInt = mHvacSetInt;
                } else {
                    mgr = propertyManagerObj;
                    setterBool = mPropSetBooleanProperty;
                    setterInt = mPropSetIntProperty;
                }
            }
            if (mgr == null) return;
            try {
                if (setterBool != null) {
                    invokeUnwrapped(setterBool, mgr, propId, areaId, value);
                } else if (setterInt != null) {
                    invokeUnwrapped(setterInt, mgr, propId, areaId, value ? 1 : 0);
                }
            } catch (Throwable t) {
                Throwable cause = unwrapCause(t);
                if (cause instanceof SecurityException) {
                    handleSecurityException("setBooleanProperty " + ChanganVehicleProperties.hex(propId), (SecurityException) cause);
                    return;
                }
                if (setterInt != null && setterBool != null) {
                    try {
                        invokeUnwrapped(setterInt, mgr, propId, areaId, value ? 1 : 0);
                        return;
                    } catch (Throwable ignored) {
                    }
                }
                recordWriteError(propId, areaId, cause);
            }
        });
    }

    private void recordErrorEvent(String source, int propId, int zone) {
        String msg = source + " onErrorEvent "
                + ChanganVehicleProperties.hex(propId)
                + " (Area " + ChanganVehicleProperties.hex(zone) + ")";
        synchronized (lock) {
            state.lastEventLog = msg;
        }
        notifyAllListeners();
    }

    private void handleSecurityException(String where, SecurityException se) {
        Log.e(TAG, "SecurityException at " + where, se);
        updateConnection(
                ClimateState.ConnectionStatus.SECURITY_ERROR,
                "Нет привилегированных прав CarService (SecurityException)",
                where + ": " + safeMsg(se)
        );
    }

    private void recordWriteError(int propId, int areaId, Throwable t) {
        String msg = "Ошибка записи " + ChanganVehicleProperties.hex(propId)
                + " (Area " + ChanganVehicleProperties.hex(areaId) + "): " + safeMsg(t);
        Log.w(TAG, msg, t);
        synchronized (lock) {
            state.lastEventLog = msg;
        }
        notifyAllListeners();
    }

    private void updateConnection(ClimateState.ConnectionStatus status, String message, String log) {
        synchronized (lock) {
            state.connectionStatus = status;
            state.statusMessage = message;
            state.lastEventLog = log;
        }
        notifyAllListeners();
    }

    private void notifyAllListeners() {
        ClimateState snapshot = getCurrentState();
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onClimateStateChanged(snapshot);
            }
        });
    }

    private void notifyListener(Listener listener) {
        if (listener == null) return;
        ClimateState snapshot = getCurrentState();
        mainHandler.post(() -> listener.onClimateStateChanged(snapshot));
    }

    public static boolean openStockClimateDeepLink(Context context) {
        try {
            Intent deepLink = new Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(ChanganVehicleProperties.DEEP_LINK_STOCK_CLIMATE)
            );
            deepLink.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(deepLink);
            return true;
        } catch (Throwable ignored) {
        }
        try {
            Intent fallback = context.getPackageManager()
                    .getLaunchIntentForPackage(ChanganVehicleProperties.PKG_STOCK_CLIMATE);
            if (fallback == null && !ChanganVehicleProperties.PKG_FALLBACK_CLIMATE.equals(context.getPackageName())) {
                fallback = context.getPackageManager()
                        .getLaunchIntentForPackage(ChanganVehicleProperties.PKG_FALLBACK_CLIMATE);
            }
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void safeInvoke(Method m, Object target, Object... args) {
        if (m == null || target == null) return;
        try {
            m.invoke(target, args);
        } catch (Throwable ignored) {
        }
    }

    private static Object invokeUnwrapped(Method m, Object target, Object... args) throws Throwable {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException ite) {
            throw ite.getCause() != null ? ite.getCause() : ite;
        }
    }

    private static Throwable unwrapCause(Throwable t) {
        if (t instanceof InvocationTargetException && t.getCause() != null) {
            return t.getCause();
        }
        return t;
    }

    private static Method findMethodOrNull(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getMethod(name, params);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> findInterfaceOrNull(String className) {
        try {
            Class<?> c = Class.forName(className);
            return c.isInterface() ? c : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Float parseValidAmbientFloat(Object raw) {
        if (!(raw instanceof Number)) return null;
        float val = ((Number) raw).floatValue();
        if (Math.round(val) == ChanganVehicleProperties.INVALID_TEMP_SENTINEL || val < -50.0f || val > 65.0f) {
            return null;
        }
        return Math.round(val * 2.0f) / 2.0f;
    }

    private static Integer parseValidAirQuality(Object raw) {
        if (!(raw instanceof Number)) return null;
        int val = ((Number) raw).intValue();
        if (val == ChanganVehicleProperties.INVALID_TEMP_SENTINEL || val < 0) {
            return null;
        }
        return val;
    }

    private static Float parseValidSetTemp(Object raw) {
        if (!(raw instanceof Number)) return null;
        float val = ((Number) raw).floatValue();
        if (Math.round(val) == ChanganVehicleProperties.INVALID_TEMP_SENTINEL || val < 10.0f || val > 40.0f) {
            return null;
        }
        return Math.round(val * 2.0f) / 2.0f;
    }

    private static int asInt(Object raw, int fallback) {
        if (raw instanceof Number) return ((Number) raw).intValue();
        if (raw instanceof Boolean) return ((Boolean) raw) ? 1 : 0;
        return fallback;
    }

    private static boolean asBoolean(Object raw, boolean fallback) {
        if (raw instanceof Boolean) return (Boolean) raw;
        if (raw instanceof Number) return ((Number) raw).intValue() != 0;
        return fallback;
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static float clampTemp(float temp) {
        float rounded = Math.round(temp * 2.0f) / 2.0f;
        return Math.max(ChanganVehicleProperties.TEMP_MIN_C, Math.min(ChanganVehicleProperties.TEMP_MAX_C, rounded));
    }

    private static String safeMsg(Throwable t) {
        return t != null && t.getMessage() != null ? t.getMessage() : (t != null ? t.getClass().getSimpleName() : "unknown");
    }
}
