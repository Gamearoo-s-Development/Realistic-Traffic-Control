package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Track circuit marker: anything standing on it keeps the linked relay active. */
public class Shunt implements Component<ChunkStore> {

    public static final BuilderCodec<Shunt> CODEC = BuilderCodec.builder(Shunt.class, Shunt::new)
            .append(new KeyedCodec<>("Kind", Codec.STRING), (c, v) -> c.kind = v, c -> c.kind).add()
            .append(new KeyedCodec<>("Relay", Codec.STRING), (c, v) -> c.relay = v, c -> c.relay).add()
            .build();

    public static ComponentType<ChunkStore, Shunt> TYPE;

    public String kind = "Island";
    public String relay = "";

    @Override
    public Component<ChunkStore> clone() {
        Shunt c = new Shunt();
        c.kind = kind;
        c.relay = relay;
        return c;
    }
}
