package com.gamearoosdevelopment.realistictrafficcontrol.system;

import com.gamearoosdevelopment.realistictrafficcontrol.component.StreetLight;
import com.gamearoosdevelopment.realistictrafficcontrol.util.BlockAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.util.Pos;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.World;

public class StreetLightSystem extends BlockEntityTicker<StreetLight> {

    private static final float POLL = 2f;
    private static final double DUSK = 0.35;

    public StreetLightSystem() {
        super(StreetLight.TYPE);
    }

    @Override
    protected void tick(float dt, StreetLight light, BlockModule.BlockStateInfo info, World world, Pos pos) {
        light.timer += dt;
        if (light.timer < POLL) {
            return;
        }
        light.timer = 0;
        String state = BlockAccess.sunlight(world) < DUSK ? "On" : BlockAccess.DEFAULT_STATE;
        world.execute(() -> BlockAccess.setState(world, pos, state));
    }
}
