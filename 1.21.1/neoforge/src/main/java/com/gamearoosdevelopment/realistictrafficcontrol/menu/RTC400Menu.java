package com.gamearoosdevelopment.realistictrafficcontrol.menu;

import com.gamearoosdevelopment.realistictrafficcontrol.ModMenus;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

public class RTC400Menu extends AbstractContainerMenu {

    private final RTC400BlockEntity controller;
    private final BlockPos pos;

    public RTC400Menu(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        this(id, inv, buf.readBlockPos());
    }

    public RTC400Menu(int id, Inventory inv, BlockPos pos) {
        super(ModMenus.RTC_400.get(), id);
        this.pos = pos;
        BlockEntity be = inv.player.level().getBlockEntity(pos);
        this.controller = be instanceof RTC400BlockEntity c ? c : null;
    }

    public RTC400Menu(int id, Inventory inv, RTC400BlockEntity controller) {
        super(ModMenus.RTC_400.get(), id);
        this.controller = controller;
        this.pos = controller.getBlockPos();
    }

    public RTC400BlockEntity getController() {
        return controller;
    }

    public BlockPos getPos() {
        return pos;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return controller != null && controller.getLevel() != null
                && controller.getLevel().getBlockEntity(pos) == controller
                && player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }
}
