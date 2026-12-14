package com.gamearoosdevelopment.realistictrafficcontrol.network;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTC400LinkHelper;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalPairingManager;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Dedicated C2S link packets for RTC-400. Avoids the SyncableTileEntity GUI tag path which was
 * dropping begin-link requests.
 */
public record RTC400LinkPayload(int action, BlockPos controllerPos, BlockPos headPos, int headIndex)
        implements CustomPacketPayload {

    /** Start link mode for Head 1 or 2. */
    public static final int BEGIN = 1;
    /** Complete link by clicking a traffic-light frame. */
    public static final int COMPLETE = 2;
    /** Cancel link mode. */
    public static final int CANCEL = 3;

    public static final Type<RTC400LinkPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(ModRealisticTrafficControl.MODID, "rtc400_link"));

    public static final StreamCodec<FriendlyByteBuf, RTC400LinkPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, RTC400LinkPayload::action,
            BlockPos.STREAM_CODEC, RTC400LinkPayload::controllerPos,
            BlockPos.STREAM_CODEC, RTC400LinkPayload::headPos,
            ByteBufCodecs.VAR_INT, RTC400LinkPayload::headIndex,
            RTC400LinkPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static RTC400LinkPayload begin(BlockPos controllerPos, int headIndex) {
        return new RTC400LinkPayload(BEGIN, controllerPos, BlockPos.ZERO, headIndex);
    }

    public static RTC400LinkPayload complete(BlockPos controllerPos, BlockPos headPos, int headIndex) {
        return new RTC400LinkPayload(COMPLETE, controllerPos, headPos, headIndex);
    }

    public static RTC400LinkPayload cancel(BlockPos controllerPos) {
        return new RTC400LinkPayload(CANCEL, controllerPos, BlockPos.ZERO, 0);
    }

    public static void handle(RTC400LinkPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Player player = context.player();
            if (player == null || player.level() == null) {
                return;
            }
            String playerId = player.getStringUUID();
            switch (payload.action()) {
                case BEGIN -> {
                    BlockEntity be = player.level().getBlockEntity(payload.controllerPos());
                    if (!(be instanceof RTC400BlockEntity)) {
                        player.displayClientMessage(Component.literal("RTC-400: Controller not found."), true);
                        return;
                    }
                    RTCSignalPairingManager.LinkHead head = payload.headIndex() == 2
                            ? RTCSignalPairingManager.LinkHead.HEAD_2
                            : RTCSignalPairingManager.LinkHead.HEAD_1;
                    RTCSignalPairingManager.beginLink(playerId, payload.controllerPos(), head);
                    player.displayClientMessage(Component.literal(
                            "RTC-400: Right-click an RTC traffic-light frame for Head "
                                    + (head == RTCSignalPairingManager.LinkHead.HEAD_2 ? "2" : "1") + "."),
                            true);
                }
                case COMPLETE -> {
                    // Prefer pending controller/head if present; otherwise use packet fields.
                    RTCSignalPairingManager.PendingLink pending = RTCSignalPairingManager.peekPending(playerId);
                    BlockPos controllerPos = pending != null ? pending.controllerPos() : payload.controllerPos();
                    RTCSignalPairingManager.LinkHead head = pending != null
                            ? pending.head()
                            : (payload.headIndex() == 2
                                    ? RTCSignalPairingManager.LinkHead.HEAD_2
                                    : RTCSignalPairingManager.LinkHead.HEAD_1);
                    if (pending == null) {
                        RTCSignalPairingManager.beginLink(playerId, controllerPos, head);
                    }
                    RTC400LinkHelper.tryCompletePendingLink(player.level(), player, payload.headPos());
                }
                case CANCEL -> {
                    RTCSignalPairingManager.cancelLink(playerId);
                    player.displayClientMessage(Component.literal("RTC-400: Linking cancelled."), true);
                }
                default -> {
                }
            }
        });
    }
}
