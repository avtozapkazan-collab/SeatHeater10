package com.changan.seatheater;

public class ClimateState {
    public enum ConnectionStatus {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        SECURITY_ERROR,
        UNAVAILABLE
    }

    public ConnectionStatus connectionStatus = ConnectionStatus.DISCONNECTED;
    public String statusMessage = "Подключение к CarService...";
    public String lastEventLog = "Ожидание событий CarHvacManager";
    public boolean canSensorsActive = false;

    // Датчики (null означает 255 / нет данных на столе)
    public Float cabinTemp = null;
    public Float outsideTemp = null;
    public Integer coolantTemp = null;
    public Integer airQualityIn = null;
    public Integer airQualityOut = null;

    // Датчик присутствия переднего пассажира (557855997: 0/1) и напряжение сети (557845122 / 557903971)
    public Integer frontPassengerOccupancy = null;
    public boolean passengerAutoHeatTriggered = false;
    public Float boardVoltage = null;
    public Integer boardVoltageRaw = null;
    public String boardVoltageSource = "";

    // Основные режимы климата (1-зонный климат)
    public boolean powerOn = false;
    public boolean acOn = false;
    public boolean maxAcOn = false;
    public boolean autoOn = false;
    public boolean recircOn = false;
    public boolean autoRecircOn = false;

    // Вентилятор и распределение
    public int fanSpeedTarget = 0;
    public int fanSpeedAck = 0;
    public long fanTargetLockUntilMs = 0L;
    public int fanDirection = ChanganVehicleProperties.FAN_DIR_FACE;

    // Целевая температура 1-зонного климата (Float)
    public Float targetTempSet = null;

    // Обдув и электрообогрев стёкол
    public boolean frontDefrostOn = false;
    public boolean rearDefrostOn = false;
    public boolean maxDefrostOn = false;
    public boolean windshieldHeatOn = false;

    // Сиденья (водитель=1, передний пассажир=4, задний левый=16, задний правый=64)
    public int driverSeatHeat = 0;
    public int passengerSeatHeat = 0;
    public int rearLeftSeatHeat = 0;
    public int rearRightSeatHeat = 0;
    public int driverSeatVent = 0;
    public int passengerSeatVent = 0;

    // Руль (-2..2) и доп. функции
    public int steeringWheelHeat = 0;
    public boolean ionizerOn = false;
    public boolean autoDefogOn = false;

    public Float getEffectiveOutsideTemp() {
        return outsideTemp;
    }

    public int getEffectiveFanSpeed() {
        if (fanTargetLockUntilMs > System.currentTimeMillis()) {
            return fanSpeedTarget;
        }
        return fanSpeedAck >= 0 ? fanSpeedAck : fanSpeedTarget;
    }

    public boolean hasAnySeatHeatOn() {
        return driverSeatHeat > 0
                || passengerSeatHeat > 0
                || rearLeftSeatHeat > 0
                || rearRightSeatHeat > 0;
    }

    public ClimateState copy() {
        ClimateState c = new ClimateState();
        c.connectionStatus = this.connectionStatus;
        c.statusMessage = this.statusMessage;
        c.lastEventLog = this.lastEventLog;
        c.canSensorsActive = this.canSensorsActive;

        c.cabinTemp = this.cabinTemp;
        c.outsideTemp = this.outsideTemp;
        c.coolantTemp = this.coolantTemp;
        c.airQualityIn = this.airQualityIn;
        c.airQualityOut = this.airQualityOut;

        c.frontPassengerOccupancy = this.frontPassengerOccupancy;
        c.passengerAutoHeatTriggered = this.passengerAutoHeatTriggered;
        c.boardVoltage = this.boardVoltage;
        c.boardVoltageRaw = this.boardVoltageRaw;
        c.boardVoltageSource = this.boardVoltageSource;

        c.powerOn = this.powerOn;
        c.acOn = this.acOn;
        c.maxAcOn = this.maxAcOn;
        c.autoOn = this.autoOn;
        c.recircOn = this.recircOn;
        c.autoRecircOn = this.autoRecircOn;

        c.fanSpeedTarget = this.fanSpeedTarget;
        c.fanSpeedAck = this.fanSpeedAck;
        c.fanTargetLockUntilMs = this.fanTargetLockUntilMs;
        c.fanDirection = this.fanDirection;

        c.targetTempSet = this.targetTempSet;

        c.frontDefrostOn = this.frontDefrostOn;
        c.rearDefrostOn = this.rearDefrostOn;
        c.maxDefrostOn = this.maxDefrostOn;
        c.windshieldHeatOn = this.windshieldHeatOn;

        c.driverSeatHeat = this.driverSeatHeat;
        c.passengerSeatHeat = this.passengerSeatHeat;
        c.rearLeftSeatHeat = this.rearLeftSeatHeat;
        c.rearRightSeatHeat = this.rearRightSeatHeat;
        c.driverSeatVent = this.driverSeatVent;
        c.passengerSeatVent = this.passengerSeatVent;

        c.steeringWheelHeat = this.steeringWheelHeat;
        c.ionizerOn = this.ionizerOn;
        c.autoDefogOn = this.autoDefogOn;
        return c;
    }
}
