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
        if (level == null || signalPos == null) {
            return false;
        }
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos adj = signalPos.relative(dir);
            if (!level.isLoaded(adj)) {
                continue;
            }
            BlockEntity be = level.getBlockEntity(adj);
            if (be instanceof RTC400BlockEntity controller
                    && signalPos.equals(controller.getAttachedSignalPos())) {
                return true;
            }
        }
        return false;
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

        // Nixie-style: mirror Create RED/YELLOW/GREEN only — no lookahead / FY / junction logic.
        CreateRtcSignalAccess.MimicResult mimic = CreateRtcSignalAccess.readMimicAspect(level, attachedSignalPos);
        createSignalDetected = mimic.ok();
        railwayGraphFound = mimic.ok();
        createCurrent = mimic.aspect();
        createNext = null;
        createSecond = null;
        nextSignalPos = null;
        secondSignalPos = null;
        junctionDetected = false;
        branchCount = 0;
        selectedRoute = "MIMIC";
        boundaryUuid = mimic.boundaryUuid() == null ? "—" : mimic.boundaryUuid().toString();
        boundarySide = mimic.side() == null ? "—" : String.valueOf(mimic.side());
        travelDirection = "mimic Create signal (no lookahead)";
        rejectionReason = "lookahead disabled — direct mimic";
        traversalEndReason = "N/A";
        primaryConsistency = "—";
        protectedTravel = "—";
        incomingNode = "—";
        outgoingNode = "—";
        approachingTrain = "—";
        trainMoving = "—";
        signalsFound = 0;
        nextSignalReport = "—";
        secondSignalReport = "—";
        nextSignalPowered = false;
        secondSignalPowered = false;
        lookaheadDiag = "mimic " + mimic.aspect();
        lastError = mimic.ok() ? "" : mimic.message();

        if (!mimic.ok()) {
            head1Aspect = RTCSignalAspect.RED;
            head2Aspect = RTCSignalAspect.RED;
            status = RTCSignalControllerStatus.ERROR;
            diagnosticMessage = mimic.message();
            redReason = diagnosticMessage;
        } else {
            RTCSignalAspect aspect = mimicCreateAspect(mimic.aspect());
            head1Aspect = aspect;
            head2Aspect = RTCSignalAspect.RED;
            status = RTCSignalControllerStatus.OPERATIONAL;
            diagnosticMessage = "Mimic Create " + mimic.aspect()
                    + (mimic.forcedRed() ? " (forced red)" : "");
            redReason = aspect == RTCSignalAspect.RED
                    ? (mimic.forcedRed() ? "Create forced RED (redstone)" : "Create RED")
                    : "";
        }
        if (debugLogging && lastError != null && !lastError.isEmpty()) {
            com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl.LOGGER.info(
                    "RTC-400 mimic @ {}: {}", worldPosition, lastError);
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
        // Always drive the paired frame from the latest mimic read (covers first pair + desync).
        if (head1Pos != null) {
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

    /** Map Create's three lamps only — never invent FLASHING_YELLOW. */
    private static RTCSignalAspect mimicCreateAspect(CreateAspect create) {
        if (create == null) {
            return RTCSignalAspect.RED;
        }
        return switch (create) {
            case GREEN -> RTCSignalAspect.GREEN;
            case YELLOW -> RTCSignalAspect.YELLOW;
            case RED, INVALID, UNKNOWN -> RTCSignalAspect.RED;
        };
    }

    private void recalculateSingle(SignalEvaluation eval) {
        WalkOutcome walk = eval.single();
        // Only hard failures escalate to stop when Create itself is clear. Incomplete lookahead
        // must not override a Create GREEN/YELLOW.
        boolean unresolved = !eval.graphValid()
                || walk.endReason() == EndReason.REFLECTION_FAILURE;
        boolean endClear = walk.confirmedTrackEnd() && terminalEndIsClear
                && walk.endReason() == EndReason.TRACK_END;
        if (walk.signals().isEmpty() && !endClear
                && (walk.endReason() == EndReason.NO_FURTHER_SIGNALS
                        || walk.endReason() == EndReason.TRACK_END)
                && terminalEndIsClear) {
            endClear = true;
        }
        RTCSignalAspect aspect = RTCSignalAspectCalculator.calculate(
                eval.current(), walk.next(), walk.second(), eval.graphValid(), endClear, unresolved);
        head1Aspect = aspect;
        head2Aspect = RTCSignalAspect.RED;
        selectedRoute = "MAIN";
        status = !eval.graphValid() ? RTCSignalControllerStatus.ERROR : RTCSignalControllerStatus.OPERATIONAL;
        diagnosticMessage = eval.diagnostics().message() + " / " + walk.endReason();
        redReason = aspect == RTCSignalAspect.RED ? explainRed(eval, walk) : "";
    }

    private void recalculateDual(SignalEvaluation eval) {
        RouteAuthorization auth = eval.authorization();
        if (routesSwapped) {
            auth = new RouteAuthorization(auth.resolved(), auth.divergeAuthorized(), auth.mainAuthorized(),
                    auth.otherConflict(), auth.reason() + "+swapped");
        }

        boolean mainAuth = auth.resolved() && auth.mainAuthorized();
        boolean divAuth = auth.resolved() && auth.divergeAuthorized();
        boolean conflict = auth.otherConflict();
        if (!auth.resolved()) {
            mainAuth = false;
            divAuth = false;
            conflict = true;
            redReason = "Unresolved junction route";
        }
        // Ambiguous 3+ branch only conflicts when a train is present but not locked to a route.
        if (!conflict && !auth.idle() && eval.junction() != null && eval.junction().branchCount() > 2
                && !mainAuth && !divAuth) {
            conflict = true;
            redReason = "Ambiguous junction route";
        }

        WalkOutcome mainWalk = eval.mainWalk();
        WalkOutcome divWalk = eval.divergeWalk();
        nextSignalPos = mainAuth ? mainWalk.nextPos() : (divAuth ? divWalk.nextPos() : mainWalk.nextPos());
        secondSignalPos = mainAuth ? mainWalk.secondPos() : (divAuth ? divWalk.secondPos() : mainWalk.secondPos());
        createNext = mainAuth ? mainWalk.next() : (divAuth ? divWalk.next() : mainWalk.next());
        createSecond = mainAuth ? mainWalk.second() : (divAuth ? divWalk.second() : mainWalk.second());

        RTCSignalAspect mainCalc = aspectFromWalk(eval.current(), mainWalk, eval.graphValid());
        RTCSignalAspect divCalc = aspectFromWalk(eval.current(), divWalk, eval.graphValid());

        if (auth.idle() && !conflict) {
            // No train yet: show each head's branch lookahead (not ERROR / not both forced RED).
            head1Aspect = mainCalc;
            head2Aspect = divCalc;
            selectedRoute = "IDLE";
            status = RTCSignalControllerStatus.OPERATIONAL;
            diagnosticMessage = auth.reason();
            redReason = "";
        } else {
            RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                    mainCalc, divCalc, mainAuth, divAuth, conflict);
            head1Aspect = dual[0];
            head2Aspect = dual[1];
            if (mainAuth) {
                selectedRoute = "MAIN";
            } else if (divAuth) {
                selectedRoute = "DIVERGING";
            } else {
                selectedRoute = "NONE";
            }
            status = conflict || !eval.graphValid()
                    ? RTCSignalControllerStatus.ERROR
                    : (mainAuth || divAuth
                            ? RTCSignalControllerStatus.OPERATIONAL
                            : RTCSignalControllerStatus.WAITING);
            diagnosticMessage = auth.reason();
            if (head1Aspect == RTCSignalAspect.RED && head2Aspect == RTCSignalAspect.RED) {
                redReason = redReason.isEmpty() ? auth.reason() : redReason;
            } else {
                redReason = "";
            }
        }
        if (headsSwapped) {
            RTCSignalAspect tmp = head1Aspect;
            head1Aspect = head2Aspect;
            head2Aspect = tmp;
        }
    }

    private RTCSignalAspect aspectFromWalk(CreateAspect current, WalkOutcome walk, boolean graphValid) {
        boolean endClear = walk.confirmedTrackEnd() && terminalEndIsClear;
        boolean unresolved = !graphValid || walk.endReason() == EndReason.REFLECTION_FAILURE
                || walk.endReason() == EndReason.BRANCH_MISSING;
        return RTCSignalAspectCalculator.calculate(current, walk.next(), walk.second(), graphValid, endClear,
                unresolved);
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
        // Immediate fail-safe red so the head lights as soon as it is paired.
        light.applyRtc400Aspect(RTCSignalAspect.RED, true);
        updateLeds();
        setChanged();
        syncToClient();
        serverRecalculate();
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
        routesSwapped = !routesSwapped;
        setChanged();
        syncToClient();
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
