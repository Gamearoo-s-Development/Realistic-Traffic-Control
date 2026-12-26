package com.gamearoosdevelopment.realistictrafficcontrol.system;

import java.util.ArrayList;
import java.util.List;

import com.gamearoosdevelopment.realistictrafficcontrol.RtcData;
import com.gamearoosdevelopment.realistictrafficcontrol.component.ControlBox;
import com.gamearoosdevelopment.realistictrafficcontrol.component.TrafficLight;
import com.gamearoosdevelopment.realistictrafficcontrol.component.TrafficSensor;
import com.gamearoosdevelopment.realistictrafficcontrol.util.BlockAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.util.Pos;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.World;

/**
 * Runs each control box's plan. Linked lights split into two approaches by placement yaw: north/south facing lights
 * are approach A, east/west facing are approach B. Phases: A green, A yellow, all red, B green, B yellow, all red.
 */
public class ControlBoxSystem extends BlockEntityTicker<ControlBox> {

    private static final float[] DURATION = {20f, 4f, 2f, 20f, 4f, 2f};
    private static final float PROTECTED_LEFT = 6f;
    private static final float MIN_GREEN_LEFT = 6f;
    private static final float FLASH = 0.5f;

    public ControlBoxSystem() {
        super(ControlBox.TYPE);
    }

    @Override
    protected void tick(float dt, ControlBox box, BlockModule.BlockStateInfo info, World world, Pos pos) {
        boolean flashEdge = false;
        box.flashTimer += dt;
        if (box.flashTimer >= FLASH) {
            box.flashTimer -= FLASH;
            box.flashOn = !box.flashOn;
            flashEdge = true;
        }
        box.refreshTimer += dt;

        List<Pos> lights = new ArrayList<>();
        List<Pos> sensors = new ArrayList<>();
        String[] kept = box.lights;
        for (Pos p : Pos.decodeAll(box.lights)) {
            if (BlockAccess.blockAt(world, p.x(), p.y(), p.z()) == null) {
                continue;
            }
            if (BlockAccess.component(TrafficLight.TYPE, world, p) != null) {
                lights.add(p);
            } else if (BlockAccess.component(TrafficSensor.TYPE, world, p) != null) {
                sensors.add(p);
            } else {
                kept = Pos.remove(kept, p);
            }
        }
        if (kept.length != box.lights.length) {
            box.lights = kept;
            info.markNeedsSaving();
        }

        if (box.mode == ControlBox.MODE_NORMAL) {
            box.timer += dt;
            boolean greenPhase = box.phase == 0 || box.phase == 3;
            if (greenPhase && flashEdge && DURATION[box.phase] - box.timer > MIN_GREEN_LEFT) {
                int waiting = box.phase == 0 ? 1 : 0;
                boolean request = box.pedRequest;
                for (Pos s : sensors) {
                    if (!request && group(world, s) == waiting && BlockAccess.occupied(world, s, 2.0)) {
                        request = true;
                    }
                }
                if (request) {
                    box.timer = DURATION[box.phase] - MIN_GREEN_LEFT;
                    box.pedRequest = false;
                }
            }
            if (box.timer >= DURATION[box.phase]) {
                box.timer = 0;
                box.phase = (box.phase + 1) % DURATION.length;
            }
        }

        int sigA = signalFor(box, 0);
        int sigB = signalFor(box, 1);
        String key = box.mode + ":" + sigA + ":" + sigB + ":" + box.flashOn + ":" + lights.size();
        if (key.equals(box.lastKey) && box.refreshTimer < 2f) {
            return;
        }
        box.lastKey = key;
        box.refreshTimer = 0;

        int mode = box.mode;
        boolean flashOn = box.flashOn;
        for (Pos p : lights) {
            TrafficLight light = BlockAccess.component(TrafficLight.TYPE, world, p);
            BlockType type = BlockAccess.blockAt(world, p.x(), p.y(), p.z());
            if (light == null || light.covered || type == null) {
                continue;
            }
            List<String> bulbs = RtcData.bulbs(BlockAccess.baseId(type));
            if (bulbs == null) {
                continue;
            }
            int group = group(world, p);
            int mask = Signals.mask(bulbs, group == 0 ? sigA : sigB, mode, group, flashOn);
            String state = mask == 0 ? BlockAccess.DEFAULT_STATE : "L" + mask;
            world.execute(() -> BlockAccess.setState(world, p, state));
        }
    }

    private static int group(World world, Pos p) {
        return (BlockAccess.yaw(world, p) / 90) % 2;
    }

    private static int signalFor(ControlBox box, int group) {
        if (box.mode != ControlBox.MODE_NORMAL) {
            return Signals.RED;
        }
        int greenPhase = group == 0 ? 0 : 3;
        if (box.phase == greenPhase) {
            return box.timer < PROTECTED_LEFT ? Signals.GREEN_PROTECTED : Signals.GREEN;
        }
        if (box.phase == greenPhase + 1) {
            return Signals.YELLOW;
        }
        return Signals.RED;
    }
}
