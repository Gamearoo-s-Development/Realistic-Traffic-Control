package com.gamearoosdevelopment.realistictrafficcontrol.system;

import org.joml.Vector3i;

import com.gamearoosdevelopment.realistictrafficcontrol.util.Pos;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Ticks every placed block carrying component {@code T}. Runs serially because it touches other blocks. */
public abstract class BlockEntityTicker<T extends Component<ChunkStore>> extends EntityTickingSystem<ChunkStore> {

    private final ComponentType<ChunkStore, T> type;
    private final Query<ChunkStore> query;

    protected BlockEntityTicker(ComponentType<ChunkStore, T> type) {
        this.type = type;
        this.query = Query.and(type, BlockModule.BlockStateInfo.getComponentType());
    }

    @Override
    public Query<ChunkStore> getQuery() {
        return query;
    }

    @Override
    public boolean isParallel(int archetypeChunkSize, int taskCount) {
        return false;
    }

    @Override
    public void tick(float dt, int index, ArchetypeChunk<ChunkStore> chunk, Store<ChunkStore> store,
            CommandBuffer<ChunkStore> commandBuffer) {
        T component = chunk.getComponent(index, type);
        BlockModule.BlockStateInfo info = chunk.getComponent(index, BlockModule.BlockStateInfo.getComponentType());
        if (component == null || info == null) {
            return;
        }
        Vector3i pos = new Vector3i();
        if (!info.fillWorldPos(store, pos)) {
            return;
        }
        tick(dt, component, info, store.getExternalData().getWorld(), new Pos(pos.x, pos.y, pos.z));
    }

    protected abstract void tick(float dt, T component, BlockModule.BlockStateInfo info, World world, Pos pos);
}
