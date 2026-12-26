package com.gamearoosdevelopment.realistictrafficcontrol.interaction;

import org.joml.Vector3i;

import com.gamearoosdevelopment.realistictrafficcontrol.util.Pos;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.protocol.BlockPosition;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/** "RTC_UseBlock": the block's Use interaction (control box mode, relay toggle, pedestrian button). */
public class UseBlockInteraction extends SimpleBlockInteraction {

    public static final BuilderCodec<UseBlockInteraction> CODEC = BuilderCodec
            .builder(UseBlockInteraction.class, UseBlockInteraction::new, SimpleBlockInteraction.CODEC)
            .documentation("Uses a Realistic Traffic Control block")
            .build();

    public UseBlockInteraction() {
    }

    static Pos basePos(ChunkGrid grid, Vector3i target) {
        BlockPosition base = BlockOperations.resolveBaseBlockPosition(grid,
                new BlockPosition(target.x, target.y, target.z));
        return base == null ? new Pos(target.x, target.y, target.z) : new Pos(base.x, base.y, base.z);
    }

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> commandBuffer, InteractionType type,
            InteractionContext context, ItemStack heldItem, ChunkGrid grid, Vector3i target,
            CooldownHandler cooldownHandler) {
        PlayerRef player = commandBuffer.getComponent(context.getEntity(), PlayerRef.getComponentType());
        RtcActions.useBlock(world, player, basePos(grid, target));
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack heldItem,
            World world, ChunkGrid grid, Vector3i target) {
    }
}
