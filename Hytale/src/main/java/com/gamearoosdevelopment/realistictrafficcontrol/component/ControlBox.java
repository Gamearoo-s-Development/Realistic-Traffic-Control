package com.gamearoosdevelopment.realistictrafficcontrol.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Traffic light control box: cycles every linked light through a two-approach intersection plan. */
public class ControlBox implements Component<ChunkStore> {

    public static final int MODE_NORMAL = 0;
    public static final int MODE_FLASH = 1;
    public static final int MODE_OFF = 2;
    public static final String[] MODE_NAMES = {"Normal cycle", "Flashing", "Off"};

    public static final BuilderCodec<ControlBox> CODEC = BuilderCodec.builder(ControlBox.class, ControlBox::new)
            .append(new KeyedCodec<>("Lights", Codec.STRING_ARRAY), (c, v) -> c.lights = v, c -> c.lights).add()
            .append(new KeyedCodec<>("Mode", Codec.INTEGER), (c, v) -> c.mode = v, c -> c.mode).add()
            .build();

    public static ComponentType<ChunkStore, ControlBox> TYPE;

    public String[] lights = new String[0];
    public int mode = MODE_NORMAL;

    public int phase;
    public float timer;
    public float flashTimer;
    public boolean flashOn;
    public boolean pedRequest;
    public float refreshTimer;
    public String lastKey = "";

    @Override
    public Component<ChunkStore> clone() {
        ControlBox c = new ControlBox();
        c.lights = lights.clone();
        c.mode = mode;
        c.phase = phase;
        c.timer = timer;
        return c;
    }
}
