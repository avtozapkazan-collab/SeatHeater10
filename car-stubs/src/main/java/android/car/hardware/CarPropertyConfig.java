package android.car.hardware;

public class CarPropertyConfig<T> {
    public int getPropertyId() {
        return 0;
    }

    public int[] getAreaIds() {
        return new int[0];
    }

    public int getAccess() {
        return 0;
    }

    public Class<T> getPropertyType() {
        return null;
    }
}
