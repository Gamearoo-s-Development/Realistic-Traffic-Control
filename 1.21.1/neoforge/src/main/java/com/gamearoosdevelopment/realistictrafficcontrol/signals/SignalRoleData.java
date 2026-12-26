package com.gamearoosdevelopment.realistictrafficcontrol.signals;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Legacy marks from the Signal Marker. Train stops are now controlled by the RTC-400.
 * Marked signals are restored to the brass entry model when their chunk loads.
 */
public class SignalRoleData extends SavedData {
    public static final String DATA_NAME = "rtc_signal_roles";

    private final Set<BlockPos> zoneSignals = new HashSet<>();

    public SignalRoleData() {
    }

    public static SignalRoleData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(SignalRoleData::new, SignalRoleData::load, null),
                DATA_NAME);
    }

    private static SignalRoleData load(CompoundTag tag, HolderLookup.Provider registries) {
        SignalRoleData data = new SignalRoleData();
        long[] packed = tag.getLongArray("zones");
        for (long value : packed) {
            data.zoneSignals.add(BlockPos.of(value));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        long[] packed = new long[zoneSignals.size()];
        int i = 0;
        for (BlockPos pos : zoneSignals) {
            packed[i++] = pos.asLong();
        }
        tag.putLongArray("zones", packed);
        return tag;
    }

    public boolean isZone(BlockPos pos) {
        return pos != null && zoneSignals.contains(pos);
    }

    public Set<BlockPos> positions() {
        return zoneSignals;
    }

    /** @return true if the signal is now a zone signal */
    public boolean toggle(BlockPos pos) {
        BlockPos key = pos.immutable();
        boolean zone;
        if (zoneSignals.contains(key)) {
            zoneSignals.remove(key);
            zone = false;
        } else {
            zoneSignals.add(key);
            zone = true;
        }
        setDirty();
        return zone;
    }

    public static boolean isZoneSignal(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server) || pos == null) {
            return false;
        }
        return get(server).isZone(pos);
    }
}
