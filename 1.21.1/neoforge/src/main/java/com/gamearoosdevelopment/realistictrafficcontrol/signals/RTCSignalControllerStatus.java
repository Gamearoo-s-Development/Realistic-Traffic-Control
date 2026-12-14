package com.gamearoosdevelopment.realistictrafficcontrol.signals;

public enum RTCSignalControllerStatus {
    OPERATIONAL,
    WAITING,
    ERROR;

    public static RTCSignalControllerStatus fromName(String name) {
        if (name == null || name.isEmpty()) {
            return ERROR;
        }
        try {
            return valueOf(name);
        } catch (IllegalArgumentException ex) {
            return ERROR;
        }
    }
}
