package com.gamearoosdevelopment.realistictrafficcontrol.item;

import java.util.List;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.CreateCompat;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.ShuntBaseBlockEntity;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Create-signal-style placement for RTC shunts: first click a Create track (binds track +
 * approach direction from look angle), then place the shunt nearby.
 */
public class ShuntTrackTargetingItem extends BlockItem {

    private static final String RTC_TAG = "RtcShuntTarget";
    private static final String KEY_TRACK = "TrackPos";
    private static final String KEY_DIR = "ScanDir";

    public ShuntTrackTargetingItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        BlockPos clicked = context.getClickedPos();
        BlockState clickedState = level.getBlockState(clicked);

        if (player != null && player.isShiftKeyDown() && hasTrackTarget(stack)) {
            if (!level.isClientSide) {
                clearTrackTarget(stack);
                player.displayClientMessage(
                        Component.translatable("realistictrafficcontrol.shunt.track_clear")
                                .withStyle(ChatFormatting.GRAY),
                        true);
                level.playSound(null, clicked, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5F, 0.5F);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (ModRealisticTrafficControl.CREATE_INSTALLED && CreateCompat.isCreateTrack(clickedState.getBlock())) {
            if (level.isClientSide) {
                return InteractionResult.SUCCESS;
            }
            Direction scanDir = CreateCompat.resolveTrackScanDirection(level, clicked, clickedState,
                    player != null ? player.getLookAngle() : context.getClickLocation());
            if (scanDir == null) {
                scanDir = context.getHorizontalDirection();
            }
            setTrackTarget(stack, clicked, scanDir);
            if (player != null) {
                player.displayClientMessage(
                        Component.translatable("realistictrafficcontrol.shunt.track_set",
                                        clicked.getX(), clicked.getY(), clicked.getZ(),
                                        scanDir.getSerializedName())
                                .withStyle(ChatFormatting.GREEN),
                        true);
            }
            level.playSound(null, clicked, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 1.0F, 1.0F);
            return InteractionResult.SUCCESS;
        }

        if (ModRealisticTrafficControl.CREATE_INSTALLED && !hasTrackTarget(stack)) {
            if (!level.isClientSide && player != null) {
                player.displayClientMessage(
                        Component.translatable("realistictrafficcontrol.shunt.track_missing")
                                .withStyle(ChatFormatting.RED),
                        true);
            }
            return InteractionResult.FAIL;
        }

        return super.useOn(context);
    }

    @Override
    protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
        ItemStack stack = context.getItemInHand();
        Direction scanDir = getSelectedDirection(stack);
        if (scanDir != null && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, scanDir);
        }
        boolean placed = super.placeBlock(context, state);
        if (placed && !context.getLevel().isClientSide) {
            BlockPos placedPos = context.getClickedPos();
            BlockEntity be = context.getLevel().getBlockEntity(placedPos);
            if (be instanceof ShuntBaseBlockEntity shunt) {
                BlockPos track = getSelectedTrack(stack);
                if (track != null) {
                    shunt.setTrackOrigin(track);
                }
            }
            clearTrackTarget(context.getItemInHand());
            if (context.getPlayer() != null) {
                ItemStack held = context.getPlayer().getItemInHand(context.getHand());
                if (!held.isEmpty()) {
                    clearTrackTarget(held);
                }
                context.getPlayer().displayClientMessage(
                        Component.translatable("realistictrafficcontrol.shunt.track_placed")
                                .withStyle(ChatFormatting.GREEN),
                        true);
            }
        }
        return placed;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip,
            TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        if (ModRealisticTrafficControl.CREATE_INSTALLED) {
            tooltip.add(Component.translatable("realistictrafficcontrol.shunt.track_hint")
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        BlockPos track = getSelectedTrack(stack);
        Direction dir = getSelectedDirection(stack);
        if (track != null && dir != null) {
            tooltip.add(Component.translatable("realistictrafficcontrol.shunt.track_selected",
                            track.getX(), track.getY(), track.getZ(), dir.getSerializedName())
                    .withStyle(ChatFormatting.YELLOW));
        }
    }

    public static boolean hasTrackTarget(ItemStack stack) {
        return getSelectedTrack(stack) != null && getSelectedDirection(stack) != null;
    }

    public static BlockPos getSelectedTrack(ItemStack stack) {
        CompoundTag tag = readRtcTag(stack);
        if (tag == null || !tag.contains(KEY_TRACK)) {
            return null;
        }
        int[] arr = tag.getIntArray(KEY_TRACK);
        if (arr.length < 3) {
            return null;
        }
        return new BlockPos(arr[0], arr[1], arr[2]);
    }

    public static Direction getSelectedDirection(ItemStack stack) {
        CompoundTag tag = readRtcTag(stack);
        if (tag == null || !tag.contains(KEY_DIR)) {
            return null;
        }
        return Direction.byName(tag.getString(KEY_DIR));
    }

    public static void setTrackTarget(ItemStack stack, BlockPos track, Direction scanDir) {
        CompoundTag root = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        CompoundTag tag = root.contains(RTC_TAG) ? root.getCompound(RTC_TAG) : new CompoundTag();
        tag.putIntArray(KEY_TRACK, new int[] { track.getX(), track.getY(), track.getZ() });
        tag.putString(KEY_DIR, scanDir.getSerializedName());
        root.put(RTC_TAG, tag);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
    }

    public static void clearTrackTarget(ItemStack stack) {
        CompoundTag root = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (!root.contains(RTC_TAG)) {
            return;
        }
        root.remove(RTC_TAG);
        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        }
    }

    private static CompoundTag readRtcTag(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag root = data.copyTag();
        return root.contains(RTC_TAG) ? root.getCompound(RTC_TAG) : null;
    }
}
