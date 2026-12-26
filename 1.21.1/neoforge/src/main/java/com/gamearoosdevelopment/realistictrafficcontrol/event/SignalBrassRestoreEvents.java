package com.gamearoosdevelopment.realistictrafficcontrol.event;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.SignalRoleData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * Older signal marks switched Create signals to the cross model. Put those back on brass
 * entry when the chunk loads. Train stopping no longer depends on signal type.
 */
@EventBusSubscriber(modid = ModRealisticTrafficControl.MODID)
public final class SignalBrassRestoreEvents {

    private SignalBrassRestoreEvents() {
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !ModRealisticTrafficControl.CREATE_INSTALLED) {
            return;
        }
        ChunkPos chunk = event.getChunk().getPos();
        for (BlockPos pos : SignalRoleData.get(level).positions()) {
            if ((pos.getX() >> 4) == chunk.x && (pos.getZ() >> 4) == chunk.z && level.isLoaded(pos)) {
                CreateRtcSignalAccess.restoreEntrySignal(level, pos);
            }
        }
    }
}
