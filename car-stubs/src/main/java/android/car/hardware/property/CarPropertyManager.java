package android.car.hardware.property;

import android.car.hardware.CarPropertyConfig;
import android.car.hardware.CarPropertyValue;
import java.util.Collections;
import java.util.List;

public class CarPropertyManager {
    public static final float SENSOR_RATE_ONCHANGE = 0.0f;

    public interface CarPropertyEventCallback {
        void onChangeEvent(CarPropertyValue value);
        void onErrorEvent(int propId, int zone);
    }

    public boolean registerCallback(CarPropertyEventCallback callback, int propertyId, float rate) {
        return false;
    }

    public void unregisterCallback(CarPropertyEventCallback callback) {
    }

    public void unregisterCallback(CarPropertyEventCallback callback, int propertyId) {
    }

    public List<CarPropertyConfig> getPropertyList() {
        return Collections.emptyList();
    }

    public <E> CarPropertyValue<E> getProperty(Class<E> clazz, int propId, int areaId) {
        return null;
    }

    public CarPropertyValue<?> getProperty(int propId, int areaId) {
        return null;
    }

    public int getIntProperty(int propId, int areaId) {
        return 0;
    }

    public float getFloatProperty(int propId, int areaId) {
        return 0.0f;
    }

    public boolean getBooleanProperty(int propId, int areaId) {
        return false;
    }

    public void setIntProperty(int propId, int areaId, int val) {
    }

    public void setFloatProperty(int propId, int areaId, float val) {
    }

    public void setBooleanProperty(int propId, int areaId, boolean val) {
    }
}
