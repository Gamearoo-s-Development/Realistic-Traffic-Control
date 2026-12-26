package com.gamearoosdevelopment.realistictrafficcontrol.tileentity;

import java.util.Arrays;
import java.util.List;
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
import com.gamearoosdevelopment.realistictrafficcontrol.signals.SignalHeadController;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspectCalculator.CreateAspect;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalControllerMode;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalControllerStatus;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalPairingManager;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.SignalRoleData;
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

public class RTC400BlockEntity extends SyncableBlockEntity implements SignalHeadController {

    /** Recalc about once per second — Create reflection is expensive. */
    private static final int RECALC_INTERVAL = 20;
    /** Brief settle after chunk load before first Create BE read. */
    private static final int WARMUP_TICKS = 20;
    /** Unpaired duals re-walk the graph this often; live inner lamps still refresh every recalc. */
    private static final int DUAL_REWALK_INTERVAL = 60;
    /** Cheap Create lamp change poll between full recalcs. */
    private static final int LAMP_POLL_INTERVAL = 2;

    /** Maximum number of paired signal heads / route signals per RTC-400. */
    public static final int MAX_HEADS = 4;

    private BlockPos attachedSignalPos;
    private long warmupStartedAt = -1L;
    private RTCSignalControllerMode mode = RTCSignalControllerMode.AUTOMATIC;
    private final BlockPos[] headPositions = new BlockPos[MAX_HEADS];
    /** Paired RTC-400 (preferred) or Create signal that each head (0..3) mimics. */
    private final BlockPos[] routeSignalPositions = new BlockPos[MAX_HEADS];
    private boolean routesSwapped;
    private boolean headsSwapped;
    private boolean terminalEndIsClear = true;

    private final RTCSignalAspect[] headAspects = {
            RTCSignalAspect.RED, RTCSignalAspect.RED, RTCSignalAspect.RED, RTCSignalAspect.RED
    };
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
    private SignalEvaluation cachedDualEval;
    private long lastDualWalkAt = -1L;
    private boolean headsNeedApply = true;
    private int lastLampSignature;
    private boolean statusGreen;
    private boolean statusAmber = true;
    private boolean statusRed;
    private boolean head1PairedLed;
    private boolean head2PairedLed;
    private boolean debugLogging;
    /** When true, trains stop if the attached Create signal is red. */
    private boolean aiStop = true;
    private String lastError = "";
    private final String[] headBulbReports = { "—", "—", "—", "—" };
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
        if (be.hasFlashingHead()) {
            be.applyFlashingToHeads(level);
        }
        int phase = Math.floorMod(pos.getX() * 31 + pos.getZ() * 17 + pos.getY(), RECALC_INTERVAL);
        if ((level.getGameTime() + phase) % RECALC_INTERVAL == 0) {
            be.serverRecalculate();
            be.lastLampSignature = be.computeLampSignature();
            return;
        }
        // Between full recalcs, poll only the Create lamps this mast depends on so heads follow
        // a train tripping the signal within a couple of ticks instead of up to a second later.
        if ((level.getGameTime() + phase) % LAMP_POLL_INTERVAL == 0) {
            int sig = be.computeLampSignature();
            if (sig != be.lastLampSignature) {
                be.serverRecalculate();
                be.lastLampSignature = be.computeLampSignature();
            }
        }
    }

    /** Hash of every Create lamp / monitored RTC-400 aspect that feeds this mast's heads. */
    private int computeLampSignature() {
        if (level == null || attachedSignalPos == null) {
            return 0;
        }
        int h = CreateRtcSignalAccess.quickLampCode(level, attachedSignalPos);
        for (int i = 0; i < MAX_HEADS; i++) {
            h = 31 * h + routeSourceCode(routeSignalPositions[i]);
        }
        if (isMultiHead() && cachedDualEval != null) {
            h = 31 * h + walkLampCode(cachedDualEval.single());
            h = 31 * h + walkLampCode(cachedDualEval.mainWalk());
            h = 31 * h + walkLampCode(cachedDualEval.divergeWalk());
            List<WalkOutcome> branches = cachedDualEval.branchWalks();
            if (branches != null) {
                for (WalkOutcome w : branches) {
                    h = 31 * h + walkLampCode(w);
                }
            }
        }
        return h;
    }

    private int walkLampCode(WalkOutcome walk) {
        if (walk == null || walk.nextPos() == null) {
            return 0;
        }
        return routeSourceCode(walk.nextPos());
    }

    private int routeSourceCode(BlockPos target) {
        if (target == null || level == null || !level.isLoaded(target)) {
            return 0;
        }
        BlockEntity be = level.getBlockEntity(target);
        if (be instanceof RTC400BlockEntity monitored && monitored != this) {
            RTCSignalAspect a = monitored.getMonitoredAspect();
            int code = a == null ? 0 : 1 + a.ordinal();
            return code * 1000 + CreateRtcSignalAccess.quickLampCode(level, monitored.getAttachedSignalPos());
        }
        int code = CreateRtcSignalAccess.quickLampCode(level, target);
        RTC400BlockEntity monitored = code != 0 ? findControllerForSignal(level, target) : null;
        if (monitored != null && monitored != this) {
            RTCSignalAspect a = monitored.getMonitoredAspect();
            code = code * 1000 + (a == null ? 0 : 1 + a.ordinal());
        }
        return code;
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
        Arrays.fill(headAspects, RTCSignalAspect.RED);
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
        RTCSignalAspect[] prevAspects = Arrays.copyOf(headAspects, MAX_HEADS);
        RTCSignalControllerStatus prevStatus = status;
        String prevDiag = diagnosticMessage;
        String prevRed = redReason;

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
        if (attachedSignalPos != null && SignalRoleData.isZoneSignal(level, attachedSignalPos)) {
            CreateRtcSignalAccess.restoreEntrySignal(level, attachedSignalPos);
        }
        if (attachedSignalPos == null
                || !CreateRtcSignalAccess.isCreateSignalBlock(level, attachedSignalPos)) {
            Arrays.fill(headAspects, RTCSignalAspect.RED);
            status = RTCSignalControllerStatus.ERROR;
            diagnosticMessage = "No attached Create signal";
            redReason = diagnosticMessage;
            if (!Arrays.equals(prevAspects, headAspects) || prevStatus != status) {
                applyAspectsToHeads();
                updateLeds();
                setChanged();
                syncToClient();
            }
            return;
        }

        // Mimic path: read the attached Create lamp only. Graph walks are reserved for unpaired
        // multi-head auto-walk so yards with many RTC-400s do not saturate Create scan budget.
        CreateRtcSignalAccess.MimicResult mimic = CreateRtcSignalAccess.readMimicAspect(level, attachedSignalPos);
        if (mimic == null || !mimic.ok()) {
            Arrays.fill(headAspects, RTCSignalAspect.RED);
            status = RTCSignalControllerStatus.ERROR;
            diagnosticMessage = mimic == null || mimic.message() == null || mimic.message().isEmpty()
                    ? "Create signal unread" : mimic.message();
            redReason = diagnosticMessage;
            selectedRoute = "NONE";
        } else {
            createSignalDetected = true;
            createCurrent = mimic.aspect();
            boolean forced = mimic.forcedRed();
            boolean ownStop = forced || isCreateStopLamp(createCurrent);
            boolean wantMulti = isMultiHead();
            lastError = "";
            if (!wantMulti) {
                RTCSignalAspect aspect = RTCSignalAspectCalculator.mimicCreateApproach(createCurrent, forced);
                Arrays.fill(headAspects, RTCSignalAspect.RED);
                headAspects[0] = aspect;
                selectedRoute = "MAIN";
                status = RTCSignalControllerStatus.OPERATIONAL;
                diagnosticMessage = "mimic approach / " + createCurrent;
                redReason = aspect == RTCSignalAspect.RED ? "Create signal stop" : "";
            } else if (allPairedHeadsHaveRoutes()) {
                applyPairedRouteAspects(forced, createCurrent,
                        ownStop ? RTCSignalAspect.RED : RTCSignalAspect.GREEN);
                applyHeadsSwapped();
                selectedRoute = "PAIRED";
                status = RTCSignalControllerStatus.OPERATIONAL;
                diagnosticMessage = formatMultiDiagnostic("paired", createCurrent);
                redReason = allPairedHeadsRed() ? "all routes stop" : "";
            } else {
                SignalEvaluation dualEval = resolveDualEvaluation();
                String dualMsg = dualEval != null && dualEval.diagnostics() != null
                        ? dualEval.diagnostics().message() : "";
                boolean dualOk = dualEval != null && dualEval.graphValid();
                boolean dualBudgetMiss = dualEval != null && !dualOk && dualMsg != null
                        && dualMsg.toLowerCase(java.util.Locale.ROOT).contains("budget");
                if (dualOk) {
                    applyDiagnostics(dualEval.diagnostics());
                    createCurrent = mimic.aspect();
                    WalkOutcome single = dualEval.single();
                    createNext = single.next();
                    createSecond = single.second();
                    nextSignalPos = single.nextPos();
                    secondSignalPos = single.secondPos();
                    junctionDetected = dualEval.junction() != null && dualEval.junction().junction();
                    branchCount = dualEval.junction() != null ? dualEval.junction().branchCount() : 0;
                    lastRailwayVersion = dualEval.railwayVersion();
                    lastError = "";
                    recalculateMultiHead(dualEval);
                } else if (dualBudgetMiss) {
                    if (hasPairedRoutes()) {
                        applyPairedRouteAspects(forced, createCurrent, null);
                        applyHeadsSwapped();
                    }
                    status = RTCSignalControllerStatus.OPERATIONAL;
                    diagnosticMessage = dualMsg;
                    redReason = "";
                } else if (hasPairedRoutes()) {
                    applyPairedRouteAspects(forced, createCurrent,
                            dualFallbackFromCreateLamp(createCurrent, ownStop));
                    applyHeadsSwapped();
                    selectedRoute = "PAIRED";
                    status = RTCSignalControllerStatus.OPERATIONAL;
                    diagnosticMessage = "multi paired routes (walk fallback)";
                    redReason = allPairedHeadsRed() ? "all routes stop" : "";
                } else {
                    RTCSignalAspect aspect = dualFallbackFromCreateLamp(createCurrent, ownStop);
                    fillPairedHeads(aspect);
                    selectedRoute = "MAIN";
                    status = RTCSignalControllerStatus.OPERATIONAL;
                    diagnosticMessage = "dual failed — Create lamp / " + dualMsg;
                    redReason = aspect == RTCSignalAspect.RED ? "Create signal stop" : "";
                }
            }
        }
        if (debugLogging && lastError != null && !lastError.isEmpty()) {
            com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl.LOGGER.info(
                    "RTC-400 @ {}: {}", worldPosition, lastError);
        }

        boolean aspectChanged = !Arrays.equals(prevAspects, headAspects);
        boolean prevGreen = statusGreen;
        boolean prevAmber = statusAmber;
        boolean prevRedLed = statusRed;
        boolean prevH1Led = head1PairedLed;
        boolean prevH2Led = head2PairedLed;
        updateLeds();
        boolean statusChanged = prevStatus != status
                || !java.util.Objects.equals(prevDiag, diagnosticMessage)
                || !java.util.Objects.equals(prevRed, redReason)
                || prevGreen != statusGreen
                || prevAmber != statusAmber
                || prevRedLed != statusRed
                || prevH1Led != head1PairedLed
                || prevH2Led != head2PairedLed;
        // Re-drive heads on every recalc. applyRtc400Aspect is a no-op when the head already
        // shows this aspect, so this only repairs a head that was missed or overwritten.
        if (hasAnyPairedHead()) {
            applyAspectsToHeads();
            headsNeedApply = false;
        }
        if (aspectChanged || statusChanged) {
            setChanged();
            syncToClient();
        }
    }

    /**
     * Unpaired multi-head: reuse the last graph walk and refresh inner lamps live.
     * Full re-walk only on track edits, cache expiry, or first success.
     */
    private SignalEvaluation resolveDualEvaluation() {
        int version = CreateRtcSignalAccess.currentRailwayVersion(level);
        boolean cacheFresh = cachedDualEval != null && cachedDualEval.graphValid()
                && lastRailwayVersion == version
                && lastDualWalkAt >= 0L
                && level.getGameTime() - lastDualWalkAt < DUAL_REWALK_INTERVAL;
        if (cacheFresh) {
            return cachedDualEval;
        }
        SignalEvaluation walked = CreateRtcSignalAccess.evaluate(level, attachedSignalPos, true);
        if (walked.graphValid()) {
            cachedDualEval = walked;
            lastDualWalkAt = level.getGameTime();
            lastRailwayVersion = walked.railwayVersion();
            return walked;
        }
        String msg = walked.diagnostics() != null ? walked.diagnostics().message() : "";
        boolean budgetMiss = msg != null && msg.toLowerCase(java.util.Locale.ROOT).contains("budget");
        if (budgetMiss && cachedDualEval != null && cachedDualEval.graphValid()) {
            return cachedDualEval;
        }
        return walked;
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
        Arrays.fill(headAspects, RTCSignalAspect.RED);
        headAspects[0] = aspect;
        selectedRoute = "MAIN";
        status = !eval.graphValid() ? RTCSignalControllerStatus.ERROR : RTCSignalControllerStatus.OPERATIONAL;
        diagnosticMessage = eval.diagnostics().message() + " / mimic approach / " + walk.endReason();
        redReason = aspect == RTCSignalAspect.RED ? explainRed(eval, walk) : "";
    }

    private void recalculateMultiHead(SignalEvaluation eval) {
        WalkOutcome walk = eval.single();
        nextSignalPos = walk.nextPos();
        secondSignalPos = walk.secondPos();
        createNext = walk.next();
        createSecond = walk.second();

        boolean forced = isCreateSignalForcedRed()
                || (eval.diagnostics() != null && eval.diagnostics().createForcedRed());
        CreateAspect ownLamp = createCurrent != null ? createCurrent : eval.current();
        boolean ownStop = forced || isCreateStopLamp(ownLamp) || ownAttachedCreateIsStop();
        boolean hasPaired = hasPairedRoutes();
        List<WalkOutcome> branchWalks = eval.branchWalks() == null ? List.of() : eval.branchWalks();
        boolean hasForkBranches = eval.junction() != null && eval.junction().junction()
                && (!branchWalks.isEmpty()
                        || (eval.junction().mainBranch() != null && eval.junction().divergeBranch() != null));

        // No resolved fork branches: use paired route signals if set, else mirror Create lamp.
        if (!hasForkBranches) {
            if (hasPaired) {
                applyPairedRouteAspects(forced, ownLamp,
                        ownStop ? RTCSignalAspect.RED : RTCSignalAspect.GREEN);
                applyHeadsSwapped();
                selectedRoute = "PAIRED";
                status = RTCSignalControllerStatus.OPERATIONAL;
                diagnosticMessage = formatMultiDiagnostic("paired", ownLamp);
                redReason = allPairedHeadsRed() ? "all routes stop" : "";
                return;
            }
            RTCSignalAspect aspect = dualFallbackFromCreateLamp(ownLamp, ownStop);
            fillPairedHeads(aspect);
            selectedRoute = "MAIN";
            status = RTCSignalControllerStatus.OPERATIONAL;
            diagnosticMessage = eval.diagnostics().message() + " / multi lamp fallback / " + walk.endReason();
            redReason = aspect == RTCSignalAspect.RED ? explainRed(eval, walk) : "";
            return;
        }

        RouteAuthorization auth = eval.authorization();
        if (routesSwapped) {
            auth = new RouteAuthorization(auth.resolved(), auth.divergeAuthorized(), auth.mainAuthorized(),
                    auth.otherConflict(), auth.reason() + "+swapped");
        }

        WalkOutcome mainWalk = branchWalks.isEmpty() ? eval.mainWalk() : branchWalks.get(0);
        WalkOutcome divWalk = branchWalks.size() >= 2 ? branchWalks.get(1) : eval.divergeWalk();
        if (routesSwapped) {
            WalkOutcome tmp = mainWalk;
            mainWalk = divWalk;
            divWalk = tmp;
        }
        nextSignalPos = mainWalk.nextPos();
        secondSignalPos = mainWalk.secondPos();
        createNext = mainWalk.next();
        createSecond = mainWalk.second();

        // Multi-head (1–4): this mast’s own Create red/forced → all stop.
        // Otherwise each head prefers its explicitly paired RTC-400/Create signal, then auto-walks its branch.
        if (ownStop) {
            Arrays.fill(headAspects, RTCSignalAspect.RED);
        } else {
            for (int i = 0; i < MAX_HEADS; i++) {
                BlockPos routePos = getEffectiveRouteSignalPos(i);
                RTCSignalAspect paired = aspectFromPairedRouteSignal(routePos);
                if (paired != null) {
                    headAspects[i] = paired;
                    continue;
                }
                WalkOutcome branchWalk = getEffectiveBranchWalk(i, mainWalk, divWalk, branchWalks);
                if (branchWalk != null) {
                    headAspects[i] = copyInnerRouteAspect(ownLamp, branchWalk, eval.graphValid());
                } else {
                    headAspects[i] = RTCSignalAspect.RED;
                }
            }
        }

        if (auth.idle()) {
            selectedRoute = hasPaired ? "PAIRED" : "IDLE";
        } else if (auth.resolved() && auth.mainAuthorized()) {
            selectedRoute = "MAIN";
        } else if (auth.resolved() && auth.divergeAuthorized()) {
            selectedRoute = "DIVERGING";
        } else {
            selectedRoute = "NONE";
        }
        status = !eval.graphValid() ? RTCSignalControllerStatus.ERROR : RTCSignalControllerStatus.OPERATIONAL;
        diagnosticMessage = formatMultiDiagnostic("fork", ownLamp);
        redReason = allPairedHeadsRed() ? "all routes stop" : "";
        applyHeadsSwapped();
    }

    private WalkOutcome getEffectiveBranchWalk(int headIndex, WalkOutcome mainWalk, WalkOutcome divWalk,
            List<WalkOutcome> branchWalks) {
        if (headIndex == 0) {
            return mainWalk;
        }
        if (headIndex == 1) {
            return divWalk;
        }
        if (branchWalks != null && headIndex < branchWalks.size()) {
            return branchWalks.get(headIndex);
        }
        return null;
    }

    private BlockPos getEffectiveRouteSignalPos(int headIndex) {
        if (routesSwapped && headIndex == 0) {
            return routeSignalPositions[1];
        }
        if (routesSwapped && headIndex == 1) {
            return routeSignalPositions[0];
        }
        return routeSignalPositions[headIndex];
    }

    private void applyHeadsSwapped() {
        if (headsSwapped) {
            RTCSignalAspect tmp = headAspects[0];
            headAspects[0] = headAspects[1];
            headAspects[1] = tmp;
        }
    }

    private void fillPairedHeads(RTCSignalAspect aspect) {
        Arrays.fill(headAspects, RTCSignalAspect.RED);
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null || i < 2) {
                headAspects[i] = aspect;
            }
        }
    }

    private String formatMultiDiagnostic(String label, CreateAspect lamp) {
        StringBuilder sb = new StringBuilder(label).append(" lamp=").append(lamp);
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null || routeSignalPositions[i] != null || i < 2) {
                sb.append(" H").append(i + 1).append('=').append(headAspects[i]);
            }
        }
        return sb.toString();
    }

    /** Dual/multi mast when routes are unknown — mirror Create, never approach-green. */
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

    private void applyPairedRouteAspects(boolean forced, CreateAspect lamp, RTCSignalAspect unpairedDefault) {
        if (forced || isCreateStopLamp(lamp) || ownAttachedCreateIsStop()) {
            Arrays.fill(headAspects, RTCSignalAspect.RED);
            return;
        }
        for (int i = 0; i < MAX_HEADS; i++) {
            RTCSignalAspect paired = aspectFromPairedRouteSignal(getEffectiveRouteSignalPos(i));
            if (paired != null) {
                headAspects[i] = paired;
            } else if (unpairedDefault != null) {
                headAspects[i] = (headPositions[i] != null || i < 2) ? unpairedDefault : RTCSignalAspect.RED;
            }
        }
    }

    private static boolean isCreateStopLamp(CreateAspect lamp) {
        return lamp == CreateAspect.RED || lamp == CreateAspect.INVALID || lamp == CreateAspect.UNKNOWN;
    }

    private boolean isCreateSignalForcedRed() {
        return level != null && attachedSignalPos != null && level.isLoaded(attachedSignalPos)
                && CreateRtcSignalAccess.isCreateSignalPowered(level, attachedSignalPos);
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
     * Aspect exposed when another RTC-400 monitors this controller.
     * Single-head returns head 1; multi-head returns the most permissive paired head aspect
     * so a junction ahead with at least one clear exit reports clear instead of hiding behind head 1.
     */
    public RTCSignalAspect getMonitoredAspect() {
        if (!isMultiHead()) {
            return headAspects[0];
        }
        RTCSignalAspect best = null;
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] == null) {
                continue;
            }
            RTCSignalAspect a = headAspects[i];
            if (a != null && (best == null || aspectRank(a) > aspectRank(best))) {
                best = a;
            }
        }
        return best != null ? best : headAspects[0];
    }

    /** True when every in-use head is red (single-head: head 1). */
    public boolean isAllHeadsRed() {
        return everyRelevantHeadIs(RTCSignalAspect.RED);
    }

    /** True when every in-use head is green (single-head: head 1). */
    public boolean isAllHeadsGreen() {
        return everyRelevantHeadIs(RTCSignalAspect.GREEN);
    }

    private boolean everyRelevantHeadIs(RTCSignalAspect want) {
        if (!isMultiHead()) {
            return headAspects[0] == want;
        }
        boolean any = false;
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] == null && i >= 2) {
                continue;
            }
            any = true;
            if (headAspects[i] != want) {
                return false;
            }
        }
        return any || headAspects[0] == want;
    }

    private static int aspectRank(RTCSignalAspect aspect) {
        return switch (aspect) {
            case GREEN -> 3;
            case FLASHING_YELLOW -> 2;
            case YELLOW -> 1;
            case RED -> 0;
        };
    }

    /**
     * Aspect from a paired RTC-400 (preferred, stored directly) or Create signal:
     * Create block red → red; otherwise use the monitored RTC-400’s displayed aspect.
     */
    private RTCSignalAspect aspectFromPairedRouteSignal(BlockPos targetPos) {
        if (targetPos == null || level == null || !level.isLoaded(targetPos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(targetPos);
        if (be instanceof RTC400BlockEntity monitored && monitored != this) {
            if (monitored.ownAttachedCreateIsStop()) {
                return RTCSignalAspect.RED;
            }
            RTCSignalAspect allowed = monitored.getMonitoredAspect();
            return allowed != null ? allowed : RTCSignalAspect.RED;
        }
        if (!CreateRtcSignalAccess.isCreateSignalBlock(level, targetPos)) {
            return null;
        }
        CreateRtcSignalAccess.MimicResult mimic = CreateRtcSignalAccess.readMimicAspect(level, targetPos);
        if (mimic != null && mimic.ok()
                && (mimic.forcedRed() || isCreateStopLamp(mimic.aspect()))) {
            return RTCSignalAspect.RED;
        }
        RTC400BlockEntity monitored = findControllerForSignal(level, targetPos);
        if (monitored != null && monitored != this) {
            RTCSignalAspect allowed = monitored.getMonitoredAspect();
            if (allowed != null) {
                return allowed;
            }
        }
        if (mimic == null || !mimic.ok()) {
            return RTCSignalAspect.RED;
        }
        return RTCSignalAspectCalculator.mimicCreateApproach(mimic.aspect(), mimic.forcedRed());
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
     * Dual/multi-ahead: mimic the next Create lamp (or its attached RTC-400) on this route;
     * its own red counts, else end-of-track.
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
            if (mimic != null && mimic.ok()
                    && (mimic.forcedRed() || isCreateStopLamp(mimic.aspect()))) {
                return RTCSignalAspect.RED;
            }
            RTC400BlockEntity monitored = findControllerForSignal(level, innerPos);
            if (monitored != null && monitored != this) {
                RTCSignalAspect allowed = monitored.getMonitoredAspect();
                if (allowed != null) {
                    return allowed;
                }
            }
            if (mimic != null && mimic.ok()) {
                return RTCSignalAspectCalculator.mimicCreateApproach(mimic.aspect(), mimic.forcedRed());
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
        return RTCSignalAspectCalculator.mimicCreateApproach(next, false);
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
        for (int i = 0; i < MAX_HEADS; i++) {
            applyAspectToHead(headPositions[i], headAspects[i]);
        }
    }

    private void applyFlashingToHeads(Level level) {
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headAspects[i] == RTCSignalAspect.FLASHING_YELLOW) {
                applyAspectToHead(headPositions[i], headAspects[i]);
            }
        }
    }

    private boolean hasFlashingHead() {
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headAspects[i] == RTCSignalAspect.FLASHING_YELLOW) {
                return true;
            }
        }
        return false;
    }

    public boolean isMultiHead() {
        if (mode == RTCSignalControllerMode.DUAL_SIGNAL) {
            return true;
        }
        for (int i = 1; i < MAX_HEADS; i++) {
            if (headPositions[i] != null) {
                return true;
            }
        }
        return false;
    }

    private boolean hasAnyPairedHead() {
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPairedRoutes() {
        for (int i = 0; i < MAX_HEADS; i++) {
            if (routeSignalPositions[i] != null) {
                return true;
            }
        }
        return false;
    }

    private boolean allPairedHeadsHaveRoutes() {
        boolean any = false;
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null) {
                any = true;
                if (getEffectiveRouteSignalPos(i) == null) {
                    return false;
                }
            }
        }
        return any;
    }

    private boolean allPairedHeadsRed() {
        boolean any = false;
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPositions[i] != null || i < 2) {
                any = true;
                if (headAspects[i] != RTCSignalAspect.RED) {
                    return false;
                }
            }
        }
        return any;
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
        for (int i = 0; i < MAX_HEADS; i++) {
            if (headPos.equals(headPositions[i])) {
                headBulbReports[i] = bulbs;
            }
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
        for (int i = 0; i < MAX_HEADS; i++) {
            applyAspectToHead(headPositions[i], RTCSignalAspect.RED);
            clearExternalOn(headPositions[i]);
        }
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
            routeSignalPositions[i] = null;
        }
    }

    private void updateLeds() {
        head1PairedLed = headPositions[0] != null;
        head2PairedLed = headPositions[1] != null || headPositions[2] != null || headPositions[3] != null;
        statusGreen = status == RTCSignalControllerStatus.OPERATIONAL;
        statusAmber = status == RTCSignalControllerStatus.WAITING;
        statusRed = status == RTCSignalControllerStatus.ERROR;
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
        cachedDualEval = null;
        updateLeds();
        setChanged();
        // Recalc first so diverge/main get real Clear/Approach aspects — do not leave the new
        // head stuck on fail-safe red when the junction is idle/clear.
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
        headAspects[idx] = RTCSignalAspect.RED;
        cachedDualEval = null;
        headsNeedApply = true;
        updateLeds();
        setChanged();
        syncToClient();
    }

    public void swapHeads() {
        BlockPos tmp = headPositions[0];
        headPositions[0] = headPositions[1];
        headPositions[1] = tmp;
        headsSwapped = !headsSwapped;
        setChanged();
        syncToClient();
    }

    public void swapRoutes() {
        BlockPos tmp = routeSignalPositions[0];
        routeSignalPositions[0] = routeSignalPositions[1];
        routeSignalPositions[1] = tmp;
        routesSwapped = !routesSwapped;
        setChanged();
        syncToClient();
    }

    /**
     * Pair another RTC-400 (preferred, stored directly) or a Create signal as the aspect source
     * for one of the 4 heads.
     */
    public boolean linkRouteSignal(RTCSignalPairingManager.LinkHead which, BlockPos targetPos) {
        if (level == null || which == null || targetPos == null || targetPos.equals(worldPosition)) {
            return false;
        }
        BlockPos stored = resolveRouteTargetPos(targetPos);
        if (stored == null) {
            return false;
        }
        // Reject this mast's own Create signal or an RTC-400 attached to the same Create signal.
        if (attachedSignalPos != null && isSameRouteTarget(level, stored, attachedSignalPos)) {
            return false;
        }
        int idx = which.zeroIndex();
        for (int i = 0; i < MAX_HEADS; i++) {
            if (i != idx && routeSignalPositions[i] != null
                    && isSameRouteTarget(level, routeSignalPositions[i], stored)) {
                routeSignalPositions[i] = null;
            }
        }
        routeSignalPositions[idx] = stored.immutable();
        cachedDualEval = null;
        headsNeedApply = true;
        setChanged();
        serverRecalculate();
        syncToClient();
        return true;
    }

    public void unlinkRouteSignal(RTCSignalPairingManager.LinkHead which) {
        if (which == null) {
            return;
        }
        routeSignalPositions[which.zeroIndex()] = null;
        cachedDualEval = null;
        headsNeedApply = true;
        setChanged();
        syncToClient();
    }

    /** True if two positions refer to the same RTC-400 / Create signal pair. */
    public static boolean isSameRouteTarget(Level level, BlockPos a, BlockPos b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        if (level == null) {
            return false;
        }
        BlockPos createA = attachedCreateOf(level, a);
        BlockPos createB = attachedCreateOf(level, b);
        if (createA != null && createA.equals(b)) {
            return true;
        }
        if (createB != null && createB.equals(a)) {
            return true;
        }
        return createA != null && createA.equals(createB);
    }

    private static BlockPos attachedCreateOf(Level level, BlockPos pos) {
        if (pos == null || !level.isLoaded(pos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof RTC400BlockEntity rtc) {
            return rtc.getAttachedSignalPos();
        }
        return null;
    }

    /** Store an RTC-400 directly when clicked; otherwise store the Create signal block. */
    private BlockPos resolveRouteTargetPos(BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof RTC400BlockEntity other && other != this) {
            return other.getBlockPos().immutable();
        }
        if (CreateRtcSignalAccess.isCreateSignalBlock(level, pos)) {
            return pos.immutable();
        }
        return null;
    }

    public void setMode(RTCSignalControllerMode mode) {
        this.mode = mode == null ? RTCSignalControllerMode.AUTOMATIC : mode;
        cachedDualEval = null;
        headsNeedApply = true;
        setChanged();
        syncToClient();
    }

    // --- GUI accessors ---
    public RTCSignalControllerMode getMode() { return mode; }
    public RTCSignalAspect getHead1Aspect() { return headAspects[0]; }
    public RTCSignalAspect getHead2Aspect() { return headAspects[1]; }
    public RTCSignalAspect getHead3Aspect() { return headAspects[2]; }
    public RTCSignalAspect getHead4Aspect() { return headAspects[3]; }
    public RTCSignalAspect getHeadAspect(int index) {
        return index >= 0 && index < MAX_HEADS ? headAspects[index] : RTCSignalAspect.RED;
    }
    public RTCSignalControllerStatus getStatus() { return status; }
    public BlockPos getHead1Pos() { return headPositions[0]; }
    public BlockPos getHead2Pos() { return headPositions[1]; }
    public BlockPos getHead3Pos() { return headPositions[2]; }
    public BlockPos getHead4Pos() { return headPositions[3]; }
    public BlockPos getHeadPos(int index) {
        return index >= 0 && index < MAX_HEADS ? headPositions[index] : null;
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
    public BlockPos getRoute1SignalPos() { return routeSignalPositions[0]; }
    public BlockPos getRoute2SignalPos() { return routeSignalPositions[1]; }
    public BlockPos getRoute3SignalPos() { return routeSignalPositions[2]; }
    public BlockPos getRoute4SignalPos() { return routeSignalPositions[3]; }
    public BlockPos getRouteSignalPos(int index) {
        return index >= 0 && index < MAX_HEADS ? routeSignalPositions[index] : null;
    }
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
    public String getHead1BulbReport() { return headBulbReports[0]; }
    public String getHead2BulbReport() { return headBulbReports[1]; }
    public String getHead3BulbReport() { return headBulbReports[2]; }
    public String getHead4BulbReport() { return headBulbReports[3]; }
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

    public boolean isAiStop() {
        return aiStop;
    }

    public void setAiStop(boolean value) {
        this.aiStop = value;
        setChanged();
    }

    private void syncToClient() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, 2);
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
        tag.putBoolean("aiStop", aiStop);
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
        if (tag.contains("aiStop")) {
            aiStop = tag.getBoolean("aiStop");
        }
        // beginLink must be handled even when no "action" key is present (LINK button path).
        if (tag.contains("beginLink")) {
            int head = tag.getInt("beginLink");
            String playerId = tag.contains("player") ? tag.getString("player") : "";
            if (!playerId.isEmpty()) {
                RTCSignalPairingManager.beginLink(playerId, worldPosition,
                        RTCSignalPairingManager.LinkHead.fromIndex(head));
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
            case "unlink3" -> unlinkHead(RTCSignalPairingManager.LinkHead.HEAD_3);
            case "unlink4" -> unlinkHead(RTCSignalPairingManager.LinkHead.HEAD_4);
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
        for (int i = 0; i < MAX_HEADS; i++) {
            int num = i + 1;
            if (headPositions[i] != null) {
                tag.putIntArray("head" + num, new int[] {
                        headPositions[i].getX(), headPositions[i].getY(), headPositions[i].getZ() });
            }
            if (routeSignalPositions[i] != null) {
                tag.putIntArray("route" + num + "Signal", new int[] {
                        routeSignalPositions[i].getX(), routeSignalPositions[i].getY(),
                        routeSignalPositions[i].getZ() });
            }
        }
        tag.putBoolean("routesSwapped", routesSwapped);
        tag.putBoolean("headsSwapped", headsSwapped);
        tag.putBoolean("terminalEndIsClear", terminalEndIsClear);
        tag.putBoolean("debugLogging", debugLogging);
        tag.putBoolean("aiStop", aiStop);
        for (int i = 0; i < MAX_HEADS; i++) {
            tag.putString("head" + (i + 1) + "Aspect",
                    headAspects[i] == null ? RTCSignalAspect.RED.name() : headAspects[i].name());
        }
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
        for (int i = 0; i < MAX_HEADS; i++) {
            int num = i + 1;
            headPositions[i] = readPos(tag, "head" + num);
            routeSignalPositions[i] = readPos(tag, "route" + num + "Signal");
        }
        routesSwapped = tag.getBoolean("routesSwapped");
        headsSwapped = tag.getBoolean("headsSwapped");
        terminalEndIsClear = !tag.contains("terminalEndIsClear") || tag.getBoolean("terminalEndIsClear");
        debugLogging = tag.getBoolean("debugLogging");
        aiStop = !tag.contains("aiStop") || tag.getBoolean("aiStop");
        for (int i = 0; i < MAX_HEADS; i++) {
            String key = "head" + (i + 1) + "Aspect";
            headAspects[i] = tag.contains(key) ? RTCSignalAspect.fromName(tag.getString(key)) : RTCSignalAspect.RED;
        }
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
        for (int i = 0; i < MAX_HEADS; i++) {
            tag.putString("head" + (i + 1) + "Bulbs", headBulbReports[i] == null ? "—" : headBulbReports[i]);
        }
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
        for (int i = 0; i < MAX_HEADS; i++) {
            String key = "head" + (i + 1) + "Bulbs";
            headBulbReports[i] = tag.contains(key) ? tag.getString(key) : "—";
        }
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
