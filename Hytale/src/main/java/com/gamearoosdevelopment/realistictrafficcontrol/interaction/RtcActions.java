package com.gamearoosdevelopment.realistictrafficcontrol.interaction;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.gamearoosdevelopment.realistictrafficcontrol.component.ControlBox;
import com.gamearoosdevelopment.realistictrafficcontrol.component.CrossingDevice;
import com.gamearoosdevelopment.realistictrafficcontrol.component.CrossingRelay;
import com.gamearoosdevelopment.realistictrafficcontrol.component.PedestrianButton;
import com.gamearoosdevelopment.realistictrafficcontrol.component.Shunt;
import com.gamearoosdevelopment.realistictrafficcontrol.component.TrafficLight;
import com.gamearoosdevelopment.realistictrafficcontrol.component.TrafficSensor;
import com.gamearoosdevelopment.realistictrafficcontrol.util.BlockAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.util.Pos;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;

/** Block "use" and tool behaviour, shared by {@link UseBlockInteraction} and {@link UseToolInteraction}. */
public final class RtcActions {

    public static final String SCREWDRIVER = "RTC_Screwdriver";
    public static final String TUNER = "RTC_Crossing_Relay_Tuner";
    public static final String WIRE_CUTTER = "RTC_Wire_Cutter";
    public static final String COVER_HOOK = "RTC_Cover_Hook";

    private record Selection(String world, Pos pos) {
    }

    private static final Map<UUID, Selection> SELECTED_BOX = new ConcurrentHashMap<>();
    private static final Map<UUID, Selection> SELECTED_RELAY = new ConcurrentHashMap<>();

    private RtcActions() {
    }

    private static void tell(PlayerRef player, String text) {
        if (player != null) {
            player.sendMessage(Message.raw(text));
        }
    }

    public static void useBlock(World world, PlayerRef player, Pos pos) {
        ControlBox box = BlockAccess.component(ControlBox.TYPE, world, pos);
        if (box != null) {
            box.mode = (box.mode + 1) % ControlBox.MODE_NAMES.length;
            box.phase = 0;
            box.timer = 0;
            box.lastKey = "";
            BlockAccess.markDirty(world, pos);
            tell(player, "Control box mode: " + ControlBox.MODE_NAMES[box.mode] + " (" + box.lights.length
                    + " linked)");
            return;
        }
        CrossingRelay relay = BlockAccess.component(CrossingRelay.TYPE, world, pos);
        if (relay != null) {
            relay.manual = !relay.manual;
            BlockAccess.markDirty(world, pos);
            tell(player, relay.manual ? "Crossing relay: manually activated" : "Crossing relay: automatic (shunts)");
            return;
        }
        PedestrianButton button = BlockAccess.component(PedestrianButton.TYPE, world, pos);
        if (button != null) {
            BlockAccess.playSound(world, "SFX_RTC_Ped_Button", pos);
            Pos boxPos = Pos.decode(button.controller);
            ControlBox target = boxPos == null ? null : BlockAccess.component(ControlBox.TYPE, world, boxPos);
            if (target != null) {
                target.pedRequest = true;
                tell(player, "Wait");
            } else {
                tell(player, "This button is not linked to a control box (use a screwdriver).");
            }
            return;
        }
        TrafficLight light = BlockAccess.component(TrafficLight.TYPE, world, pos);
        if (light != null) {
            Pos boxPos = Pos.decode(light.controller);
            tell(player, boxPos == null ? "Traffic light is not linked to a control box."
                    : "Traffic light linked to control box at " + boxPos + (light.covered ? " (covered)" : ""));
        }
    }

    public static void useTool(World world, PlayerRef player, String itemId, Pos pos) {
        switch (itemId) {
            case SCREWDRIVER -> screwdriver(world, player, pos);
            case TUNER -> tuner(world, player, pos);
            case WIRE_CUTTER -> wireCutter(world, player, pos);
            case COVER_HOOK -> coverHook(world, player, pos);
            default -> {
            }
        }
    }

    private static void screwdriver(World world, PlayerRef player, Pos pos) {
        UUID id = player.getUuid();
        if (BlockAccess.component(ControlBox.TYPE, world, pos) != null) {
            SELECTED_BOX.put(id, new Selection(world.getName(), pos));
            BlockAccess.playSound(world, "SFX_RTC_Screwdriver", pos);
            tell(player, "Control box selected at " + pos + ". Use the screwdriver on lights, buttons and sensors.");
            return;
        }
        TrafficLight light = BlockAccess.component(TrafficLight.TYPE, world, pos);
        PedestrianButton button = BlockAccess.component(PedestrianButton.TYPE, world, pos);
        TrafficSensor sensor = BlockAccess.component(TrafficSensor.TYPE, world, pos);
        if (light == null && button == null && sensor == null) {
            tell(player, "Use the screwdriver on a control box first, then on traffic lights.");
            return;
        }
        Selection sel = SELECTED_BOX.get(id);
        ControlBox box = sel == null || !sel.world().equals(world.getName()) ? null
                : BlockAccess.component(ControlBox.TYPE, world, sel.pos());
        if (box == null) {
            tell(player, "No control box selected. Use the screwdriver on a control box first.");
            return;
        }
        String boxKey = sel.pos().encode();
        if (light != null) {
            unlinkLight(world, pos, light);
            light.controller = boxKey;
            box.lights = Pos.add(box.lights, pos);
        } else if (sensor != null) {
            sensor.controller = boxKey;
            box.lights = Pos.add(box.lights, pos);
        } else {
            button.controller = boxKey;
        }
        box.lastKey = "";
        BlockAccess.markDirty(world, pos);
        BlockAccess.markDirty(world, sel.pos());
        BlockAccess.playSound(world, "SFX_RTC_Screwdriver", pos);
        tell(player, "Linked to control box at " + sel.pos() + " (" + box.lights.length + " linked).");
    }

    private static void tuner(World world, PlayerRef player, Pos pos) {
        UUID id = player.getUuid();
        if (BlockAccess.component(CrossingRelay.TYPE, world, pos) != null) {
            SELECTED_RELAY.put(id, new Selection(world.getName(), pos));
            tell(player, "Crossing relay selected at " + pos + ". Use the tuner on lamps, gates, bells and shunts.");
            return;
        }
        CrossingDevice device = BlockAccess.component(CrossingDevice.TYPE, world, pos);
        Shunt shunt = BlockAccess.component(Shunt.TYPE, world, pos);
        if (device == null && shunt == null) {
            tell(player, "Use the tuner on a crossing relay first, then on crossing devices.");
            return;
        }
        Selection sel = SELECTED_RELAY.get(id);
        CrossingRelay relay = sel == null || !sel.world().equals(world.getName()) ? null
                : BlockAccess.component(CrossingRelay.TYPE, world, sel.pos());
        if (relay == null) {
            tell(player, "No crossing relay selected. Use the tuner on a crossing relay first.");
            return;
        }
        if (device != null) {
            device.relay = sel.pos().encode();
        } else {
            shunt.relay = sel.pos().encode();
        }
        relay.devices = Pos.add(relay.devices, pos);
        relay.lastKey = "";
        BlockAccess.markDirty(world, pos);
        BlockAccess.markDirty(world, sel.pos());
        tell(player, "Linked to crossing relay at " + sel.pos() + " (" + relay.devices.length + " devices).");
    }

    private static void wireCutter(World world, PlayerRef player, Pos pos) {
        TrafficLight light = BlockAccess.component(TrafficLight.TYPE, world, pos);
        if (light != null) {
            unlinkLight(world, pos, light);
            light.controller = "";
            BlockAccess.markDirty(world, pos);
            BlockAccess.setState(world, pos, light.covered ? "Covered" : BlockAccess.DEFAULT_STATE);
            tell(player, "Traffic light unlinked.");
            return;
        }
        TrafficSensor sensor = BlockAccess.component(TrafficSensor.TYPE, world, pos);
        if (sensor != null) {
            Pos boxPos = Pos.decode(sensor.controller);
            ControlBox box = boxPos == null ? null : BlockAccess.component(ControlBox.TYPE, world, boxPos);
            if (box != null) {
                box.lights = Pos.remove(box.lights, pos);
                BlockAccess.markDirty(world, boxPos);
            }
            sensor.controller = "";
            BlockAccess.markDirty(world, pos);
            tell(player, "Sensor unlinked.");
            return;
        }
        PedestrianButton button = BlockAccess.component(PedestrianButton.TYPE, world, pos);
        if (button != null) {
            button.controller = "";
            BlockAccess.markDirty(world, pos);
            tell(player, "Button unlinked.");
            return;
        }
        CrossingDevice device = BlockAccess.component(CrossingDevice.TYPE, world, pos);
        Shunt shunt = BlockAccess.component(Shunt.TYPE, world, pos);
        if (device != null || shunt != null) {
            Pos relayPos = Pos.decode(device != null ? device.relay : shunt.relay);
            CrossingRelay relay = relayPos == null ? null : BlockAccess.component(CrossingRelay.TYPE, world, relayPos);
            if (relay != null) {
                relay.devices = Pos.remove(relay.devices, pos);
                BlockAccess.markDirty(world, relayPos);
            }
            if (device != null) {
                device.relay = "";
            } else {
                shunt.relay = "";
            }
            BlockAccess.markDirty(world, pos);
            BlockAccess.setState(world, pos, BlockAccess.DEFAULT_STATE);
            tell(player, "Crossing device unlinked.");
            return;
        }
        ControlBox box = BlockAccess.component(ControlBox.TYPE, world, pos);
        if (box != null) {
            tell(player, "Control box has " + box.lights.length + " linked lights and sensors.");
            return;
        }
        CrossingRelay relay = BlockAccess.component(CrossingRelay.TYPE, world, pos);
        if (relay != null) {
            tell(player, "Crossing relay has " + relay.devices.length + " linked devices.");
        }
    }

    private static void coverHook(World world, PlayerRef player, Pos pos) {
        TrafficLight light = BlockAccess.component(TrafficLight.TYPE, world, pos);
        if (light == null) {
            return;
        }
        light.covered = !light.covered;
        BlockAccess.markDirty(world, pos);
        BlockAccess.setState(world, pos, light.covered ? "Covered" : BlockAccess.DEFAULT_STATE);
        Pos boxPos = Pos.decode(light.controller);
        ControlBox box = boxPos == null ? null : BlockAccess.component(ControlBox.TYPE, world, boxPos);
        if (box != null) {
            box.lastKey = "";
        }
        tell(player, light.covered ? "Traffic light covered." : "Traffic light uncovered.");
    }

    private static void unlinkLight(World world, Pos pos, TrafficLight light) {
        Pos boxPos = Pos.decode(light.controller);
        ControlBox old = boxPos == null ? null : BlockAccess.component(ControlBox.TYPE, world, boxPos);
        if (old != null) {
            old.lights = Pos.remove(old.lights, pos);
            old.lastKey = "";
            BlockAccess.markDirty(world, boxPos);
        }
    }
}
