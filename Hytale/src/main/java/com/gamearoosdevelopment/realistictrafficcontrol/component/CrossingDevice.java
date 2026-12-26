package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Lamp, gate, wig-wag or bell driven by a crossing relay. Kind and Sound come from the block JSON. */
public class CrossingDevice implements Component<ChunkStore> {

    public static final String LAMPS = "Lamps";
    public static final String GATE = "Gate";
    public static final String WIG_WAG = "WigWag";
    public static final String BELL = "Bell";

    public static final BuilderCodec<CrossingDevice> CODEC = BuilderCodec.builder(CrossingDevice.class, CrossingDevice::new)
            .append(new KeyedCodec<>("Kind", Codec.STRING), (c, v) -> c.kind = v, c -> c.kind).add()
            .append(new KeyedCodec<>("Sound", Codec.STRING), (c, v) -> c.sound = v, c -> c.sound).add()
            .append(new KeyedCodec<>("Relay", Codec.STRING), (c, v) -> c.relay = v, c -> c.relay).add()
            .build();

    public static ComponentType<ChunkStore, CrossingDevice> TYPE;

    public String kind = LAMPS;
    public String sound = "";
    public String relay = "";

    @Override
    public Component<ChunkStore> clone() {
        CrossingDevice c = new CrossingDevice();
        c.kind = kind;
        c.sound = sound;
        c.relay = relay;
        return c;
    }
}
