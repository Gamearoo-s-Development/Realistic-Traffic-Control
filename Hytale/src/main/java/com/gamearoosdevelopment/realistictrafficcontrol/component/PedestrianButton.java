package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

public class PedestrianButton implements Component<ChunkStore> {

    public static final BuilderCodec<PedestrianButton> CODEC = BuilderCodec
            .builder(PedestrianButton.class, PedestrianButton::new)
            .append(new KeyedCodec<>("Controller", Codec.STRING), (c, v) -> c.controller = v, c -> c.controller).add()
            .build();

    public static ComponentType<ChunkStore, PedestrianButton> TYPE;

    public String controller = "";

    @Override
    public Component<ChunkStore> clone() {
        PedestrianButton c = new PedestrianButton();
        c.controller = controller;
        return c;
    }
}
