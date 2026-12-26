package com.gamearoosdevelopment.realistictrafficcontrol.system;

import java.util.List;
import java.util.Map;

import com.gamearoosdevelopment.realistictrafficcontrol.component.CrossingDevice;
import com.gamearoosdevelopment.realistictrafficcontrol.component.CrossingRelay;
import com.gamearoosdevelopment.realistictrafficcontrol.component.Shunt;
import com.gamearoosdevelopment.realistictrafficcontrol.util.BlockAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.util.Pos;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.World;

/**
 * Crossing sequence: lamps and wig-wags flash as soon as the relay activates, bells ring while active, and gates
 * lower after a short warning. Gates rise when it clears; lamps keep flashing until they are fully up.
 */
public class CrossingRelaySystem extends BlockEntityTicker<CrossingRelay> {

    private static final float HOLD = 3f;
    private static final float SHUNT_POLL = 0.25f;
    private static final float FLASH = 0.6f;
    private static final float GATE_DELAY = 4f;
    private static final float GATE_STEP = 0.25f;
    private static final int GATE_CLOSED = 12;
    private static final float WIG_STEP = 0.063f;
    private static final int WIG_MAX = 14;
    private static final float DEFAULT_BELL_INTERVAL = 0.5f;
    private static final Map<String, Float> BELL_INTERVAL = Map.of(
            "SFX_RTC_Safetran_Mechanical", 0.35f,
            "SFX_RTC_Safetran_Type_1", 28.3f,
            "SFX_RTC_Wayside_Horn", 18.8f,
            "SFX_RTC_Wch_Mechanical_Bell", 32.6f);

    public CrossingRelaySystem() {
        super(CrossingRelay.TYPE);
    }

    @Override
    protected void tick(float dt, CrossingRelay relay, BlockModule.BlockStateInfo info, World world, Pos pos) {
        List<Pos> devices = Pos.decodeAll(relay.devices);

        relay.shuntTimer += dt;
        if (relay.shuntTimer >= SHUNT_POLL) {
            relay.shuntTimer = 0;
            for (Pos p : devices) {
                if (BlockAccess.component(Shunt.TYPE, world, p) != null && BlockAccess.occupied(world, p, 2.5)) {
                    relay.hold = HOLD;
                    break;
                }
            }
        }
        if (relay.hold > 0) {
            relay.hold -= dt;
        }
        boolean active = relay.manual || relay.hold > 0;
        boolean wasActive = relay.activeTime > 0;
        relay.activeTime = active ? relay.activeTime + dt : 0;

        boolean flashing = active || relay.gateIndex > 0;
        if (flashing) {
            relay.flashTimer += dt;
            if (relay.flashTimer >= FLASH) {
                relay.flashTimer -= FLASH;
                relay.flashOn = !relay.flashOn;
            }
        } else {
            relay.flashTimer = 0;
            relay.flashOn = false;
        }

        boolean gateStarted = false;
        int target = active && relay.activeTime >= GATE_DELAY ? GATE_CLOSED : 0;
        if (relay.gateIndex != target) {
            relay.gateTimer += dt;
            if (relay.gateTimer >= GATE_STEP) {
                relay.gateTimer = 0;
                gateStarted = relay.gateIndex == 0 || relay.gateIndex == GATE_CLOSED;
                relay.gateIndex += target > relay.gateIndex ? 1 : -1;
            }
        } else {
            relay.gateTimer = 0;
        }

        boolean swingEnd = false;
        if (flashing) {
            relay.wigTimer += dt;
            if (relay.wigTimer >= WIG_STEP) {
                relay.wigTimer = 0;
                relay.wigIndex += relay.wigDir;
                if (relay.wigIndex >= WIG_MAX || relay.wigIndex <= 0) {
                    relay.wigIndex = Math.max(0, Math.min(WIG_MAX, relay.wigIndex));
                    relay.wigDir = -relay.wigDir;
                    swingEnd = true;
                }
            }
        } else {
            relay.wigIndex = WIG_MAX / 2;
        }

        boolean ring = false;
        if (active) {
            relay.bellTimer -= dt;
            if (relay.bellTimer <= 0 || !wasActive) {
                relay.bellTimer = 1f;
                ring = true;
            }
        } else {
            relay.bellTimer = 0;
        }

        relay.refreshTimer += dt;
        String key = flashing + ":" + relay.flashOn + ":" + relay.gateIndex + ":" + relay.wigIndex;
        boolean apply = !key.equals(relay.lastKey) || relay.refreshTimer >= 2f;
        if (!apply && !ring && !gateStarted && !swingEnd) {
            return;
        }
        if (apply) {
            relay.lastKey = key;
            relay.refreshTimer = 0;
        }

        String lampState = flashing ? (relay.flashOn ? "Flash1" : "Flash2") : BlockAccess.DEFAULT_STATE;
        String wigState = flashing ? "S" + relay.wigIndex : BlockAccess.DEFAULT_STATE;
        String gateState = !flashing && relay.gateIndex == 0 ? BlockAccess.DEFAULT_STATE
                : "A" + relay.gateIndex + "_" + (flashing ? (relay.flashOn ? "F1" : "F2") : "O");
        boolean ringNow = ring;
        for (Pos p : devices) {
            CrossingDevice device = BlockAccess.component(CrossingDevice.TYPE, world, p);
            if (device == null) {
                continue;
            }
            switch (device.kind) {
                case CrossingDevice.LAMPS -> {
                    if (apply) {
                        world.execute(() -> BlockAccess.setState(world, p, lampState));
                    }
                }
                case CrossingDevice.WIG_WAG -> {
                    if (apply) {
                        world.execute(() -> BlockAccess.setState(world, p, wigState));
                    }
                    if (swingEnd) {
                        world.execute(() -> BlockAccess.playSound(world, "SFX_RTC_Wigwag", p));
                    }
                }
                case CrossingDevice.GATE -> {
                    if (apply) {
                        world.execute(() -> BlockAccess.setState(world, p, gateState));
                    }
                    if (gateStarted) {
                        world.execute(() -> BlockAccess.playSound(world, "SFX_RTC_Gate", p));
                    }
                }
                case CrossingDevice.BELL -> {
                    if (ringNow && !device.sound.isEmpty()) {
                        String sound = device.sound;
                        world.execute(() -> BlockAccess.playSound(world, sound, p));
                    }
                }
                default -> {
                }
            }
        }
        if (ring) {
            float interval = DEFAULT_BELL_INTERVAL;
            for (Pos p : devices) {
                CrossingDevice device = BlockAccess.component(CrossingDevice.TYPE, world, p);
                if (device != null && CrossingDevice.BELL.equals(device.kind)) {
                    interval = BELL_INTERVAL.getOrDefault(device.sound, DEFAULT_BELL_INTERVAL);
                    break;
                }
            }
            relay.bellTimer = interval;
        }
    }
}
