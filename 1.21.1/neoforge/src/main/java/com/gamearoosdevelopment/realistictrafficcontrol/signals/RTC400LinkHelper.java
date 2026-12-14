package com.gamearoosdevelopment.realistictrafficcontrol.signals;

import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.TrafficLightBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class RTC400LinkHelper {

    private RTC400LinkHelper() {
    }

    /**
     * @return true if the player is in RTC-400 link mode for this click (client prediction or
     *         server completion). Client does not consume the pending entry — the server does.
     */
    public static boolean tryCompletePendingLink(Level level, Player player, BlockPos clickedPos) {
        if (player == null) {
            return false;
        }
        String playerId = player.getStringUUID();
        if (level.isClientSide) {
            // Accept the click while in link mode, then clear local pending so the client
            // does not stay locked if the server rejects / on dedicated servers.
            if (RTCSignalPairingManager.peekPending(playerId) == null) {
                return false;
            }
            RTCSignalPairingManager.cancelLink(playerId);
            return true;
        }

        RTCSignalPairingManager.PendingLink pending = RTCSignalPairingManager.takePending(playerId);
        if (pending == null) {
            return false;
        }
        BlockEntity headBe = level.getBlockEntity(clickedPos);
        if (!(headBe instanceof TrafficLightBlockEntity)) {
            player.displayClientMessage(Component.literal("RTC-400: Select an RTC traffic-light signal head."), true);
            RTCSignalPairingManager.beginLink(playerId, pending.controllerPos(), pending.head());
            return true;
        }
        BlockEntity controllerBe = level.getBlockEntity(pending.controllerPos());
        if (!(controllerBe instanceof RTC400BlockEntity controller)) {
            player.displayClientMessage(Component.literal("RTC-400: Controller no longer available."), true);
            return true;
        }
        if (RTCSignalPairingManager.isOwnedByOther(level, clickedPos, pending.controllerPos())) {
            player.displayClientMessage(
                    Component.literal("RTC-400: Signal already controlled by another controller."), true);
            return true;
        }
        boolean ok = controller.linkHead(pending.head(), clickedPos, player.getUUID());
        if (ok) {
            // Clear client pending on next sync via action-bar; also clear any stale client entry
            // when the same JVM hosts both (singleplayer).
            RTCSignalPairingManager.cancelLink(playerId);
            String label = pending.head() == RTCSignalPairingManager.LinkHead.HEAD_1
                    ? "Main signal successfully linked."
                    : "Diverging signal successfully linked.";
            player.displayClientMessage(Component.literal("RTC-400: " + label), true);
        } else {
            RTCSignalPairingManager.beginLink(playerId, pending.controllerPos(), pending.head());
            player.displayClientMessage(Component.literal("RTC-400: Could not link signal."), true);
        }
        return true;
    }
}
