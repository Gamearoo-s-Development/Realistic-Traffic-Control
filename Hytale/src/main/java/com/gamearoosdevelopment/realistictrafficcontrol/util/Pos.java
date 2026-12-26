package com.gamearoosdevelopment.realistictrafficcontrol.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Block position stored in components as "x,y,z". */
public record Pos(int x, int y, int z) {

    public String encode() {
        return x + "," + y + "," + z;
    }

    public static Pos decode(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        String[] p = s.split(",");
        if (p.length != 3) {
            return null;
        }
        try {
            return new Pos(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static List<Pos> decodeAll(String[] values) {
        List<Pos> out = new ArrayList<>();
        if (values != null) {
            for (String v : values) {
                Pos p = decode(v);
                if (p != null) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    public static String[] add(String[] values, Pos pos) {
        String key = pos.encode();
        if (values != null && Arrays.asList(values).contains(key)) {
            return values;
        }
        String[] out = values == null ? new String[1] : Arrays.copyOf(values, values.length + 1);
        out[out.length - 1] = key;
        return out;
    }

    public static String[] remove(String[] values, Pos pos) {
        if (values == null) {
            return new String[0];
        }
        String key = pos.encode();
        return Arrays.stream(values).filter(v -> !key.equals(v)).toArray(String[]::new);
    }

    @Override
    public String toString() {
        return x + ", " + y + ", " + z;
    }
}
