package com.gamearoosdevelopment.realistictrafficcontrol.tileentity;

import java.util.UUID;

import com.gamearoosdevelopment.realistictrafficcontrol.ModBlockEntities;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.RTC400Block;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess.Diagnostics;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess.EndReason;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess.RouteAuthorization;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess.SignalEvaluation;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess.WalkOutcome;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspect;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspectCalculator;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspectCalculator.CreateAspect;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalControllerMode;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalControllerStatus;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalPairingManager;
import com.gamearoosdevelopment.realistictrafficcontrol.util.EnumTrafficLightBulbTypes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class RTC400BlockEntity extends SyncableBlockEntity {

    /** Recalc about once per second — Create reflection is expensive. */
    private static final int RECALC_INTERVAL = 20;
    /** Brief settle after chunk load before first Create BE read. */
    private static final int WARMUP_TICKS = 20;

    private BlockPos attachedSignalPos;
    private long warmupStartedAt = -1L;
    private RTCSignalControllerMode mode = RTCSignalControllerMode.AUTOMATIC;
    private BlockPos head1Pos;
    private BlockPos head2Pos;
    /** Create signal (or another RTC-400’s Create) that head 1 / main mimics. */
    private BlockPos route1SignalPos;
    /** Create signal (or another RTC-400’s Create) that head 2 / diverge mimics. */
    private BlockPos route2SignalPos;
    private boolean routesSwapped;
    private boolean headsSwapped;
    private boolean terminalEndIsClear = true;

    private RTCSignalAspect head1Aspect = RTCSignalAspect.RED;
    private RTCSignalAspect head2Aspect = RTCSignalAspect.RED;
    private RTCSignalControllerStatus status = RTCSignalControllerStatus.WAITING;
    private String diagnosticMessage = "Initializing";
    private String redReason = "";
    private CreateAspect createCurrent = CreateAspect.UNKNOWN;
    private CreateAspect createNext = null;
    private CreateAspect createSecond = null;
    private boolean junctionDetected;
    private int branchCount;
    private String selectedRoute = "NONE";
    private long lastCalcGameTime;
    private int lastRailwayVersion = -1;
    private boolean statusGreen;
    private boolean statusAmber = true;
    private boolean statusRed;
    private boolean head1PairedLed;
    private boolean head2PairedLed;
    private boolean debugLogging;
    private String lastError = "";
    private String head1BulbReport = "—";
    private String head2BulbReport = "—";
    private BlockPos nextSignalPos;
    private BlockPos secondSignalPos;
    private String boundaryUuid = "—";
    private String boundarySide = "—";
    private String protectedTravel = "—";
    private String incomingNode = "—";
    private String outgoingNode = "—";
    private String approachingTrain = "—";
    private String trainMoving = "—";
    private boolean createSignalDetected;
    private boolean railwayGraphFound;
    /** Temporary lookahead diagnostic dump for DEBUG LOG / DIAGNOSTICS panel. */
    private String lookaheadDiag = "—";
    private String travelDirection = "—";
    private int signalsFound;
    private String nextSignalReport = "—";
    private String secondSignalReport = "—";
    private boolean nextSignalPowered;
    private boolean secondSignalPowered;
    private String rejectionReason = "—";
    private String traversalEndReason = "—";
    private String primaryConsistency = "—";

    private CompoundTag pendingGuiSync;

    public RTC400BlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RTC_400.get(), pos, state);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, RTC400BlockEntity be) {
        if (level.isClientSide) {
            return;
        }
        if (be.warmupStartedAt < 0L) {
            be.warmupStartedAt = level.getGameTime();
        }
        if (level.getGameTime() - be.warmupStartedAt < WARMUP_TICKS) {
            if (be.status != RTCSignalControllerStatus.WAITING) {
                be.status = RTCSignalControllerStatus.WAITING;
                be.diagnosticMessage = "Waiting for Create signal...";
            }
            return;
        }
        // Drive flashing-yellow blink every tick between expensive Create recalcs.
        if (be.head1Aspect == RTCSignalAspect.FLASHING_YELLOW
                || be.head2Aspect == RTCSignalAspect.FLASHING_YELLOW) {
            be.applyFlashingToHeads(level);
        }
        int phase = Math.floorMod(pos.getX() * 31 + pos.getZ() * 17 + pos.getY(), RECALC_INTERVAL);
        if ((level.getGameTime() + phase) % RECALC_INTERVAL != 0) {
            return;
        }
        be.serverRecalculate();
    }

    public void setAttachedSignal(BlockPos signalPos) {
        this.attachedSignalPos = signalPos == null ? null : signalPos.immutable();
        setChanged();
        syncToClient();
    }

    public BlockPos getAttachedSignalPos() {
        return attachedSignalPos;
    }

    public Direction getPanelFacing() {
        BlockState state = getBlockState();
        return state.hasProperty(RTC400Block.FACING) ? state.getValue(RTC400Block.FACING) : Direction.SOUTH;
    }

    public Direction getMountDirection() {
        return getPanelFacing().getOpposite();
    }

    public static boolean hasControllerForSignal(Level level, BlockPos signalPos) {
        return findControllerForSignal(level, signalPos) != null;
    }

    /** RTC-400 mounted next to this Create signal, or null. */
    public static RTC400BlockEntity findControllerForSignal(Level level, BlockPos signalPos) {
        if (level == null || signalPos == null) {
            return null;
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos adj = signalPos.relative(dir);
            if (!level.isLoaded(adj)) {
                continue;
            }
            BlockEntity be = level.getBlockEntity(adj);
            if (be instanceof RTC400BlockEntity controller
                    && signalPos.equals(controller.getAttachedSignalPos())) {
                return controller;
            }
        }
        return null;
    }

    public void checkAttachedSignal() {
        if (level == null || level.isClientSide || attachedSignalPos == null) {
            return;
        }
        // Never destroy during chunk load/unload — neighbor chunks may not be ready yet.
        if (!level.isLoaded(attachedSignalPos)) {
            return;
        }
        if (!CreateRtcSignalAccess.isCreateSignalBlock(level, attachedSignalPos)) {
            failSafeDisconnect("Create signal removed");
        }
    }

    public void onControllerRemoved() {
        forceHeadsRed();
        releasePairings();
    }

    private void failSafeDisconnect(String reason) {
        diagnosticMessage = reason;
        redReason = reason;
        status = RTCSignalControllerStatus.ERROR;
        head1Aspect = RTCSignalAspect.RED;
        head2Aspect = RTCSignalAspect.RED;
        forceHeadsRed();
        updateLeds();
        syncToClient();
        if (level != null && attachedSignalPos != null) {
            BlockState state = getBlockState();
            level.destroyBlock(worldPosition, true);
        }
    }

    private void serverRecalculate() {
        if (level == null) {
            return;
        }
        lastCalcGameTime = level.getGameTime();
        RTCSignalAspect prevHead1 = head1Aspect;
        RTCSignalAspect prevHead2 = head2Aspect;
        RTCSignalControllerStatus prevStatus = status;
        String prevDiag = diagnosticMessage;
        String prevRed = redReason;
        String prevLookahead = lookaheadDiag;
        String prevTravel = travelDirection;
        int prevFound = signalsFound;
        boolean prevNextPow = nextSignalPowered;

        if (attachedSignalPos == null) {
            Direction mount = getMountDirection();
            BlockPos guess = worldPosition.relative(mount);
            if (level.isLoaded(guess) && CreateRtcSignalAccess.isCreateSignalBlock(level, guess)) {
                attachedSignalPos = guess.immutable();
            }
        }
        if (attachedSignalPos != null && !level.isLoaded(attachedSignalPos)) {
            // Chunk not ready — do not thrash or fail-safe destroy.
            status = RTCSignalControllerStatus.WAITING;
            diagnosticMessage = "Attached Create signal chunk loading...";
            updateLeds();
            if (prevStatus != status || !prevDiag.equals(diagnosticMessage)) {
                syncToClient();
            }
            return;
        }
        if (attachedSignalPos == null
                || !CreateRtcSignalAccess.isCreateSignalBlock(level, attachedSignalPos)) {
            head1Aspect = RTCSignalAspect.RED;
            head2Aspect = RTCSignalAspect.RED;
            status = RTCSignalControllerStatus.ERROR;
            diagnosticMessage = "No attached Create signal";
            redReason = diagnosticMessage;
            if (prevHead1 != head1Aspect || prevHead2 != head2Aspect || prevStatus != status) {
                applyAspectsToHeads();
                updateLeds();
                setChanged();
                syncToClient();
            }
            return;
        }

        // Default: nixie-mimic the attached Create signal. Dual-at-fork: each head copies its inner.
        boolean wantDual = mode == RTCSignalControllerMode.DUAL_SIGNAL || head2Pos != null;
        // Always take a cheap single walk first so pairing diverge never depends on dual budget alone.
        SignalEvaluation singleEval = CreateRtcSignalAccess.evaluate(level, attachedSignalPos, false);
        String singleMsg = singleEval.diagnostics() != null ? singleEval.diagnostics().message() : "";
        boolean singleBudgetMiss = !singleEval.graphValid()
                && singleMsg != null
                && singleMsg.toLowerCase(java.util.Locale.ROOT).contains("budget");

        if (singleBudgetMiss) {
            // Tick saturated — keep last aspects, but never leave a newly paired diverge darker than main.
            if (wantDual && head2Pos != null) {
                head2Aspect = head1Aspect;
            }
            status = RTCSignalControllerStatus.OPERATIONAL;
            diagnosticMessage = singleMsg;
            redReason = "";
        } else if (!singleEval.graphValid()) {
            applyDiagnostics(singleEval.diagnostics());
            head1Aspect = RTCSignalAspect.RED;
            head2Aspect = RTCSignalAspect.RED;
            status = RTCSignalControllerStatus.ERROR;
            diagnosticMessage = singleMsg == null || singleMsg.isEmpty()
                    ? "Create signal evaluation failed" : singleMsg;
            redReason = diagnosticMessage;
            selectedRoute = "NONE";
        } else if (wantDual) {
            SignalEvaluation dualEval = CreateRtcSignalAccess.evaluate(level, attachedSignalPos, true);
            String dualMsg = dualEval.diagnostics() != null ? dualEval.diagnostics().message() : "";
            boolean dualOk = dualEval.graphValid();
            boolean dualBudgetMiss = !dualOk && dualMsg != null
                    && dualMsg.toLowerCase(java.util.Locale.ROOT).contains("budget");
            if (dualOk) {
                applyDiagnostics(dualEval.diagnostics());
                createCurrent = dualEval.current();
                WalkOutcome single = dualEval.single();
                createNext = single.next();
                createSecond = single.second();
                nextSignalPos = single.nextPos();
                secondSignalPos = single.secondPos();
                junctionDetected = dualEval.junction() != null && dualEval.junction().junction();
                branchCount = dualEval.junction() != null ? dualEval.junction().branchCount() : 0;
                lastRailwayVersion = dualEval.railwayVersion();
                lastError = "";
                recalculateDual(dualEval);
            } else {
                // Dual walks missed budget/failed — mirror the successful single walk on both heads.
                applyDiagnostics(singleEval.diagnostics());
                createCurrent = singleEval.current();
                WalkOutcome walk = singleEval.single();
                createNext = walk.next();
                createSecond = walk.second();
                nextSignalPos = walk.nextPos();
                secondSignalPos = walk.secondPos();
                junctionDetected = singleEval.junction() != null && singleEval.junction().junction();
                branchCount = singleEval.junction() != null ? singleEval.junction().branchCount() : 0;
                lastRailwayVersion = singleEval.railwayVersion();
                lastError = "";
                boolean forcedFb = singleEval.diagnostics() != null
                        && singleEval.diagnostics().createForcedRed();
                RTCSignalAspect aspect = dualFallbackFromCreateLamp(singleEval.current(), forcedFb);
                head1Aspect = aspect;
                head2Aspect = aspect;
                selectedRoute = "MAIN";
                status = RTCSignalControllerStatus.OPERATIONAL;
                diagnosticMessage = dualBudgetMiss
                        ? "dual budget fallback — Create lamp"
                        : ("dual failed — Create lamp / " + dualMsg);
                redReason = aspect == RTCSignalAspect.RED ? explainRed(singleEval, walk) : "";
            }
        } else {
            applyDiagnostics(singleEval.diagnostics());
            createCurrent = singleEval.current();
            WalkOutcome single = singleEval.single();
            createNext = single.next();
            createSecond = single.second();
            nextSignalPos = single.nextPos();
            secondSignalPos = single.secondPos();
            junctionDetected = singleEval.junction() != null && singleEval.junction().junction();
            branchCount = singleEval.junction() != null ? singleEval.junction().branchCount() : 0;
            lastRailwayVersion = singleEval.railwayVersion();
            lastError = "";
            recalculateSingle(singleEval);
        }
        if (debugLogging && lastError != null && !lastError.isEmpty()) {
            com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl.LOGGER.info(
                    "RTC-400 @ {}: {}", worldPosition, lastError);
        }

        boolean aspectChanged = prevHead1 != head1Aspect || prevHead2 != head2Aspect;
        boolean prevGreen = statusGreen;
        boolean prevAmber = statusAmber;
        boolean prevRedLed = statusRed;
        boolean prevH1Led = head1PairedLed;
        boolean prevH2Led = head2PairedLed;
        updateLeds();
        boolean statusChanged = prevStatus != status
                || !java.util.Objects.equals(prevDiag, diagnosticMessage)
                || !java.util.Objects.equals(prevRed, redReason)
                || !java.util.Objects.equals(prevLookahead, lookaheadDiag)
                || !java.util.Objects.equals(prevTravel, travelDirection)
                || prevFound != signalsFound
                || prevNextPow != nextSignalPowered
                || prevGreen != statusGreen
                || prevAmber != statusAmber
                || prevRedLed != statusRed
                || prevH1Led != head1PairedLed
                || prevH2Led != head2PairedLed;
        // Always drive paired frames from the latest aspect (covers first pair + desync).
        if (head1Pos != null || head2Pos != null) {
            applyAspectsToHeads();
        }
        if (aspectChanged || statusChanged) {
            setChanged();
            syncToClient();
        }
    }

    private void applyDiagnostics(Diagnostics d) {
        if (d == null) {
            return;
        }
        createSignalDetected = d.createSignalDetected();
        railwayGraphFound = d.railwayGraphFound();
        boundaryUuid = d.boundaryUuid() == null ? "—" : d.boundaryUuid().toString();
        boundarySide = d.boundarySide() == null ? "—" : String.valueOf(d.boundarySide());
        protectedTravel = nullToDash(d.protectedTravel());
        incomingNode = nullToDash(d.incomingNode());
        outgoingNode = nullToDash(d.outgoingNode());
        approachingTrain = nullToDash(d.approachingTrain());
        trainMoving = nullToDash(d.trainMoving());
        if (d.selectedRoute() != null && !d.selectedRoute().isEmpty()) {
            selectedRoute = d.selectedRoute();
        }
        diagnosticMessage = nullToEmpty(d.message());
        lookaheadDiag = d.lookaheadSummary();
        travelDirection = nullToDash(d.travelDirection());
        signalsFound = d.signalsFound();
        nextSignalReport = nullToDash(d.nextSignal());
        secondSignalReport = nullToDash(d.secondSignal());
        nextSignalPowered = d.nextSignalPowered();
        secondSignalPowered = d.secondSignalPowered();
        rejectionReason = nullToDash(d.rejectionReason());
        traversalEndReason = nullToDash(d.traversalEndReason());
        primaryConsistency = nullToDash(d.primaryConsistency());
    }

    private void recalculateSingle(SignalEvaluation eval) {
        WalkOutcome walk = eval.single();
        boolean forced = eval.diagnostics() != null && eval.diagnostics().createForcedRed();
        // Single track: mimic Create, but Create “switch ahead” yellow → green so you don’t need
        // brass tunnels. Real stop (red / forced) still stops.
        RTCSignalAspect aspect = RTCSignalAspectCalculator.mimicCreateApproach(eval.current(), forced);
        head1Aspect = aspect;
        head2Aspect = head2Pos == null ? RTCSignalAspect.RED : head2Aspect;
        selectedRoute = "MAIN";
        status = !eval.graphValid() ? RTCSignalControllerStatus.ERROR : RTCSignalControllerStatus.OPERATIONAL;
        diagnosticMessage = eval.diagnostics().message() + " / mimic approach / " + walk.endReason();
        redReason = aspect == RTCSignalAspect.RED ? explainRed(eval, walk) : "";
    }

    private void recalculateDual(SignalEvaluation eval) {
        WalkOutcome walk = eval.single();
        nextSignalPos = walk.nextPos();
        secondSignalPos = walk.secondPos();
        createNext = walk.next();
        createSecond = walk.second();

        boolean forced = eval.diagnostics() != null && eval.diagnostics().createForcedRed();

        boolean hasPairedRoutes = route1SignalPos != null || route2SignalPos != null;
        // No resolved fork branches: use paired route signals if set, else mirror Create lamp.
        if (eval.junction() == null || !eval.junction().junction()
                || eval.junction().mainBranch() == null || eval.junction().divergeBranch() == null) {
            if (hasPairedRoutes) {
                applyPairedRouteAspects(forced, eval.current());
                selectedRoute = "PAIRED";
                status = RTCSignalControllerStatus.OPERATIONAL;
                diagnosticMessage = "dual paired routes M=" + head1Aspect + " D=" + head2Aspect;
                redReason = (head1Aspect == RTCSignalAspect.RED && head2Aspect == RTCSignalAspect.RED)
                        ? "both routes stop" : "";
                if (headsSwapped) {
                    RTCSignalAspect tmp = head1Aspect;
                    head1Aspect = head2Aspect;
                    head2Aspect = tmp;
                }
                return;
            }
            RTCSignalAspect aspect = dualFallbackFromCreateLamp(eval.current(),
                    forced || ownAttachedCreateIsStop());
            head1Aspect = aspect;
            head2Aspect = aspect;
            selectedRoute = "MAIN";
            status = RTCSignalControllerStatus.OPERATIONAL;
            diagnosticMessage = eval.diagnostics().message() + " / dual lamp fallback / " + walk.endReason();
            redReason = aspect == RTCSignalAspect.RED ? explainRed(eval, walk) : "";
            return;
        }

        RouteAuthorization auth = eval.authorization();
        if (routesSwapped) {
            auth = new RouteAuthorization(auth.resolved(), auth.divergeAuthorized(), auth.mainAuthorized(),
                    auth.otherConflict(), auth.reason() + "+swapped");
        }

        WalkOutcome mainWalk = eval.mainWalk();
        WalkOutcome divWalk = eval.divergeWalk();
        if (routesSwapped) {
            WalkOutcome tmp = mainWalk;
            mainWalk = divWalk;
            divWalk = tmp;
        }
        nextSignalPos = mainWalk.nextPos();
        secondSignalPos = mainWalk.secondPos();
        createNext = mainWalk.next();
        createSecond = mainWalk.second();

        // Dual: prefer explicitly paired route Create signals; else walk-copy inners.
        // This mast’s own Create red/forced → both stop (not only signals ahead).
        if (forced || isCreateStopLamp(eval.current()) || ownAttachedCreateIsStop()) {
            head1Aspect = RTCSignalAspect.RED;
            head2Aspect = RTCSignalAspect.RED;
        } else {
            BlockPos r1 = route1SignalPos;
            BlockPos r2 = route2SignalPos;
            if (routesSwapped) {
                BlockPos tmp = r1;
                r1 = r2;
                r2 = tmp;
            }
            RTCSignalAspect pairedMain = aspectFromPairedRouteSignal(r1);
            RTCSignalAspect pairedDiv = aspectFromPairedRouteSignal(r2);
            head1Aspect = pairedMain != null
                    ? pairedMain
                    : copyInnerRouteAspect(CreateAspect.GREEN, mainWalk, eval.graphValid());
            head2Aspect = pairedDiv != null
                    ? pairedDiv
                    : copyInnerRouteAspect(CreateAspect.GREEN, divWalk, eval.graphValid());
        }
        if (auth.idle()) {
            selectedRoute = "IDLE";
        } else if (auth.resolved() && auth.mainAuthorized()) {
            selectedRoute = "MAIN";
        } else if (auth.resolved() && auth.divergeAuthorized()) {
            selectedRoute = "DIVERGING";
        } else {
            selectedRoute = "NONE";
        }
        status = !eval.graphValid() ? RTCSignalControllerStatus.ERROR : RTCSignalControllerStatus.OPERATIONAL;
        diagnosticMessage = "fork lamp=" + eval.current() + " M=" + head1Aspect + " D=" + head2Aspect;
        redReason = (head1Aspect == RTCSignalAspect.RED && head2Aspect == RTCSignalAspect.RED)
                ? "both routes stop"
                : "";
        if (headsSwapped) {
            RTCSignalAspect tmp = head1Aspect;
            head1Aspect = head2Aspect;
            head2Aspect = tmp;
        }
    }

    /** Dual mast when routes are unknown — mirror Create, never approach-green. */
    private static RTCSignalAspect dualFallbackFromCreateLamp(CreateAspect lamp, boolean forced) {
        if (forced || lamp == CreateAspect.RED || lamp == CreateAspect.INVALID
                || lamp == CreateAspect.UNKNOWN) {
            return RTCSignalAspect.RED;
        }
        if (lamp == CreateAspect.YELLOW) {
            return RTCSignalAspect.YELLOW;
        }
        return RTCSignalAspect.GREEN;
    }

    private void applyPairedRouteAspects(boolean forced, CreateAspect lamp) {
        if (forced || isCreateStopLamp(lamp) || ownAttachedCreateIsStop()) {
            head1Aspect = RTCSignalAspect.RED;
            head2Aspect = RTCSignalAspect.RED;
            return;
        }
        BlockPos r1 = route1SignalPos;
        BlockPos r2 = route2SignalPos;
        if (routesSwapped) {
            BlockPos tmp = r1;
            r1 = r2;
            r2 = tmp;
        }
        RTCSignalAspect pairedMain = aspectFromPairedRouteSignal(r1);
        RTCSignalAspect pairedDiv = aspectFromPairedRouteSignal(r2);
        head1Aspect = pairedMain != null ? pairedMain : RTCSignalAspect.GREEN;
        head2Aspect = pairedDiv != null ? pairedDiv : RTCSignalAspect.GREEN;
    }

    private static boolean isCreateStopLamp(CreateAspect lamp) {
        return lamp == CreateAspect.RED || lamp == CreateAspect.INVALID || lamp == CreateAspect.UNKNOWN;
    }

    /** True when this controller’s attached Create block itself is stop (not only ahead). */
    private boolean ownAttachedCreateIsStop() {
        if (level == null || attachedSignalPos == null || !level.isLoaded(attachedSignalPos)) {
            return false;
        }
        CreateRtcSignalAccess.MimicResult mimic = CreateRtcSignalAccess.readMimicAspect(level, attachedSignalPos);
        if (mimic == null || !mimic.ok()) {
            return false;
        }
        return mimic.forcedRed() || isCreateStopLamp(mimic.aspect());
    }

    /**
     * Aspect from a paired Create / RTC-400:
     * Create block red → red; otherwise use the monitored RTC-400’s aspect (can be green).
     */
    private RTCSignalAspect aspectFromPairedRouteSignal(BlockPos signalPos) {
        if (signalPos == null || level == null || !level.isLoaded(signalPos)) {
            return null;
        }
        if (!CreateRtcSignalAccess.isCreateSignalBlock(level, signalPos)) {
            return null;
        }
        CreateRtcSignalAccess.MimicResult mimic = CreateRtcSignalAccess.readMimicAspect(level, signalPos);
        if (mimic != null && mimic.ok()
                && (mimic.forcedRed() || isCreateStopLamp(mimic.aspect()))) {
            return RTCSignalAspect.RED;
        }
        RTC400BlockEntity monitored = findControllerForSignal(level, signalPos);
        if (monitored != null && monitored != this) {
            RTCSignalAspect allowed = monitored.getHead1Aspect();
            if (allowed != null) {
                return allowed;
            }
        }
        if (mimic == null || !mimic.ok()) {
            return RTCSignalAspect.RED;
        }
        return RTCSignalAspectCalculator.mimicCreate(mimic.aspect());
    }

    private RTCSignalAspect aspectFromWalk(CreateAspect current, WalkOutcome walk, boolean graphValid) {
        return aspectFromWalk(current, walk, graphValid, false);
    }

    private RTCSignalAspect aspectFromWalk(CreateAspect current, WalkOutcome walk, boolean graphValid,
            boolean switchStyle) {
        // BRANCH_MISSING is a tip-identity miss at a switch, not occupancy — do not hard-red the head.
        boolean unresolved = !graphValid || walk.endReason() == EndReason.REFLECTION_FAILURE;
        boolean endClear = terminalEndIsClear && walk.signals().isEmpty() && (
                walk.confirmedTrackEnd()
                        || walk.endReason() == EndReason.TRACK_END
                        || walk.endReason() == EndReason.TRAVERSAL_LIMIT
                        || walk.endReason() == EndReason.BRANCH_MISSING
                        || walk.endReason() == EndReason.NO_FURTHER_SIGNALS
                        || walk.endReason() == EndReason.NOT_APPLICABLE);
        return RTCSignalAspectCalculator.cascadeFromInners(current, walk.next(), walk.second(), graphValid,
                endClear, unresolved, switchStyle);
    }

    /**
     * Dual-ahead: mimic the next Create lamp on this route (its own red counts), else end-of-track.
     */
    private RTCSignalAspect copyInnerRouteAspect(CreateAspect current, WalkOutcome walk, boolean graphValid) {
        if (!graphValid || walk == null) {
            return RTCSignalAspect.RED;
        }
        if (isCreateStopLamp(current)) {
            return RTCSignalAspect.RED;
        }
        BlockPos innerPos = walk.nextPos();
        if (innerPos != null && level != null && level.isLoaded(innerPos)
                && CreateRtcSignalAccess.isCreateSignalBlock(level, innerPos)) {
            CreateRtcSignalAccess.MimicResult mimic = CreateRtcSignalAccess.readMimicAspect(level, innerPos);
            if (mimic != null && mimic.ok()) {
                if (mimic.forcedRed() || isCreateStopLamp(mimic.aspect())) {
                    return RTCSignalAspect.RED;
                }
                return RTCSignalAspectCalculator.mimicCreate(mimic.aspect());
            }
        }
        CreateAspect next = walk.next();
        if (next == null) {
            return upgradeIdleBranchAspect(RTCSignalAspect.RED, walk) == RTCSignalAspect.GREEN
                    || (terminalEndIsClear && walk.signals().isEmpty() && (
                    walk.confirmedTrackEnd()
                            || walk.endReason() == EndReason.TRACK_END
                            || walk.endReason() == EndReason.NO_FURTHER_SIGNALS
                            || walk.endReason() == EndReason.BRANCH_MISSING))
                    ? RTCSignalAspect.GREEN
                    : RTCSignalAspect.YELLOW;
        }
        if (isCreateStopLamp(next)) {
            return RTCSignalAspect.RED;
        }
        return RTCSignalAspectCalculator.mimicCreate(next);
    }

    private static boolean isCreatePermissive(CreateAspect current) {
        return current == CreateAspect.GREEN || current == CreateAspect.YELLOW;
    }

    /**
     * Idle junction: empty / failed branch latch with no signals ahead → Clear (green), not stuck red.
     * Only upgrades hard RED — never yellow / FY (those mean a real inner restriction).
     */
    private RTCSignalAspect upgradeIdleBranchAspect(RTCSignalAspect calculated, WalkOutcome walk) {
        if (calculated != RTCSignalAspect.RED) {
            return calculated;
        }
        if (walk == null || !walk.signals().isEmpty()) {
            return calculated;
        }
        EndReason reason = walk.endReason();
        if (reason == EndReason.BRANCH_MISSING
                || reason == EndReason.TRACK_END
                || reason == EndReason.TRAVERSAL_LIMIT
                || reason == EndReason.NO_FURTHER_SIGNALS
                || reason == EndReason.NOT_APPLICABLE
                || walk.confirmedTrackEnd()) {
            return terminalEndIsClear ? RTCSignalAspect.GREEN : calculated;
        }
        return calculated;
    }

    private String explainRed(SignalEvaluation eval, WalkOutcome walk) {
        if (!eval.graphValid()) {
            return eval.diagnostics().message();
        }
        Diagnostics d = eval.diagnostics();
        if (d != null && d.createForcedRed()) {
            return "Create signal forced RED by redstone input (RTC-400 does not emit redstone)";
        }
        if (eval.current() == CreateAspect.INVALID) {
            return "Create signal INVALID (unbound or both sides same section)";
        }
        if (eval.current() == CreateAspect.RED) {
            return "Create section occupied or reserved";
        }
        if (walk.signals().isEmpty() && !walk.confirmedTrackEnd()) {
            return "Lookahead unavailable (" + walk.endReason() + ")";
        }
        return "Stop aspect";
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String nullToDash(String s) {
        return s == null || s.isEmpty() ? "—" : s;
    }

    private static String trimTag(String s, int max) {
        if (s == null || s.isEmpty()) {
            return "—";
        }
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    private void applyAspectsToHeads() {
        if (level == null || level.isClientSide) {
            return;
        }
        applyAspectToHead(head1Pos, head1Aspect);
        applyAspectToHead(head2Pos, head2Aspect);
    }

    private void applyFlashingToHeads(Level level) {
        if (head1Aspect == RTCSignalAspect.FLASHING_YELLOW) {
            applyAspectToHead(head1Pos, head1Aspect);
        }
        if (head2Aspect == RTCSignalAspect.FLASHING_YELLOW) {
            applyAspectToHead(head2Pos, head2Aspect);
        }
    }

    private void applyAspectToHead(BlockPos headPos, RTCSignalAspect aspect) {
        if (headPos == null || level == null || !level.isLoaded(headPos)) {
            return;
        }
        BlockEntity be = level.getBlockEntity(headPos);
        if (!(be instanceof TrafficLightBlockEntity light)) {
            lastError = "Paired head is not a traffic-light frame @ " + headPos.toShortString();
            return;
        }
        light.setRtc400Controller(worldPosition);
        String bulbs = describeInstalledBulbs(light);
        if (headPos.equals(head1Pos)) {
            head1BulbReport = bulbs;
        }
        if (headPos.equals(head2Pos)) {
            head2BulbReport = bulbs;
        }

        boolean flashOn = aspect != RTCSignalAspect.FLASHING_YELLOW
                || RTCSignalAspectCalculator.flashingYellowLit(level.getGameTime());
        // Direct aspect apply: activates matching bulb or forces conventional R/Y/G slot so the
        // head cannot stay fully dark (except FY OFF phase).
        light.applyRtc400Aspect(aspect, flashOn);
        if ("NONE".equals(bulbs)) {
            lastError = "No bulbs were installed; auto-assigned " + aspect.name()
                    + " on conventional slot @ " + headPos.toShortString();
        }
    }

    private static String describeInstalledBulbs(TrafficLightBlockEntity light) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < light.getBulbCount(); i++) {
            EnumTrafficLightBulbTypes primary = light.getBulbTypeBySlot(i, 0);
            EnumTrafficLightBulbTypes secondary = light.getBulbTypeBySlot(i, 1);
            EnumTrafficLightBulbTypes t = primary != null ? primary : secondary;
            if (t != null) {
                if (!sb.isEmpty()) {
                    sb.append(',');
                }
                sb.append(t.name());
            }
        }
        return sb.isEmpty() ? "NONE" : sb.toString();
    }

    private void forceHeadsRed() {
        applyAspectToHead(head1Pos, RTCSignalAspect.RED);
        applyAspectToHead(head2Pos, RTCSignalAspect.RED);
        clearExternalOn(head1Pos);
        clearExternalOn(head2Pos);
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
        if (head1Pos != null) {
            RTCSignalPairingManager.release(level.dimension(), head1Pos, worldPosition);
            clearExternalOn(head1Pos);
            head1Pos = null;
        }
        if (head2Pos != null) {
            RTCSignalPairingManager.release(level.dimension(), head2Pos, worldPosition);
            clearExternalOn(head2Pos);
            head2Pos = null;
        }
        route1SignalPos = null;
        route2SignalPos = null;
    }

    private void updateLeds() {
        head1PairedLed = head1Pos != null;
        head2PairedLed = head2Pos != null;
        statusGreen = status == RTCSignalControllerStatus.OPERATIONAL;
        statusAmber = status == RTCSignalControllerStatus.WAITING;
        statusRed = status == RTCSignalControllerStatus.ERROR;
    }

    public boolean linkHead(RTCSignalPairingManager.LinkHead which, BlockPos headPos, UUID playerId) {
        if (level == null || headPos == null || headPos.equals(worldPosition)) {
            return false;
        }
        if (!(level.getBlockEntity(headPos) instanceof TrafficLightBlockEntity)) {
            return false;
        }
        if (RTCSignalPairingManager.isOwnedByOther(level, headPos, worldPosition)) {
            return false;
        }
        BlockPos previous = which == RTCSignalPairingManager.LinkHead.HEAD_1 ? head1Pos : head2Pos;
        if (previous != null) {
            RTCSignalPairingManager.release(level.dimension(), previous, worldPosition);
            clearExternalOn(previous);
        }
        if (!RTCSignalPairingManager.claimOrStealStale(level, headPos, worldPosition)) {
            return false;
        }
        if (which == RTCSignalPairingManager.LinkHead.HEAD_1) {
            head1Pos = headPos.immutable();
        } else {
            head2Pos = headPos.immutable();
        }
        TrafficLightBlockEntity light = (TrafficLightBlockEntity) level.getBlockEntity(headPos);
        light.setRtc400Controller(worldPosition);
        updateLeds();
        setChanged();
        // Recalc first so diverge/main get real Clear/Approach aspects — do not leave the new
        // head stuck on fail-safe red when the junction is idle/clear.
        serverRecalculate();
        syncToClient();
        return true;
    }

    public void unlinkHead(RTCSignalPairingManager.LinkHead which) {
        if (level == null) {
            return;
        }
        if (which == RTCSignalPairingManager.LinkHead.HEAD_1 && head1Pos != null) {
            RTCSignalPairingManager.release(level.dimension(), head1Pos, worldPosition);
            clearExternalOn(head1Pos);
            head1Pos = null;
        } else if (which == RTCSignalPairingManager.LinkHead.HEAD_2 && head2Pos != null) {
            RTCSignalPairingManager.release(level.dimension(), head2Pos, worldPosition);
            clearExternalOn(head2Pos);
            head2Pos = null;
        }
        updateLeds();
        setChanged();
        syncToClient();
    }

    public void swapHeads() {
        BlockPos tmp = head1Pos;
        head1Pos = head2Pos;
        head2Pos = tmp;
        headsSwapped = !headsSwapped;
        setChanged();
        syncToClient();
    }

    public void swapRoutes() {
        BlockPos tmp = route1SignalPos;
        route1SignalPos = route2SignalPos;
        route2SignalPos = tmp;
        routesSwapped = !routesSwapped;
        setChanged();
        syncToClient();
    }

    /**
     * Pair a Create signal (or another RTC-400’s attached Create) as the aspect source for a dual head.
     */
    public boolean linkRouteSignal(RTCSignalPairingManager.LinkHead which, BlockPos signalPos) {
        if (level == null || signalPos == null || signalPos.equals(worldPosition)) {
            return false;
        }
        BlockPos createPos = resolveCreateSignalPos(signalPos);
        if (createPos == null) {
            return false;
        }
        if (attachedSignalPos != null && createPos.equals(attachedSignalPos)) {
            return false; // don't pair this mast’s own Create as a route source
        }
        if (which == RTCSignalPairingManager.LinkHead.HEAD_1) {
            if (route2SignalPos != null && route2SignalPos.equals(createPos)) {
                route2SignalPos = null;
            }
            route1SignalPos = createPos.immutable();
        } else {
            if (route1SignalPos != null && route1SignalPos.equals(createPos)) {
                route1SignalPos = null;
            }
            route2SignalPos = createPos.immutable();
        }
        setChanged();
        serverRecalculate();
        syncToClient();
        return true;
    }

    public void unlinkRouteSignal(RTCSignalPairingManager.LinkHead which) {
        if (which == RTCSignalPairingManager.LinkHead.HEAD_1) {
            route1SignalPos = null;
        } else {
            route2SignalPos = null;
        }
        setChanged();
        syncToClient();
    }

    /** Create signal at pos, or attached Create of an RTC-400 at pos. */
    private BlockPos resolveCreateSignalPos(BlockPos pos) {
        if (CreateRtcSignalAccess.isCreateSignalBlock(level, pos)) {
            return pos.immutable();
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof RTC400BlockEntity other && other != this) {
            BlockPos attached = other.getAttachedSignalPos();
            if (attached != null && CreateRtcSignalAccess.isCreateSignalBlock(level, attached)) {
                return attached.immutable();
            }
        }
        return null;
    }

    public void setMode(RTCSignalControllerMode mode) {
        this.mode = mode == null ? RTCSignalControllerMode.AUTOMATIC : mode;
        setChanged();
        syncToClient();
    }

    // --- GUI accessors ---
    public RTCSignalControllerMode getMode() { return mode; }
    public RTCSignalAspect getHead1Aspect() { return head1Aspect; }
    public RTCSignalAspect getHead2Aspect() { return head2Aspect; }
    public RTCSignalControllerStatus getStatus() { return status; }
    public BlockPos getHead1Pos() { return head1Pos; }
    public BlockPos getHead2Pos() { return head2Pos; }
    public BlockPos getRoute1SignalPos() { return route1SignalPos; }
    public BlockPos getRoute2SignalPos() { return route2SignalPos; }
    public String getDiagnosticMessage() { return diagnosticMessage; }
    public String getRedReason() { return redReason; }
    public CreateAspect getCreateCurrent() { return createCurrent; }
    public CreateAspect getCreateNext() { return createNext; }
    public CreateAspect getCreateSecond() { return createSecond; }
    public boolean isJunctionDetected() { return junctionDetected; }
    public int getBranchCount() { return branchCount; }
    public String getSelectedRoute() { return selectedRoute; }
    public long getLastCalcGameTime() { return lastCalcGameTime; }
    public boolean isStatusGreen() { return statusGreen; }
    public boolean isStatusAmber() { return statusAmber; }
    public boolean isStatusRed() { return statusRed; }
    public boolean isHead1PairedLed() { return head1PairedLed; }
    public boolean isHead2PairedLed() { return head2PairedLed; }
    public boolean isRoutesSwapped() { return routesSwapped; }
    public boolean isTerminalEndIsClear() { return terminalEndIsClear; }
    public boolean isDebugLogging() { return debugLogging; }
    public String getLastError() { return lastError; }
    public String getHead1BulbReport() { return head1BulbReport; }
    public String getHead2BulbReport() { return head2BulbReport; }
    public BlockPos getNextSignalPos() { return nextSignalPos; }
    public BlockPos getSecondSignalPos() { return secondSignalPos; }
    public String getBoundaryUuid() { return boundaryUuid; }
    public String getBoundarySide() { return boundarySide; }
    public String getProtectedTravel() { return protectedTravel; }
    public String getIncomingNode() { return incomingNode; }
    public String getOutgoingNode() { return outgoingNode; }
    public String getApproachingTrain() { return approachingTrain; }
    public String getTrainMoving() { return trainMoving; }
    public boolean isCreateSignalDetected() { return createSignalDetected; }
    public boolean isRailwayGraphFound() { return railwayGraphFound; }
    public String getLookaheadDiag() { return lookaheadDiag; }
    public String getTravelDirection() { return travelDirection; }
    public int getSignalsFound() { return signalsFound; }
    public String getNextSignalReport() { return nextSignalReport; }
    public String getSecondSignalReport() { return secondSignalReport; }
    public boolean isNextSignalPowered() { return nextSignalPowered; }
    public boolean isSecondSignalPowered() { return secondSignalPowered; }
    public String getRejectionReason() { return rejectionReason; }
    public String getTraversalEndReason() { return traversalEndReason; }
    public String getPrimaryConsistency() { return primaryConsistency; }

    public void setTerminalEndIsClear(boolean value) {
        this.terminalEndIsClear = value;
        setChanged();
    }

    public void setDebugLogging(boolean value) {
        this.debugLogging = value;
        setChanged();
    }

    private void syncToClient() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, 3);
        }
    }

    @Override
    public CompoundTag getClientToServerUpdateTag(HolderLookup.Provider provider) {
        CompoundTag tag = new CompoundTag();
        if (pendingGuiSync != null) {
            tag.merge(pendingGuiSync);
            pendingGuiSync = null;
        }
        tag.putString("mode", mode.name());
        tag.putBoolean("routesSwapped", routesSwapped);
        tag.putBoolean("terminalEndIsClear", terminalEndIsClear);
        tag.putBoolean("debugLogging", debugLogging);
        return tag;
    }

    @Override
    public void handleClientToServerUpdateTag(CompoundTag tag, HolderLookup.Provider provider) {
        if (tag.contains("mode")) {
            setMode(RTCSignalControllerMode.fromName(tag.getString("mode")));
        }
        if (tag.contains("routesSwapped")) {
            routesSwapped = tag.getBoolean("routesSwapped");
        }
        if (tag.contains("terminalEndIsClear")) {
            terminalEndIsClear = tag.getBoolean("terminalEndIsClear");
        }
        if (tag.contains("debugLogging")) {
            debugLogging = tag.getBoolean("debugLogging");
        }
        // beginLink must be handled even when no "action" key is present (LINK button path).
        if (tag.contains("beginLink")) {
            int head = tag.getInt("beginLink");
            String playerId = tag.contains("player") ? tag.getString("player") : "";
            if (!playerId.isEmpty()) {
                RTCSignalPairingManager.beginLink(playerId, worldPosition,
                        head == 2 ? RTCSignalPairingManager.LinkHead.HEAD_2
                                : RTCSignalPairingManager.LinkHead.HEAD_1);
            }
        }
        if (tag.contains("action")) {
            handleGuiAction(tag.getString("action"), tag);
        }
        setChanged();
        syncToClient();
    }

    public void queueGuiActionFromClient(String action) {
        pendingGuiSync = new CompoundTag();
        pendingGuiSync.putString("action", action);
        performClientToServerSync();
    }

    private void handleGuiAction(String action, CompoundTag tag) {
        switch (action) {
            case "unlink1" -> unlinkHead(RTCSignalPairingManager.LinkHead.HEAD_1);
            case "unlink2" -> unlinkHead(RTCSignalPairingManager.LinkHead.HEAD_2);
            case "swapHeads" -> swapHeads();
            case "swapRoutes" -> swapRoutes();
            default -> { }
        }
    }

    public void beginLinkFromClient(int head, String playerUuid) {
        pendingGuiSync = new CompoundTag();
        pendingGuiSync.putInt("beginLink", head);
        pendingGuiSync.putString("player", playerUuid);
        performClientToServerSync();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (attachedSignalPos != null) {
            tag.putIntArray("attachedSignal", new int[] {
                    attachedSignalPos.getX(), attachedSignalPos.getY(), attachedSignalPos.getZ() });
        }
        tag.putString("mode", mode.name());
        if (head1Pos != null) {
            tag.putIntArray("head1", new int[] { head1Pos.getX(), head1Pos.getY(), head1Pos.getZ() });
        }
        if (head2Pos != null) {
            tag.putIntArray("head2", new int[] { head2Pos.getX(), head2Pos.getY(), head2Pos.getZ() });
        }
        if (route1SignalPos != null) {
            tag.putIntArray("route1Signal", new int[] {
                    route1SignalPos.getX(), route1SignalPos.getY(), route1SignalPos.getZ() });
        }
        if (route2SignalPos != null) {
            tag.putIntArray("route2Signal", new int[] {
                    route2SignalPos.getX(), route2SignalPos.getY(), route2SignalPos.getZ() });
        }
        tag.putBoolean("routesSwapped", routesSwapped);
        tag.putBoolean("headsSwapped", headsSwapped);
        tag.putBoolean("terminalEndIsClear", terminalEndIsClear);
        tag.putBoolean("debugLogging", debugLogging);
        tag.putString("head1Aspect", head1Aspect.name());
        tag.putString("head2Aspect", head2Aspect.name());
        tag.putString("status", status.name());
        tag.putString("diagnostic", diagnosticMessage == null ? "" : diagnosticMessage);
        tag.putString("redReason", redReason == null ? "" : redReason);
        tag.putString("selectedRoute", selectedRoute == null ? "NONE" : selectedRoute);
        tag.putBoolean("junction", junctionDetected);
        tag.putInt("branchCount", branchCount);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        attachedSignalPos = readPos(tag, "attachedSignal");
        mode = RTCSignalControllerMode.fromName(tag.getString("mode"));
        head1Pos = readPos(tag, "head1");
        head2Pos = readPos(tag, "head2");
        route1SignalPos = readPos(tag, "route1Signal");
        route2SignalPos = readPos(tag, "route2Signal");
        routesSwapped = tag.getBoolean("routesSwapped");
        headsSwapped = tag.getBoolean("headsSwapped");
        terminalEndIsClear = !tag.contains("terminalEndIsClear") || tag.getBoolean("terminalEndIsClear");
        debugLogging = tag.getBoolean("debugLogging");
        head1Aspect = RTCSignalAspect.fromName(tag.getString("head1Aspect"));
        head2Aspect = RTCSignalAspect.fromName(tag.getString("head2Aspect"));
        status = RTCSignalControllerStatus.fromName(tag.getString("status"));
        diagnosticMessage = tag.getString("diagnostic");
        redReason = tag.getString("redReason");
        selectedRoute = tag.contains("selectedRoute") ? tag.getString("selectedRoute") : "NONE";
        junctionDetected = tag.getBoolean("junction");
        branchCount = tag.getInt("branchCount");
        updateLeds();
        // Server disk/chunk load only: claim pairings. Do NOT rewrite aspects here —
        // handleUpdateTag also calls loadAdditional, and forcing RED on permissive
        // aspects was wiping live Create/lookahead sync ("Awaiting railway validation").
        if (level != null && !level.isClientSide) {
            if (head1Pos != null) {
                RTCSignalPairingManager.claim(level.dimension(), head1Pos, worldPosition);
            }
            if (head2Pos != null) {
                RTCSignalPairingManager.claim(level.dimension(), head2Pos, worldPosition);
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
        tag.putBoolean("ledG", statusGreen);
        tag.putBoolean("ledA", statusAmber);
        tag.putBoolean("ledR", statusRed);
        tag.putBoolean("ledH1", head1PairedLed);
        tag.putBoolean("ledH2", head2PairedLed);
        tag.putString("createCurrent", createCurrent == null ? "UNKNOWN" : createCurrent.name());
        tag.putString("createNext", createNext == null ? "" : createNext.name());
        tag.putString("createSecond", createSecond == null ? "" : createSecond.name());
        tag.putString("selectedRoute", selectedRoute == null ? "NONE" : selectedRoute);
        tag.putString("boundaryUuid", boundaryUuid == null ? "—" : boundaryUuid);
        tag.putString("boundarySide", boundarySide == null ? "—" : boundarySide);
        tag.putString("protectedTravel", protectedTravel == null ? "—" : protectedTravel);
        tag.putString("incomingNode", incomingNode == null ? "—" : incomingNode);
        tag.putString("outgoingNode", outgoingNode == null ? "—" : outgoingNode);
        tag.putString("approachingTrain", approachingTrain == null ? "—" : approachingTrain);
        tag.putString("trainMoving", trainMoving == null ? "—" : trainMoving);
        tag.putString("lastError", lastError == null ? "" : lastError);
        String la = lookaheadDiag == null ? "—" : lookaheadDiag;
        if (la.length() > 900) {
            la = la.substring(0, 897) + "...";
        }
        tag.putString("lookaheadDiag", la);
        tag.putString("travelDir", trimTag(travelDirection, 200));
        tag.putInt("signalsFound", signalsFound);
        tag.putString("nextSigR", trimTag(nextSignalReport, 120));
        tag.putString("secondSigR", trimTag(secondSignalReport, 120));
        tag.putBoolean("nextPow", nextSignalPowered);
        tag.putBoolean("secondPow", secondSignalPowered);
        tag.putString("rejectR", trimTag(rejectionReason, 200));
        tag.putString("travEnd", trimTag(traversalEndReason, 40));
        tag.putString("primCons", trimTag(primaryConsistency, 80));
        tag.putString("head1Bulbs", head1BulbReport == null ? "—" : head1BulbReport);
        tag.putString("head2Bulbs", head2BulbReport == null ? "—" : head2BulbReport);
        tag.putBoolean("createDetected", createSignalDetected);
        tag.putBoolean("graphFound", railwayGraphFound);
        tag.putBoolean("junction", junctionDetected);
        tag.putInt("branchCount", branchCount);
        if (nextSignalPos != null) {
            tag.putIntArray("nextPos", new int[] { nextSignalPos.getX(), nextSignalPos.getY(), nextSignalPos.getZ() });
        }
        if (secondSignalPos != null) {
            tag.putIntArray("secondPos", new int[] { secondSignalPos.getX(), secondSignalPos.getY(), secondSignalPos.getZ() });
        }
        return tag;
    }

    @Override
    public void handleUpdateTag(CompoundTag tag, HolderLookup.Provider registries) {
        loadAdditional(tag, registries);
        statusGreen = tag.getBoolean("ledG");
        statusAmber = tag.getBoolean("ledA");
        statusRed = tag.getBoolean("ledR");
        head1PairedLed = tag.getBoolean("ledH1");
        head2PairedLed = tag.getBoolean("ledH2");
        createCurrent = CreateAspect.valueOf(tag.contains("createCurrent") && !tag.getString("createCurrent").isEmpty()
                ? tag.getString("createCurrent") : "UNKNOWN");
        createNext = tag.contains("createNext") && !tag.getString("createNext").isEmpty()
                ? CreateAspect.valueOf(tag.getString("createNext")) : null;
        createSecond = tag.contains("createSecond") && !tag.getString("createSecond").isEmpty()
                ? CreateAspect.valueOf(tag.getString("createSecond")) : null;
        selectedRoute = tag.getString("selectedRoute");
        boundaryUuid = tag.getString("boundaryUuid");
        boundarySide = tag.getString("boundarySide");
        protectedTravel = tag.getString("protectedTravel");
        incomingNode = tag.getString("incomingNode");
        outgoingNode = tag.getString("outgoingNode");
        approachingTrain = tag.getString("approachingTrain");
        trainMoving = tag.getString("trainMoving");
        lastError = tag.getString("lastError");
        lookaheadDiag = tag.contains("lookaheadDiag") ? tag.getString("lookaheadDiag") : "—";
        travelDirection = tag.contains("travelDir") ? tag.getString("travelDir") : "—";
        signalsFound = tag.getInt("signalsFound");
        nextSignalReport = tag.contains("nextSigR") ? tag.getString("nextSigR") : "—";
        secondSignalReport = tag.contains("secondSigR") ? tag.getString("secondSigR") : "—";
        nextSignalPowered = tag.getBoolean("nextPow");
        secondSignalPowered = tag.getBoolean("secondPow");
        rejectionReason = tag.contains("rejectR") ? tag.getString("rejectR") : "—";
        traversalEndReason = tag.contains("travEnd") ? tag.getString("travEnd") : "—";
        primaryConsistency = tag.contains("primCons") ? tag.getString("primCons") : "—";
        head1BulbReport = tag.getString("head1Bulbs");
        head2BulbReport = tag.getString("head2Bulbs");
        createSignalDetected = tag.getBoolean("createDetected");
        railwayGraphFound = tag.getBoolean("graphFound");
        junctionDetected = tag.getBoolean("junction");
        branchCount = tag.getInt("branchCount");
        nextSignalPos = readPos(tag, "nextPos");
        secondSignalPos = readPos(tag, "secondPos");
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
