package com.gamearoosdevelopment.realistictrafficcontrol.compat.create;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspectCalculator.CreateAspect;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/**
 * Soft-reflection Create 6.0.10 railway bridge. Direction comes only from SignalBoundary side /
 * TrackGraph geometry — never from RTC-400 block facing.
 */
public final class CreateRtcSignalAccess {

    private static final String CREATE = "com.simibubi.create.Create";
    private static final String SIGNAL_BLOCK = "com.simibubi.create.content.trains.signal.SignalBlock";
    private static final String SIGNAL_BE = "com.simibubi.create.content.trains.signal.SignalBlockEntity";
    private static final String EDGE_POINT_TYPE = "com.simibubi.create.content.trains.graph.EdgePointType";
    private static final long ERROR_LOG_INTERVAL_MS = 10_000L;

    private static volatile Class<?> signalBlockClass;
    private static volatile Class<?> signalBeClass;
    private static final ConcurrentHashMap<String, Long> LAST_ERROR_LOG = new ConcurrentHashMap<>();
    /** Cached reflection — uncached getMethods()/getDeclaredField per call freezes world load. */
    private static final ConcurrentHashMap<String, Method> METHOD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Field> FIELD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> MISSING_METHOD = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> MISSING_FIELD = new ConcurrentHashMap<>();
    private static volatile Object cachedRailwaysGlobal;
    private static volatile Method cachedRailwaysSided;

    private CreateRtcSignalAccess() {
    }

    public static boolean isCreateSignalBlock(Level level, BlockPos pos) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || pos == null || !level.isLoaded(pos)) {
            return false;
        }
        Class<?> type = resolve(SIGNAL_BLOCK, signalBlockClass);
        if (type == null) {
            return false;
        }
        signalBlockClass = type;
        return type.isInstance(level.getBlockState(pos).getBlock());
    }

    public static boolean isCreateSignalBlockEntity(BlockEntity be) {
        if (be == null) {
            return false;
        }
        if (ModRealisticTrafficControl.CREATE_INSTALLED) {
            // Try the BE's own classloader first (NeoForge modular loaders), then ours.
            Class<?> type = resolveWith(SIGNAL_BE, signalBeClass, be.getClass().getClassLoader());
            if (type == null) {
                type = resolve(SIGNAL_BE, signalBeClass);
            }
            if (type != null) {
                signalBeClass = type;
                if (type.isInstance(be)) {
                    return true;
                }
            }
        }
        // Name fallback — Create signal BEs always end with SignalBlockEntity.
        String name = be.getClass().getName();
        return name.endsWith("signal.SignalBlockEntity") || name.endsWith(".SignalBlockEntity");
    }

    /** Puts a Create signal back on the brass entry model. */
    public static boolean restoreEntrySignal(Level level, BlockPos signalPos) {
        return setCreateSignalZone(level, signalPos, false);
    }

    /**
     * Release a train only when the waiting signal has an RTC-400 whose AI STOP setting is off.
     * A Create signal with no RTC-400 keeps normal Create stopping.
     */
    public static boolean releasePassableTrainStop(Level level, Object navigation) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || navigation == null) {
            return false;
        }
        try {
            Object waiting = field(navigation, "waitingForSignal");
            if (waiting == null) {
                return false;
            }
            Object idObj = invoke(waiting, "getFirst");
            Object sideObj = invoke(waiting, "getSecond");
            if (!(idObj instanceof UUID id) || !(sideObj instanceof Boolean side)) {
                return false;
            }
            Object train = field(navigation, "train");
            Object graph = field(train, "graph");
            if (graph == null) {
                return false;
            }
            Object signalType = edgePointTypeSignal();
            if (signalType == null) {
                return false;
            }
            Object boundary = invoke(graph, "getPoint", signalType, id);
            if (boundary == null || !trainShouldPass(level, boundary, side)) {
                return false;
            }
            setField(navigation, "waitingForSignal", null);
            setField(navigation, "distanceToSignal", Double.MAX_VALUE);
            setField(navigation, "ticksWaitingForSignal", 0);
            return true;
        } catch (Throwable t) {
            logError("releasePassableTrainStop", t);
            return false;
        }
    }

    private static boolean trainShouldPass(Level level, Object boundary, boolean side) {
        try {
            Object blockEntities = field(boundary, "blockEntities");
            Object map = invoke(blockEntities, "get", side);
            if (!(map instanceof Map<?, ?> positions) || positions.isEmpty()) {
                return false;
            }
            boolean sawController = false;
            for (Object key : positions.keySet()) {
                if (!(key instanceof BlockPos pos)) {
                    continue;
                }
                RTC400BlockEntity controller = RTC400BlockEntity.findControllerForSignal(level, pos);
                if (controller == null) {
                    continue;
                }
                sawController = true;
                if (controller.isAiStop()) {
                    return false;
                }
            }
            return sawController;
        } catch (Throwable t) {
            logError("trainShouldPass", t);
            return false;
        }
    }

    /**
     * Restores or, only when explicitly requested, switches a Create signal type.
     * Train stopping is handled by the RTC-400, so this must not be used to make trains pass.
     */
    public static boolean setCreateSignalZone(Level level, BlockPos signalPos, boolean zone) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || signalPos == null
                || !level.isLoaded(signalPos)) {
            return false;
        }
        try {
            BlockEntity be = level.getBlockEntity(signalPos);
            if (!isCreateSignalBlockEntity(be)) {
                return false;
            }
            Object boundary = invoke(be, "getSignal");
            if (boundary == null) {
                Object edgePoint = field(be, "edgePoint");
                boundary = invoke(edgePoint, "getEdgePoint");
            }
            if (boundary == null) {
                return false;
            }
            String want = zone ? "CROSS_SIGNAL" : "ENTRY_SIGNAL";
            for (int i = 0; i < 3; i++) {
                Object type = invoke(boundary, "getTypeFor", signalPos);
                String name = type instanceof Enum<?> e ? e.name() : String.valueOf(type);
                if (want.equals(name)) {
                    return true;
                }
                invoke(boundary, "cycleSignalType", signalPos);
            }
            Object type = invoke(boundary, "getTypeFor", signalPos);
            String name = type instanceof Enum<?> e ? e.name() : String.valueOf(type);
            return want.equals(name);
        } catch (Throwable t) {
            logError("setCreateSignalZone", t);
            return false;
        }
    }

    public static boolean isCreateSignalPowered(Level level, BlockPos signalPos) {
        if (level == null || signalPos == null || !level.isLoaded(signalPos)) {
            return false;
        }
        BlockState state = level.getBlockState(signalPos);
        return state.hasProperty(BlockStateProperties.POWERED) && state.getValue(BlockStateProperties.POWERED);
    }

    /**
     * Cheapest possible lamp poll (BE {@code state} field + POWERED) for change detection between
     * full recalcs. Returns 0 when unreadable; otherwise a small code that changes with the lamp.
     */
    public static int quickLampCode(Level level, BlockPos signalPos) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || signalPos == null
                || !level.isLoaded(signalPos)) {
            return 0;
        }
        try {
            BlockEntity be = level.getBlockEntity(signalPos);
            if (!isCreateSignalBlockEntity(be)) {
                return 0;
            }
            Object rawState = field(be, "state");
            int code = 1 + mapAspect(rawState).ordinal();
            return isCreateSignalPowered(level, signalPos) ? code + 100 : code;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Nixie-style mimic: read only what this Create signal block displays (RED/YELLOW/GREEN).
     * Same source as Create nixie tubes: {@code SignalBlockEntity.getState()} / field {@code state}.
     */
    public static MimicResult readMimicAspect(Level level, BlockPos signalPos) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || signalPos == null) {
            return MimicResult.fail("Create not installed");
        }
        if (!level.isLoaded(signalPos)) {
            return MimicResult.fail("Signal chunk not loaded");
        }
        try {
            BlockEntity be = level.getBlockEntity(signalPos);
            if (!isCreateSignalBlockEntity(be)) {
                return MimicResult.fail("Not a Create signal @ " + signalPos.toShortString());
            }
            Object rawState = field(be, "state");
            if (rawState == null) {
                rawState = invoke(be, "getState");
            }
            CreateAspect aspect = mapAspectFromSignalState(rawState);
            Object boundary = invoke(be, "getSignal");
            if (boundary == null) {
                Object edgePoint = field(be, "edgePoint");
                boundary = invoke(edgePoint, "getEdgePoint");
            }
            if (aspect == CreateAspect.UNKNOWN && boundary != null) {
                aspect = mapAspectFromSignalState(invoke(boundary, "getStateFor", signalPos));
            }
            if (aspect == CreateAspect.UNKNOWN || aspect == CreateAspect.INVALID) {
                if (boundary == null) {
                    return MimicResult.fail("Create signal unbound (no SignalBoundary)");
                }
                // Still report INVALID as a soft-ok so the frame can show red like Create's lamp.
                Boolean side = sideForBlockEntity(boundary, signalPos);
                return MimicResult.ok(CreateAspect.INVALID, false, side, uuidOf(boundary));
            }
            Boolean side = boundary == null ? null : sideForBlockEntity(boundary, signalPos);
            boolean forced = isCreateSignalPowered(level, signalPos);
            return MimicResult.ok(aspect, forced && aspect == CreateAspect.RED, side, uuidOf(boundary));
        } catch (Throwable t) {
            logError("readMimicAspect", t);
            return MimicResult.fail(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * Map Create SignalState using enum name and, if needed, isRed/Yellow/GreenLight — matches
     * what nixie tubes / SignalRenderer display.
     */
    private static CreateAspect mapAspectFromSignalState(Object state) {
        if (state == null) {
            return CreateAspect.UNKNOWN;
        }
        CreateAspect byName = mapAspect(state);
        if (byName != CreateAspect.UNKNOWN) {
            return byName;
        }
        Object red = invoke(state, "isRedLight", 0f);
        if (red instanceof Boolean b && b) {
            return CreateAspect.RED;
        }
        Object yellow = invoke(state, "isYellowLight", 0f);
        if (yellow instanceof Boolean b && b) {
            return CreateAspect.YELLOW;
        }
        Object green = invoke(state, "isGreenLight", 0f);
        if (green instanceof Boolean b && b) {
            return CreateAspect.GREEN;
        }
        return CreateAspect.UNKNOWN;
    }

    public record MimicResult(boolean ok, CreateAspect aspect, boolean forcedRed, Boolean side, UUID boundaryUuid,
            String message) {
        static MimicResult ok(CreateAspect aspect, boolean forcedRed, Boolean side, UUID id) {
            return new MimicResult(true, aspect == null ? CreateAspect.UNKNOWN : aspect, forcedRed, side, id, "ok");
        }

        static MimicResult fail(String message) {
            return new MimicResult(false, CreateAspect.INVALID, false, null, null, message);
        }
    }

    public static SignalEvaluation evaluate(Level level, BlockPos signalPos) {
        return evaluate(level, signalPos, false);
    }

    /**
     * @param resolveJunctionRoutes when false (default), only one chevron walk — avoids yard freezes
     *        from train scans + triple walks on every RTC-400 tick. Dual-head mode may pass true.
     */
    public static SignalEvaluation evaluate(Level level, BlockPos signalPos, boolean resolveJunctionRoutes) {
        Diagnostics.Builder diag = Diagnostics.builder();
        diag.attachedSignal(signalPos);
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || signalPos == null) {
            return SignalEvaluation.fail("Create not installed", diag);
        }
        if (!CreateIntegrationGate.tryConsumeExpensiveOp(level)) {
            return SignalEvaluation.fail("Create scan budget exhausted this tick", diag);
        }
        try {
            BlockEntity be = level.getBlockEntity(signalPos);
            if (!isCreateSignalBlockEntity(be)) {
                String beInfo = be == null ? "null BE" : be.getClass().getName();
                boolean blockOk = isCreateSignalBlock(level, signalPos);
                return SignalEvaluation.fail(
                        "Create signal BE unresolved (" + beInfo + ", blockOk=" + blockOk + ")", diag);
            }
            diag.createSignalDetected(true);

            Object boundary = invoke(be, "getSignal");
            if (boundary == null) {
                // Create SignalBlockEntity.getSignal() → edgePoint.getEdgePoint()
                Object edgePoint = field(be, "edgePoint");
                boundary = invoke(edgePoint, "getEdgePoint");
            }
            if (boundary == null) {
                return SignalEvaluation.fail("SignalBoundary unavailable (unbound Create signal?)", diag);
            }
            UUID boundaryId = uuidOf(boundary);
            diag.boundaryUuid(boundaryId);

            Boolean side = sideForBlockEntity(boundary, signalPos);
            if (side == null) {
                return SignalEvaluation.fail(
                        "Boundary side unresolved (blockEntities does not contain attached signal pos)", diag);
            }
            diag.boundarySide(side);

            EffectiveAspect currentEff = resolveEffectiveAspect(level, boundary, side, signalPos);
            CreateAspect current = currentEff.aspect();
            diag.createSignalState(current);
            diag.createForcedRed(currentEff.redstonePowered() || currentEff.boundaryForcedRed());
            diag.addLookahead(LookaheadEncounter.current(signalPos, boundaryId, side, currentEff));

            Object railways = railways(level);
            if (railways == null) {
                return SignalEvaluation.fail("GlobalRailwayManager unavailable", diag);
            }
            Object graph = graphContainingBoundary(railways, boundary);
            if (graph == null) {
                return SignalEvaluation.fail("TrackGraph containing this SignalBoundary not found", diag);
            }
            diag.railwayGraphFound(true);
            diag.railwayVersion(railwayVersion(railways));

            // Create signal direction only (track chevron / walkSignals(side)), not arbitrary travel.
            ResolvedEdge start = resolveDirectedEdge(graph, boundary, side, diag);
            if (start == null) {
                return SignalEvaluation.fail("Failed to resolve TrackNode/TrackEdge for boundary side", diag);
            }
            diag.incomingNode(describeNode(start.fromNode));
            diag.outgoingNode(describeNode(start.toNode));
            diag.protectedTravel(describeTravel(start));
            diag.travelDirection(start.travelLabel());

            WalkOutcome single = walkAhead(level, graph, boundary, start, null, 2, diag);
            diag.traversalEndReason(single.endReason().name());
            diag.signalsFound(single.signals().size());
            if (!single.signals().isEmpty()) {
                AheadSignal n = single.signals().get(0);
                diag.nextSignal(formatAhead(n));
                diag.nextSignalPowered(n.forcedRed());
            } else {
                diag.nextSignal("none — no same-dir signal in Create protected section ("
                        + single.endReason() + ")");
                diag.nextSignalPowered(false);
            }
            if (single.signals().size() >= 2) {
                AheadSignal s = single.signals().get(1);
                diag.secondSignal(formatAhead(s));
                diag.secondSignalPowered(s.forcedRed());
            } else {
                diag.secondSignal("none");
                diag.secondSignalPowered(false);
            }
            diag.rejectionReason("Create chevron/walkSignals(side) only; reverse not searched");

            JunctionInfo junction = classifyJunction(graph, boundary, start);
            diag.junction(junction);

            RouteAuthorization auth = RouteAuthorization.singleTrack();
            WalkOutcome mainWalk = single;
            WalkOutcome divergeWalk = WalkOutcome.empty(EndReason.NOT_APPLICABLE);
            List<WalkOutcome> branchWalks = List.of();
            // Branch walks + train scan are expensive; only when multi-head explicitly needs them.
            if (resolveJunctionRoutes && junction.junction()) {
                auth = authorizeApproachingTrain(railways, boundaryId, side, junction, start, diag);
                List<BranchHint> branches = junction.branches();
                if (!branches.isEmpty()) {
                    int limit = Math.min(4, branches.size());
                    List<WalkOutcome> walks = new ArrayList<>(limit);
                    for (int i = 0; i < limit; i++) {
                        walks.add(walkAhead(level, graph, boundary, start, branches.get(i), 2, diag));
                    }
                    branchWalks = List.copyOf(walks);
                    mainWalk = walks.get(0);
                    if (walks.size() >= 2) {
                        divergeWalk = walks.get(1);
                    }
                } else {
                    mainWalk = walkAhead(level, graph, boundary, start, junction.mainBranch(), 2, diag);
                    divergeWalk = walkAhead(level, graph, boundary, start, junction.divergeBranch(), 2, diag);
                }
            }

            return new SignalEvaluation(true, current, single, mainWalk, divergeWalk, branchWalks, junction, auth,
                    diag.build("ok"), railwayVersion(railways));
        } catch (Throwable t) {
            logError("evaluate", t);
            diag.lastError(formatError("evaluate", t));
            return SignalEvaluation.fail("Evaluate error: " + t.getClass().getSimpleName(), diag);
        }
    }

    /** @deprecated use {@link #evaluate(Level, BlockPos)} */
    @Deprecated
    public static LookaheadResult lookahead(Level level, BlockPos signalPos, int maxSignals) {
        SignalEvaluation eval = evaluate(level, signalPos);
        return eval.toLegacyLookahead();
    }

    public static RouteAuthorization authorizeRoutes(Level level, BlockPos signalPos, JunctionInfo junction) {
        SignalEvaluation eval = evaluate(level, signalPos);
        return eval.authorization();
    }

    // --- core resolution ---

    /**
     * Exact Couple side for this BE. No Boolean.TRUE fallback.
     * Create stores BEs in {@code blockEntities.get(side)}.
     */
    private static Boolean sideForBlockEntity(Object boundary, BlockPos pos) {
        try {
            Object blockEntities = field(boundary, "blockEntities");
            if (blockEntities == null) {
                return null;
            }
            for (boolean side : new boolean[] { true, false }) {
                Object map = invoke(blockEntities, "get", side);
                if (map instanceof Map<?, ?> m) {
                    if (m.containsKey(pos)) {
                        return side;
                    }
                    for (Object key : m.keySet()) {
                        if (key instanceof BlockPos bp && bp.equals(pos)) {
                            return side;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            logError("sideForBlockEntity", t);
        }
        return null;
    }

    private static Object graphContainingBoundary(Object railways, Object boundary) {
        try {
            Object signalType = edgePointTypeSignal();
            UUID id = uuidOf(boundary);
            Object networks = field(railways, "trackNetworks");
            if (!(networks instanceof Map<?, ?> map)) {
                return null;
            }
            for (Object g : map.values()) {
                Object point = invoke(g, "getPoint", signalType, id);
                if (point != null) {
                    return g;
                }
            }
        } catch (Throwable t) {
            logError("graphContainingBoundary", t);
        }
        return null;
    }

    /**
     * Resolves the directed start edge for this BE {@code side}.
     * <p>
     * From Create 6.0.10 JAR:
     * <ul>
     *   <li>{@code TrackEdgePoint.isPrimary(node)} ≡ {@code edgeLocation.getSecond().equals(node.location)}</li>
     *   <li>{@code SignalBoundary} indexes {@code blockEntities}/{@code cachedStates} by that primary flag</li>
     *   <li>Catnip {@code Couple.get(true)} ≡ {@code getFirst()} (Create Carriage uses
     *       {@code bogeys.get(true)} for the leading/first bogey)</li>
     * </ul>
     * Therefore {@code edgeLocation.get(side)} does <b>not</b> select the node belonging to BE
     * {@code side} when {@code side==true} (get(true)=first, but primary/BE-true is getSecond()).
     * <p>
     * Create-set signal direction (track chevron), matching {@code SignalPropagator.walkSignals(side)}:
     * {@code Couple.get(side)} → {@code get(!side)} → beyond into that face's protected section.
     * <p>
     * BE for {@code side} sits at {@code getSecond()} when primary ({@code isPrimary==side}); for
     * {@code side==true} that means walk starts at {@code getFirst()} (not the BE node). Walking the
     * reverse (BE→other) follows the wrong chevron and trips the opposite line.
     */
    private static ResolvedEdge resolveDirectedEdge(Object graph, Object boundary, boolean side,
            Diagnostics.Builder diag) {
        try {
            Object edgeLocation = field(boundary, "edgeLocation");
            if (edgeLocation == null) {
                return null;
            }
            Object locFirst = invoke(edgeLocation, "getFirst");
            Object locSecond = invoke(edgeLocation, "getSecond");
            if (locFirst == null || locSecond == null) {
                locFirst = invoke(edgeLocation, "get", true);
                locSecond = invoke(edgeLocation, "get", false);
            }
            if (locFirst == null || locSecond == null) {
                return null;
            }
            Object nodeFirst = locateNode(graph, locFirst);
            Object nodeSecond = locateNode(graph, locSecond);
            if (nodeFirst == null || nodeSecond == null) {
                return null;
            }

            Object beNode = side ? nodeSecond : nodeFirst;
            Object otherNode = side ? nodeFirst : nodeSecond;
            boolean primaryOk = isPrimaryNode(boundary, beNode) == side;
            if (diag != null) {
                diag.primaryConsistency(primaryOk
                        ? "isPrimary(beNode)==side OK"
                        : "isPrimary(beNode)!=side MISMATCH");
            }
            if (!primaryOk) {
                return null;
            }

            // Create walkSignals(side): Couple.get(side) → get(!side).
            Object walkFrom = side ? nodeFirst : nodeSecond; // Couple.get(side)
            Object walkTo = side ? nodeSecond : nodeFirst;   // Couple.get(!side)
            Object edge = getConnection(graph, walkFrom, walkTo);
            if (edge == null) {
                return null;
            }
            double at = locationOn(boundary, edge);
            String label = "Create.chevron/walkSignals side=" + side
                    + " from=" + describeNode(walkFrom) + " to=" + describeNode(walkTo)
                    + " be=" + describeNode(beNode);
            return new ResolvedEdge(walkFrom, walkTo, edge, at, side, beNode, otherNode, label,
                    isPrimaryNode(boundary, walkFrom) == side);
        } catch (Throwable t) {
            logError("resolveDirectedEdge", t);
            return null;
        }
    }

    private static String formatAhead(AheadSignal n) {
        String pos = n.pos() == null ? "?" : n.pos().getX() + "," + n.pos().getY() + "," + n.pos().getZ();
        return pos + " eff=" + n.aspect() + " rs=" + n.forcedRed() + " cached=" + n.cachedAspect()
                + " be=" + n.beAspect();
    }

    private static Object locateNode(Object graph, Object nodeLocation) {
        return invoke(graph, "locateNode", nodeLocation);
    }

    private static Object getConnection(Object graph, Object from, Object to) {
        Object couple = couple(from, to);
        if (couple == null) {
            return null;
        }
        Object edge = invoke(graph, "getConnection", couple);
        if (edge != null) {
            return edge;
        }
        // TrackGraph.getConnectionsFrom(from).get(to)
        Object map = invoke(graph, "getConnectionsFrom", from);
        if (map instanceof Map<?, ?> connections) {
            Object e = connections.get(to);
            if (e != null) {
                return e;
            }
        }
        return null;
    }

    private static double locationOn(Object point, Object edge) {
        Object v = invoke(point, "getLocationOn", edge);
        return v instanceof Number n ? n.doubleValue() : Double.NaN;
    }

    private static boolean isPrimaryNode(Object edgePoint, Object node) {
        Object r = invoke(edgePoint, "isPrimary", node);
        if (r instanceof Boolean b) {
            return b;
        }
        // No silent true — treat as unknown failure
        throw new IllegalStateException("TrackEdgePoint.isPrimary(TrackNode) reflection failed");
    }

    // --- effective aspect (shared for current + lookahead) ---

    /**
     * Single source of truth for Create signal aspect used by RTC-400.
     * Merges boundary cached state, BE state, and redstone-forced-red (POWERED / isForcedRed).
     */
    public static EffectiveAspect resolveEffectiveAspect(Level level, Object boundary, boolean side,
            BlockPos preferredPos) {
        CreateAspect cachedAspect = readCachedAspect(boundary, side);
        boolean boundaryForced = readBoundaryForcedRed(boundary, side);
        BlockPos pos = preferredPos != null ? preferredPos : firstBlockPos(boundary, side);
        CreateAspect beAspect = CreateAspect.UNKNOWN;
        boolean redstonePowered = false;

        if (level != null) {
            redstonePowered = anySideBlockPowered(level, boundary, side);
            if (!redstonePowered && pos != null) {
                redstonePowered = isCreateSignalPowered(level, pos);
            }
            if (pos != null && level.isLoaded(pos)) {
                BlockEntity be = level.getBlockEntity(pos);
                if (isCreateSignalBlockEntity(be)) {
                    beAspect = mapAspect(invoke(be, "getState"));
                }
                Object stateFor = invoke(boundary, "getStateFor", pos);
                if (stateFor != null) {
                    CreateAspect fromBoundary = mapAspect(stateFor);
                    if (fromBoundary != CreateAspect.UNKNOWN) {
                        // Prefer getStateFor when available — it is the side-aware Create authority.
                        if (beAspect == CreateAspect.UNKNOWN) {
                            beAspect = fromBoundary;
                        }
                        // If cached is stale/unknown, fall back to getStateFor.
                        if (cachedAspect == CreateAspect.UNKNOWN) {
                            cachedAspect = fromBoundary;
                        }
                    }
                }
            }
        }

        CreateAspect effective = cachedAspect;
        if (effective == CreateAspect.UNKNOWN) {
            effective = beAspect;
        }
        if (effective == CreateAspect.UNKNOWN) {
            effective = CreateAspect.INVALID;
        }
        if (redstonePowered || boundaryForced) {
            effective = CreateAspect.RED;
        }
        // Do NOT copy the opposite bi-di face (< vs >). With trains both ways, one face can be
        // red while the other is white — stealing clear from the other direction painted G/G
        // on duals and ignored real stops. Merge false-red is handled by refineCreateCurrent.
        return new EffectiveAspect(effective, cachedAspect, beAspect, redstonePowered, boundaryForced, pos, side);
    }

    private static CreateAspect readCachedAspect(Object boundary, boolean side) {
        try {
            Object cached = field(boundary, "cachedStates");
            return mapAspect(invoke(cached, "get", side));
        } catch (Throwable t) {
            logError("readCachedAspect", t);
            return CreateAspect.UNKNOWN;
        }
    }

    private static boolean readBoundaryForcedRed(Object boundary, boolean side) {
        Object forced = invoke(boundary, "isForcedRed", side);
        return forced instanceof Boolean b && b;
    }

    private static boolean anySideBlockPowered(Level level, Object boundary, boolean side) {
        try {
            Object blockEntities = field(boundary, "blockEntities");
            Object map = invoke(blockEntities, "get", side);
            if (!(map instanceof Map<?, ?> m)) {
                return false;
            }
            for (Object key : m.keySet()) {
                if (key instanceof BlockPos pos && isCreateSignalPowered(level, pos)) {
                    return true;
                }
            }
            // Create also stores reported power as map values.
            for (Object value : m.values()) {
                if (value instanceof Boolean b && b) {
                    return true;
                }
            }
        } catch (Throwable t) {
            logError("anySideBlockPowered", t);
        }
        return false;
    }

    // --- lookahead walk ---

    private static WalkOutcome walkAhead(Level level, Object graph, Object startBoundary, ResolvedEdge start,
            BranchHint forcedBranch, int maxSignals, Diagnostics.Builder diag) {
        List<AheadSignal> found = new ArrayList<>();
        Set<Object> visitedSignals = new HashSet<>();
        visitedSignals.add(systemId(startBoundary));
        Set<Object> visitedNodes = new HashSet<>();

        try {
            // 1) Remainder of starting edge past this signal (Create EdgeData.next semantics).
            collectOnEdgeAfter(level, start.edge, start.position, start.fromNode, start.toNode, startBoundary,
                    visitedSignals, found, maxSignals, diag);
            if (found.size() >= maxSignals) {
                return new WalkOutcome(found, EndReason.SIGNALS_FOUND, false);
            }

            Object prev = start.fromNode;
            Object current = start.toNode;
            int steps = 0;
            final int maxSteps = 24;
            boolean usedForced = false;

            while (found.size() < maxSignals && steps++ < maxSteps) {
                if (!visitedNodes.add(systemId(current))) {
                    return new WalkOutcome(found, EndReason.CIRCULAR, false);
                }
                Object connectionsObj = invoke(graph, "getConnectionsFrom", current);
                if (!(connectionsObj instanceof Map<?, ?> connections) || connections.isEmpty()) {
                    return new WalkOutcome(found, EndReason.TRACK_END, true);
                }

                List<Map.Entry<Object, Object>> outs = new ArrayList<>();
                for (Map.Entry<?, ?> e : connections.entrySet()) {
                    if (e.getKey() != null && !e.getKey().equals(prev)) {
                        @SuppressWarnings("unchecked")
                        Map.Entry<Object, Object> cast = (Map.Entry<Object, Object>) e;
                        outs.add(cast);
                    }
                }
                if (outs.isEmpty()) {
                    return new WalkOutcome(found, EndReason.TRACK_END, true);
                }

                Map.Entry<Object, Object> chosen;
                if (!usedForced && forcedBranch != null && forcedBranch.toNode() != null && outs.size() > 1) {
                    // Only latch the branch at a real Create fork (tracks joining). Before the
                    // junction, keep walking the single exit — signal often sits a bit before.
                    chosen = null;
                    for (Map.Entry<Object, Object> opt : outs) {
                        if (opt.getKey().equals(forcedBranch.toNode())
                                || systemId(opt.getKey()).equals(systemId(forcedBranch.toNode()))) {
                            chosen = opt;
                            break;
                        }
                    }
                    usedForced = true;
                    if (chosen == null) {
                        return new WalkOutcome(found, EndReason.BRANCH_MISSING, false);
                    }
                } else {
                    // Single-path: straightest exit at switches (dual mode uses forcedBranch at fork).
                    chosen = pickStraightest(prev, current, outs);
                }

                Object nextNode = chosen.getKey();
                Object nextEdge = chosen.getValue();
                // Entire edge from current → nextNode (start at position 0 in travel direction)
                collectOnEdgeAfter(level, nextEdge, -1.0e-6, current, nextNode, startBoundary, visitedSignals,
                        found, maxSignals, diag);

                prev = current;
                current = nextNode;
            }
            if (found.size() >= maxSignals) {
                return new WalkOutcome(found, EndReason.SIGNALS_FOUND, false);
            }
            return new WalkOutcome(found, EndReason.TRAVERSAL_LIMIT, false);
        } catch (Throwable t) {
            logError("walkAhead", t);
            diag.lastError(formatError("walkAhead", t));
            return new WalkOutcome(found, EndReason.REFLECTION_FAILURE, false);
        }
    }

    /**
     * Collect SignalBoundary points on {@code edge} with {@code getLocationOn(edge) > afterPos}.
     * <p>
     * Create {@code walkSignals} uses {@code canNavigateVia(fromNode)} to find the <b>opposing</b>
     * face that closes a signal group. Same-chevron signals ahead are hit from behind, so
     * {@code canNavigateVia(fromNode)} is false while {@code canNavigateVia(toNode)} is true.
     * RTC aspect cascade must accept both: opposing far-end faces <b>and</b> same-direction heads.
     */
    private static void collectOnEdgeAfter(Level level, Object edge, double afterPos, Object fromNode,
            Object toNode, Object startBoundary, Set<Object> visitedSignals, List<AheadSignal> found,
            int maxSignals, Diagnostics.Builder diag) throws Exception {
        Object edgeData = invoke(edge, "getEdgeData");
        if (edgeData == null) {
            return;
        }
        Object points = invoke(edgeData, "getPoints");
        if (!(points instanceof List<?> list)) {
            return;
        }
        List<Object> candidates = new ArrayList<>();
        for (Object point : list) {
            if (point == null || !point.getClass().getName().endsWith("SignalBoundary")) {
                continue;
            }
            double loc = locationOn(point, edge);
            if (Double.isNaN(loc) || loc <= afterPos) {
                continue;
            }
            if (point == startBoundary || systemId(point).equals(systemId(startBoundary))) {
                continue;
            }
            candidates.add(point);
        }
        candidates.sort((a, b) -> Double.compare(locationOn(a, edge), locationOn(b, edge)));

        for (Object signal : candidates) {
            UUID id = uuidOf(signal);
            if (!visitedSignals.add(systemId(signal))) {
                continue; // already counted — do not spam diagnostics (was freezing sync)
            }

            Boolean canViaFrom = asBoolean(invoke(signal, "canNavigateVia", fromNode));
            Boolean canViaTo = toNode == null ? Boolean.FALSE
                    : asBoolean(invoke(signal, "canNavigateVia", toNode));
            boolean viaFrom = Boolean.TRUE.equals(canViaFrom);
            boolean viaTo = Boolean.TRUE.equals(canViaTo);

            if (canViaFrom == null && canViaTo == null) {
                diag.addLookahead(LookaheadEncounter.skipped(null, id,
                        "canNavigateVia reflection failed"));
                continue;
            }
            if (!viaTo) {
                // Only the opposing face exists here. Its lamp governs the other direction, so
                // copying it painted this route red while our own Create lamp was clear.
                continue;
            }

            // Same-direction face only (toNode).
            boolean faceSide = isPrimaryNode(signal, toNode);
            String how = viaFrom ? "toNode face (bi-di same-chevron)" : "toNode face (same-chevron ahead)";
            EffectiveAspect eff = resolveEffectiveAspect(level, signal, faceSide, null);
            BlockPos pos = eff.signalPos();
            diag.addLookahead(LookaheadEncounter.accepted(pos, id, faceSide, canViaFrom, canViaTo, eff, how));
            found.add(new AheadSignal(pos, eff.aspect(), id, locationOn(signal, edge),
                    eff.redstonePowered() || eff.boundaryForcedRed(), eff.cachedAspect(), eff.beAspect()));
            if (found.size() >= maxSignals) {
                return;
            }
        }
    }

    private static Boolean asBoolean(Object value) {
        return value instanceof Boolean b ? b : null;
    }

    private static BlockPos firstBlockPos(Object signal, boolean side) {
        try {
            Object blockEntities = field(signal, "blockEntities");
            Object map = invoke(blockEntities, "get", side);
            if (map instanceof Map<?, ?> m && !m.isEmpty()) {
                Object key = m.keySet().iterator().next();
                if (key instanceof BlockPos pos) {
                    return pos;
                }
            }
        } catch (Throwable t) {
            logError("firstBlockPos", t);
        }
        return null;
    }

    // --- junctions ---

    private static JunctionInfo classifyJunction(Object graph, Object boundary, ResolvedEdge start) {
        try {
            // Signal may sit a few blocks before the switch — walk forward looking for a fork.
            Object prev = start.fromNode;
            Object current = start.toNode;
            for (int hop = 0; hop < 4 && current != null; hop++) {
                Object connectionsObj = invoke(graph, "getConnectionsFrom", current);
                if (!(connectionsObj instanceof Map<?, ?> connections)) {
                    return JunctionInfo.notJunction();
                }
                List<Map.Entry<Object, Object>> outs = new ArrayList<>();
                for (Map.Entry<?, ?> e : connections.entrySet()) {
                    if (e.getKey() != null && !e.getKey().equals(prev)) {
                        @SuppressWarnings("unchecked")
                        Map.Entry<Object, Object> cast = (Map.Entry<Object, Object>) e;
                        outs.add(cast);
                    }
                }
                if (outs.size() > 1) {
                    List<Map.Entry<Object, Object>> sorted = sortStraightestFirst(prev, current, outs);
                    List<BranchHint> branches = new ArrayList<>(sorted.size());
                    for (Map.Entry<Object, Object> entry : sorted) {
                        BranchHint hint = toBranch(entry);
                        if (hint != null) {
                            branches.add(hint);
                        }
                    }
                    BranchHint mainBranch = branches.isEmpty() ? null : branches.get(0);
                    BranchHint divergeBranch = branches.size() < 2 ? null : branches.get(1);
                    boolean ambiguous = outs.size() > 4;
                    return new JunctionInfo(true, outs.size(), ambiguous, mainBranch, divergeBranch,
                            List.copyOf(branches), groupIds(mainBranch), groupIds(divergeBranch));
                }
                if (outs.isEmpty()) {
                    return JunctionInfo.notJunction();
                }
                // Single exit — continue toward a possible switch ahead.
                Map.Entry<Object, Object> only = outs.get(0);
                prev = current;
                current = only.getKey();
            }
            // No forward fork — still a Create join if either end node has 3+ edges (merge / bi-di).
            if (nodeDegree(graph, start.fromNode) >= 3 || nodeDegree(graph, start.toNode) >= 3) {
                return new JunctionInfo(true, 3, false, null, null, List.of(), Set.of(), Set.of());
            }
            return JunctionInfo.notJunction();
        } catch (Throwable t) {
            logError("classifyJunction", t);
            return JunctionInfo.notJunction();
        }
    }

    private static int nodeDegree(Object graph, Object node) {
        if (graph == null || node == null) {
            return 0;
        }
        try {
            Object connectionsObj = invoke(graph, "getConnectionsFrom", node);
            return connectionsObj instanceof Map<?, ?> map ? map.size() : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static BranchHint toBranch(Map.Entry<Object, Object> e) {
        if (e == null) {
            return null;
        }
        return new BranchHint(e.getKey(), e.getValue(), groupIdsAlongEdge(e.getValue()));
    }

    private static Set<UUID> groupIds(BranchHint branch) {
        return branch == null ? Set.of() : branch.groupIds();
    }

    private static Set<UUID> groupIdsAlongEdge(Object edge) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (edge == null) {
            return ids;
        }
        try {
            Object edgeData = invoke(edge, "getEdgeData");
            Object group = invoke(edgeData, "getSingleSignalGroup");
            if (group instanceof UUID u) {
                ids.add(u);
            }
        } catch (Throwable t) {
            logError("groupIdsAlongEdge", t);
        }
        return ids;
    }

    private static RouteAuthorization authorizeApproachingTrain(Object railways, UUID boundaryId, boolean side,
            JunctionInfo junction, ResolvedEdge start, Diagnostics.Builder diag) {
        try {
            Object trainsMap = field(railways, "trains");
            if (!(trainsMap instanceof Map<?, ?> trains)) {
                return RouteAuthorization.none("No trains map");
            }
            for (Object train : trains.values()) {
                Object navigation = field(train, "navigation");
                if (navigation == null) {
                    continue;
                }
                Object waiting = field(navigation, "waitingForSignal");
                if (waiting == null) {
                    continue;
                }
                Object signalId = invoke(waiting, "getFirst");
                Object waitSide = invoke(waiting, "getSecond");
                if (!(signalId instanceof UUID id) || !id.equals(boundaryId)) {
                    continue; // not waiting on THIS signal
                }
                if (waitSide instanceof Boolean ws && ws.booleanValue() != side) {
                    // Waiting on the opposite face of a dual signal — ignore for our BE side.
                    continue;
                }
                String name = trainName(train);
                double speed = trainSpeed(train);
                diag.approachingTrain(name);
                diag.trainMoving(speed > 0.01 ? "FORWARD" : (speed < -0.01 ? "REVERSE" : "STATIONARY"));

                // Prefer reserved path groups vs main/diverge
                Object reserved = field(train, "reservedSignalBlocks");
                boolean mainHit = intersects(reserved, junction.mainGroupIds());
                boolean divHit = intersects(reserved, junction.divergeGroupIds());
                if (mainHit && !divHit) {
                    diag.selectedRoute("MAIN");
                    return RouteAuthorization.mainOnly();
                }
                if (divHit && !mainHit) {
                    diag.selectedRoute("DIVERGING");
                    return RouteAuthorization.divergeOnly();
                }

                // Path option: inspect navigation currentPath front edge against branches
                Object path = field(navigation, "currentPath");
                RouteAuthorization fromPath = authFromPath(path, junction);
                if (fromPath.resolved() && (fromPath.mainAuthorized() || fromPath.divergeAuthorized())) {
                    diag.selectedRoute(fromPath.mainAuthorized() ? "MAIN" : "DIVERGING");
                    return fromPath;
                }
                diag.selectedRoute("NONE");
                return RouteAuthorization.none("Train waiting but route branch unresolved");
            }
            diag.approachingTrain("—");
            diag.selectedRoute("NONE");
            // Idle at the junction — not an error/conflict. Dual heads show branch aspects.
            return RouteAuthorization.idle("No train approaching this signal");
        } catch (Throwable t) {
            logError("authorizeApproachingTrain", t);
            return RouteAuthorization.none("Authorization error");
        }
    }

    private static RouteAuthorization authFromPath(Object path, JunctionInfo junction) {
        if (!(path instanceof List<?> list) || list.isEmpty() || junction.mainBranch() == null) {
            return RouteAuthorization.unresolved();
        }
        try {
            Object first = list.get(0);
            // Couple<TrackNode> — getSecond is next node
            Object next = invoke(first, "getSecond");
            if (next == null) {
                next = invoke(first, "get", false);
            }
            if (next != null && junction.mainBranch().toNode() != null
                    && systemId(next).equals(systemId(junction.mainBranch().toNode()))) {
                return RouteAuthorization.mainOnly();
            }
            if (next != null && junction.divergeBranch() != null
                    && systemId(next).equals(systemId(junction.divergeBranch().toNode()))) {
                return RouteAuthorization.divergeOnly();
            }
        } catch (Throwable t) {
            logError("authFromPath", t);
        }
        return RouteAuthorization.unresolved();
    }

    private static boolean intersects(Object collection, Set<UUID> ids) {
        if (ids == null || ids.isEmpty() || collection == null) {
            return false;
        }
        if (collection instanceof Iterable<?> it) {
            for (Object o : it) {
                if (o instanceof UUID u && ids.contains(u)) {
                    return true;
                }
            }
        }
        if (collection instanceof Map<?, ?> map) {
            for (Object k : map.keySet()) {
                if (k instanceof UUID u && ids.contains(u)) {
                    return true;
                }
            }
            for (Object v : map.values()) {
                if (v instanceof UUID u && ids.contains(u)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<Map.Entry<Object, Object>> sortStraightestFirst(Object previous, Object current,
            List<Map.Entry<Object, Object>> options) {
        if (options.size() <= 1) {
            return options;
        }
        Vec3 in = safeNormalize(directionVec(previous, current));
        List<Map.Entry<Object, Object>> sorted = new ArrayList<>(options);
        sorted.sort((a, b) -> {
            Vec3 oa = safeNormalize(directionVec(current, a.getKey()));
            Vec3 ob = safeNormalize(directionVec(current, b.getKey()));
            double da = in == null || oa == null ? -1 : in.dot(oa);
            double db = in == null || ob == null ? -1 : in.dot(ob);
            return Double.compare(db, da);
        });
        return sorted;
    }

    private static Map.Entry<Object, Object> pickStraightest(Object previous, Object current,
            List<Map.Entry<Object, Object>> options) {
        if (options.size() == 1) {
            return options.get(0);
        }
        Vec3 in = safeNormalize(directionVec(previous, current));
        Map.Entry<Object, Object> best = options.get(0);
        double bestDot = -2;
        for (Map.Entry<Object, Object> opt : options) {
            Vec3 out = safeNormalize(directionVec(current, opt.getKey()));
            double dot = in == null || out == null ? -1 : in.dot(out);
            if (dot > bestDot) {
                bestDot = dot;
                best = opt;
            }
        }
        return best;
    }

    private static Vec3 safeNormalize(Vec3 v) {
        if (v == null) {
            return null;
        }
        double len2 = v.lengthSqr();
        if (len2 < 1.0e-8) {
            return null;
        }
        return v.normalize();
    }

    private static Vec3 directionVec(Object fromNode, Object toNode) {
        try {
            Vec3 from = nodePos(fromNode);
            Vec3 to = nodePos(toNode);
            if (from == null || to == null) {
                return null;
            }
            return to.subtract(from);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Vec3 nodePos(Object node) {
        try {
            Object loc = invoke(node, "getLocation");
            if (loc instanceof Vec3 v) {
                return v;
            }
            Object normal = field(node, "normal"); // not position
            // TrackNodeLocation often has getLocation() -> Vec3 or dimension+vec
            if (loc != null) {
                Object v = invoke(loc, "getLocation");
                if (v instanceof Vec3 vec) {
                    return vec;
                }
                // Some locations expose x/y/z as fields on a Vec3-like
                Object x = field(loc, "x");
                Object y = field(loc, "y");
                Object z = field(loc, "z");
                if (x instanceof Number && y instanceof Number && z instanceof Number) {
                    return new Vec3(((Number) x).doubleValue(), ((Number) y).doubleValue(),
                            ((Number) z).doubleValue());
                }
            }
            Object n = invoke(node, "getNormal");
            // fallback unused
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String describeNode(Object node) {
        if (node == null) {
            return "—";
        }
        Vec3 p = nodePos(node);
        if (p != null) {
            return String.format("%.1f,%.1f,%.1f", p.x, p.y, p.z);
        }
        return "node#" + System.identityHashCode(node);
    }

    private static String describeTravel(ResolvedEdge edge) {
        Vec3 d = directionVec(edge.fromNode, edge.toNode);
        if (d == null) {
            return "side=" + edge.side;
        }
        return String.format("side=%s dir=(%.2f,%.2f,%.2f)", edge.side, d.x, d.y, d.z);
    }

    private static String trainName(Object train) {
        try {
            Object name = field(train, "name");
            if (name instanceof Component c) {
                return c.getString();
            }
            if (name != null) {
                return name.toString();
            }
        } catch (Throwable ignored) {
        }
        return "train";
    }

    private static double trainSpeed(Object train) {
        Object s = field(train, "speed");
        return s instanceof Number n ? n.doubleValue() : 0;
    }

    // --- reflection helpers ---

    private static Object railways(Level level) {
        try {
            Method sided = cachedRailwaysSided;
            Object railways = cachedRailwaysGlobal;
            if (sided == null || railways == null) {
                Class<?> create = Class.forName(CREATE, false, CreateRtcSignalAccess.class.getClassLoader());
                railways = create.getField("RAILWAYS").get(null);
                sided = railways.getClass().getMethod("sided",
                        Class.forName("net.minecraft.world.level.LevelAccessor"));
                cachedRailwaysGlobal = railways;
                cachedRailwaysSided = sided;
            }
            return sided.invoke(railways, level);
        } catch (Throwable t) {
            logError("railways", t);
            return null;
        }
    }

    /** Cheap Create graph generation — bumps on track edits, not on every train move. */
    public static int currentRailwayVersion(Level level) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null) {
            return 0;
        }
        try {
            return railwayVersion(railways(level));
        } catch (Throwable t) {
            logError("currentRailwayVersion", t);
            return 0;
        }
    }

    private static int railwayVersion(Object railways) {
        Object v = field(railways, "version");
        return v instanceof Number n ? n.intValue() : 0;
    }

    private static volatile Object cachedSignalEdgePointType;

    private static Object edgePointTypeSignal() {
        Object cached = cachedSignalEdgePointType;
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> type = Class.forName(EDGE_POINT_TYPE, false, CreateRtcSignalAccess.class.getClassLoader());
            cached = type.getField("SIGNAL").get(null);
            cachedSignalEdgePointType = cached;
            return cached;
        } catch (Throwable t) {
            logError("edgePointTypeSignal", t);
            return null;
        }
    }

    private static Object couple(Object a, Object b) {
        try {
            Class<?> couple = Class.forName("net.createmod.catnip.data.Couple", false,
                    CreateRtcSignalAccess.class.getClassLoader());
            Method create = couple.getMethod("create", Object.class, Object.class);
            return create.invoke(null, a, b);
        } catch (Throwable t) {
            logError("couple", t);
            return null;
        }
    }

    private static CreateAspect mapAspect(Object state) {
        if (state == null) {
            return CreateAspect.UNKNOWN;
        }
        String name = state instanceof Enum<?> e ? e.name() : String.valueOf(state);
        return switch (name) {
            case "RED" -> CreateAspect.RED;
            case "YELLOW" -> CreateAspect.YELLOW;
            case "GREEN" -> CreateAspect.GREEN;
            case "INVALID" -> CreateAspect.INVALID;
            default -> CreateAspect.UNKNOWN;
        };
    }

    private static UUID uuidOf(Object point) {
        try {
            Object id = invoke(point, "getId");
            if (id instanceof UUID u) {
                return u;
            }
            Object f = field(point, "id");
            if (f instanceof UUID u) {
                return u;
            }
        } catch (Throwable t) {
            logError("uuidOf", t);
        }
        return null;
    }

    private static Object systemId(Object o) {
        return o == null ? null : System.identityHashCode(o);
    }

    private static Class<?> resolve(String name, Class<?> cached) {
        return resolveWith(name, cached, CreateRtcSignalAccess.class.getClassLoader());
    }

    private static Class<?> resolveWith(String name, Class<?> cached, ClassLoader loader) {
        if (cached != null) {
            return cached;
        }
        if (loader == null) {
            loader = CreateRtcSignalAccess.class.getClassLoader();
        }
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    private static Object invoke(Object target, String method, Object... args) {
        if (target == null) {
            return null;
        }
        Class<?> clazz = target.getClass();
        String key = methodCacheKey(clazz, method, args);
        Method cached = METHOD_CACHE.get(key);
        if (cached != null) {
            try {
                return cached.invoke(target, args);
            } catch (Throwable t) {
                // Do not poison the method cache on invoke failures (transient BE state).
                logError("invoke:" + method, t);
                return null;
            }
        }
        if (MISSING_METHOD.containsKey(key)) {
            return null;
        }
        try {
            Method resolved = resolveMethod(clazz, method, args);
            if (resolved == null && args.length == 1 && args[0] instanceof Boolean) {
                resolved = clazz.getMethod(method, boolean.class);
            }
            if (resolved == null && args.length == 1 && args[0] instanceof Float) {
                resolved = clazz.getMethod(method, float.class);
            }
            if (resolved == null) {
                MISSING_METHOD.put(key, Boolean.TRUE);
                return null;
            }
            resolved.setAccessible(true);
            METHOD_CACHE.put(key, resolved);
            return resolved.invoke(target, args);
        } catch (NoSuchMethodException e) {
            MISSING_METHOD.put(key, Boolean.TRUE);
            return null;
        } catch (Throwable t) {
            // Method exists but invoke failed — keep cache, do not mark missing.
            logError("invoke:" + method, t);
            return null;
        }
    }

    private static Method resolveMethod(Class<?> clazz, String method, Object[] args) {
        Method best = null;
        for (Method m : clazz.getMethods()) {
            if (!m.getName().equals(method) || m.getParameterCount() != args.length) {
                continue;
            }
            Class<?>[] params = m.getParameterTypes();
            boolean compatible = true;
            for (int i = 0; i < params.length; i++) {
                if (args[i] == null) {
                    if (params[i].isPrimitive()) {
                        compatible = false;
                        break;
                    }
                    continue;
                }
                if (!wrap(params[i]).isInstance(args[i]) && !isAssignablePrimitive(params[i], args[i])) {
                    compatible = false;
                    break;
                }
            }
            if (compatible) {
                best = m;
                break;
            }
        }
        return best;
    }

    private static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == boolean.class) {
            return Boolean.class;
        }
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        if (type == char.class) {
            return Character.class;
        }
        return type;
    }

    private static boolean isAssignablePrimitive(Class<?> param, Object arg) {
        if (param == boolean.class) {
            return arg instanceof Boolean;
        }
        if (param == int.class) {
            return arg instanceof Integer;
        }
        if (param == long.class) {
            return arg instanceof Long || arg instanceof Integer;
        }
        if (param == double.class) {
            return arg instanceof Double || arg instanceof Float || arg instanceof Integer;
        }
        return false;
    }

    private static String methodCacheKey(Class<?> clazz, String method, Object[] args) {
        StringBuilder sb = new StringBuilder(64);
        sb.append(clazz.getName()).append('#').append(method).append('#').append(args.length);
        for (Object arg : args) {
            sb.append(':').append(arg == null ? "null" : arg.getClass().getName());
        }
        return sb.toString();
    }

    private static void setField(Object target, String name, Object value) {
        if (target == null) {
            return;
        }
        field(target, name);
        Class<?> start = target.getClass();
        String key = start.getName() + "#" + name;
        Field cached = FIELD_CACHE.get(key);
        if (cached == null) {
            return;
        }
        try {
            cached.set(target, value);
        } catch (Throwable t) {
            logError("setField:" + name, t);
        }
    }

    private static Object field(Object target, String name) {
        if (target == null) {
            return null;
        }
        Class<?> start = target.getClass();
        String key = start.getName() + "#" + name;
        Field cached = FIELD_CACHE.get(key);
        if (cached != null) {
            try {
                return cached.get(target);
            } catch (Throwable t) {
                return null;
            }
        }
        if (MISSING_FIELD.containsKey(key)) {
            return null;
        }
        Class<?> c = start;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                FIELD_CACHE.put(key, f);
                return f.get(target);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                MISSING_FIELD.put(key, Boolean.TRUE);
                return null;
            }
        }
        MISSING_FIELD.put(key, Boolean.TRUE);
        return null;
    }

    private static void logError(String where, Throwable t) {
        String key = where + ":" + (t == null ? "?" : t.getClass().getName());
        long now = System.currentTimeMillis();
        Long last = LAST_ERROR_LOG.get(key);
        if (last != null && now - last < ERROR_LOG_INTERVAL_MS) {
            return;
        }
        LAST_ERROR_LOG.put(key, now);
        ModRealisticTrafficControl.LOGGER.warn("RTC-400 Create integration [{}]: {}", where, formatError(where, t));
        if (t != null) {
            ModRealisticTrafficControl.LOGGER.debug("RTC-400 stack [" + where + "]", t);
        }
    }

    private static String formatError(String where, Throwable t) {
        if (t == null) {
            return where + ": unknown";
        }
        String msg = t.getMessage();
        return where + ": " + t.getClass().getName() + (msg == null ? "" : " — " + msg);
    }

    // --- result types ---

    public enum EndReason {
        SIGNALS_FOUND,
        TRACK_END,
        NO_FURTHER_SIGNALS,
        JUNCTION_UNRESOLVED,
        BRANCH_MISSING,
        CIRCULAR,
        TRAVERSAL_LIMIT,
        REFLECTION_FAILURE,
        NOT_APPLICABLE
    }

    public record AheadSignal(BlockPos pos, CreateAspect aspect, UUID signalId, double edgeDistance,
            boolean forcedRed, CreateAspect cachedAspect, CreateAspect beAspect) {
        public AheadSignal(BlockPos pos, CreateAspect aspect, UUID signalId) {
            this(pos, aspect, signalId, 0, false, aspect, CreateAspect.UNKNOWN);
        }

        public AheadSignal(BlockPos pos, CreateAspect aspect, UUID signalId, double edgeDistance) {
            this(pos, aspect, signalId, edgeDistance, false, aspect, CreateAspect.UNKNOWN);
        }
    }

    /**
     * Resolved Create aspect after applying occupancy cache + redstone forced-red.
     */
    public record EffectiveAspect(CreateAspect aspect, CreateAspect cachedAspect, CreateAspect beAspect,
            boolean redstonePowered, boolean boundaryForcedRed, BlockPos signalPos, boolean side) {
    }

    /** Temporary lookahead diagnostics (also logged / shown when DEBUG LOG is on). */
    public record LookaheadEncounter(boolean accepted, BlockPos pos, UUID boundaryUuid, Boolean faceSide,
            Boolean canNavigateViaFrom, Boolean canNavigateViaTo, CreateAspect cachedAspect,
            CreateAspect beAspect, boolean redstonePowered, boolean boundaryForcedRed,
            CreateAspect effectiveAspect, String reason) {

        static LookaheadEncounter current(BlockPos pos, UUID id, boolean side, EffectiveAspect eff) {
            return new LookaheadEncounter(true, pos, id, side, true, null, eff.cachedAspect(), eff.beAspect(),
                    eff.redstonePowered(), eff.boundaryForcedRed(), eff.aspect(), "current signal");
        }

        static LookaheadEncounter accepted(BlockPos pos, UUID id, boolean faceSide, Boolean canFrom,
                Boolean canTo, EffectiveAspect eff, String reason) {
            return new LookaheadEncounter(true, pos, id, faceSide, canFrom, canTo, eff.cachedAspect(),
                    eff.beAspect(), eff.redstonePowered(), eff.boundaryForcedRed(), eff.aspect(), reason);
        }

        static LookaheadEncounter skipped(BlockPos pos, UUID id, String reason) {
            return new LookaheadEncounter(false, pos, id, null, null, null, CreateAspect.UNKNOWN,
                    CreateAspect.UNKNOWN, false, false, CreateAspect.UNKNOWN, reason);
        }

        public String summary() {
            String coords = pos == null ? "?" : pos.getX() + "," + pos.getY() + "," + pos.getZ();
            String uuid = boundaryUuid == null ? "?"
                    : boundaryUuid.toString().substring(0, Math.min(8, boundaryUuid.toString().length()));
            if (!accepted) {
                return "SKIP " + coords + " [" + uuid + "] " + reason;
            }
            return "OK " + coords + " [" + uuid + "] face=" + faceSide
                    + " canFrom=" + canNavigateViaFrom + " canTo=" + canNavigateViaTo
                    + " cached=" + cachedAspect + " be=" + beAspect
                    + " rs=" + redstonePowered + " forced=" + boundaryForcedRed
                    + " eff=" + effectiveAspect + " | " + reason;
        }
    }

    public record BranchHint(Object toNode, Object edge, Set<UUID> groupIds) {
    }

    public record JunctionInfo(boolean junction, int branchCount, boolean ambiguous, BranchHint mainBranch,
            BranchHint divergeBranch, List<BranchHint> branches, Set<UUID> mainGroupIds, Set<UUID> divergeGroupIds) {
        static JunctionInfo notJunction() {
            return new JunctionInfo(false, 1, false, null, null, List.of(), Set.of(), Set.of());
        }

        public Set<UUID> mainSignalIds() {
            return Set.of();
        }

        public Set<UUID> divergeSignalIds() {
            return Set.of();
        }
    }

    public record RouteAuthorization(boolean resolved, boolean mainAuthorized, boolean divergeAuthorized,
            boolean otherConflict, String reason) {
        static RouteAuthorization singleTrack() {
            return new RouteAuthorization(true, true, false, false, "single");
        }

        static RouteAuthorization mainOnly() {
            return new RouteAuthorization(true, true, false, false, "main");
        }

        static RouteAuthorization divergeOnly() {
            return new RouteAuthorization(true, false, true, false, "diverge");
        }

        /** Hard fail / conflict — both routes held at stop. */
        static RouteAuthorization none(String reason) {
            return new RouteAuthorization(true, false, false, true, reason);
        }

        /** Junction idle: no approaching train — not a conflict. */
        static RouteAuthorization idle(String reason) {
            return new RouteAuthorization(true, false, false, false, reason);
        }

        static RouteAuthorization unresolved() {
            return new RouteAuthorization(false, false, false, false, "unresolved");
        }

        public boolean idle() {
            return resolved && !mainAuthorized && !divergeAuthorized && !otherConflict;
        }
    }

    public record WalkOutcome(List<AheadSignal> signals, EndReason endReason, boolean confirmedTrackEnd) {
        public static WalkOutcome empty(EndReason reason) {
            return new WalkOutcome(List.of(), reason, reason == EndReason.TRACK_END);
        }

        public CreateAspect next() {
            return signals.isEmpty() ? null : signals.get(0).aspect();
        }

        public CreateAspect second() {
            return signals.size() < 2 ? null : signals.get(1).aspect();
        }

        public BlockPos nextPos() {
            return signals.isEmpty() ? null : signals.get(0).pos();
        }

        public BlockPos secondPos() {
            return signals.size() < 2 ? null : signals.get(1).pos();
        }
    }

    public record ResolvedEdge(Object fromNode, Object toNode, Object edge, double position, boolean side,
            Object approachNode, Object farNode, String travelLabel, boolean primaryMatch) {
        public ResolvedEdge(Object fromNode, Object toNode, Object edge, double position, boolean side) {
            this(fromNode, toNode, edge, position, side, fromNode, toNode,
                    "from→to", true);
        }
    }

    public record Diagnostics(String message, BlockPos attachedSignal, boolean createSignalDetected,
            CreateAspect createSignalState, boolean railwayGraphFound, UUID boundaryUuid, Boolean boundarySide,
            String protectedTravel, String incomingNode, String outgoingNode, String approachingTrain,
            String trainMoving, String selectedRoute, JunctionInfo junction, String lastError, int railwayVersion,
            boolean createForcedRed, List<LookaheadEncounter> lookaheadLog, String travelDirection,
            int signalsFound, String nextSignal, String secondSignal, boolean nextSignalPowered,
            boolean secondSignalPowered, String rejectionReason, String traversalEndReason,
            String primaryConsistency) {

        static Builder builder() {
            return new Builder();
        }

        public String lookaheadSummary() {
            if (lookaheadLog == null || lookaheadLog.isEmpty()) {
                return "—";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lookaheadLog.size(); i++) {
                if (i > 0) {
                    sb.append(" || ");
                }
                sb.append(lookaheadLog.get(i).summary());
            }
            return sb.toString();
        }

        static final class Builder {
            private BlockPos attachedSignal;
            private boolean createSignalDetected;
            private CreateAspect createSignalState = CreateAspect.UNKNOWN;
            private boolean railwayGraphFound;
            private UUID boundaryUuid;
            private Boolean boundarySide;
            private String protectedTravel = "—";
            private String incomingNode = "—";
            private String outgoingNode = "—";
            private String approachingTrain = "—";
            private String trainMoving = "—";
            private String selectedRoute = "NONE";
            private JunctionInfo junction = JunctionInfo.notJunction();
            private String lastError = "";
            private int railwayVersion;
            private boolean createForcedRed;
            private final List<LookaheadEncounter> lookaheadLog = new ArrayList<>();
            private String travelDirection = "—";
            private int signalsFound;
            private String nextSignal = "—";
            private String secondSignal = "—";
            private boolean nextSignalPowered;
            private boolean secondSignalPowered;
            private String rejectionReason = "—";
            private String traversalEndReason = "—";
            private String primaryConsistency = "—";

            Builder attachedSignal(BlockPos p) { attachedSignal = p; return this; }
            Builder createSignalDetected(boolean v) { createSignalDetected = v; return this; }
            Builder createSignalState(CreateAspect a) { createSignalState = a; return this; }
            Builder railwayGraphFound(boolean v) { railwayGraphFound = v; return this; }
            Builder boundaryUuid(UUID id) { boundaryUuid = id; return this; }
            Builder boundarySide(Boolean s) { boundarySide = s; return this; }
            Builder protectedTravel(String s) { protectedTravel = s; return this; }
            Builder incomingNode(String s) { incomingNode = s; return this; }
            Builder outgoingNode(String s) { outgoingNode = s; return this; }
            Builder approachingTrain(String s) { approachingTrain = s; return this; }
            Builder trainMoving(String s) { trainMoving = s; return this; }
            Builder selectedRoute(String s) { selectedRoute = s; return this; }
            Builder junction(JunctionInfo j) { junction = j; return this; }
            Builder lastError(String s) { lastError = s == null ? "" : s; return this; }
            Builder railwayVersion(int v) { railwayVersion = v; return this; }
            Builder createForcedRed(boolean v) { createForcedRed = v; return this; }
            Builder travelDirection(String s) { travelDirection = s == null ? "—" : s; return this; }
            Builder signalsFound(int n) { signalsFound = n; return this; }
            Builder nextSignal(String s) { nextSignal = s == null ? "—" : s; return this; }
            Builder secondSignal(String s) { secondSignal = s == null ? "—" : s; return this; }
            Builder nextSignalPowered(boolean v) { nextSignalPowered = v; return this; }
            Builder secondSignalPowered(boolean v) { secondSignalPowered = v; return this; }
            Builder rejectionReason(String s) { rejectionReason = s == null ? "—" : s; return this; }
            Builder traversalEndReason(String s) { traversalEndReason = s == null ? "—" : s; return this; }
            Builder primaryConsistency(String s) { primaryConsistency = s == null ? "—" : s; return this; }

            private static final int MAX_LOOKAHEAD_LOG = 12;

            Builder addLookahead(LookaheadEncounter e) {
                if (e != null && lookaheadLog.size() < MAX_LOOKAHEAD_LOG) {
                    lookaheadLog.add(e);
                }
                return this;
            }

            List<LookaheadEncounter> peekLookahead() {
                return List.copyOf(lookaheadLog);
            }

            Diagnostics build(String message) {
                return new Diagnostics(message, attachedSignal, createSignalDetected, createSignalState,
                        railwayGraphFound, boundaryUuid, boundarySide, protectedTravel, incomingNode, outgoingNode,
                        approachingTrain, trainMoving, selectedRoute, junction, lastError, railwayVersion,
                        createForcedRed, List.copyOf(lookaheadLog), travelDirection, signalsFound, nextSignal,
                        secondSignal, nextSignalPowered, secondSignalPowered, rejectionReason, traversalEndReason,
                        primaryConsistency);
            }
        }
    }

    public record SignalEvaluation(boolean graphValid, CreateAspect current, WalkOutcome single,
            WalkOutcome mainWalk, WalkOutcome divergeWalk, List<WalkOutcome> branchWalks,
            JunctionInfo junction, RouteAuthorization authorization,
            Diagnostics diagnostics, int railwayVersion) {

        static SignalEvaluation fail(String message, Diagnostics.Builder diag) {
            Diagnostics d = diag.build(message);
            return new SignalEvaluation(false, CreateAspect.INVALID, WalkOutcome.empty(EndReason.REFLECTION_FAILURE),
                    WalkOutcome.empty(EndReason.REFLECTION_FAILURE), WalkOutcome.empty(EndReason.REFLECTION_FAILURE),
                    List.of(), JunctionInfo.notJunction(), RouteAuthorization.none(message), d, 0);
        }

        LookaheadResult toLegacyLookahead() {
            boolean end = single.confirmedTrackEnd() && single.signals().isEmpty();
            boolean unresolved = !graphValid || single.endReason() == EndReason.JUNCTION_UNRESOLVED
                    || single.endReason() == EndReason.REFLECTION_FAILURE;
            return new LookaheadResult(graphValid, current, single.next(), single.second(), end, unresolved,
                    junction, single.signals(), diagnostics.message(), railwayVersion);
        }
    }

    /** Legacy adapter used by existing BE code paths. */
    public record LookaheadResult(boolean graphValid, CreateAspect current, CreateAspect next,
            CreateAspect second, boolean endOfTrackConfirmed, boolean unresolvedJunction,
            JunctionInfo junction, List<AheadSignal> ahead, String message, int railwayVersion) {
        static LookaheadResult invalid(String message) {
            return new LookaheadResult(false, CreateAspect.INVALID, null, null, false, true,
                    JunctionInfo.notJunction(), List.of(), message, 0);
        }
    }
}
