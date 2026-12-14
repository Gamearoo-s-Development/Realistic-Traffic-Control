package com.gamearoosdevelopment.realistictrafficcontrol.signals;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Server-side exclusive ownership of traffic-light heads by RTC-400 controllers.
 */
public final class RTCSignalPairingManager {

    public enum LinkHead {
        HEAD_1,
        HEAD_2
    }

    private static final Map<Long, BlockPos> OWNER_BY_HEAD = new ConcurrentHashMap<>();
    private static final Map<String, PendingLink> PENDING = new ConcurrentHashMap<>();

    private RTCSignalPairingManager() {
    }

    public static long key(ResourceKey<Level> dimension, BlockPos headPos) {
        return (((long) dimension.location().hashCode()) << 32) ^ headPos.asLong();
    }

    public static boolean claim(ResourceKey<Level> dimension, BlockPos headPos, BlockPos controllerPos) {
        long k = key(dimension, headPos);
        BlockPos existing = OWNER_BY_HEAD.putIfAbsent(k, controllerPos.immutable());
        if (existing == null || existing.equals(controllerPos)) {
            OWNER_BY_HEAD.put(k, controllerPos.immutable());
            return true;
        }
        return false;
    }

    /**
     * Claim for {@code controllerPos}, dropping a stale owner whose RTC-400 BE is missing or no
     * longer lists this head.
     */
    public static boolean claimOrStealStale(Level level, BlockPos headPos, BlockPos controllerPos) {
        if (level == null || headPos == null || controllerPos == null) {
            return false;
        }
        ResourceKey<Level> dimension = level.dimension();
        BlockPos existing = ownerOf(dimension, headPos);
        if (existing != null && !existing.equals(controllerPos) && isStaleOwner(level, existing, headPos)) {
            OWNER_BY_HEAD.remove(key(dimension, headPos));
        }
        return claim(dimension, headPos, controllerPos);
    }

    private static boolean isStaleOwner(Level level, BlockPos ownerPos, BlockPos headPos) {
        if (!level.isLoaded(ownerPos)) {
            return true;
        }
        BlockEntity be = level.getBlockEntity(ownerPos);
        if (!(be instanceof RTC400BlockEntity controller)) {
            return true;
        }
        BlockPos h1 = controller.getHead1Pos();
        BlockPos h2 = controller.getHead2Pos();
        return (h1 == null || !h1.equals(headPos)) && (h2 == null || !h2.equals(headPos));
    }

    public static void release(ResourceKey<Level> dimension, BlockPos headPos, BlockPos controllerPos) {
        long k = key(dimension, headPos);
        OWNER_BY_HEAD.computeIfPresent(k, (key, owner) -> owner.equals(controllerPos) ? null : owner);
    }

    public static BlockPos ownerOf(ResourceKey<Level> dimension, BlockPos headPos) {
        return OWNER_BY_HEAD.get(key(dimension, headPos));
    }

    public static boolean isOwnedByOther(Level level, BlockPos headPos, BlockPos controllerPos) {
        if (level == null || headPos == null || controllerPos == null) {
            return false;
        }
        BlockPos owner = ownerOf(level.dimension(), headPos);
        if (owner == null || owner.equals(controllerPos)) {
            return false;
        }
        if (isStaleOwner(level, owner, headPos)) {
            OWNER_BY_HEAD.remove(key(level.dimension(), headPos));
            return false;
        }
        return true;
    }

    /** @deprecated use {@link #isOwnedByOther(Level, BlockPos, BlockPos)} */
    @Deprecated
    public static boolean isOwnedByOther(ResourceKey<Level> dimension, BlockPos headPos, BlockPos controllerPos) {
        BlockPos owner = ownerOf(dimension, headPos);
        return owner != null && !owner.equals(controllerPos);
    }

    public static void beginLink(String playerId, BlockPos controllerPos, LinkHead head) {
        PENDING.put(playerId, new PendingLink(controllerPos.immutable(), head));
    }

    public static PendingLink takePending(String playerId) {
        return PENDING.remove(playerId);
    }

    public static PendingLink peekPending(String playerId) {
        return PENDING.get(playerId);
    }

    public static void cancelLink(String playerId) {
        PENDING.remove(playerId);
    }

    public record PendingLink(BlockPos controllerPos, LinkHead head) {
    }
}
