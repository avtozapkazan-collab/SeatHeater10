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
    public int fanDirection = ChanganVehicleProperties.FAN_DIR_FACE;

    // Целевая температура 1-зонного климата (Float)
    public Float targetTempSet = null;

    // Обдув стёкол
    public boolean frontDefrostOn = false;
    public boolean rearDefrostOn = false;
    public boolean maxDefrostOn = false;

    // Сиденья водителя и пассажира (0..3)
    public int driverSeatHeat = 0;
    public int passengerSeatHeat = 0;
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
        return fanSpeedAck > 0 ? fanSpeedAck : fanSpeedTarget;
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

        c.powerOn = this.powerOn;
        c.acOn = this.acOn;
        c.maxAcOn = this.maxAcOn;
        c.autoOn = this.autoOn;
        c.recircOn = this.recircOn;
        c.autoRecircOn = this.autoRecircOn;

        c.fanSpeedTarget = this.fanSpeedTarget;
        c.fanSpeedAck = this.fanSpeedAck;
        c.fanDirection = this.fanDirection;

        c.targetTempSet = this.targetTempSet;

        c.frontDefrostOn = this.frontDefrostOn;
        c.rearDefrostOn = this.rearDefrostOn;
        c.maxDefrostOn = this.maxDefrostOn;

        c.driverSeatHeat = this.driverSeatHeat;
        c.passengerSeatHeat = this.passengerSeatHeat;
        c.driverSeatVent = this.driverSeatVent;
        c.passengerSeatVent = this.passengerSeatVent;

        c.steeringWheelHeat = this.steeringWheelHeat;
        c.ionizerOn = this.ionizerOn;
        c.autoDefogOn = this.autoDefogOn;
        return c;
    }
}
