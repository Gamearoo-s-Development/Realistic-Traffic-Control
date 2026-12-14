package com.gamearoosdevelopment.realistictrafficcontrol.signals;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.ITrafficLightBlock;
import com.gamearoosdevelopment.realistictrafficcontrol.network.RTC400LinkPayload;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.TrafficLightBlockEntity;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Ensures RTC-400 link-mode clicks on traffic-light frames are handled even when the block's
 * normal use path returns PASS or another item would otherwise swallow the click.
 */
@EventBusSubscriber(modid = ModRealisticTrafficControl.MODID)
public final class RTC400LinkEvents {

    private RTC400LinkEvents() {
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getEntity() == null || event.getLevel() == null) {
            return;
        }
        RTCSignalPairingManager.PendingLink pending =
                RTCSignalPairingManager.peekPending(event.getEntity().getStringUUID());
        if (pending == null) {
            return;
        }
        BlockEntity be = event.getLevel().getBlockEntity(event.getPos());
        if (!(be instanceof TrafficLightBlockEntity)
                && !(event.getLevel().getBlockState(event.getPos()).getBlock() instanceof ITrafficLightBlock)) {
            return;
        }

        Level level = event.getLevel();
        if (level.isClientSide) {
            int headIndex = pending.head() == RTCSignalPairingManager.LinkHead.HEAD_2 ? 2 : 1;
            PacketDistributor.sendToServer(
                    RTC400LinkPayload.complete(pending.controllerPos(), event.getPos(), headIndex));
            RTCSignalPairingManager.cancelLink(event.getEntity().getStringUUID());
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            return;
        }

        if (RTC400LinkHelper.tryCompletePendingLink(level, event.getEntity(), event.getPos())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
        }
    }
}
