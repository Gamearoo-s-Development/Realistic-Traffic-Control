package com.gamearoosdevelopment.realistictrafficcontrol.item;

import java.util.List;

import com.gamearoosdevelopment.realistictrafficcontrol.blocks.RTC400Block;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Places the RTC-400 onto a horizontal face of a Create train signal. Panel faces outward;
 * brackets face the Create signal.
 */
public class RTC400BlockItem extends BlockItem {

    public RTC400BlockItem(Block block, Item.Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos signalPos = context.getClickedPos();
        Direction face = context.getClickedFace();

        if (!face.getAxis().isHorizontal()) {
            return InteractionResult.FAIL;
        }
        if (!CreateRtcSignalAccess.isCreateSignalBlock(level, signalPos)) {
            if (!level.isClientSide && context.getPlayer() != null) {
                context.getPlayer().displayClientMessage(
                        Component.literal("RTC-400: Place onto a Create train signal."), true);
            }
            return InteractionResult.FAIL;
        }

        BlockPos placePos = signalPos.relative(face);
        // Panel outward = face direction; brackets toward signal = opposite.
        Direction panelFacing = face;

        if (!level.getBlockState(placePos).canBeReplaced(new BlockPlaceContext(context))) {
            return InteractionResult.FAIL;
        }
        if (RTC400BlockEntity.hasControllerForSignal(level, signalPos)) {
            if (!level.isClientSide && context.getPlayer() != null) {
                context.getPlayer().displayClientMessage(
                        Component.literal("RTC-400: This Create signal already has a controller."), true);
            }
            return InteractionResult.FAIL;
        }

        BlockState state = getBlock().defaultBlockState().setValue(RTC400Block.FACING, panelFacing);
        // Client-only update: do not neighbor-notify the attached Create signal on place.
        if (!level.setBlock(placePos, state, Block.UPDATE_CLIENTS)) {
            return InteractionResult.FAIL;
        }
        BlockEntity be = level.getBlockEntity(placePos);
        if (be instanceof RTC400BlockEntity controller) {
            controller.setAttachedSignal(signalPos);
        }
        if (context.getPlayer() != null && !context.getPlayer().getAbilities().instabuild) {
            context.getItemInHand().shrink(1);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip,
            TooltipFlag flag) {
        tooltip.add(Component.translatable("item.realistictrafficcontrol.rtc_400.tooltip.1"));
        tooltip.add(Component.translatable("item.realistictrafficcontrol.rtc_400.tooltip.2"));
        tooltip.add(Component.translatable("item.realistictrafficcontrol.rtc_400.tooltip.3"));
        tooltip.add(Component.translatable("item.realistictrafficcontrol.rtc_400.tooltip.4"));
    }
}
