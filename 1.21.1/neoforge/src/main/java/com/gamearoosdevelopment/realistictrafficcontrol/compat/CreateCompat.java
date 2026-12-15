package com.gamearoosdevelopment.realistictrafficcontrol.compat;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.scanner.ScanRequest;
import com.gamearoosdevelopment.realistictrafficcontrol.util.Tuple;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Optional Create integration. This bridge intentionally has no compile-time references to Create
 * classes, so loading RTC does not ask the JVM to resolve Create when the mod is absent.
 * <p>
 * Shunt detection mirrors 1.12.2 IR behavior: resolve a nearby track origin, walk along the rail,
 * and look for rolling stock (Create carriages) at each step.
 */
public final class CreateCompat {
    private static final String CONTRAPTION_ENTITY =
            "com.simibubi.create.content.contraptions.AbstractContraptionEntity";
    private static final String CARRIAGE_ENTITY =
            "com.simibubi.create.content.trains.entity.CarriageContraptionEntity";
    private static final String TRACK_BLOCK =
            "com.simibubi.create.content.trains.track.ITrackBlock";
    private static final String CREATE_CLASS = "com.simibubi.create.Create";

    private static volatile Class<?> contraptionEntityClass;
    private static volatile Class<?> carriageEntityClass;
    private static volatile Class<?> trackBlockClass;
    private static volatile Object cachedRailwaysGlobal;
    private static volatile java.lang.reflect.Method cachedRailwaysSided;

    /** EntityType → carriage? — avoids string/registry work per entity in large getEntities. */
    private static final ConcurrentHashMap<EntityType<?>, Boolean> CARRIAGE_TYPE_CACHE =
            new ConcurrentHashMap<>();

    private CreateCompat() {
    }

    public static boolean isContraption(Entity entity) {
        Class<?> type = resolve(CONTRAPTION_ENTITY, contraptionEntityClass);
        if (type != null) {
            contraptionEntityClass = type;
        }
        return type != null && type.isInstance(entity);
    }

    /** True when the block implements Create's {@code ITrackBlock}. */
    public static boolean isCreateTrack(Block block) {
        Class<?> type = resolve(TRACK_BLOCK, trackBlockClass);
        if (type != null) {
            trackBlockClass = type;
        }
        return type != null && type.isInstance(block);
    }

    /**
     * Resolves the horizontal scan/approach direction from the player's look angle onto the
     * Create track axes at {@code trackPos} (same idea as Create signal targeting).
     */
    public static Direction resolveTrackScanDirection(Level level, BlockPos trackPos, BlockState state,
            Vec3 lookAngle) {
        Class<?> type = resolve(TRACK_BLOCK, trackBlockClass);
        if (type == null || !type.isInstance(state.getBlock())) {
            return Direction.getNearest(lookAngle.x, 0.0, lookAngle.z);
        }
        trackBlockClass = type;
        Vec3 axis = pickTrackAxis(level, trackPos, type, lookAngle);
        if (axis.lengthSqr() < 1.0E-6) {
            return Direction.getNearest(lookAngle.x, 0.0, lookAngle.z);
        }
        if (lookAngle.dot(axis) < 0.0) {
            axis = axis.scale(-1.0);
        }
        return Direction.getNearest(axis.x, axis.y, axis.z);
    }

    /**
     * Finds the nearest Create track block around a newly placed RTC shunt, preferring the
     * horizontal direction the shunt faces (same role as IR {@code findOrigin}).
     */
    public static Vec3 findTrackOrigin(BlockPos shuntPos, Level level) {
        return findTrackOrigin(shuntPos, level, null);
    }

    public static Vec3 findTrackOrigin(BlockPos shuntPos, Level level, Direction preferredFacing) {
        Class<?> type = resolve(TRACK_BLOCK, trackBlockClass);
        if (type == null) {
            return null;
        }
        trackBlockClass = type;

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dy = -3; dy <= 2; dy++) {
            for (int dx = -10; dx <= 10; dx++) {
                for (int dz = -10; dz <= 10; dz++) {
                    BlockPos candidate = shuntPos.offset(dx, dy, dz);
                    if (!isTrackBlock(level, candidate, type)) {
                        continue;
                    }
                    // Prefer the rail at the shunt's own Y — ignore stacked / buried road tracks.
                    int levelDelta = Math.abs(candidate.getY() - shuntPos.getY());
                    double distance = candidate.distSqr(shuntPos) + levelDelta * levelDelta * 100.0;
                    if (preferredFacing != null) {
                        // Soft preference for tracks in front of the shunt, matching how 1.12
                        // placement facing was used as the scan axis.
                        BlockPos ahead = shuntPos.relative(preferredFacing);
                        distance += candidate.distSqr(ahead) * 0.15;
                    }
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = candidate.immutable();
                    }
                }
            }
        }
        if (best == null) {
            return null;
        }
        return trackCenter(level, best, type);
    }

    /**
     * Advances one step along Create track, analogous to IR {@code getNextPosition}.
     */
    public static Vec3 getNextPosition(Vec3 currentPosition, Vec3 motion, Level level) {
        Class<?> type = resolve(TRACK_BLOCK, trackBlockClass);
        if (type == null) {
            return currentPosition;
        }
        trackBlockClass = type;

        BlockPos trackPos = findTrackNear(level, currentPosition, type);
        if (trackPos == null) {
            return currentPosition;
        }

        Vec3 axis = pickTrackAxis(level, trackPos, type, motion);
        if (axis.lengthSqr() < 1.0E-6) {
            // Fall back to neighboring track in the motion direction.
            Direction fallback = Direction.getNearest(motion.x, motion.y, motion.z);
            BlockPos neighbor = trackPos.relative(fallback);
            if (isTrackBlock(level, neighbor, type)) {
                return trackCenter(level, neighbor, type);
            }
            return currentPosition;
        }

        Vec3 step = axis.lengthSqr() < 1.0E-6 ? axis : axis.normalize();
        if (motion.lengthSqr() > 1.0E-6 && step.dot(motion) < 0.0) {
            step = step.scale(-1.0);
        }

        Vec3 projected = currentPosition.add(step);
        BlockPos nextPos = BlockPos.containing(projected);
        if (!isTrackBlock(level, nextPos, type)) {
            // Curves / slight misalignment: probe around the projected point.
            BlockPos nearby = findTrackNear(level, projected, type);
            if (nearby == null || nearby.equals(trackPos)) {
                // Try one full block along the cardinal of the axis.
                Direction along = Direction.getNearest(step.x, step.y, step.z);
                BlockPos neighbor = trackPos.relative(along);
                if (isTrackBlock(level, neighbor, type)) {
                    return trackCenter(level, neighbor, type);
                }
                return currentPosition;
            }
            nextPos = nearby;
        }
        Vec3 center = trackCenter(level, nextPos, type);
        // Keep progressing even when centers are close (diagonal / slope tracks).
        if (center.distanceToSqr(currentPosition) < 1.0E-4) {
            return currentPosition.add(step);
        }
        return center;
    }

    /**
     * Local carriage probe used while walking the track (IR {@code getStockNearby} equivalent).
     */
    public static Tuple<java.util.UUID, Vec3> getCarriageNearby(Vec3 currentPosition, Level level) {
        Class<?> type = resolve(CARRIAGE_ENTITY, carriageEntityClass);
        if (type == null) {
            return null;
        }
        carriageEntityClass = type;

        BlockPos currentBlockPos = BlockPos.containing(currentPosition);
        Object boundGraph = graphForTrackPos(level, currentBlockPos);
        // Prefer stock traveling along the walk motion when known; else any aligned bogey.
        Vec3 walkAxis = null;
        AABB bb = new AABB(currentBlockPos).inflate(4.0, 3.0, 4.0).move(0.0, 1.0, 0.0);
        for (Entity entity : level.getEntities((Entity) null, bb,
                candidate -> isRelevantCarriage(candidate, type, boundGraph, walkAxis))) {
            Vec3 velocity = entity.getDeltaMovement();
            if (velocity.lengthSqr() < 1.0E-6) {
                velocity = entity.position().subtract(entity.xOld, entity.yOld, entity.zOld);
            }
            return new Tuple<>(entity.getUUID(), velocity);
        }
        return null;
    }

    /** Create speed is roughly -1..1; crawl the late approach so gates can finish closing. */
    private static final double APPROACH_MAX_SPEED = 0.05;
    /**
     * Island stop + clear distance (blocks). Train stalls this far before an island, and the
     * island loop stays occupied until stock is this far past the last (reverse) island.
     */
    public static final double ISLAND_STOP_DISTANCE = 2.0;
    /** Start crawling this far before the island (full speed farther out). */
    private static final double APPROACH_CRAWL_DISTANCE = 36.0;
    /** Lateral tolerance for the island↔island roadway span. */
    private static final double ISLAND_LOOP_INFLATE = 6.0;
    private static final java.util.WeakHashMap<Object, SavedTrainSpeed> savedTrainSpeeds =
            new java.util.WeakHashMap<>();

    private record SavedTrainSpeed(double throttle, double targetSpeed) {
    }

    /**
     * Crossing speed control (gates not yet Closed):
     * <ul>
     *   <li>~2 blocks before island: full stall (safe stop short of the crossing)</li>
     *   <li>~2–36 blocks before island: crawl</li>
     *   <li>Farther away: full speed (stations / long approaches stay free)</li>
     * </ul>
     */
    public static CrossingSpeedResult applyCrossingSpeedControl(Level level, Collection<BlockPos> borderOrigins,
            Collection<Direction> borderFacings, Collection<BlockPos> islandOrigins, double radius) {
        java.util.LinkedHashSet<Object> slowed = new java.util.LinkedHashSet<>();
        java.util.LinkedHashSet<Object> stalled = new java.util.LinkedHashSet<>();
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null) {
            return new CrossingSpeedResult(slowed, stalled);
        }
        Class<?> type = resolve(CARRIAGE_ENTITY, carriageEntityClass);
        if (type == null) {
            return new CrossingSpeedResult(slowed, stalled);
        }
        carriageEntityClass = type;

        java.util.ArrayList<BlockPos> islands = islandOrigins == null
                ? new java.util.ArrayList<>()
                : new java.util.ArrayList<>(islandOrigins);
        java.util.ArrayList<Direction> facings = borderFacings == null
                ? new java.util.ArrayList<>()
                : new java.util.ArrayList<>(borderFacings);

        // Hard stop ~2 blocks before the island — ignore the large caller radius.
        for (BlockPos island : islands) {
            if (island == null || isInvalidOrigin(island) || !level.isLoaded(island)) {
                continue;
            }
            Vec3 islandCenter = Vec3.atCenterOf(island);
            Object boundGraph = graphForTrackPos(level, island);
            Vec3 axis = approachAxisFromTrack(level, island, null);
            double stopSqr = square(ISLAND_STOP_DISTANCE);
            for (Entity entity : level.getEntities((Entity) null,
                    new AABB(island).inflate(ISLAND_STOP_DISTANCE + 1.0),
                    candidate -> isRelevantCarriage(candidate, type, boundGraph, axis)
                            && candidate.position().distanceToSqr(islandCenter) <= stopSqr)) {
                Object carriage = resolveCarriage(entity);
                Object train = carriage == null ? null : trainFromCarriage(carriage);
                if (train == null || !stalled.add(train)) {
                    continue;
                }
                stallTrain(train, carriage);
            }
        }

        // Short crawl band just before the stop line (skip already-stalled trains).
        if (borderOrigins != null && !islands.isEmpty()) {
            int index = 0;
            double crawlSqr = square(APPROACH_CRAWL_DISTANCE);
            double stopSqr = square(ISLAND_STOP_DISTANCE);
            for (BlockPos border : borderOrigins) {
                Direction facing = index < facings.size() ? facings.get(index) : Direction.NORTH;
                index++;
                Vec3 start = Vec3.atCenterOf(border);
                Vec3 forward = facing != null
                        ? new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ())
                        : Vec3.ZERO;
                Object boundGraph = graphForTrackPos(level, border);
                for (BlockPos island : islands) {
                    if (island == null) {
                        continue;
                    }
                    Vec3 approach = approachAxis(border, facing, island);
                    forEachCarriageAlongSegment(level, type, start, Vec3.atCenterOf(island),
                            APPROACH_CORRIDOR_INFLATE, boundGraph, approach, entity -> {
                                if (!isInApproachCorridor(entity.position(), start, forward, islands)
                                        || !isInCrawlBand(entity.position(), islands, stopSqr, crawlSqr)) {
                                    return;
                                }
                                Object carriage = resolveCarriage(entity);
                                Object train = carriage == null ? null : trainFromCarriage(carriage);
                                if (train == null || stalled.contains(train) || !slowed.add(train)) {
                                    return;
                                }
                                slowTrain(train);
                            });
                }
            }
        } else if (borderOrigins != null && islands.isEmpty()) {
            // No island paired: keep a tight border-local crawl only.
            int index = 0;
            for (BlockPos border : borderOrigins) {
                Direction facing = index < facings.size() ? facings.get(index) : Direction.NORTH;
                index++;
                Vec3 start = Vec3.atCenterOf(border);
                Object boundGraph = graphForTrackPos(level, border);
                Vec3 approach = approachAxis(border, facing, null);
                Vec3 forward = facing != null
                        ? new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ())
                        : Vec3.ZERO;
                for (Entity entity : level.getEntities((Entity) null,
                        new AABB(border).inflate(ISLAND_STOP_DISTANCE + 1.0),
                        candidate -> isRelevantCarriage(candidate, type, boundGraph, approach)
                                && isInApproachCorridor(candidate.position(), start, forward, islands))) {
                    Object carriage = resolveCarriage(entity);
                    Object train = carriage == null ? null : trainFromCarriage(carriage);
                    if (train == null || !stalled.add(train)) {
                        continue;
                    }
                    stallTrain(train, carriage);
                }
            }
        }
        return new CrossingSpeedResult(slowed, stalled);
    }

    private static boolean isInCrawlBand(Vec3 position, List<BlockPos> islands, double stopSqr, double crawlSqr) {
        for (BlockPos island : islands) {
            if (island == null) {
                continue;
            }
            double distSqr = position.distanceToSqr(Vec3.atCenterOf(island));
            if (distSqr <= crawlSqr && distSqr > stopSqr) {
                return true;
            }
        }
        return false;
    }

    public static void releaseHeldTrains(Collection<Object> trains) {
        if (trains == null) {
            return;
        }
        for (Object train : trains) {
            releaseTrain(train);
        }
    }

    private static Object resolveCarriage(Entity carriageEntity) {
        try {
            return carriageEntity.getClass().getMethod("getCarriage").invoke(carriageEntity);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create resolveCarriage failed", ex);
            return null;
        }
    }

    private static Object trainFromCarriage(Object carriage) {
        try {
            return carriage.getClass().getField("train").get(carriage);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return null;
        }
    }

    /**
     * |cosθ| floor for bogey edge vs shunt approach. Perpendicular crossing traffic (~0) is
     * rejected; same-line stock (~1) counts. Create crossings share one TrackGraph, so graph
     * alone cannot separate road/rail that cross at grade.
     */
    private static final double APPROACH_AXIS_DOT = 0.55;

    /**
     * Create road cars are also {@code CarriageContraptionEntity}s — often on another
     * {@code TrackGraph}, but grade crossings share a graph with the rail. Require both the
     * shunt-bound graph (when distinct) and bogey travel aligned with the shunt approach axis.
     */
    private static boolean isRelevantCarriage(Entity entity, Class<?> carriageType, Object boundGraph,
            Vec3 approachAxis) {
        return isTrainCarriage(entity, carriageType)
                && isOnBoundGraph(entity, boundGraph)
                && isAlignedWithApproach(entity, approachAxis);
    }

    private static boolean isAlignedWithApproach(Entity entity, Vec3 approachAxis) {
        if (approachAxis == null || approachAxis.lengthSqr() < 1.0E-6) {
            return true;
        }
        Vec3 trainDir = carriageEdgeDirection(entity);
        if (trainDir == null || trainDir.lengthSqr() < 1.0E-6) {
            trainDir = entityMovement(entity);
        }
        if (trainDir.lengthSqr() < 1.0E-8) {
            // No edge / motion — do not trip a crossing from an ambiguous parked bogey.
            return false;
        }
        return Math.abs(trainDir.normalize().dot(approachAxis.normalize())) >= APPROACH_AXIS_DOT;
    }

    /** Direction of the carriage's leading bogey along its current Create track edge. */
    private static Vec3 carriageEdgeDirection(Entity entity) {
        try {
            Object carriage = resolveCarriage(entity);
            if (carriage == null) {
                return null;
            }
            Object point = carriage.getClass().getMethod("getLeadingPoint").invoke(carriage);
            if (point == null) {
                return null;
            }
            Object edge = point.getClass().getField("edge").get(point);
            if (edge != null) {
                Object dir = edge.getClass().getMethod("getDirection", boolean.class).invoke(edge, true);
                if (dir instanceof Vec3 v && v.lengthSqr() > 1.0E-6) {
                    return v;
                }
            }
            Object n1 = point.getClass().getField("node1").get(point);
            Object n2 = point.getClass().getField("node2").get(point);
            if (n1 == null || n2 == null) {
                return null;
            }
            Object loc1 = n1.getClass().getMethod("getLocation").invoke(n1);
            Object loc2 = n2.getClass().getMethod("getLocation").invoke(n2);
            Vec3 a = nodeLocationVec(loc1);
            Vec3 b = nodeLocationVec(loc2);
            if (a == null || b == null) {
                return null;
            }
            return b.subtract(a);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return null;
        }
    }

    private static Vec3 nodeLocationVec(Object trackNodeLocation) {
        if (trackNodeLocation == null) {
            return null;
        }
        try {
            Object vec = trackNodeLocation.getClass().getMethod("getLocation").invoke(trackNodeLocation);
            if (vec instanceof Vec3 v) {
                return v;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        if (trackNodeLocation instanceof Vec3 v) {
            return v;
        }
        return null;
    }

    private static Vec3 approachAxis(BlockPos from, Direction facing, BlockPos toward) {
        if (from != null && toward != null) {
            Vec3 delta = Vec3.atCenterOf(toward).subtract(Vec3.atCenterOf(from));
            if (delta.horizontalDistanceSqr() > 1.0E-3) {
                return new Vec3(delta.x, 0.0, delta.z);
            }
        }
        if (facing != null) {
            return new Vec3(facing.getStepX(), 0.0, facing.getStepZ());
        }
        return null;
    }

    /** Prefer shunt facing among Create track axes at the origin (handles crossing blocks). */
    private static Vec3 approachAxisFromTrack(Level level, BlockPos origin, Direction facing) {
        if (facing != null) {
            return new Vec3(facing.getStepX(), 0.0, facing.getStepZ());
        }
        Class<?> type = resolve(TRACK_BLOCK, trackBlockClass);
        if (type == null || origin == null || level == null) {
            return null;
        }
        trackBlockClass = type;
        Vec3 axis = pickTrackAxis(level, origin, type, Vec3.ZERO);
        if (axis.lengthSqr() < 1.0E-6) {
            return null;
        }
        return new Vec3(axis.x, 0.0, axis.z);
    }

    private static boolean isOnBoundGraph(Entity entity, Object boundGraph) {
        if (boundGraph == null) {
            return true;
        }
        Object carriage = resolveCarriage(entity);
        Object train = carriage == null ? null : trainFromCarriage(carriage);
        if (train == null) {
            return false;
        }
        try {
            Object graph = train.getClass().getField("graph").get(train);
            if (graph == null) {
                return false;
            }
            if (graph == boundGraph) {
                return true;
            }
            Object a = graph.getClass().getField("id").get(graph);
            Object b = boundGraph.getClass().getField("id").get(boundGraph);
            return a != null && a.equals(b);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return false;
        }
    }

    /** Resolve the Create {@code TrackGraph} that owns the track at {@code trackPos}. */
    private static Object graphForTrackPos(Level level, BlockPos trackPos) {
        if (level == null || trackPos == null) {
            return null;
        }
        Object railways = railways(level);
        if (railways == null) {
            return null;
        }
        try {
            Object networks = railways.getClass().getField("trackNetworks").get(railways);
            if (!(networks instanceof java.util.Map<?, ?> map) || map.isEmpty()) {
                return null;
            }
            Vec3 center = Vec3.atCenterOf(trackPos);
            // Prefer a graph that actually has a node at this track.
            for (Object graph : map.values()) {
                if (graph == null) {
                    continue;
                }
                Object node = graph.getClass()
                        .getMethod("locateNode", Level.class, Vec3.class)
                        .invoke(graph, level, center);
                if (node != null) {
                    return graph;
                }
            }
            // Fallback: nearest graph within a few blocks (crossing / slight misalignment).
            Object best = null;
            float bestDist = Float.MAX_VALUE;
            for (Object graph : map.values()) {
                if (graph == null) {
                    continue;
                }
                Object distObj = graph.getClass()
                        .getMethod("distanceToLocationSqr", Level.class, Vec3.class)
                        .invoke(graph, level, center);
                if (!(distObj instanceof Number n)) {
                    continue;
                }
                float dist = n.floatValue();
                if (dist < bestDist) {
                    bestDist = dist;
                    best = graph;
                }
            }
            return bestDist <= 16.0f ? best : null;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create graphForTrackPos failed at {}", trackPos, ex);
            return null;
        }
    }

    private static Object railways(Level level) {
        try {
            java.lang.reflect.Method sided = cachedRailwaysSided;
            Object railways = cachedRailwaysGlobal;
            if (sided == null || railways == null) {
                Class<?> create = Class.forName(CREATE_CLASS, false, CreateCompat.class.getClassLoader());
                railways = create.getField("RAILWAYS").get(null);
                sided = railways.getClass().getMethod("sided",
                        Class.forName("net.minecraft.world.level.LevelAccessor"));
                cachedRailwaysGlobal = railways;
                cachedRailwaysSided = sided;
            }
            return sided.invoke(railways, level);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void slowTrain(Object train) {
        try {
            // Ensure we are not leaving a prior island stall stuck on.
            clearCarriageStalls(train);
            double speed = train.getClass().getField("speed").getDouble(train);
            double target = train.getClass().getField("targetSpeed").getDouble(train);
            double throttle = 1.0;
            try {
                throttle = train.getClass().getField("throttle").getDouble(train);
            } catch (ReflectiveOperationException ignored) {
            }
            savedTrainSpeeds.putIfAbsent(train, new SavedTrainSpeed(throttle, target));
            train.getClass().getField("speed").setDouble(train, clampAbs(speed, APPROACH_MAX_SPEED));
            train.getClass().getField("targetSpeed").setDouble(train, clampAbs(target, APPROACH_MAX_SPEED));
            try {
                // Keep Create throttle from re-accelerating hard near the island.
                train.getClass().getField("throttle").setDouble(train, Math.min(throttle, 0.25));
            } catch (ReflectiveOperationException ignored) {
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create slowTrain failed", ex);
        }
    }

    private static double clampAbs(double value, double maxAbs) {
        if (value > maxAbs) {
            return maxAbs;
        }
        if (value < -maxAbs) {
            return -maxAbs;
        }
        return value;
    }

    private static void stallTrain(Object train, Object seedCarriage) {
        try {
            // Remember throttle/target so release can restore after the gate wait.
            try {
                double throttle = train.getClass().getField("throttle").getDouble(train);
                double target = train.getClass().getField("targetSpeed").getDouble(train);
                savedTrainSpeeds.putIfAbsent(train, new SavedTrainSpeed(throttle, target));
            } catch (ReflectiveOperationException ignored) {
            }
            // Create-native stall: Train.tick forces speed=0 while any carriage.stalled.
            if (seedCarriage != null) {
                seedCarriage.getClass().getField("stalled").setBoolean(seedCarriage, true);
            }
            Object carriages = train.getClass().getField("carriages").get(train);
            if (carriages instanceof java.util.List<?> list) {
                for (Object carriage : list) {
                    if (carriage != null) {
                        carriage.getClass().getField("stalled").setBoolean(carriage, true);
                    }
                }
            }
            train.getClass().getField("speed").setDouble(train, 0.0);
            train.getClass().getField("targetSpeed").setDouble(train, 0.0);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create stallTrain failed", ex);
        }
    }

    private static void clearCarriageStalls(Object train) {
        try {
            Object carriages = train.getClass().getField("carriages").get(train);
            if (carriages instanceof java.util.List<?> list) {
                for (Object carriage : list) {
                    if (carriage != null) {
                        carriage.getClass().getField("stalled").setBoolean(carriage, false);
                    }
                }
            }
            train.getClass().getField("speedBeforeStall").set(train, null);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    private static void releaseTrain(Object train) {
        if (train == null) {
            return;
        }
        try {
            train.getClass().getMethod("cancelStall").invoke(train);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            clearCarriageStalls(train);
        }
        // cancelStall alone does not undo our throttle/targetSpeed crawl caps.
        restoreTrainSpeed(train);
    }

    private static void restoreTrainSpeed(Object train) {
        SavedTrainSpeed saved = savedTrainSpeeds.remove(train);
        try {
            double restoreThrottle = saved != null ? Math.max(saved.throttle(), 1.0) : 1.0;
            try {
                train.getClass().getField("throttle").setDouble(train, restoreThrottle);
            } catch (ReflectiveOperationException ignored) {
            }
            double target = train.getClass().getField("targetSpeed").getDouble(train);
            if (Math.abs(target) <= APPROACH_MAX_SPEED + 1.0E-3) {
                double restoreTarget = saved != null ? saved.targetSpeed() : Math.copySign(1.0, target == 0.0 ? 1.0 : target);
                if (Math.abs(restoreTarget) <= APPROACH_MAX_SPEED + 1.0E-3) {
                    restoreTarget = Math.copySign(1.0, restoreTarget == 0.0 ? 1.0 : restoreTarget);
                }
                train.getClass().getField("targetSpeed").setDouble(train, restoreTarget);
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create restoreTrainSpeed failed", ex);
        }
    }

    public record CrossingSpeedResult(java.util.Set<Object> slowed, java.util.Set<Object> stalled) {
    }

    /** True when a Create carriage is near the given track origin (island / local occupancy). */
    public static boolean hasCarriageNear(Level level, BlockPos origin, double radius) {
        return hasCarriageNear(level, origin, null, radius);
    }

    /**
     * Island / local occupancy. {@code facing} is the shunt facing so perpendicular crossing
     * traffic (no shunts on that approach) does not count.
     */
    public static boolean hasCarriageNear(Level level, BlockPos origin, Direction facing, double radius) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || origin == null
                || isInvalidOrigin(origin)) {
            return false;
        }
        Class<?> type = resolve(CARRIAGE_ENTITY, carriageEntityClass);
        if (type == null) {
            return false;
        }
        carriageEntityClass = type;
        Object boundGraph = graphForTrackPos(level, origin);
        Vec3 approach = approachAxis(origin, facing, null);
        if (approach == null) {
            approach = approachAxisFromTrack(level, origin, facing);
        }
        AABB bb = new AABB(origin).inflate(radius);
        Vec3 axis = approach;
        return !level.getEntities((Entity) null, bb,
                candidate -> isRelevantCarriage(candidate, type, boundGraph, axis)).isEmpty();
    }

    /**
     * Island loop occupancy: within {@link #ISLAND_STOP_DISTANCE} of any island, or anywhere on
     * the span between paired islands (entry island → reverse/exit island). Release must wait
     * for the reverse island, not merely clearing a border approach circuit.
     */
    public static boolean hasCarriageInIslandLoop(Level level, List<BlockPos> islandOrigins) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || islandOrigins == null
                || islandOrigins.isEmpty()) {
            return false;
        }
        Class<?> type = resolve(CARRIAGE_ENTITY, carriageEntityClass);
        if (type == null) {
            return false;
        }
        carriageEntityClass = type;

        java.util.ArrayList<BlockPos> islands = new java.util.ArrayList<>();
        for (BlockPos island : islandOrigins) {
            if (island != null && !isInvalidOrigin(island) && level.isLoaded(island)) {
                islands.add(island);
            }
        }
        if (islands.isEmpty()) {
            return false;
        }

        double stopSqr = square(ISLAND_STOP_DISTANCE);
        // Small boxes at each island — never one AABB spanning the whole crossing.
        for (BlockPos island : islands) {
            Object boundGraph = graphForTrackPos(level, island);
            Vec3 axis = approachAxisFromTrack(level, island, null);
            if (islands.size() >= 2) {
                BlockPos other = islands.get(0).equals(island) ? islands.get(1) : islands.get(0);
                Vec3 pairAxis = approachAxis(island, null, other);
                if (pairAxis != null) {
                    axis = pairAxis;
                }
            }
            Vec3 approach = axis;
            if (anyCarriageInBox(level, type, new AABB(island).inflate(ISLAND_STOP_DISTANCE + 1.0), boundGraph,
                    approach, e -> e.position().distanceToSqr(Vec3.atCenterOf(island)) <= stopSqr)) {
                return true;
            }
        }
        if (islands.size() >= 2) {
            for (int i = 0; i < islands.size(); i++) {
                Vec3 a = Vec3.atCenterOf(islands.get(i));
                Object boundGraph = graphForTrackPos(level, islands.get(i));
                for (int j = i + 1; j < islands.size(); j++) {
                    Vec3 b = Vec3.atCenterOf(islands.get(j));
                    Vec3 approach = new Vec3(b.x - a.x, 0.0, b.z - a.z);
                    if (anyCarriageAlongSegment(level, type, a, b, ISLAND_LOOP_INFLATE, boundGraph, approach,
                            e -> isOnIslandSpan(e.position(), a, b))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Inclusive island↔island segment, plus {@link #ISLAND_STOP_DISTANCE} past each end. */
    private static boolean isOnIslandSpan(Vec3 position, Vec3 a, Vec3 b) {
        Vec3 segment = b.subtract(a);
        double lengthSqr = segment.lengthSqr();
        if (lengthSqr < 1.0E-6) {
            return position.distanceToSqr(a) <= square(ISLAND_STOP_DISTANCE);
        }
        double length = Math.sqrt(lengthSqr);
        double t = position.subtract(a).dot(segment) / lengthSqr;
        double pad = ISLAND_STOP_DISTANCE / length;
        if (t < -pad || t > 1.0 + pad) {
            return false;
        }
        double clampedT = Math.max(0.0, Math.min(1.0, t));
        return position.distanceToSqr(a.add(segment.scale(clampedT))) <= square(ISLAND_LOOP_INFLATE);
    }

    private static final double APPROACH_MOTION_DOT = 5.0E-5;
    private static final double APPROACH_MOTION_LEN_SQR = 1.0E-8;
    /** How far past a border shunt to watch when no island destinations are paired. */
    private static final double APPROACH_LOOKAHEAD_BLOCKS = 96.0;
    /** Lateral / vertical tolerance around the border→island corridor (keep tight on curves). */
    private static final double APPROACH_CORRIDOR_INFLATE = 8.0;

    /**
     * Border approach circuit (Create): any carriage near the border or on the border→island
     * corridor occupies the approach. Facing is only a fallback when no islands are paired —
     * wrong placement facing must not prevent activation.
     * <p>
     * Road-car networks share Create's carriage entities but live on a separate {@code TrackGraph};
     * only stock on the shunt-bound graph counts.
     */
    public static ApproachStatus getApproachStatus(Level level, BlockPos origin, Direction facing,
            List<BlockPos> islandDestinations, double radius) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED || level == null || origin == null
                || isInvalidOrigin(origin)) {
            return ApproachStatus.CLEAR;
        }
        Class<?> type = resolve(CARRIAGE_ENTITY, carriageEntityClass);
        if (type == null) {
            return ApproachStatus.CLEAR;
        }
        carriageEntityClass = type;

        Vec3 start = Vec3.atCenterOf(origin);
        Object boundGraph = graphForTrackPos(level, origin);
        Vec3 forward = facing != null
                ? new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ())
                : Vec3.ZERO;

        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        java.util.ArrayList<Entity> hits = new java.util.ArrayList<>();
        // Small boxes along corridor — never one AABB spanning border→island.
        if (islandDestinations != null && !islandDestinations.isEmpty()) {
            for (BlockPos island : islandDestinations) {
                if (island == null || isInvalidOrigin(island)) {
                    continue;
                }
                Vec3 approach = approachAxis(origin, facing, island);
                forEachCarriageAlongSegment(level, type, start, Vec3.atCenterOf(island),
                        APPROACH_CORRIDOR_INFLATE, boundGraph, approach, entity -> {
                            if (seen.add(entity.getId())
                                    && isInApproachCorridor(entity.position(), start, forward,
                                            islandDestinations)) {
                                hits.add(entity);
                            }
                        });
            }
            Vec3 localApproach = approachAxis(origin, facing, null);
            forEachCarriageAlongSegment(level, type, start, start, APPROACH_CORRIDOR_INFLATE, boundGraph,
                    localApproach, entity -> {
                        if (seen.add(entity.getId())
                                && entity.position().distanceToSqr(start) <= square(APPROACH_CORRIDOR_INFLATE)) {
                            hits.add(entity);
                        }
                    });
        } else if (forward.lengthSqr() > 1.0E-6) {
            double look = Math.min(APPROACH_LOOKAHEAD_BLOCKS, Math.max(radius, 16.0));
            Vec3 approach = approachAxis(origin, facing, null);
            forEachCarriageAlongSegment(level, type, start, start.add(forward.scale(look)),
                    APPROACH_CORRIDOR_INFLATE, boundGraph, approach, entity -> {
                        if (seen.add(entity.getId())
                                && isInApproachCorridor(entity.position(), start, forward, null)) {
                            hits.add(entity);
                        }
                    });
        } else {
            Vec3 approach = approachAxisFromTrack(level, origin, facing);
            forEachCarriageAlongSegment(level, type, start, start, Math.max(radius, APPROACH_CORRIDOR_INFLATE),
                    boundGraph, approach, entity -> {
                        if (seen.add(entity.getId())) {
                            hits.add(entity);
                        }
                    });
        }

        if (hits.isEmpty()) {
            return ApproachStatus.CLEAR;
        }
        boolean moving = false;
        double sumX = 0.0;
        double sumY = 0.0;
        double sumZ = 0.0;
        for (Entity entity : hits) {
            Vec3 pos = entity.position();
            sumX += pos.x;
            sumY += pos.y;
            sumZ += pos.z;
            Vec3 movement = entityMovement(entity);
            if (movement.lengthSqr() >= APPROACH_MOTION_LEN_SQR
                    || pos.distanceToSqr(entity.xOld, entity.yOld, entity.zOld) >= 1.0E-4) {
                moving = true;
            }
        }
        int count = hits.size();
        return new ApproachStatus(true, moving, new Vec3(sumX / count, sumY / count, sumZ / count));
    }

    /** @deprecated use {@link #getApproachStatus} — kept for call sites that only need moving approach. */
    public static boolean hasApproachingCarriage(Level level, BlockPos origin, Direction facing, double radius) {
        ApproachStatus status = getApproachStatus(level, origin, facing, null, radius);
        return status.occupied() && status.moving();
    }

    public static boolean hasApproachingCarriage(Level level, BlockPos origin, Direction facing,
            List<BlockPos> islandDestinations, double radius) {
        ApproachStatus status = getApproachStatus(level, origin, facing, islandDestinations, radius);
        // Presence on the approach circuit is enough to arm — motion only matters for station dwell.
        return status.occupied() && status.moving();
    }

    /** True when any Create carriage is on the border approach circuit (moving or not). */
    public static boolean hasApproachOccupancy(Level level, BlockPos origin, Direction facing,
            List<BlockPos> islandDestinations, double radius) {
        return getApproachStatus(level, origin, facing, islandDestinations, radius).occupied();
    }

    private static AABB buildApproachVolume(Vec3 start, Vec3 forward, List<BlockPos> islandDestinations,
            double radius) {
        AABB volume = new AABB(start, start).inflate(Math.max(radius, APPROACH_CORRIDOR_INFLATE));
        if (islandDestinations != null && !islandDestinations.isEmpty()) {
            // Prefer border→island segments only — do not cast a 96-block facing cone that
            // keeps distant trains (or the wrong branch) inside the query box forever.
            for (BlockPos island : islandDestinations) {
                Vec3 end = Vec3.atCenterOf(island);
                volume = volume.minmax(new AABB(end, end).inflate(APPROACH_CORRIDOR_INFLATE));
            }
            return volume;
        }
        // No islands paired: fall back to facing lookahead.
        if (forward.lengthSqr() > 1.0E-6) {
            Vec3 ahead = start.add(forward.scale(APPROACH_LOOKAHEAD_BLOCKS));
            Vec3 behind = start.add(forward.scale(-APPROACH_LOOKAHEAD_BLOCKS * 0.25));
            volume = volume.minmax(new AABB(ahead, ahead).inflate(APPROACH_CORRIDOR_INFLATE));
            volume = volume.minmax(new AABB(behind, behind).inflate(APPROACH_CORRIDOR_INFLATE));
        }
        return volume;
    }

    /**
     * Corridor test that prefers island destinations over shunt facing, so a backwards-facing
     * border shunt still trips when a train is between it and the island.
     * Stock past the island (already departed) is excluded — island occupancy covers the crossing.
     */
    private static boolean isInApproachCorridor(Vec3 position, Vec3 start, Vec3 forward,
            List<BlockPos> islandDestinations) {
        if (islandDestinations != null && !islandDestinations.isEmpty()) {
            for (BlockPos island : islandDestinations) {
                if (isOnApproachSegment(position, start, Vec3.atCenterOf(island), APPROACH_CORRIDOR_INFLATE)) {
                    return true;
                }
            }
            // Also accept stock right on top of the border itself.
            return position.distanceToSqr(start) <= square(APPROACH_CORRIDOR_INFLATE);
        }
        if (forward.lengthSqr() < 1.0E-6) {
            return position.distanceToSqr(start) <= square(APPROACH_CORRIDOR_INFLATE);
        }
        Vec3 fromStart = position.subtract(start);
        double along = fromStart.dot(forward);
        if (along < -APPROACH_CORRIDOR_INFLATE || along > APPROACH_LOOKAHEAD_BLOCKS + APPROACH_CORRIDOR_INFLATE) {
            return false;
        }
        Vec3 nearest = start.add(forward.scale(Math.max(0.0, Math.min(APPROACH_LOOKAHEAD_BLOCKS, along))));
        return position.distanceToSqr(nearest) <= square(APPROACH_CORRIDOR_INFLATE);
    }

    /**
     * True when {@code position} lies on the border→island segment (inclusive), but not past the
     * island. Projection {@code t > 1} means the train has already cleared the crossing.
     */
    private static boolean isOnApproachSegment(Vec3 position, Vec3 start, Vec3 end, double inflate) {
        Vec3 segment = end.subtract(start);
        double lengthSqr = segment.lengthSqr();
        if (lengthSqr < 1.0E-6) {
            return position.distanceToSqr(start) <= square(inflate);
        }
        double t = position.subtract(start).dot(segment) / lengthSqr;
        if (t > 1.0) {
            return false; // past island — departed
        }
        double clampedT = Math.max(0.0, t);
        return position.distanceToSqr(start.add(segment.scale(clampedT))) <= square(inflate);
    }

    private static Vec3 entityMovement(Entity entity) {
        Vec3 movement = entity.getDeltaMovement();
        if (movement.lengthSqr() < APPROACH_MOTION_LEN_SQR) {
            movement = entity.position().subtract(entity.xOld, entity.yOld, entity.zOld);
        }
        return movement;
    }

    public record ApproachStatus(boolean occupied, boolean moving, Vec3 centroid) {
        public static final ApproachStatus CLEAR = new ApproachStatus(false, false, null);

        public ApproachStatus(boolean occupied, boolean moving) {
            this(occupied, moving, null);
        }
    }

    /**
     * Searches the corridor represented by a relay scan request for Create train carriages.
     */
    public static TrainScanResult scanForTrain(ScanRequest request, int maxDistance, Level level) {
        Class<?> type = resolve(CARRIAGE_ENTITY, carriageEntityClass);
        if (type == null) {
            return TrainScanResult.NONE;
        }
        carriageEntityClass = type;

        List<BlockPos> destinations = request.getEndingPositions();
        Vec3 start = Vec3.atCenterOf(request.getStartingPos());
        boolean found = false;
        boolean movingTowardsDestination = false;
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        java.util.ArrayList<Entity> hits = new java.util.ArrayList<>();
        Object boundGraph = graphForTrackPos(level, request.getStartingPos());
        Direction requestFacing = request.getStartDirection();
        if (destinations != null && !destinations.isEmpty()) {
            for (BlockPos destination : destinations) {
                Vec3 approach = approachAxis(request.getStartingPos(), requestFacing, destination);
                forEachCarriageAlongSegment(level, type, start, Vec3.atCenterOf(destination), 12.0, boundGraph,
                        approach, entity -> {
                            if (seen.add(entity.getId()) && isInRequestCorridor(entity, request, maxDistance)) {
                                hits.add(entity);
                            }
                        });
            }
        } else {
            Direction direction = request.getStartDirection();
            Vec3 end = start.add(direction.getStepX() * maxDistance, direction.getStepY() * maxDistance,
                    direction.getStepZ() * maxDistance);
            Vec3 approach = approachAxis(request.getStartingPos(), direction, null);
            forEachCarriageAlongSegment(level, type, start, end, 12.0, boundGraph, approach, entity -> {
                if (seen.add(entity.getId()) && isInRequestCorridor(entity, request, maxDistance)) {
                    hits.add(entity);
                }
            });
        }
        for (Entity entity : hits) {
            found = true;
            if (isMovingTowardsDestination(entity, request, destinations)) {
                movingTowardsDestination = true;
            }
        }
        return found ? new TrainScanResult(true, movingTowardsDestination) : TrainScanResult.NONE;
    }

    public static boolean isInvalidOrigin(BlockPos origin) {
        return origin == null || (origin.getX() == 0 && origin.getY() == -1 && origin.getZ() == 0);
    }

    private static boolean isTrainCarriage(Entity entity, Class<?> carriageType) {
        if (entity == null) {
            return false;
        }
        if (carriageType != null && carriageType.isInstance(entity)) {
            return true;
        }
        EntityType<?> type = entity.getType();
        Boolean cached = CARRIAGE_TYPE_CACHE.get(type);
        if (cached != null) {
            return cached;
        }
        boolean match = false;
        String className = entity.getClass().getName();
        // Road cars are also CarriageContraptionEntity — filter by TrackGraph, not entity type.
        // Do not match generic OrientedContraption / AbstractContraption (pistons, bearings, etc.).
        if (className.contains("CarriageContraption") || className.contains("CarriageBogey")) {
            match = true;
        } else {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            if (key != null && "create".equals(key.getNamespace())) {
                String path = key.getPath();
                match = path.contains("carriage");
            }
        }
        CARRIAGE_TYPE_CACHE.put(type, match);
        return match;
    }

    /**
     * Query carriages with small boxes along a corridor instead of one giant AABB
     * (border→island spans were scanning half the world and freezing ticks).
     */
    private static boolean anyCarriageAlongSegment(Level level, Class<?> carriageType, Vec3 start, Vec3 end,
            double inflate, Object boundGraph, Vec3 approachAxis, java.util.function.Predicate<Entity> extra) {
        Vec3 delta = end.subtract(start);
        double length = Math.sqrt(delta.lengthSqr());
        Vec3 axis = approachAxis;
        if (axis == null && length >= 1.0E-3) {
            axis = new Vec3(delta.x, 0.0, delta.z);
        }
        if (length < 1.0E-3) {
            return anyCarriageInBox(level, carriageType, new AABB(start, start).inflate(inflate), boundGraph, axis,
                    extra);
        }
        // Step ~12 blocks so a 100-block approach is ~9 tiny queries, not one mega-box.
        int steps = Math.max(1, (int) Math.ceil(length / 12.0));
        Vec3 step = delta.scale(1.0 / steps);
        for (int i = 0; i <= steps; i++) {
            Vec3 sample = start.add(step.scale(i));
            if (anyCarriageInBox(level, carriageType, new AABB(sample, sample).inflate(inflate), boundGraph, axis,
                    extra)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyCarriageInBox(Level level, Class<?> carriageType, AABB box, Object boundGraph,
            Vec3 approachAxis, java.util.function.Predicate<Entity> extra) {
        for (Entity entity : level.getEntities((Entity) null, box,
                candidate -> isRelevantCarriage(candidate, carriageType, boundGraph, approachAxis)
                        && (extra == null || extra.test(candidate)))) {
            return true;
        }
        return false;
    }

    private static void forEachCarriageAlongSegment(Level level, Class<?> carriageType, Vec3 start, Vec3 end,
            double inflate, Object boundGraph, Vec3 approachAxis, java.util.function.Consumer<Entity> consumer) {
        Vec3 delta = end.subtract(start);
        double length = Math.sqrt(delta.lengthSqr());
        int steps = length < 1.0E-3 ? 0 : Math.max(1, (int) Math.ceil(length / 12.0));
        Vec3 step = steps == 0 ? Vec3.ZERO : delta.scale(1.0 / steps);
        final Vec3 axis = approachAxis != null || length < 1.0E-3
                ? approachAxis
                : new Vec3(delta.x, 0.0, delta.z);
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (int i = 0; i <= steps; i++) {
            Vec3 sample = start.add(step.scale(i));
            AABB box = new AABB(sample, sample).inflate(inflate);
            for (Entity entity : level.getEntities((Entity) null, box,
                    candidate -> isRelevantCarriage(candidate, carriageType, boundGraph, axis))) {
                if (seen.add(entity.getId())) {
                    consumer.accept(entity);
                }
            }
        }
    }

    private static AABB buildScanVolume(ScanRequest request, List<BlockPos> destinations, int maxDistance) {
        Vec3 start = Vec3.atCenterOf(request.getStartingPos());
        AABB volume = new AABB(start, start);
        if (destinations.isEmpty()) {
            Direction direction = request.getStartDirection();
            Vec3 end = start.add(
                    direction.getStepX() * maxDistance,
                    direction.getStepY() * maxDistance,
                    direction.getStepZ() * maxDistance);
            volume = volume.minmax(new AABB(end, end));
        } else {
            for (BlockPos destination : destinations) {
                Vec3 end = Vec3.atCenterOf(destination);
                volume = volume.minmax(new AABB(end, end));
            }
        }
        // Create carriage entity positions are near their anchors, not necessarily at the body edge.
        return volume.inflate(10.0);
    }

    private static boolean isInRequestCorridor(Entity entity, ScanRequest request, int maxDistance) {
        Vec3 start = Vec3.atCenterOf(request.getStartingPos());
        Vec3 position = entity.position();
        List<BlockPos> destinations = request.getEndingPositions();

        // When destinations exist, the corridor is the segment(s) to those islands — do not reject
        // trains just because shunt facing disagrees with the track. Past-island stock is ignored.
        if (!destinations.isEmpty()) {
            for (BlockPos destination : destinations) {
                if (isOnApproachSegment(position, start, Vec3.atCenterOf(destination), 12.0)) {
                    return true;
                }
            }
            return false;
        }

        Direction direction = request.getStartDirection();
        Vec3 forward = new Vec3(direction.getStepX(), direction.getStepY(), direction.getStepZ());
        Vec3 fromStart = position.subtract(start);
        if (fromStart.dot(forward) < -10.0 || fromStart.lengthSqr() > square(maxDistance + 10.0)) {
            return false;
        }
            double forwardDistance = fromStart.dot(forward);
            Vec3 nearest = start.add(forward.scale(Math.max(0.0, Math.min(maxDistance, forwardDistance))));
            return position.distanceToSqr(nearest) <= square(10.0);
    }

    private static double distanceToSegmentSqr(Vec3 point, Vec3 start, Vec3 end) {
        Vec3 segment = end.subtract(start);
        double lengthSqr = segment.lengthSqr();
        if (lengthSqr < 1.0E-6) {
            return point.distanceToSqr(start);
        }
        double projection = Math.max(0.0, Math.min(1.0, point.subtract(start).dot(segment) / lengthSqr));
        return point.distanceToSqr(start.add(segment.scale(projection)));
    }

    private static double square(double value) {
        return value * value;
    }

    private static boolean isMovingTowardsDestination(Entity entity, ScanRequest request,
            List<BlockPos> destinations) {
        Vec3 movement = entityMovement(entity);
        if (movement.lengthSqr() < APPROACH_MOTION_LEN_SQR) {
            // Parked trains (station dwell) are not approaching — crossing should clear
            // unless an island shunt still sees occupancy.
            return false;
        }

        if (destinations.isEmpty()) {
            Direction direction = request.getStartDirection();
            Vec3 forward = new Vec3(direction.getStepX(), direction.getStepY(), direction.getStepZ());
            return movement.dot(forward) > APPROACH_MOTION_DOT;
        }

        Vec3 position = entity.position();
        BlockPos nearest = destinations.get(0);
        double nearestDistance = position.distanceToSqr(Vec3.atCenterOf(nearest));
        for (int i = 1; i < destinations.size(); i++) {
            BlockPos candidate = destinations.get(i);
            double distance = position.distanceToSqr(Vec3.atCenterOf(candidate));
            if (distance < nearestDistance) {
                nearest = candidate;
                nearestDistance = distance;
            }
        }

        Vec3 toDestination = Vec3.atCenterOf(nearest).subtract(position);
        return toDestination.lengthSqr() > 1.0E-6
                && movement.dot(toDestination.normalize()) > APPROACH_MOTION_DOT;
    }

    private static boolean isTrackBlock(Level level, BlockPos pos, Class<?> trackType) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        return trackType.isInstance(level.getBlockState(pos).getBlock());
    }

    private static BlockPos findTrackNear(Level level, Vec3 position, Class<?> trackType) {
        BlockPos base = BlockPos.containing(position);
        if (isTrackBlock(level, base, trackType)) {
            return base;
        }
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos candidate = base.offset(dx, dy, dz);
                    if (!isTrackBlock(level, candidate, trackType)) {
                        continue;
                    }
                    double distance = Vec3.atCenterOf(candidate).distanceToSqr(position);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = candidate.immutable();
                    }
                }
            }
        }
        return best;
    }

    private static Vec3 pickTrackAxis(Level level, BlockPos trackPos, Class<?> trackType, Vec3 motion) {
        BlockState state = level.getBlockState(trackPos);
        Block block = state.getBlock();
        if (!trackType.isInstance(block)) {
            return Vec3.ZERO;
        }
        try {
            Object axesObj = block.getClass()
                    .getMethod("getTrackAxes", net.minecraft.world.level.BlockGetter.class, BlockPos.class,
                            BlockState.class)
                    .invoke(block, level, trackPos, state);
            if (!(axesObj instanceof Collection<?> axes) || axes.isEmpty()) {
                return motion.lengthSqr() > 1.0E-6 ? motion.normalize() : Vec3.ZERO;
            }
            Vec3 best = null;
            double bestScore = -Double.MAX_VALUE;
            Vec3 motionNorm = motion.lengthSqr() > 1.0E-6 ? motion.normalize() : null;
            for (Object axisObj : axes) {
                if (!(axisObj instanceof Vec3 axis) || axis.lengthSqr() < 1.0E-6) {
                    continue;
                }
                Vec3 normalized = axis.normalize();
                double score = motionNorm == null ? normalized.lengthSqr()
                        : Math.abs(normalized.dot(motionNorm));
                if (score > bestScore) {
                    bestScore = score;
                    best = normalized;
                }
            }
            return best != null ? best : Vec3.ZERO;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create getTrackAxes failed at {}", trackPos, ex);
            return motion.lengthSqr() > 1.0E-6 ? motion.normalize() : Vec3.ZERO;
        }
    }

    private static Vec3 trackCenter(Level level, BlockPos pos, Class<?> trackType) {
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        double elevation = 0.0;
        if (trackType.isInstance(block)) {
            try {
                Object value = block.getClass()
                        .getMethod("getElevationAtCenter", net.minecraft.world.level.BlockGetter.class,
                                BlockPos.class, BlockState.class)
                        .invoke(block, level, pos, state);
                if (value instanceof Number number) {
                    elevation = number.doubleValue();
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }
        return Vec3.atBottomCenterOf(pos).add(0.0, elevation, 0.0);
    }

    private static Class<?> resolve(String name, Class<?> cached) {
        if (!ModRealisticTrafficControl.CREATE_INSTALLED) {
            return null;
        }
        if (cached != null) {
            return cached;
        }
        try {
            return Class.forName(name, false, CreateCompat.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError ex) {
            ModRealisticTrafficControl.LOGGER.debug("Create compatibility class unavailable: {}", name, ex);
            return null;
        }
    }

    public record TrainScanResult(boolean trainFound, boolean movingTowardsDestination) {
        public static final TrainScanResult NONE = new TrainScanResult(false, false);
    }
}
