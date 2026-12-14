package com.gamearoosdevelopment.realistictrafficcontrol.signals;

/** Logical route assignment for a paired head at a junction. */
public enum RTCSignalRoute {
    MAIN,
    DIVERGING,
    UNASSIGNED;

    public static RTCSignalRoute fromName(String name) {
        if (name == null || name.isEmpty()) {
            return UNASSIGNED;
        }
        try {
            return valueOf(name);
        } catch (IllegalArgumentException ex) {
            return UNASSIGNED;
        }
    }
}
