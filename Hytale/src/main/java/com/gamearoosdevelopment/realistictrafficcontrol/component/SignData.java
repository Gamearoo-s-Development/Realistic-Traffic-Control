package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Sign face selection (front/back texture names from the 1.21.1 sign pack). */
public class SignData implements Component<ChunkStore> {

    public static final BuilderCodec<SignData> CODEC = BuilderCodec.builder(SignData.class, SignData::new)
            .append(new KeyedCodec<>("Front", Codec.STRING), (c, v) -> c.front = v, c -> c.front).add()
            .append(new KeyedCodec<>("Back", Codec.STRING), (c, v) -> c.back = v, c -> c.back).add()
            .build();

    public static ComponentType<ChunkStore, SignData> TYPE;

    public String front = "misc/misc1";
    public String back = "misc/misc1b";

    @Override
    public Component<ChunkStore> clone() {
        SignData c = new SignData();
        c.front = front;
        c.back = back;
        return c;
    }
}
