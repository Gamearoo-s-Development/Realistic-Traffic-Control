package com.gamearoosdevelopment.realistictrafficcontrol.signals;

/**
 * Four-aspect railroad indication driven by the RTC-400 (Create supplies stop/caution/clear;
 * flashing yellow is RTC advance-approach from same-direction lookahead).
 */
public enum RTCSignalAspect {
    RED,
    YELLOW,
    FLASHING_YELLOW,
    GREEN;

    public boolean isPermissive() {
        return this == YELLOW || this == FLASHING_YELLOW || this == GREEN;
    }

    public boolean requiresStop() {
        return this == RED;
    }

    public static RTCSignalAspect fromName(String name) {
        if (name == null || name.isEmpty()) {
            return RED;
        }
        try {
            return valueOf(name);
        } catch (IllegalArgumentException ex) {
            return RED;
        }
    }
}
