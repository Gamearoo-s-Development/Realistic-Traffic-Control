package com.gamearoosdevelopment.realistictrafficcontrol.tileentity;

import java.util.UUID;

import com.gamearoosdevelopment.realistictrafficcontrol.ModBlockEntities;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspect;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspectCalculator;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalPairingManager;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.SignalHeadController;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Warn signal controller. Reads a paired RTC-400: solid yellow when that controller
 * is all-red, dark when it is all-green, otherwise flashing yellow.
 */
public class WarnSignalBlockEntity extends BlockEntity implements SignalHeadController {

    public static final int MAX_HEADS = 4;
    private static final int RECALC_INTERVAL = 10;

    private BlockPos pairedRtcPos;
    private final BlockPos[] headPositions = new BlockPos[MAX_HEADS];
    private RTCSignalAspect aspect = RTCSignalAspect.YELLOW;
    private boolean headsNeedApply = true;

    public WarnSignalBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.WARN_SIGNAL.get(), pos, state);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, WarnSignalBlockEntity be) {
        if (level.isClientSide) {
            return;
        }
        if (be.aspect == RTCSignalAspect.FLASHING_YELLOW) {
            be.applyAspectsToHeads();
        }
        int phase = Math.floorMod(pos.getX() * 31 + pos.getZ() * 17 + pos.getY(), RECALC_INTERVAL);
        if ((level.getGameTime() + phase) % RECALC_INTERVAL != 0) {
            return;
        }
        be.serverRecalculate();
    }

    public BlockPos getPairedRtcPos() {
        return pairedRtcPos;
    }

    public BlockPos getHeadPos(int index) {
        return index >= 0 && index < MAX_HEADS ? headPositions[index] : null;
    }

    public RTCSignalAspect getAspect() {
        return aspect;
    }

    @Override
    public boolean ownsHead(BlockPos headPos) {
        if (headPos == null) {
            return false;
        }
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPos.equals(headPositions[i])) {
                return true;
            }
        }
        return false;
    }

    public boolean linkRtc400(BlockPos rtcPos) {
        if (level == null || rtcPos == null || rtcPos.equals(worldPosition)) {
            return false;
        }
        if (!(level.getBlockEntity(rtcPos) instanceof RTC400BlockEntity)) {
            return false;
        }
        pairedRtcPos = rtcPos.immutable();
        headsNeedApply = true;
        setChanged();
        serverRecalculate();
        syncToClient();
        return true;
    }

    public void unlinkRtc400() {
        pairedRtcPos = null;
        headsNeedApply = true;
        setChanged();
        serverRecalculate();
        syncToClient();
    }

    public boolean linkHead(RTCSignalPairingManager.LinkHead which, BlockPos headPos, UUID playerId) {
        if (level == null || which == null || headPos == null || headPos.equals(worldPosition)) {
            return false;
        }
        if (!(level.getBlockEntity(headPos) instanceof TrafficLightBlockEntity)) {
            return false;
        }
        if (RTCSignalPairingManager.isOwnedByOther(level, headPos, worldPosition)) {
            return false;
        }
        int idx = which.zeroIndex();
        BlockPos previous = headPositions[idx];
        if (previous != null) {
            RTCSignalPairingManager.release(level.dimension(), previous, worldPosition);
            clearExternalOn(previous);
        }
        if (!RTCSignalPairingManager.claimOrStealStale(level, headPos, worldPosition)) {
            return false;
        }
        headPositions[idx] = headPos.immutable();
        TrafficLightBlockEntity light = (TrafficLightBlockEntity) level.getBlockEntity(headPos);
        light.setRtc400Controller(worldPosition);
        headsNeedApply = true;
        setChanged();
        serverRecalculate();
        applyAspectsToHeads();
        syncToClient();
        return true;
    }

    public void unlinkHead(RTCSignalPairingManager.LinkHead which) {
        if (level == null || which == null) {
            return;
        }
        int idx = which.zeroIndex();
        if (headPositions[idx] != null) {
            RTCSignalPairingManager.release(level.dimension(), headPositions[idx], worldPosition);
            clearExternalOn(headPositions[idx]);
            headPositions[idx] = null;
        }
        headsNeedApply = true;
        setChanged();
        syncToClient();
    }

    public void onControllerRemoved() {
        forceHeadsRed();
        releasePairings();
    }

    private void serverRecalculate() {
        if (level == null) {
            return;
        }
        RTCSignalAspect next = RTCSignalAspect.YELLOW;
        if (pairedRtcPos != null && level.isLoaded(pairedRtcPos)
                && level.getBlockEntity(pairedRtcPos) instanceof RTC400BlockEntity monitored) {
            if (monitored.isAllHeadsRed()) {
                next = RTCSignalAspect.YELLOW;
            } else if (monitored.isAllHeadsGreen()) {
                next = null;
            } else {
                next = RTCSignalAspect.FLASHING_YELLOW;
            }
        }
        boolean aspectChanged = next != aspect;
        aspect = next;
        if (hasAnyPairedHead() && (aspectChanged || headsNeedApply)) {
            applyAspectsToHeads();
            headsNeedApply = false;
        }
        if (aspectChanged) {
            setChanged();
            syncToClient();
        }
    }

    private void applyAspectsToHeads() {
        if (level == null || level.isClientSide) {
            return;
        }
        boolean flashOn = aspect != RTCSignalAspect.FLASHING_YELLOW
                || RTCSignalAspectCalculator.flashingYellowLit(level.getGameTime());
        for (int i = 0; i < MAX_HEADS; i++) {
            applyAspectToHead(headPositions[i], flashOn);
        }
    }

    private void applyAspectToHead(BlockPos headPos, boolean flashOn) {
        if (headPos == null || level == null || !level.isLoaded(headPos)) {
            return;
        }
        BlockEntity be = level.getBlockEntity(headPos);
        if (!(be instanceof TrafficLightBlockEntity light)) {
            return;
        }
        light.setRtc400Controller(worldPosition);
        if (aspect == null) {
            light.applyRtc400Dark();
        } else {
            light.applyRtc400Aspect(aspect, flashOn);
        }
    }

    private boolean hasAnyPairedHead() {
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null) {
                return true;
            }
        }
        return false;
    }

    private void forceHeadsRed() {
        RTCSignalAspect previous = aspect;
        aspect = RTCSignalAspect.YELLOW;
        for (int i = 0; i < MAX_HEADS; i++) {
            applyAspectToHead(headPositions[i], true);
            clearExternalOn(headPositions[i]);
        }
        aspect = previous;
    }

    private void clearExternalOn(BlockPos headPos) {
        if (headPos == null || level == null || !level.isLoaded(headPos)) {
            return;
        }
        BlockEntity be = level.getBlockEntity(headPos);
        if (be instanceof TrafficLightBlockEntity light) {
            light.clearRtc400Controller(worldPosition);
        }
    }

    private void releasePairings() {
        if (level == null) {
            return;
        }
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null) {
                RTCSignalPairingManager.release(level.dimension(), headPositions[i], worldPosition);
                clearExternalOn(headPositions[i]);
                headPositions[i] = null;
            }
        }
        pairedRtcPos = null;
    }

    private void syncToClient() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, 2);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (pairedRtcPos != null) {
            tag.putIntArray("pairedRtc", new int[] {
                    pairedRtcPos.getX(), pairedRtcPos.getY(), pairedRtcPos.getZ() });
        }
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null) {
                tag.putIntArray("head" + (i + 1), new int[] {
                        headPositions[i].getX(), headPositions[i].getY(), headPositions[i].getZ() });
            }
        }
        tag.putString("aspect", aspect == null ? "OFF" : aspect.name());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        pairedRtcPos = readPos(tag, "pairedRtc");
        for (int i = 0; i < MAX_HEADS; i++) {
            headPositions[i] = readPos(tag, "head" + (i + 1));
        }
        if (!tag.contains("aspect") || "OFF".equals(tag.getString("aspect"))) {
            aspect = tag.contains("aspect") ? null : RTCSignalAspect.YELLOW;
        } else {
            aspect = RTCSignalAspect.fromName(tag.getString("aspect"));
        }
        if (level != null && !level.isClientSide) {
            headsNeedApply = true;
            for (int i = 0; i < MAX_HEADS; i++) {
                if (headPositions[i] != null) {
                    RTCSignalPairingManager.claim(level.dimension(), headPositions[i], worldPosition);
                }
            }
        }
    }

    private static BlockPos readPos(CompoundTag tag, String key) {
        if (!tag.contains(key)) {
            return null;
        }
        int[] a = tag.getIntArray(key);
        if (a.length != 3) {
            return null;
        }
        return new BlockPos(a[0], a[1], a[2]);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        saveAdditional(tag, registries);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.Provider registries) {
        CompoundTag tag = pkt.getTag();
        if (tag != null) {
            handleUpdateTag(tag, registries);
        }
    }
}
