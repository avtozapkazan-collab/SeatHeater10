package com.changan.seatheater;

import java.util.Locale;

public final class ChanganVehicleProperties {
    private ChanganVehicleProperties() {
    }

    // Датчики температуры и качества воздуха (только чтение)
    public static final int HVAC_IN_OUT_TEMP = 0x2840191a;
    public static final int HVAC_AIR_QUALITY_IN_OUT_CAR = 0x28401902;
    public static final int HU_ENVIRONMENTAL_TEMP = 0x294034a1;
    public static final int ID_OUTSIDE_AIR_TEMP = 0x11600303; // 291505923 (CarSensorManager / CarHvacManager)

    // Системные датчики CarPropertyManager / CarSensorManager
    public static final int ID_IP_SRS_FRONT_PSG_OCCUPANCY = 557855997; // Датчик присутствия переднего пассажира (Area 0, 0/1)
    public static final int SENSOR_BODY_BATTERY_U_BATT_INFO = 557845122; // Основной вольтаж АКБ/генератора (Area 0)
    public static final int SENSOR_TYPE_CAR_VOLTAGE_STATUS = 557903971;  // Резервный вольтаж бортовой сети (Area 0)

    // Управление климатом (чтение/запись, access: 0x3)
    public static final int HVAC_POWER_ON = 0x15400510;
    public static final int HVAC_AC_ON = 0x15400505;
    public static final int HVAC_MAX_AC_ON = 0x15400506;
    public static final int HVAC_AUTO_ON = 0x1540050a;
    public static final int HVAC_RECIRC_ON = 0x15400508;
    public static final int HVAC_AUTO_RECIRC_ON = 0x15200512;
    public static final int HVAC_DUAL_ON = 0x15400509;
    public static final int HVAC_FAN_SPEED = 0x15400500;          // @Deprecated: MCU игнорирует запись
    public static final int HVAC_FAN_SPEED_ADJUST = 0x25401908;   // Реальная запись скорости (0..7)
    public static final int HVAC_FAN_SPEED_ACK = 0x15400514;      // Фактическая скорость от MCU (0..7)
    public static final int HVAC_FAN_DIRECTION = 0x15400501;
    public static final int HVAC_TEMPERATURE_SET = 0x15600503;    // Запись в Area 0x1
    public static final int HVAC_DEFROSTER = 0x13400504;          // Обдув лобового/заднего (Area 0x1/0x2, 2=ВКЛ, 1=ВЫКЛ)
    public static final int HVAC_FRONT_WINDSHIELD_WARM = 0x21403456; // Эл. подогрев лобового нитями (Area 0x1000000, 1=ВКЛ, 2=ВЫКЛ)
    public static final int HVAC_MAX_DEFROST_ON = 0x15200507;
    public static final int HVAC_SEAT_TEMPERATURE = 0x1540050b;
    public static final int HVAC_SEAT_VENTILATION = 0x15400513;
    public static final int HVAC_STEERING_WHEEL_HEAT = 0x1140050d;
    public static final int HVAC_ION_GENERATOR_ON = 0x21401909;
    public static final int HVAC_AUTO_DEFOG_SWITCH = 0x21403412;
    public static final int HVAC_DISPLAY_REQ = 0x21401907;        // Событие штатного табло климата
    public static final int ENGINE_COOLAN_TEMPERATURE = 0x21403200; // ОЖ мотора ((raw * 0.75) - 48)

    // AreaId (HEX)
    public static final int AREA_GLOBAL = 0x0;
    public static final int AREA_VEHICLE_GLOBAL = 0x1000000;      // VEHICLE_AREA_TYPE_GLOBAL из HAL дампа
    public static final int AREA_CABIN = 0x1;
    public static final int AREA_OUTSIDE = 0x2;
    public static final int AREA_OUTSIDE_ALT = 0x4;
    public static final int AREA_DRIVER = 0x1;
    public static final int AREA_PASSENGER = 0x4;
    public static final int AREA_REAR_LEFT = 16;                    // 0x10 (car_dump: 356517131 supportedArea 16)
    public static final int AREA_REAR_RIGHT = 64;                   // 0x40 (car_dump: 356517131 supportedArea 64)
    public static final int AREA_FRONT_ROW = 0xf;
    public static final int AREA_WINDSHIELD_FRONT = 0x1;
    public static final int AREA_WINDSHIELD_REAR = 0x2;
    public static final int AREA_ALL_HVAC = 0x75;

    // Направления обдува (HVAC_FAN_DIRECTION, подтверждено логом штатного климата)
    public static final int FAN_DIR_FACE = 1;
    public static final int FAN_DIR_FLOOR = 2;
    public static final int FAN_DIR_FACE_FLOOR = 3;
    public static final int FAN_DIR_DEFROST = 4;
    public static final int FAN_DIR_DEFROST_FLOOR = 5;

    // 255 означает неактивный датчик / ГУ на столе без CAN-шины
    public static final int INVALID_TEMP_SENTINEL = 255;

    // Реальный диапазон штатного климата (17.5 = LO .. 32.5 = HI)
    public static final float TEMP_MIN_C = 17.5f;
    public static final float TEMP_MAX_C = 32.5f;
    public static final float TEMP_STEP_C = 0.5f;

    public static final int FAN_SPEED_MIN = 0;
    public static final int FAN_SPEED_MAX = 7;
    public static final int FAN_ADJUST_STEP_UP = 9;   // AirVolumeView '+' -> 0x25401908
    public static final int FAN_ADJUST_STEP_DOWN = 10; // AirVolumeView '-' -> 0x25401908

    public static final String DEEP_LINK_STOCK_CLIMATE = "ac://pull.air.changan/index";
    public static final String PKG_STOCK_CLIMATE = "com.incall.apps.airconditioner";
    public static final String PKG_FALLBACK_CLIMATE = "com.wt.airconditioner";

    public static final int[] ALL_OBSERVED_PROPERTIES = {
            HVAC_IN_OUT_TEMP,
            HVAC_AIR_QUALITY_IN_OUT_CAR,
            ENGINE_COOLAN_TEMPERATURE,
            HVAC_DISPLAY_REQ,
            HVAC_POWER_ON,
            HVAC_AC_ON,
            HVAC_MAX_AC_ON,
            HVAC_AUTO_ON,
            HVAC_RECIRC_ON,
            HVAC_AUTO_RECIRC_ON,
            HVAC_DUAL_ON,
            HVAC_FAN_SPEED,
            HVAC_FAN_SPEED_ADJUST,
            HVAC_FAN_SPEED_ACK,
            HVAC_FAN_DIRECTION,
            HVAC_TEMPERATURE_SET,
            HVAC_DEFROSTER,
            HVAC_FRONT_WINDSHIELD_WARM,
            HVAC_MAX_DEFROST_ON,
            HVAC_SEAT_TEMPERATURE,
            HVAC_SEAT_VENTILATION,
            HVAC_STEERING_WHEEL_HEAT,
            HVAC_ION_GENERATOR_ON,
            HVAC_AUTO_DEFOG_SWITCH,
            ID_IP_SRS_FRONT_PSG_OCCUPANCY,
            SENSOR_BODY_BATTERY_U_BATT_INFO,
            SENSOR_TYPE_CAR_VOLTAGE_STATUS
    };

    public static final int[] EXTRA_CAR_PROPERTY_SENSORS = {
            ID_IP_SRS_FRONT_PSG_OCCUPANCY,
            SENSOR_BODY_BATTERY_U_BATT_INFO,
            SENSOR_TYPE_CAR_VOLTAGE_STATUS
    };

    public static Float decodeInOutTemp(int raw) {
        if (raw < 0 || raw >= INVALID_TEMP_SENTINEL) {
            return null;
        }
        float decoded = (raw * 0.5f) - 40.0f;
        if (decoded < -50.0f || decoded > 75.0f) {
            return null;
        }
        return decoded;
    }

    public static Integer decodeCoolantTemp(int raw) {
        if (raw < 0 || raw >= INVALID_TEMP_SENTINEL) {
            return null;
        }
        int decoded = Math.round((raw * 0.75f) - 48.0f);
        if (decoded < -48 || decoded > 145) {
            return null;
        }
        return decoded;
    }

    public static String formatTempInt(Integer temp) {
        if (temp == null || temp == INVALID_TEMP_SENTINEL) {
            return "--°C";
        }
        return temp + "°C";
    }

    public static String formatSensorTemp(Float temp) {
        if (temp == null || Math.round(temp) == INVALID_TEMP_SENTINEL) {
            return "--°C";
        }
        if (Math.abs(temp - Math.round(temp)) < 0.05f) {
            return Math.round(temp) + "°C";
        }
        return String.format(Locale.US, "%.1f°C", temp);
    }

    public static String formatTempSet(Float temp) {
        if (temp == null || Math.round(temp) == INVALID_TEMP_SENTINEL || temp < 10.0f || temp > 40.0f) {
            return "--.-°C";
        }
        if (temp <= TEMP_MIN_C) return "LO";
        if (temp >= TEMP_MAX_C) return "HI";
        return String.format(Locale.US, "%.1f°C", temp);
    }

    public static String formatAirQuality(Integer value) {
        if (value == null || value == INVALID_TEMP_SENTINEL || value < 0) {
            return "--";
        }
        return String.valueOf(value);
    }

    public static Float decodeBoardVoltage(int raw) {
        if (raw <= 0 || raw == INVALID_TEMP_SENTINEL || raw == 65535) {
            return null;
        }
        float volts;
        if (raw > 1000) {
            volts = raw / 1000.0f;
        } else if (raw > 50) {
            volts = raw / 10.0f;
        } else {
            volts = (float) raw;
        }
        if (volts < 4.0f || volts > 32.0f) {
            return null;
        }
        return Math.round(volts * 10.0f) / 10.0f;
    }

    public static String formatBoardVoltage(Float volts) {
        if (volts == null || volts <= 0.0f) {
            return "--.- V";
        }
        return String.format(Locale.US, "%.1f V", volts);
    }

    public static String hex(int id) {
        return "0x" + Integer.toHexString(id);
    }
}
