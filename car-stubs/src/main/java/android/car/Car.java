package android.car;

import android.content.Context;
import android.content.ServiceConnection;

public final class Car {
    public static final String PROPERTY_SERVICE = "property";
    public static final String HVAC_SERVICE = "hvac";
    public static final String SENSOR_SERVICE = "sensor";

    public static Car createCar(Context context, ServiceConnection serviceConnectionListener) {
        return null;
    }

    public static Car createCar(Context context) {
        return null;
    }

    public void connect() throws IllegalStateException {
    }

    public void disconnect() {
    }

    public boolean isConnected() {
        return false;
    }

    public Object getCarManager(String serviceName) {
        return null;
    }
}
