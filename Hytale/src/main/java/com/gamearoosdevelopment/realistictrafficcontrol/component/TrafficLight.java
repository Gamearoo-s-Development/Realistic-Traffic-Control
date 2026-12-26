package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Traffic light frame; its bulbs are driven by the linked control box. */
public class TrafficLight implements Component<ChunkStore> {

    public static final BuilderCodec<TrafficLight> CODEC = BuilderCodec.builder(TrafficLight.class, TrafficLight::new)
            .append(new KeyedCodec<>("Controller", Codec.STRING), (c, v) -> c.controller = v, c -> c.controller).add()
            .append(new KeyedCodec<>("Covered", Codec.BOOLEAN), (c, v) -> c.covered = v, c -> c.covered).add()
            .build();

    public static ComponentType<ChunkStore, TrafficLight> TYPE;

    public String controller = "";
    public boolean covered;

    @Override
    public Component<ChunkStore> clone() {
        TrafficLight c = new TrafficLight();
        c.controller = controller;
        c.covered = covered;
        return c;
    }
}
