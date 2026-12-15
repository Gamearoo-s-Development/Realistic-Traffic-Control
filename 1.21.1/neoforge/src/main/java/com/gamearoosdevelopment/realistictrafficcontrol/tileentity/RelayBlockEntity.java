package com.gamearoosdevelopment.realistictrafficcontrol.tileentity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import com.gamearoosdevelopment.realistictrafficcontrol.Config;
import com.gamearoosdevelopment.realistictrafficcontrol.ModBlockEntities;
import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.RelayBlockBase;
import com.gamearoosdevelopment.realistictrafficcontrol.crossing.ICrossingGateBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.crossing.ICrossingLampBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.crossing.IWigWagBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.scanner.IScannerSubscriber;
import com.gamearoosdevelopment.realistictrafficcontrol.scanner.ScanCompleteData;
import com.gamearoosdevelopment.realistictrafficcontrol.scanner.ScanRequest;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.CreateCompat;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.PowerGridCompat;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.TrainSignalCompat;
import com.gamearoosdevelopment.realistictrafficcontrol.scanner.Scanner;
import com.gamearoosdevelopment.realistictrafficcontrol.util.CrossingLampState;
import com.gamearoosdevelopment.realistictrafficcontrol.util.Tuple;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Port of 1.12.2 {@code RelayTileEntity}: master/slave multiblock orchestration for crossing gates,
 * lamps, bells, and wig-wags. Gate/lamp/wig-wag block entities call the {@code ICrossing*} hook
 * interfaces when those subsystems are ported; bells are fully wired via {@link BellBlockEntity}.
 */
public class RelayBlockEntity extends SyncableBlockEntity implements IScannerSubscriber {

    private boolean isMaster;
    private boolean isPowered;
    private boolean automatedPowerOverride;
    private int masterX;
    private int masterY;
    private int masterZ;

    private boolean alreadyNotifiedGates;
    private int lastFlash = 19;
    private CrossingLampState state = CrossingLampState.Off;
    private boolean alreadyNotifiedBells;
    private boolean alreadyNotifiedWigWags;
    private boolean alreadyNotifiedVerticalWigWags;

    private final ArrayList<BlockPos> crossingLampLocations = new ArrayList<>();
    private final ArrayList<BlockPos> crossingGateLocations = new ArrayList<>();
    private final ArrayList<BlockPos> bellLocations = new ArrayList<>();
    private final ArrayList<BlockPos> wigWagLocations = new ArrayList<>();
    private final ArrayList<BlockPos> verticalWigWagLocations = new ArrayList<>();
    private final ArrayList<Tuple<BlockPos, Direction>> shuntBorderOriginsAndFacing = new ArrayList<>();
    private final ArrayList<Tuple<BlockPos, Direction>> shuntIslandOriginsAndFacing = new ArrayList<>();
    private final HashMap<BlockPos, Integer> invalidCrossingGates = new HashMap<>();
    private final HashMap<BlockPos, Integer> invalidBells = new HashMap<>();
    private int lastHeartbeat;
    private long crossingBellStartWorldTime = -1L;
    private int relayBellStopAfterSeconds;

    public RelayBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RELAY.get(), pos, state);
        relayBellStopAfterSeconds = Config.crossingBellStopAfterSeconds;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, RelayBlockEntity be) {
        be.tickServer();
    }

    private void tickServer() {
        if (level == null || level.isClientSide || !isMaster) {
            return;
        }

        if (getPowered()) {
            if (crossingBellStartWorldTime < 0L) {
                crossingBellStartWorldTime = level.getGameTime();
                setChanged();
            }
        } else if (crossingBellStartWorldTime >= 0L) {
            crossingBellStartWorldTime = -1L;
            setChanged();
        }

        if (lastHeartbeat >= 20) {
            alreadyNotifiedBells = false;
            alreadyNotifiedGates = false;
            alreadyNotifiedWigWags = false;
            lastHeartbeat = 0;
        } else {
            lastHeartbeat++;
        }

        boolean markDirty = !alreadyNotifiedBells || !alreadyNotifiedGates || !alreadyNotifiedWigWags;
        markDirty |= notifyGates();
        updateLamps();
        markDirty |= updateBells();
        markDirty |= notifyWigWags();
        markDirty |= notifyVerticalWigWags();
        markDirty |= checkRemoveInvalidItems();

        if (markDirty) {
            setChanged();
        }

        if (level.getGameTime() % 5L == 0L) {
            refreshManualPower();
        }

        // Create shunt scans are cheap (segment samples) + shared per-tick budget — no load delay.
        if (ModRealisticTrafficControl.CREATE_INSTALLED) {
            if (level.getGameTime() % 5L == 0L
                    && com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateIntegrationGate
                            .tryConsumeExpensiveOp(level)) {
                refreshGhostSignals();
            }
            if (getPowered()
                    && com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateIntegrationGate
                            .tryConsumeExpensiveOp(level)) {
                holdCreateTrainsUntilGatesClosed();
            } else if (!getPowered()) {
                releaseAllCreateSpeedControl();
            }
        }

        if ((ModRealisticTrafficControl.IR_INSTALLED || ModRealisticTrafficControl.TRACK_API_INSTALLED
                || ModRealisticTrafficControl.CREATE_INSTALLED)
                && level instanceof ServerLevel serverLevel) {
            Scanner scanner = Scanner.scannersByWorld.get(serverLevel.dimension());
            if (scanner != null) {
                scanner.subscribe(this);
            }
        }
    }

    private final java.util.LinkedHashSet<Object> slowedCreateTrains = new java.util.LinkedHashSet<>();
    private final java.util.LinkedHashSet<Object> stalledCreateTrains = new java.util.LinkedHashSet<>();

    /**
     * While the crossing is active and gates are not fully Closed:
     * crawl only in the last few blocks, then full stop ~2 blocks before the island.
     * Once gates are down, release both.
     */
    private void holdCreateTrainsUntilGatesClosed() {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED) {
            return;
        }
        boolean shouldControl = getPowered() && !allPairedGatesClosed()
                && (!shuntBorderOriginsAndFacing.isEmpty() || !shuntIslandOriginsAndFacing.isEmpty());
        if (!shouldControl) {
            releaseAllCreateSpeedControl();
            return;
        }

        java.util.ArrayList<BlockPos> borders = new java.util.ArrayList<>();
        java.util.ArrayList<Direction> facings = new java.util.ArrayList<>();
        for (Tuple<BlockPos, Direction> border : shuntBorderOriginsAndFacing) {
            borders.add(border.getFirst());
            facings.add(border.getSecond());
        }
        // Radius is unused for the island stop distance (fixed ~2 blocks in CreateCompat).
        CreateCompat.CrossingSpeedResult result = CreateCompat.applyCrossingSpeedControl(level, borders, facings,
                islandOrigins(), 2.0);

        // Drop control on trains that left the circuit.
        java.util.ArrayList<Object> released = new java.util.ArrayList<>();
        for (Object train : stalledCreateTrains) {
            if (!result.stalled().contains(train)) {
                released.add(train);
            }
        }
        for (Object train : slowedCreateTrains) {
            if (!result.stalled().contains(train) && !result.slowed().contains(train)) {
                released.add(train);
            }
        }
        if (!released.isEmpty()) {
            CreateCompat.releaseHeldTrains(released);
            stalledCreateTrains.removeAll(released);
            slowedCreateTrains.removeAll(released);
        }
        stalledCreateTrains.addAll(result.stalled());
        slowedCreateTrains.removeAll(result.stalled());
        slowedCreateTrains.addAll(result.slowed());
    }

    private void releaseAllCreateSpeedControl() {
        if (stalledCreateTrains.isEmpty() && slowedCreateTrains.isEmpty()) {
            return;
        }
        java.util.LinkedHashSet<Object> all = new java.util.LinkedHashSet<>();
        all.addAll(stalledCreateTrains);
        all.addAll(slowedCreateTrains);
        CreateCompat.releaseHeldTrains(all);
        stalledCreateTrains.clear();
        slowedCreateTrains.clear();
    }

    private boolean allPairedGatesClosed() {
        boolean sawValidGate = false;
        for (BlockPos gatePos : crossingGateLocations) {
            if (invalidCrossingGates.containsKey(gatePos)) {
                continue;
            }
            BlockEntity te = level.getBlockEntity(gatePos);
            if (!(te instanceof ICrossingGateBlockEntity gate) || te.isRemoved()) {
                continue;
            }
            sawValidGate = true;
            if (gate.getStatus() != ICrossingGateBlockEntity.GateStatus.Closed) {
                return false;
            }
        }
        // No paired gates: do not hold trains forever.
        return sawValidGate;
    }

    /**
     * Border shunts are an approach track circuit: any Create train on the border→island
     * corridor arms immediately. Motion is detected from carriage position changes (Create
     * often reports 0 vanilla velocity). Parked station trains clear only after the centroid
     * has been still; the first hint of movement re-arms with a departure latch so gates close.
     * <p>
     * Forced waits (island stall / approach crawl while gates are still lowering) must never
     * count as a parked station stop. Once a train has occupied the island and then clears it,
     * the crossing releases immediately unless another train is still on the approach.
     */
    private void refreshGhostSignals() {
        boolean islandOccupied = anyIslandOccupied();
        CreateCompat.ApproachStatus approach = sampleApproachStatus();
        boolean closing = approachIsClosing(approach.centroid());

        if (islandOccupied) {
            sawIslandSinceArm = true;
            departedThisCycle = false;
            parkedApproachSinceWorldTime = 0;
            if (approach.centroid() != null) {
                lastApproachCentroid = approach.centroid();
            }
            armCrossingFromApproach(true);
            return;
        }

        // After island entry: hold through the island loop until ~2 blocks past the reverse
        // (exit) island — do not release just because a border approach circuit went clear.
        if (sawIslandSinceArm) {
            parkedApproachSinceWorldTime = 0;
            if (waitingOnGates(false) || stillInIslandLoop()) {
                if (approach.centroid() != null) {
                    lastApproachCentroid = approach.centroid();
                }
                armCrossingFromApproach(true);
                return;
            }
            // Island loop clear — the train rolling out the opposite border is not a new
            // approach. Only stock actually closing on an island keeps the crossing armed.
            if (secondTrainStillApproaching(approach, closing)) {
                departedThisCycle = false;
                if (approach.centroid() != null) {
                    lastApproachCentroid = approach.centroid();
                }
                armCrossingFromApproach(true);
                return;
            }
            clearCrossingAfterIslandExit();
            return;
        }

        // Same train that just left is still on the far approach. Stay clear until that
        // corridor empties, or until something is moving back toward an island.
        if (departedThisCycle) {
            if (closing) {
                departedThisCycle = false;
            } else if (!approach.occupied()) {
                departedThisCycle = false;
            } else {
                dropAutomatedCrossing();
                return;
            }
        }

        // Island stall waiting for gates must never look like a parked station stop.
        if (waitingOnGates(false)) {
            parkedApproachSinceWorldTime = 0;
            if (approach.centroid() != null) {
                lastApproachCentroid = approach.centroid();
            }
            armCrossingFromApproach(true);
            return;
        }

        if (approach.occupied()) {
            boolean positionMoved = updateApproachCentroidMotion(approach.centroid());
            // Do not treat gate-crawl bookkeeping as motion — parked Create stock often has
            // tiny entity jitter; centroid drift is the dwell source of truth.
            boolean moving = positionMoved;

            if (moving) {
                // Still rolling, or just starting to leave a station — keep/force armed.
                boolean wasParkedCleared = parkedApproachSinceWorldTime > 0
                        && level.getGameTime() - parkedApproachSinceWorldTime >= STATION_DWELL_CLEAR_TICKS
                        && !automatedPowerOverride;
                parkedApproachSinceWorldTime = 0;
                armCrossingFromApproach(true);
                if (wasParkedCleared) {
                    // Extra hold so gates get a full close window on departure.
                    lastMovementWorldTime = level.getGameTime();
                }
                return;
            }

            // Truly parked on approach — silence after a short dwell (even if gates are open).
            if (parkedApproachSinceWorldTime <= 0) {
                parkedApproachSinceWorldTime = level.getGameTime();
            }
            if (level.getGameTime() - parkedApproachSinceWorldTime < STATION_DWELL_CLEAR_TICKS) {
                return;
            }
            lastMovementWorldTime = 0;
            dropAutomatedCrossing();
            return;
        }

        parkedApproachSinceWorldTime = 0;
        lastApproachCentroid = null;
        if (automatedPowerOverride && slowDepartureLatchActive()) {
            armCrossingFromApproach(false);
        } else if (automatedPowerOverride && !holdingForCarriages() && !isPowered) {
            dropAutomatedCrossing();
        }
    }

    /** Island cleared and no second train on approach — open the crossing promptly. */
    private void clearCrossingAfterIslandExit() {
        sawIslandSinceArm = false;
        departedThisCycle = true;
        lastApproachCentroid = null;
        lastMovementWorldTime = 0;
        lastTrainSeenWorldTime = 0;
        parkedApproachSinceWorldTime = 0;
        dropAutomatedCrossing();
    }

    private void dropAutomatedCrossing() {
        if (!automatedPowerOverride || isPowered) {
            return;
        }
        alreadyNotifiedBells = false;
        alreadyNotifiedGates = false;
        alreadyNotifiedWigWags = false;
        alreadyNotifiedVerticalWigWags = false;
        setAutomatedPowered(false);
        // Crossing off → always restore Create speed even if gate state was odd.
        releaseAllCreateSpeedControl();
    }

    /**
     * True only while an island train is forced to wait for gates. Must not include parked
     * approach occupancy — that would keep station bells ringing forever.
     */
    private boolean waitingOnGates(boolean islandOccupied) {
        if (allPairedGatesClosed() || !hasPairedGates()) {
            return false;
        }
        return islandOccupied || !stalledCreateTrains.isEmpty();
    }

    private boolean hasPairedGates() {
        for (BlockPos gatePos : crossingGateLocations) {
            if (invalidCrossingGates.containsKey(gatePos)) {
                continue;
            }
            BlockEntity te = level.getBlockEntity(gatePos);
            if (te instanceof ICrossingGateBlockEntity && !te.isRemoved()) {
                return true;
            }
        }
        return false;
    }

    private CreateCompat.ApproachStatus sampleApproachStatus() {
        List<BlockPos> islands = islandOrigins();
        CreateCompat.ApproachStatus best = CreateCompat.ApproachStatus.CLEAR;
        for (Tuple<BlockPos, Direction> border : shuntBorderOriginsAndFacing) {
            CreateCompat.ApproachStatus status = CreateCompat.getApproachStatus(level, border.getFirst(),
                    border.getSecond(), islands, 16.0);
            if (!status.occupied()) {
                continue;
            }
            if (!best.occupied() || status.moving()) {
                best = status;
            }
        }
        return best;
    }

    /** True when the approach train centroid moved since last sample (Create velocity is unreliable). */
    private boolean updateApproachCentroidMotion(net.minecraft.world.phys.Vec3 centroid) {
        if (centroid == null) {
            return false;
        }
        if (lastApproachCentroid == null) {
            // Establish baseline only — do not count as motion or station dwell never starts.
            lastApproachCentroid = centroid;
            return false;
        }
        double moved = lastApproachCentroid.distanceToSqr(centroid);
        if (moved >= APPROACH_CENTROID_MOVE_SQR) {
            lastApproachCentroid = centroid;
            return true;
        }
        return false;
    }

    private void armCrossingFromApproach(boolean refreshMovementLatch) {
        lastTrainSeenWorldTime = level.getGameTime();
        if (refreshMovementLatch) {
            lastMovementWorldTime = lastTrainSeenWorldTime;
        }
        if (!automatedPowerOverride) {
            alreadyNotifiedBells = false;
            alreadyNotifiedGates = false;
            alreadyNotifiedWigWags = false;
            alreadyNotifiedVerticalWigWags = false;
            setAutomatedPowered(true);
        }
    }

    private boolean holdingForCarriages() {
        // Short gap only (1.12.2 cleared as soon as scans finished with islands empty).
        return lastTrainSeenWorldTime > 0
                && level.getGameTime() - lastTrainSeenWorldTime < CARRIAGE_HOLD_TICKS;
    }

    /** After departure motion is seen, keep approach hot for slow Create acceleration. */
    private boolean slowDepartureLatchActive() {
        return lastMovementWorldTime > 0
                && level.getGameTime() - lastMovementWorldTime < SLOW_DEPARTURE_LATCH_TICKS;
    }

    private List<BlockPos> islandOrigins() {
        return shuntIslandOriginsAndFacing.stream().map(Tuple::getFirst).collect(Collectors.toList());
    }

    private boolean anyIslandOccupied() {
        for (Tuple<BlockPos, Direction> island : shuntIslandOriginsAndFacing) {
            if (TrainSignalCompat.isOccupied(level, island.getFirst(), island.getSecond())) {
                return true;
            }
            // Carriage presence stays in CreateCompat — do not reintroduce heavy scans into
            // TrainSignalCompat (that path ran on every Scanner ghost check in 5.0 and froze loads).
            if (ModRealisticTrafficControl.CREATE_INSTALLED
                    && CreateCompat.hasCarriageNear(level, island.getFirst(), island.getSecond(),
                            CreateCompat.ISLAND_STOP_DISTANCE)) {
                return true;
            }
        }
        return false;
    }

    /**
     * True while stock is near any island or on the span between paired islands (entry →
     * reverse/exit). Borders are not part of this loop.
     */
    private boolean stillInIslandLoop() {
        return CreateCompat.hasCarriageInIslandLoop(level, islandOrigins());
    }

    /**
     * After the island loop is clear, only a train closing on an island is another approach.
     * The same train rolling away down the opposite border does not count.
     */
    private boolean secondTrainStillApproaching(CreateCompat.ApproachStatus approach, boolean closing) {
        return approach != null && approach.occupied() && closing;
    }

    /**
     * True when the approach centroid got closer to an island since the last sample.
     * One sample per game tick so scan completion cannot consume the delta.
     */
    private boolean approachIsClosing(net.minecraft.world.phys.Vec3 centroid) {
        long now = level.getGameTime();
        if (closingSampleTick == now) {
            return closingSample;
        }
        closingSampleTick = now;
        if (centroid == null || islandOrigins().isEmpty()) {
            lastIslandApproachDist = Double.NaN;
            closingSample = false;
            return false;
        }
        double dist = nearestIslandDistance(centroid);
        closingSample = !Double.isNaN(lastIslandApproachDist) && dist < lastIslandApproachDist - 0.2;
        lastIslandApproachDist = dist;
        return closingSample;
    }

    private double nearestIslandDistance(net.minecraft.world.phys.Vec3 pos) {
        double best = Double.MAX_VALUE;
        for (BlockPos island : islandOrigins()) {
            if (island == null) {
                continue;
            }
            best = Math.min(best, pos.distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(island)));
        }
        return best;
    }

    private boolean anyMovingApproach() {
        CreateCompat.ApproachStatus status = sampleApproachStatus();
        return status.occupied() && status.moving();
    }

    private boolean anyApproachOccupied() {
        return sampleApproachStatus().occupied();
    }

    public void onPlaced(Level level) {
        // no-op hook for future placement logic
    }

    private boolean notifyGates() {
        boolean markDirty = false;
        for (BlockPos gatePos : crossingGateLocations) {
            BlockEntity te = level.getBlockEntity(gatePos);
            if (!(te instanceof ICrossingGateBlockEntity gate) || te.isRemoved()) {
                invalidCrossingGates.merge(gatePos, 1, Integer::sum);
                continue;
            }
            invalidCrossingGates.remove(gatePos);
            if (!alreadyNotifiedGates) {
                gate.setStatus(getPowered()
                        ? ICrossingGateBlockEntity.GateStatus.Closing
                        : ICrossingGateBlockEntity.GateStatus.Opening);
                markDirty = true;
            }
        }
        alreadyNotifiedGates = true;
        return markDirty;
    }

    private void updateLamps() {
        if (!getPowered() && state != CrossingLampState.Off) {
            if (crossingGateLocations.stream().noneMatch(cgl -> !invalidCrossingGates.containsKey(cgl))) {
                lastFlash = 19;
                state = CrossingLampState.Off;
                notifyLamps();
                setChanged();
            } else {
                BlockPos firstValidGate = crossingGateLocations.stream()
                        .filter(cgl -> !invalidCrossingGates.containsKey(cgl))
                        .findFirst()
                        .orElse(null);
                if (firstValidGate != null
                        && level.getBlockEntity(firstValidGate) instanceof ICrossingGateBlockEntity gate
                        && gate.getStatus() == ICrossingGateBlockEntity.GateStatus.Open) {
                    lastFlash = 19;
                    state = CrossingLampState.Off;
                    notifyLamps();
                    setChanged();
                }
            }
        } else if (!getPowered() && state == CrossingLampState.Off) {
            return;
        }

        if (lastFlash < 20) {
            lastFlash++;
            setChanged();
            return;
        }

        lastFlash = 0;
        state = (state == CrossingLampState.Flash2 || state == CrossingLampState.Off)
                ? CrossingLampState.Flash1
                : CrossingLampState.Flash2;
        notifyLamps();
        setChanged();
    }

    private void notifyLamps() {
        ArrayList<BlockPos> positionsToRemove = new ArrayList<>();
        for (BlockPos lampLocation : crossingLampLocations) {
            try {
                if (level.getBlockEntity(lampLocation) instanceof ICrossingLampBlockEntity lamp) {
                    lamp.setState(adjustedLampState(lampLocation));
                    level.sendBlockUpdated(lampLocation, level.getBlockState(lampLocation),
                            level.getBlockState(lampLocation), 3);
                } else {
                    positionsToRemove.add(lampLocation);
                }
            } catch (Exception ex) {
                positionsToRemove.add(lampLocation);
            }
        }

        for (BlockPos gateLocation : crossingGateLocations) {
            try {
                if (level.getBlockEntity(gateLocation) instanceof ICrossingGateBlockEntity gate) {
                    gate.setFlashState(state);
                    level.sendBlockUpdated(gateLocation, level.getBlockState(gateLocation),
                            level.getBlockState(gateLocation), 3);
                }
            } catch (Exception ignored) {
            }
        }

        for (BlockPos positionToRemove : positionsToRemove) {
            crossingLampLocations.remove(positionToRemove);
            ModRealisticTrafficControl.LOGGER.error(
                    "Crossing Lamp at {} has been unpaired due to an error", positionToRemove);
        }
    }

    private CrossingLampState adjustedLampState(BlockPos lampLocation) {
        if (PowerGridCompat.requiresLivePower(level, lampLocation)
                && !PowerGridCompat.isEnergizedNearby(level, lampLocation)) {
            return CrossingLampState.Off;
        }
        if (state != CrossingLampState.Flash1 && state != CrossingLampState.Flash2) {
            return state;
        }
        // Alternate nearby lamp blocks to avoid lockstep flashing on pedestrian pairs.
        int parity = Math.floorMod(lampLocation.getX() + lampLocation.getY() + lampLocation.getZ(), 2);
        if (parity == 0) {
            return state;
        }
        return state == CrossingLampState.Flash1 ? CrossingLampState.Flash2 : CrossingLampState.Flash1;
    }

    private boolean shouldBellsRing() {
        if (!getPowered()) {
            return false;
        }
        if (relayBellStopAfterSeconds <= 0) {
            return true;
        }
        if (crossingBellStartWorldTime < 0L) {
            return true;
        }
        return level.getGameTime() - crossingBellStartWorldTime < (long) relayBellStopAfterSeconds * 20L;
    }

    private boolean updateBells() {
        boolean markDirty = false;
        boolean ring = shouldBellsRing();
        boolean bellNeedsEveryTick = relayBellStopAfterSeconds > 0;
        for (BlockPos bellPos : bellLocations) {
            BlockEntity te = level.getBlockEntity(bellPos);
            if (!(te instanceof BellBlockEntity bell) || te.isRemoved()) {
                invalidBells.merge(bellPos, 1, Integer::sum);
                continue;
            }
            invalidBells.remove(bellPos);
            if (bellNeedsEveryTick || !alreadyNotifiedBells) {
                boolean wantRing = ring;
                if (getPowered() && relayBellStopAfterSeconds > 0 && !ring && !bell.isAffectedByRelayBellStopTimer()) {
                    wantRing = true;
                }
                if (bell.getIsRinging() != wantRing) {
                    bell.setIsRinging(wantRing);
                    markDirty = true;
                }
            }
        }
        alreadyNotifiedBells = true;
        return markDirty;
    }

    private boolean notifyWigWags() {
        if (!alreadyNotifiedWigWags) {
            ArrayList<BlockPos> positionsToRemove = new ArrayList<>();
            for (BlockPos pos : wigWagLocations) {
                try {
                    if (level.getBlockEntity(pos) instanceof IWigWagBlockEntity wigWag) {
                        wigWag.setActive(getPowered());
                        level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
                    } else {
                        positionsToRemove.add(pos);
                    }
                } catch (Exception ex) {
                    positionsToRemove.add(pos);
                }
            }
            for (BlockPos pos : positionsToRemove) {
                wigWagLocations.remove(pos);
                ModRealisticTrafficControl.LOGGER.error("Wig Wag at {} has been unpaired due to an error", pos);
            }
            alreadyNotifiedWigWags = true;
            return true;
        }
        return false;
    }

    private boolean notifyVerticalWigWags() {
        if (!alreadyNotifiedVerticalWigWags) {
            ArrayList<BlockPos> positionsToRemove = new ArrayList<>();
            for (BlockPos pos : verticalWigWagLocations) {
                try {
                    if (level.getBlockEntity(pos) instanceof IWigWagBlockEntity wigWag) {
                        wigWag.setActive(getPowered());
                        level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
                    } else {
                        positionsToRemove.add(pos);
                    }
                } catch (Exception ex) {
                    positionsToRemove.add(pos);
                }
            }
            for (BlockPos pos : positionsToRemove) {
                verticalWigWagLocations.remove(pos);
                ModRealisticTrafficControl.LOGGER.error("Vertical Wig Wag at {} has been unpaired due to an error", pos);
            }
            alreadyNotifiedVerticalWigWags = true;
            return true;
        }
        return false;
    }

    private boolean checkRemoveInvalidItems() {
        boolean didRemove = false;
        ArrayList<BlockPos> itemsRemoved = new ArrayList<>();

        for (BlockPos invalidGate : invalidCrossingGates.entrySet().stream()
                .filter(set -> set.getValue() > 200)
                .map(set -> set.getKey())
                .collect(Collectors.toList())) {
            didRemove = true;
            ModRealisticTrafficControl.LOGGER.warn(
                    "Crossing Relay at {} found that a crossing gate at {} did not load after 10 seconds. Removing from paired list.",
                    getBlockPos(), invalidGate);
            crossingGateLocations.remove(invalidGate);
            itemsRemoved.add(invalidGate);
        }
        for (BlockPos removed : itemsRemoved) {
            invalidCrossingGates.remove(removed);
        }
        itemsRemoved.clear();

        for (BlockPos invalidBell : invalidBells.entrySet().stream()
                .filter(set -> set.getValue() > 200)
                .map(set -> set.getKey())
                .collect(Collectors.toList())) {
            didRemove = true;
            ModRealisticTrafficControl.LOGGER.warn(
                    "Crossing Relay at {} found that a bell at {} did not load after 10 seconds. Removing from paired list.",
                    getBlockPos(), invalidBell);
            bellLocations.remove(invalidBell);
            itemsRemoved.add(invalidBell);
        }
        for (BlockPos removed : itemsRemoved) {
            invalidBells.remove(removed);
        }
        return didRemove;
    }

    public void setMaster() {
        isMaster = true;
        setChanged();
    }

    public void setMasterLocation(BlockPos pos) {
        masterX = pos.getX();
        masterY = pos.getY();
        masterZ = pos.getZ();
    }

    public RelayBlockEntity getMaster(Level world) {
        if (isMaster) {
            return this;
        }
        BlockEntity master = world.getBlockEntity(getMasterBlockPos());
        if (master instanceof RelayBlockEntity relay) {
            return relay;
        }
        return null;
    }

    public boolean isMasterRelay() {
        return isMaster;
    }

    public int getRelayBellStopAfterSeconds() {
        RelayBlockEntity master = isMaster ? this : getMaster(level);
        return master != null ? master.relayBellStopAfterSeconds : relayBellStopAfterSeconds;
    }

    public void setRelayBellStopAfterSeconds(int sec) {
        sec = Math.max(0, Math.min(3600, sec));
        RelayBlockEntity master = isMaster ? this : getMaster(level);
        if (master != null) {
            master.applyRelayBellStopToFullMultiblock(sec);
        } else {
            applyRelayBellStopLocal(sec);
        }
    }

    public static List<BlockPos> enumerateMultiblockParts(BlockPos origin, BlockState originState) {
        List<BlockPos> list = new ArrayList<>(8);
        if (!(originState.getBlock() instanceof RelayBlockBase)) {
            list.add(origin);
            return list;
        }
        Direction facing = originState.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING);
        BlockPos p = origin;
        Direction lastFacing = facing;
        list.add(p);
        lastFacing = relayMultiblockRotateLeft(lastFacing);
        p = p.relative(lastFacing);
        list.add(p);
        lastFacing = relayMultiblockRotateRight(lastFacing);
        p = p.relative(lastFacing);
        list.add(p);
        lastFacing = relayMultiblockRotateRight(lastFacing);
        p = p.relative(lastFacing);
        list.add(p);
        p = p.relative(Direction.UP);
        list.add(p);
        lastFacing = relayMultiblockRotateRight(lastFacing);
        p = p.relative(lastFacing);
        list.add(p);
        lastFacing = relayMultiblockRotateRight(lastFacing);
        p = p.relative(lastFacing);
        list.add(p);
        lastFacing = relayMultiblockRotateRight(lastFacing);
        p = p.relative(lastFacing);
        list.add(p);
        return list;
    }

    private List<BlockPos> enumerateRelayMultiblockParts() {
        if (level == null) {
            return List.of(getBlockPos());
        }
        return enumerateMultiblockParts(getBlockPos(), level.getBlockState(getBlockPos()));
    }

    private static Direction relayMultiblockRotateLeft(Direction in) {
        return switch (in) {
            case NORTH -> Direction.WEST;
            case WEST -> Direction.SOUTH;
            case SOUTH -> Direction.EAST;
            case EAST -> Direction.NORTH;
            default -> in;
        };
    }

    private static Direction relayMultiblockRotateRight(Direction in) {
        return switch (in) {
            case NORTH -> Direction.EAST;
            case EAST -> Direction.SOUTH;
            case SOUTH -> Direction.WEST;
            case WEST -> Direction.NORTH;
            default -> in;
        };
    }

    private void applyRelayBellStopToFullMultiblock(int sec) {
        if (!isMaster) {
            RelayBlockEntity m = getMaster(level);
            if (m != null) {
                m.applyRelayBellStopToFullMultiblock(sec);
            } else {
                applyRelayBellStopLocal(sec);
            }
            return;
        }
        for (BlockPos partPos : enumerateRelayMultiblockParts()) {
            if (level.getBlockEntity(partPos) instanceof RelayBlockEntity relay) {
                relay.applyRelayBellStopLocal(sec);
            }
        }
    }

    private void applyRelayBellStopLocal(int sec) {
        if (relayBellStopAfterSeconds == sec) {
            return;
        }
        relayBellStopAfterSeconds = sec;
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = level.getBlockState(getBlockPos());
            level.sendBlockUpdated(getBlockPos(), st, st, 3);
        }
    }

    private BlockPos getMasterBlockPos() {
        return new BlockPos(masterX, masterY, masterZ);
    }

    public boolean addOrRemoveCrossingGateLamp(BlockPos lampPos) {
        if (crossingLampLocations.contains(lampPos)) {
            crossingLampLocations.remove(lampPos);
            setChanged();
            return false;
        }
        crossingLampLocations.add(lampPos);
        setChanged();
        return true;
    }

    public boolean addOrRemoveCrossingGateGate(BlockPos gatePos) {
        if (crossingGateLocations.contains(gatePos)) {
            crossingGateLocations.remove(gatePos);
            setChanged();
            return false;
        }
        crossingGateLocations.add(gatePos);
        setChanged();
        return true;
    }

    public boolean addOrRemoveBell(BlockPos bellPos) {
        if (bellLocations.contains(bellPos)) {
            bellLocations.remove(bellPos);
            setChanged();
            return false;
        }
        bellLocations.add(bellPos);
        setChanged();
        return true;
    }

    public boolean addOrRemoveWigWag(BlockPos wigWagPos) {
        if (wigWagLocations.contains(wigWagPos)) {
            wigWagLocations.remove(wigWagPos);
            setChanged();
            return false;
        }
        wigWagLocations.add(wigWagPos);
        setChanged();
        return true;
    }

    public boolean addOrRemoveVerticalWigWag(BlockPos wigWagPos) {
        if (verticalWigWagLocations.contains(wigWagPos)) {
            verticalWigWagLocations.remove(wigWagPos);
            setChanged();
            return false;
        }
        verticalWigWagLocations.add(wigWagPos);
        setChanged();
        return true;
    }

    public boolean addOrRemoveShuntBorder(BlockPos trackOrigin, Direction shuntFacing) {
        Tuple<BlockPos, Direction> value = new Tuple<>(trackOrigin, shuntFacing);
        if (shuntBorderOriginsAndFacing.contains(value)) {
            shuntBorderOriginsAndFacing.remove(value);
            setChanged();
            return false;
        }
        shuntBorderOriginsAndFacing.add(value);
        setChanged();
        return true;
    }

    public boolean addOrRemoveShuntIsland(BlockPos trackOrigin, Direction shuntFacing) {
        Tuple<BlockPos, Direction> value = new Tuple<>(trackOrigin, shuntFacing);
        if (shuntIslandOriginsAndFacing.contains(value)) {
            shuntIslandOriginsAndFacing.remove(value);
            setChanged();
            return false;
        }
        shuntIslandOriginsAndFacing.add(value);
        setChanged();
        return true;
    }

    private void refreshManualPower() {
        boolean want = false;
        for (BlockPos part : enumerateRelayMultiblockParts()) {
            if (level.hasNeighborSignal(part) || PowerGridCompat.isEnergizedNearby(level, part)) {
                want = true;
                break;
            }
        }
        if (want != isPowered) {
            setPowered(want);
        }
    }

    public void setPowered(boolean powered) {
        this.isPowered = powered;
        alreadyNotifiedGates = false;
        alreadyNotifiedBells = false;
        alreadyNotifiedWigWags = false;
        alreadyNotifiedVerticalWigWags = false;
        setChanged();
        updateComparator();
    }

    private void setAutomatedPowered(boolean automatedPowerOverride) {
        this.automatedPowerOverride = automatedPowerOverride;
        updateComparator();
    }

    private void updateComparator() {
        if (level == null) {
            return;
        }
        Direction myFacing = level.getBlockState(getBlockPos())
                .getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING);
        Direction workingFacing = myFacing.getClockWise();
        BlockPos workingPos = getBlockPos();
        for (int i = 0; i < 4; i++) {
            level.updateNeighbourForOutputSignal(workingPos, level.getBlockState(workingPos).getBlock());
            workingFacing = workingFacing.getCounterClockWise();
            workingPos = workingPos.relative(workingFacing);
        }
        workingFacing = myFacing.getClockWise();
        workingPos = getBlockPos().above();
        for (int i = 0; i < 4; i++) {
            level.updateNeighbourForOutputSignal(workingPos, level.getBlockState(workingPos).getBlock());
            workingFacing = workingFacing.getCounterClockWise();
            workingPos = workingPos.relative(workingFacing);
        }
    }

    public boolean getPowered() {
        return isPowered || automatedPowerOverride;
    }

    private final UUID islandRequest = UUID.fromString("da2e3487-9fe6-4369-80bc-4b5ce40f0530");
    private final UUID borderRequest = UUID.fromString("c4ba0fb7-3df0-4c18-9edf-491d825899d9");
    private long lastTrainSeenWorldTime = 0;
    private long lastMovementWorldTime = 0;
    private long parkedApproachSinceWorldTime = 0;
    private net.minecraft.world.phys.Vec3 lastApproachCentroid = null;
    /** True after island occupancy this cycle; cleared when the island loop is empty. */
    private boolean sawIslandSinceArm = false;
    /** Train already left this crossing; ignore it on the opposite approach until it is gone or returns. */
    private boolean departedThisCycle = false;
    private double lastIslandApproachDist = Double.NaN;
    private long closingSampleTick = Long.MIN_VALUE;
    private boolean closingSample = false;
    /** Brief clear delay after last sighting (~1.5s). 1.12.2 cleared immediately on scan complete. */
    private static final int CARRIAGE_HOLD_TICKS = 30;
    /** Keep approach armed after departure motion so gates can finish closing (~5s). */
    private static final int SLOW_DEPARTURE_LATCH_TICKS = 100;
    /** Only silence after the approach train has been truly still this long (~2s). */
    private static final int STATION_DWELL_CLEAR_TICKS = 40;
    /** ~0.35 blocks of centroid drift counts as still moving / departing (ignores Create jitter). */
    private static final double APPROACH_CENTROID_MOVE_SQR = 0.12;

    @Override
    public List<ScanRequest> getScanRequests() {
        ArrayList<ScanRequest> scanRequestList = new ArrayList<>();
        for (Tuple<BlockPos, Direction> islandOrigin : shuntIslandOriginsAndFacing) {
            scanRequestList.add(new ScanRequest(
                    islandRequest,
                    islandOrigin.getFirst(),
                    shuntIslandOriginsAndFacing.stream()
                            .map(Tuple::getFirst)
                            .filter(pos -> !pos.equals(islandOrigin.getFirst()))
                            .collect(Collectors.toList()),
                    islandOrigin.getSecond()));
        }
        for (Tuple<BlockPos, Direction> borderOrigin : shuntBorderOriginsAndFacing) {
            scanRequestList.add(new ScanRequest(
                    borderRequest,
                    borderOrigin.getFirst(),
                    shuntIslandOriginsAndFacing.stream().map(Tuple::getFirst).collect(Collectors.toList()),
                    borderOrigin.getSecond()));
        }
        return scanRequestList;
    }

    @Override
    public void onScanComplete(ScanCompleteData scanCompleteData) {
        UUID scanRequestID = scanCompleteData.getScanRequest().getRequestID();
        if (scanRequestID.equals(islandRequest)) {
            if (scanCompleteData.getTrainFound()) {
                lastTrainSeenWorldTime = level.getGameTime();
                lastMovementWorldTime = lastTrainSeenWorldTime;
                if (!automatedPowerOverride) {
                    alreadyNotifiedBells = false;
                    alreadyNotifiedGates = false;
                    alreadyNotifiedWigWags = false;
                    alreadyNotifiedVerticalWigWags = false;
                    setAutomatedPowered(true);
                }
                scanCompleteData.cancelScanningForTileEntity();
            }
        } else {
            if (scanCompleteData.getTimedOut()) {
                return;
            }
            if (scanCompleteData.getTrainFound() && scanCompleteData.getTrainMovingTowardsDestination()) {
                // Departing stock on the opposite border is not a new approach.
                if (departedThisCycle) {
                    return;
                }
                parkedApproachSinceWorldTime = 0;
                armCrossingFromApproach(true);
                scanCompleteData.cancelScanningForTileEntity();
            }
        }
    }

    @Override
    public void onScanRequestsCompleted() {
        if (!automatedPowerOverride) {
            return;
        }
        // Island occupancy always wins — keep ringing while the train is on the island.
        if (anyIslandOccupied()) {
            sawIslandSinceArm = true;
            parkedApproachSinceWorldTime = 0;
            armCrossingFromApproach(true);
            return;
        }
        CreateCompat.ApproachStatus approach = sampleApproachStatus();
        boolean closing = approachIsClosing(approach.centroid());
        // After island entry: hold for reverse island loop, not border clear.
        if (sawIslandSinceArm) {
            if (waitingOnGates(false) || stillInIslandLoop() || secondTrainStillApproaching(approach, closing)) {
                parkedApproachSinceWorldTime = 0;
                armCrossingFromApproach(true);
                return;
            }
            clearCrossingAfterIslandExit();
            return;
        }
        if (departedThisCycle && !closing) {
            dropAutomatedCrossing();
            return;
        }
        // Island stall waiting for gates — keep armed.
        if (waitingOnGates(false)) {
            parkedApproachSinceWorldTime = 0;
            armCrossingFromApproach(true);
            return;
        }
        // Approach occupancy: drop only after station dwell stillness.
        if (approach.occupied()) {
            if (updateApproachCentroidMotion(approach.centroid())
                    || parkedApproachSinceWorldTime <= 0
                    || level.getGameTime() - parkedApproachSinceWorldTime < STATION_DWELL_CLEAR_TICKS) {
                return;
            }
            lastMovementWorldTime = 0;
            dropAutomatedCrossing();
            return;
        }
        if (slowDepartureLatchActive() || holdingForCarriages()) {
            return;
        }
        // Match 1.12.2: once island/approach scans finish clear, drop the crossing promptly.
        dropAutomatedCrossing();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putBoolean("ismaster", isMaster);
        tag.putBoolean("ispowered", isPowered);
        tag.putInt("masterx", masterX);
        tag.putInt("mastery", masterY);
        tag.putInt("masterz", masterZ);
        tag.putBoolean("alreadynotifiedgates", alreadyNotifiedGates);
        tag.putInt("lastflash", lastFlash);
        tag.putInt("state", state.getId());
        tag.putBoolean("alreadynotifiedbells", alreadyNotifiedBells);
        tag.putLong("crossingbellstart", crossingBellStartWorldTime);
        tag.putInt("relaybellstop", relayBellStopAfterSeconds);
        tag.putBoolean("alreadynotifiedwigwags", alreadyNotifiedWigWags);
        tag.putBoolean("alreadynotifiedverticalwigwags", alreadyNotifiedVerticalWigWags);
        writePosList(tag, "lamps", crossingLampLocations);
        writePosList(tag, "gate", crossingGateLocations);
        writePosList(tag, "bell", bellLocations);
        writePosList(tag, "wigwags", wigWagLocations);
        writePosList(tag, "verticalwigwags", verticalWigWagLocations);
        writeShuntList(tag, "island", shuntIslandOriginsAndFacing);
        writeShuntList(tag, "border", shuntBorderOriginsAndFacing);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        isMaster = tag.getBoolean("ismaster");
        isPowered = tag.getBoolean("ispowered");
        masterX = tag.getInt("masterx");
        masterY = tag.getInt("mastery");
        masterZ = tag.getInt("masterz");
        alreadyNotifiedGates = tag.getBoolean("alreadynotifiedgates");
        lastFlash = tag.getInt("lastflash");
        state = CrossingLampState.byId(tag.getInt("state"));
        alreadyNotifiedBells = tag.getBoolean("alreadynotifiedbells");
        crossingBellStartWorldTime = tag.contains("crossingbellstart") ? tag.getLong("crossingbellstart") : -1L;
        relayBellStopAfterSeconds = tag.contains("relaybellstop")
                ? tag.getInt("relaybellstop")
                : Config.crossingBellStopAfterSeconds;
        alreadyNotifiedWigWags = tag.getBoolean("alreadynotifiedwigwags");
        alreadyNotifiedVerticalWigWags = tag.getBoolean("alreadynotifiedverticalwigwags");
        readPosList(tag, "lamps", crossingLampLocations);
        readPosList(tag, "gate", crossingGateLocations);
        readPosList(tag, "bell", bellLocations);
        readPosList(tag, "wigwags", wigWagLocations);
        readPosList(tag, "verticalwigwags", verticalWigWagLocations);
        readShuntList(tag, "island", shuntIslandOriginsAndFacing);
        readShuntList(tag, "border", shuntBorderOriginsAndFacing);
    }

    private static void writePosList(CompoundTag tag, String key, List<BlockPos> list) {
        for (int i = 0; i < list.size(); i++) {
            BlockPos pos = list.get(i);
            tag.putIntArray(key + i, new int[] { pos.getX(), pos.getY(), pos.getZ() });
        }
    }

    private static void readPosList(CompoundTag tag, String key, List<BlockPos> list) {
        list.clear();
        int i = 0;
        while (tag.contains(key + i)) {
            int[] blockPos = tag.getIntArray(key + i);
            list.add(new BlockPos(blockPos[0], blockPos[1], blockPos[2]));
            i++;
        }
    }

    private static void writeShuntList(CompoundTag tag, String prefix, List<Tuple<BlockPos, Direction>> list) {
        for (int i = 0; i < list.size(); i++) {
            Tuple<BlockPos, Direction> entry = list.get(i);
            tag.putLong(prefix + "_pos_" + i, entry.getFirst().asLong());
            tag.putInt(prefix + "_facing_" + i, entry.getSecond().get3DDataValue());
        }
    }

    private static void readShuntList(CompoundTag tag, String prefix, List<Tuple<BlockPos, Direction>> list) {
        list.clear();
        int i = 0;
        while (tag.contains(prefix + "_pos_" + i)) {
            BlockPos pos = BlockPos.of(tag.getLong(prefix + "_pos_" + i));
            Direction facing = Direction.from3DDataValue(tag.getInt(prefix + "_facing_" + i));
            list.add(new Tuple<>(pos, facing));
            i++;
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        tag.putInt("relaybellstop", relayBellStopAfterSeconds);
        return tag;
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        super.handleUpdateTag(tag, registries);
        if (tag.contains("relaybellstop")) {
            relayBellStopAfterSeconds = tag.getInt("relaybellstop");
        }
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.Provider registries) {
        handleUpdateTag(pkt.getTag(), registries);
    }

    @Override
    public CompoundTag getClientToServerUpdateTag(HolderLookup.Provider provider) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("relaybellstop", relayBellStopAfterSeconds);
        return tag;
    }

    @Override
    public void handleClientToServerUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        if (!tag.contains("relaybellstop") || level == null) {
            return;
        }
        RelayBlockEntity master = getMaster(level);
        if (master != null) {
            master.setRelayBellStopAfterSeconds(tag.getInt("relaybellstop"));
        }
    }
}
