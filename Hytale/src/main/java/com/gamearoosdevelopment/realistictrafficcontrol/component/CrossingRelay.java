package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Crossing relay: activated by its shunts (or manually) and drives every linked lamp, gate, wig-wag and bell. */
public class CrossingRelay implements Component<ChunkStore> {

    public static final BuilderCodec<CrossingRelay> CODEC = BuilderCodec.builder(CrossingRelay.class, CrossingRelay::new)
            .append(new KeyedCodec<>("Devices", Codec.STRING_ARRAY), (c, v) -> c.devices = v, c -> c.devices).add()
            .append(new KeyedCodec<>("Manual", Codec.BOOLEAN), (c, v) -> c.manual = v, c -> c.manual).add()
            .build();

    public static ComponentType<ChunkStore, CrossingRelay> TYPE;

    public String[] devices = new String[0];
    public boolean manual;

    public float hold;
    public float shuntTimer;
    public float activeTime;
    public float flashTimer;
    public boolean flashOn;
    public int gateIndex;
    public float gateTimer;
    public int wigIndex;
    public int wigDir = 1;
    public float wigTimer;
    public float bellTimer;
    public float refreshTimer;
    public String lastKey = "";

    @Override
    public Component<ChunkStore> clone() {
        CrossingRelay c = new CrossingRelay();
        c.devices = devices.clone();
        c.manual = manual;
        return c;
    }
}
