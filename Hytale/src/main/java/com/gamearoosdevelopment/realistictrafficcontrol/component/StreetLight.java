package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Street light that switches its lamp on at dusk. */
public class StreetLight implements Component<ChunkStore> {

    public static final BuilderCodec<StreetLight> CODEC = BuilderCodec.builder(StreetLight.class, StreetLight::new).build();

    public static ComponentType<ChunkStore, StreetLight> TYPE;

    public float timer;

    @Override
    public Component<ChunkStore> clone() {
        return new StreetLight();
    }
}
