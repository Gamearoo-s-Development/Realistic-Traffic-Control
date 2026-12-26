package com.gamearoosdevelopment.realistictrafficcontrol.system;

import java.util.List;

import com.gamearoosdevelopment.realistictrafficcontrol.component.ControlBox;

/** Maps an approach's signal aspect onto the lit-bulb mask of a traffic light frame. */
public final class Signals {

    public static final int RED = 0;
    public static final int YELLOW = 1;
    public static final int GREEN = 2;
    /** Green with a protected left arrow. */
    public static final int GREEN_PROTECTED = 3;

    private Signals() {
    }

    public static int mask(List<String> bulbs, int signal, int mode, int group, boolean flashOn) {
        int mask = 0;
        for (int i = 0; i < bulbs.size(); i++) {
            if (lit(bulbs.get(i), bulbs.size(), signal, mode, group, flashOn)) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    private static boolean lit(String bulb, int count, int signal, int mode, int group, boolean flashOn) {
        if (mode == ControlBox.MODE_OFF) {
            return false;
        }
        if (count == 1) {
            return flashOn;
        }
        boolean green = signal == GREEN || signal == GREEN_PROTECTED;
        if (mode == ControlBox.MODE_FLASH) {
            if (bulb.equals("Cross") || bulb.equals("DontCross")) {
                return false;
            }
            return flashOn && (group == 0 ? bulb.startsWith("Yellow") : bulb.startsWith("Red"));
        }
        return switch (bulb) {
            case "Red", "RedArrowLeft", "RedArrowRight", "StraightRed" -> signal == RED;
            case "Yellow", "YellowArrowLeft", "YellowArrowRight", "StraightYellow" -> signal == YELLOW;
            case "YellowArrowLeft2" -> signal == GREEN && flashOn;
            case "Green", "GreenArrowRight", "StraightGreen", "Cross" -> green;
            case "GreenArrowLeft" -> signal == GREEN_PROTECTED;
            case "DontCross" -> signal == YELLOW ? flashOn : signal == RED;
            default -> false;
        };
    }
}
