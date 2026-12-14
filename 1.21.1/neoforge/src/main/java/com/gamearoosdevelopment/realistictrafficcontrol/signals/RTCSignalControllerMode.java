package com.gamearoosdevelopment.realistictrafficcontrol.signals;

public enum RTCSignalControllerMode {
    AUTOMATIC,
    SINGLE_SIGNAL,
    DUAL_SIGNAL;

    public static RTCSignalControllerMode fromName(String name) {
        if (name == null || name.isEmpty()) {
            return AUTOMATIC;
        }
        try {
            return valueOf(name);
        } catch (IllegalArgumentException ex) {
            return AUTOMATIC;
        }
    }
}
