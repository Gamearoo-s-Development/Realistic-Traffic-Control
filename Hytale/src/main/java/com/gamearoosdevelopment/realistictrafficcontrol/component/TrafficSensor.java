package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Road loop sensor; when linked to a control box, a waiting vehicle or player calls its approach early. */
public class TrafficSensor implements Component<ChunkStore> {

    public static final BuilderCodec<TrafficSensor> CODEC = BuilderCodec.builder(TrafficSensor.class, TrafficSensor::new)
            .append(new KeyedCodec<>("Kind", Codec.STRING), (c, v) -> c.kind = v, c -> c.kind).add()
            .append(new KeyedCodec<>("Controller", Codec.STRING), (c, v) -> c.controller = v, c -> c.controller).add()
            .build();

    public static ComponentType<ChunkStore, TrafficSensor> TYPE;

    public String kind = "Straight";
    public String controller = "";

    @Override
    public Component<ChunkStore> clone() {
        TrafficSensor c = new TrafficSensor();
        c.kind = kind;
        c.controller = controller;
        return c;
    }
}
