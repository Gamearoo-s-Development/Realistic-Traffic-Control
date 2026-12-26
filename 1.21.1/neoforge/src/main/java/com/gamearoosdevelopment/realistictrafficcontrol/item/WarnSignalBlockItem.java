package com.gamearoosdevelopment.realistictrafficcontrol.item;

import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

public class WarnSignalBlockItem extends BlockItem {

    public WarnSignalBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
            TooltipFlag flag) {
        tooltip.add(Component.translatable("item.realistictrafficcontrol.warn_signal.tooltip.1"));
        tooltip.add(Component.translatable("item.realistictrafficcontrol.warn_signal.tooltip.2"));
        tooltip.add(Component.translatable("item.realistictrafficcontrol.warn_signal.tooltip.3"));
        tooltip.add(Component.translatable("item.realistictrafficcontrol.warn_signal.tooltip.4"));
    }
}
