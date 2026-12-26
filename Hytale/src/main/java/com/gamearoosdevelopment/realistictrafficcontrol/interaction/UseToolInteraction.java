package com.gamearoosdevelopment.realistictrafficcontrol.interaction;

import org.joml.Vector3i;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/** "RTC_UseTool": screwdriver, crossing relay tuner, wire cutter and cover hook used on a block. */
public class UseToolInteraction extends SimpleBlockInteraction {

    public static final BuilderCodec<UseToolInteraction> CODEC = BuilderCodec
            .builder(UseToolInteraction.class, UseToolInteraction::new, SimpleBlockInteraction.CODEC)
            .documentation("Uses a Realistic Traffic Control tool on a block")
            .build();

    public UseToolInteraction() {
    }

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> commandBuffer, InteractionType type,
            InteractionContext context, ItemStack heldItem, ChunkGrid grid, Vector3i target,
            CooldownHandler cooldownHandler) {
        PlayerRef player = commandBuffer.getComponent(context.getEntity(), PlayerRef.getComponentType());
        if (player == null || heldItem == null) {
            return;
        }
        RtcActions.useTool(world, player, heldItem.getItemId(), UseBlockInteraction.basePos(grid, target));
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack heldItem,
            World world, ChunkGrid grid, Vector3i target) {
    }
}
