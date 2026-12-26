package com.gamearoosdevelopment.realistictrafficcontrol;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.bson.BsonDocument;
import org.bson.BsonValue;

/** Generated block metadata (rtc_data/blocks.json from tools/convert_assets.py). */
public final class RtcData {

    private static final Map<String, List<String>> BULBS = new HashMap<>();

    private RtcData() {
    }

    static void load() {
        try (InputStream in = RtcData.class.getResourceAsStream("/rtc_data/blocks.json")) {
            if (in == null) {
                RealisticTrafficControl.get().getLogger().atWarning().log("rtc_data/blocks.json missing");
                return;
            }
            BsonDocument root = BsonDocument.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            BsonDocument lights = root.getDocument("traffic_lights", new BsonDocument());
            for (Map.Entry<String, BsonValue> e : lights.entrySet()) {
                List<String> bulbs = new ArrayList<>();
                for (BsonValue v : e.getValue().asDocument().getArray("bulbs")) {
                    bulbs.add(v.asString().getValue());
                }
                BULBS.put(e.getKey(), bulbs);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read rtc_data/blocks.json", e);
        }
    }

    /** Bulb types per slot for a traffic light block id, or null for non-lights. */
    public static List<String> bulbs(String blockId) {
        return BULBS.get(blockId);
    }
}
