package com.gamearoosdevelopment.realistictrafficcontrol.util;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/** World-thread helpers for reading and switching RTC block states. */
public final class BlockAccess {

    public static final String DEFAULT_STATE = "default";

    private BlockAccess() {
    }

    private static BlockSection section(World world, int x, int y, int z) {
        ChunkStore chunks = world.getChunkStore();
        Ref<ChunkStore> ref = chunks.getChunkSectionReferenceAtBlock(x, y, z);
        if (ref == null || !ref.isValid()) {
            return null;
        }
        return chunks.getStore().getComponent(ref, BlockSection.getComponentType());
    }

    public static BlockType blockAt(World world, int x, int y, int z) {
        BlockSection section = section(world, x, y, z);
        if (section == null) {
            return null;
        }
        return BlockType.getAssetMap().getAsset(section.get(x, y, z));
    }

    /** Id of the block's base (stateless) type, e.g. "RTC_Traffic_Light". */
    public static String baseId(BlockType type) {
        BlockType base = type.getBlockForState(DEFAULT_STATE);
        return (base != null ? base : type).getId();
    }

    public static String stateOf(BlockType type) {
        String state = type.getStateForBlock(type);
        return state == null ? DEFAULT_STATE : state;
    }

    public static void setState(World world, Pos pos, String state) {
        BlockType type = blockAt(world, pos.x(), pos.y(), pos.z());
        if (type == null || state.equals(stateOf(type))) {
            return;
        }
        ChunkStore chunks = world.getChunkStore();
        Ref<ChunkStore> ref = chunks.getChunkSectionReferenceAtBlock(pos.x(), pos.y(), pos.z());
        if (ref != null && ref.isValid()) {
            BlockOperations.setBlockInteractionState(chunks, ref, pos.x(), pos.y(), pos.z(), type, state, true);
        }
    }

    /** Placement yaw in degrees (0/90/180/270). */
    public static int yaw(World world, Pos pos) {
        BlockSection section = section(world, pos.x(), pos.y(), pos.z());
        if (section == null) {
            return 0;
        }
        return RotationTuple.get(section.getRotationIndex(pos.x(), pos.y(), pos.z())).yaw().getDegrees();
    }

    public static <T extends Component<ChunkStore>> T component(ComponentType<ChunkStore, T> type, World world,
            Pos pos) {
        return BlockModule.getComponent(type, world, pos.x(), pos.y(), pos.z());
    }

    public static void markDirty(World world, Pos pos) {
        BlockModule.BlockStateInfo info = component(BlockModule.BlockStateInfo.getComponentType(), world, pos);
        if (info != null) {
            info.markNeedsSaving();
        }
    }

    public static void playSound(World world, String soundId, Pos pos) {
        int index = SoundEvent.getAssetMap().getIndexOrDefault(soundId, Integer.MIN_VALUE);
        if (index == Integer.MIN_VALUE) {
            return;
        }
        SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5,
                world.getEntityStore().getStore());
    }

    /** True when any entity or player stands within the box above a block. */
    public static boolean occupied(World world, Pos pos, double height) {
        Store<EntityStore> store = world.getEntityStore().getStore();
        Vector3d min = new Vector3d(pos.x() - 0.25, pos.y(), pos.z() - 0.25);
        Vector3d max = new Vector3d(pos.x() + 1.25, pos.y() + height, pos.z() + 1.25);
        List<Ref<EntityStore>> found = new ArrayList<>();
        EntityModule entities = EntityModule.get();
        SpatialResource<Ref<EntityStore>, EntityStore> players = store.getResource(entities.getPlayerSpatialResourceType());
        players.getSpatialStructure().collectBox(min, max, found);
        if (!found.isEmpty()) {
            return true;
        }
        SpatialResource<Ref<EntityStore>, EntityStore> others = store.getResource(entities.getEntitySpatialResourceType());
        others.getSpatialStructure().collectBox(min, max, found);
        return !found.isEmpty();
    }

    public static double sunlight(World world) {
        WorldTimeResource time = world.getEntityStore().getStore().getResource(WorldTimeResource.getResourceType());
        return time == null ? 1.0 : time.getSunlightFactor();
    }
}
