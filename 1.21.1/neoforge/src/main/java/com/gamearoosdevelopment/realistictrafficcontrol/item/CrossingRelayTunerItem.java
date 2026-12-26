package com.gamearoosdevelopment.realistictrafficcontrol.item;

import com.gamearoosdevelopment.realistictrafficcontrol.blocks.BlockBaseTrafficLight;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.BlockPedestrianButton;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.RTCProperties;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.TrafficSensorBlock;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.ShuntBorderBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.ShuntIslandBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.crossing.ICrossingGateBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.crossing.ICrossingLampBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.crossing.IWigWagBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.BellBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.PedestrianButtonBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RelayBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.TrafficLightBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.TrafficLightControlBoxBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.util.CustomAngleCalculator;
import com.gamearoosdevelopment.realistictrafficcontrol.util.TrafficLightFacingResolver;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.VerticalWigWagBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.DigitalSignBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.DigitalSignControllerBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.MessageBoardBlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTC400LinkHelper;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalPairingManager;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.WarnSignalBlockEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Port of 1.12.2 {@code ItemCrossingRelayTuner}. Pairs bells (and stores gate/lamp/wigwag/shunt pairings
 * on the relay) for crossing-relay and traffic-light control-box orchestration.
 */
public class CrossingRelayTunerItem extends Item {

    public CrossingRelayTunerItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }

        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }

        BlockPos pos = context.getClickedPos();
        BlockEntity selected = level.getBlockEntity(pos);
        ItemStack stack = context.getItemInHand();

        if (RTC400LinkHelper.tryCompletePendingLink(level, player, pos)) {
            return InteractionResult.SUCCESS;
        }

        if (!performPairCheck(player, stack, selected, level)) {
            return InteractionResult.SUCCESS;
        }

        int[] relayPosArray = getPairingPos(stack);
        if (relayPosArray == null) {
            return InteractionResult.SUCCESS;
        }
        BlockPos pairedPos = new BlockPos(relayPosArray[0], relayPosArray[1], relayPosArray[2]);
        BlockEntity paired = level.getBlockEntity(pairedPos);

        if (selected != null) {
            checkUseOnBlockEntity(level, selected, paired, player, stack);
        } else {
            checkUseOnBlock(level, pos, paired, player, stack);
        }

        return InteractionResult.SUCCESS;
    }

    private void checkUseOnBlock(Level level, BlockPos pos, BlockEntity paired, Player player, ItemStack stack) {
        if (paired instanceof RTC400BlockEntity controller
                && CreateRtcSignalAccess.isCreateSignalBlock(level, pos)) {
            tryPairRtc400RouteSignal(level, player, stack, pos, controller);
            return;
        }
        if (paired instanceof TrafficLightControlBoxBlockEntity controlBox) {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof TrafficSensorBlock) {
                player.displayClientMessage(Component.literal(controlBox.addOrRemoveSensor(pos)
                        ? "Paired sensor to Traffic Light Control Box"
                        : "Unpaired sensor from Traffic Light Control Box"), false);
            }
        }
    }

    private boolean performPairCheck(Player player, ItemStack stack, BlockEntity te, Level level) {
        int[] pairingPos = getPairingPos(stack);

        if (pairingPos == null) {
            if (!(te instanceof RelayBlockEntity || te instanceof TrafficLightControlBoxBlockEntity
                    || te instanceof DigitalSignControllerBlockEntity
                    || te instanceof MessageBoardBlockEntity
                    || te instanceof RTC400BlockEntity
                    || te instanceof WarnSignalBlockEntity)) {
                return false;
            }

            BlockPos relayPos;
            String typeOfPairing;
            if (te instanceof RelayBlockEntity relay) {
                RelayBlockEntity master = relay.getMaster(level);
                if (master == null) {
                    return false;
                }
                relayPos = master.getBlockPos();
                typeOfPairing = "Relay Box";
            } else if (te instanceof TrafficLightControlBoxBlockEntity) {
                relayPos = te.getBlockPos();
                typeOfPairing = "Traffic Light Control Box";
            } else if (te instanceof DigitalSignControllerBlockEntity) {
                relayPos = te.getBlockPos();
                typeOfPairing = "Digital Sign Controller";
            } else if (te instanceof RTC400BlockEntity) {
                relayPos = te.getBlockPos();
                typeOfPairing = "RTC-400";
            } else if (te instanceof WarnSignalBlockEntity) {
                relayPos = te.getBlockPos();
                typeOfPairing = "Warn Signal";
            } else {
                relayPos = te.getBlockPos();
                typeOfPairing = "Message Board";
            }

            setPairingPos(stack, relayPos);
            if ("RTC-400".equals(typeOfPairing)) {
                player.displayClientMessage(Component.literal(
                        "RTC-400 pairing (up to 4 heads) — click a traffic-light frame (heads) or Create signal / RTC-400 (route source)"),
                        false);
                return false;
            } else if ("Warn Signal".equals(typeOfPairing)) {
                player.displayClientMessage(Component.literal(
                        "Warn Signal pairing — click an RTC-400 (what to watch) or a traffic-light frame (heads)"),
                        false);
                return false;
            } else {
                player.displayClientMessage(Component.literal("Started pairing with " + typeOfPairing + " at "
                        + relayPos.getX() + ", " + relayPos.getY() + ", " + relayPos.getZ()), false);
            }
        } else {
            BlockPos firstPos = new BlockPos(pairingPos[0], pairingPos[1], pairingPos[2]);
            BlockEntity first = level.getBlockEntity(firstPos);
            if (first instanceof RTC400BlockEntity && te instanceof RTC400BlockEntity
                    && firstPos.equals(te.getBlockPos())) {
                clearPairingPos(stack);
                player.displayClientMessage(Component.literal("Stopped pairing with RTC-400 at "
                        + firstPos.getX() + ", " + firstPos.getY() + ", " + firstPos.getZ()), false);
                return false;
            }
            if (first instanceof WarnSignalBlockEntity && te instanceof WarnSignalBlockEntity
                    && firstPos.equals(te.getBlockPos())) {
                clearPairingPos(stack);
                player.displayClientMessage(Component.literal("Stopped pairing with Warn Signal at "
                        + firstPos.getX() + ", " + firstPos.getY() + ", " + firstPos.getZ()), false);
                return false;
            }
            if (first instanceof DigitalSignControllerBlockEntity master
                    && te instanceof DigitalSignControllerBlockEntity follower
                    && !firstPos.equals(follower.getBlockPos())) {
                boolean wasLinked = master.getSyncedControllers().contains(follower.getBlockPos());
                boolean linked = master.linkSyncedController(follower.getBlockPos());
                player.displayClientMessage(Component.literal(linked
                        ? "Synced Digital Sign Controller timing with master at "
                                + firstPos.getX() + ", " + firstPos.getY() + ", " + firstPos.getZ()
                        : wasLinked ? "Unsynced Digital Sign Controllers"
                                : "Could not sync controllers; invalid link"), false);
                return false;
            }
            if (first instanceof MessageBoardBlockEntity master
                    && te instanceof MessageBoardBlockEntity follower) {
                if (!firstPos.equals(follower.getBlockPos())) {
                    boolean wasLinked = master.getLinkedBoards().contains(follower.getBlockPos());
                    boolean ok = wasLinked
                            ? master.unlinkBoard(follower.getBlockPos())
                            : master.linkBoard(follower.getBlockPos());
                    player.displayClientMessage(Component.literal(ok
                            ? (wasLinked ? "Unpaired Message Board" : "Paired Message Board")
                            : (wasLinked ? "Could not unpair Message Board" : "Could not pair Message Board")), false);
                    return false;
                }
                clearPairingPos(stack);
                player.displayClientMessage(Component.literal("Stopped pairing with Message Board at "
                        + pairingPos[0] + ", " + pairingPos[1] + ", " + pairingPos[2]), false);
                return false;
            }
            if (te instanceof RelayBlockEntity || te instanceof TrafficLightControlBoxBlockEntity
                    || te instanceof DigitalSignControllerBlockEntity) {
                BlockPos relayPos;
                String typeOfPairing;
                if (te instanceof RelayBlockEntity relayTE) {
                    RelayBlockEntity master = relayTE.getMaster(level);
                    if (master == null) {
                        return false;
                    }
                    relayPos = master.getBlockPos();
                    typeOfPairing = "Relay Box";
                } else if (te instanceof TrafficLightControlBoxBlockEntity) {
                    relayPos = te.getBlockPos();
                    typeOfPairing = "Traffic Light Control Box";
                } else {
                    relayPos = te.getBlockPos();
                    typeOfPairing = "Digital Sign Controller";
                }

                clearPairingPos(stack);
                player.displayClientMessage(Component.literal("Stopped pairing with " + typeOfPairing + " at "
                        + pairingPos[0] + ", " + pairingPos[1] + ", " + pairingPos[2]), false);

                if (pairingPos[0] == relayPos.getX() && pairingPos[1] == relayPos.getY()
                        && pairingPos[2] == relayPos.getZ()) {
                    return false;
                }

                if (te instanceof RelayBlockEntity relayTE) {
                    RelayBlockEntity master = relayTE.getMaster(level);
                    if (master != null) {
                        setPairingPos(stack, master.getBlockPos());
                    }
                } else {
                    setPairingPos(stack, relayPos);
                }

                pairingPos = getPairingPos(stack);
                if (pairingPos != null) {
                    player.displayClientMessage(Component.literal("Started pairing with " + typeOfPairing + " at "
                            + pairingPos[0] + ", " + pairingPos[1] + ", " + pairingPos[2]), false);
                }
            } else if (te != null) {
                BlockPos pos = new BlockPos(pairingPos[0], pairingPos[1], pairingPos[2]);
                BlockEntity teAtPairingPos = level.getBlockEntity(pos);
                if (!(teAtPairingPos instanceof RelayBlockEntity
                        || teAtPairingPos instanceof TrafficLightControlBoxBlockEntity
                        || teAtPairingPos instanceof DigitalSignControllerBlockEntity
                        || teAtPairingPos instanceof MessageBoardBlockEntity
                        || teAtPairingPos instanceof RTC400BlockEntity
                        || teAtPairingPos instanceof WarnSignalBlockEntity)) {
                    clearPairingPos(stack);
                    player.displayClientMessage(Component.literal("Could not find pair at "
                            + pairingPos[0] + ", " + pairingPos[1] + ", " + pairingPos[2] + ". Unpaired."), false);
                    return false;
                }
            }
        }

        return true;
    }

    private void checkUseOnBlockEntity(Level level, BlockEntity te, BlockEntity pairedTE, Player player,
            ItemStack stack) {
        if (pairedTE instanceof RelayBlockEntity relay) {
            RelayBlockEntity master = relay.getMaster(level);
            if (master == null) {
                return;
            }
            relay = master;

            if (te instanceof ICrossingGateBlockEntity) {
                player.displayClientMessage(Component.literal(relay.addOrRemoveCrossingGateGate(te.getBlockPos())
                        ? "Paired Crossing Gate to Relay Box"
                        : "Unpaired Crossing Gate from Relay Box"), false);
            }

            if (te instanceof IWigWagBlockEntity && isVerticalWigWag(te)) {
                player.displayClientMessage(Component.literal(relay.addOrRemoveVerticalWigWag(te.getBlockPos())
                        ? "Paired Vertical Wig Wag to Relay Box"
                        : "Unpaired Vertical Wig Wag from Relay Box"), false);
            } else if (te instanceof IWigWagBlockEntity) {
                player.displayClientMessage(Component.literal(relay.addOrRemoveWigWag(te.getBlockPos())
                        ? "Paired Wig Wag to Relay Box"
                        : "Unpaired Wig Wag from Relay Box"), false);
            }

            if (te instanceof BellBlockEntity) {
                player.displayClientMessage(Component.literal(relay.addOrRemoveBell(te.getBlockPos())
                        ? "Paired Bell to Relay Box"
                        : "Unpaired Bell from Relay Box"), false);
            }

            if (te instanceof ICrossingLampBlockEntity) {
                player.displayClientMessage(Component.literal(relay.addOrRemoveCrossingGateLamp(te.getBlockPos())
                        ? "Paired Crossing Lamps to Relay Box"
                        : "Unpaired Crossing Lamps from Relay Box"), false);
            }

            if (te instanceof ShuntBorderBlockEntity shuntBorder) {
                BlockState borderBlock = level.getBlockState(te.getBlockPos());
                Direction borderFacing = borderBlock.getValue(BlockStateProperties.HORIZONTAL_FACING);
                // Re-resolve track origin at pair time so Create tracks placed after the shunt still work.
                if (!shuntBorder.setOrigin()) {
                    player.displayClientMessage(Component.literal("WARNING - no track found nearby"), false);
                }
                if (relay.addOrRemoveShuntBorder(shuntBorder.getTrackOrigin(), borderFacing)) {
                    shuntBorder.addPairedRelayBox(relay.getBlockPos());
                    player.displayClientMessage(Component.literal("Paired Border Shunt to Relay Box"), false);
                } else {
                    shuntBorder.removePairedRelayBox(relay.getBlockPos());
                    player.displayClientMessage(Component.literal("Unpaired Border Shunt from Relay Box"), false);
                }
            }

            if (te instanceof ShuntIslandBlockEntity shuntIsland) {
                BlockState islandBlock = level.getBlockState(te.getBlockPos());
                Direction islandFacing = islandBlock.getValue(BlockStateProperties.HORIZONTAL_FACING);
                if (!shuntIsland.setOrigin()) {
                    player.displayClientMessage(Component.literal("WARNING - no track found nearby"), false);
                }
                if (relay.addOrRemoveShuntIsland(shuntIsland.getTrackOrigin(), islandFacing)) {
                    shuntIsland.addPairedRelayBox(relay.getBlockPos());
                    player.displayClientMessage(Component.literal("Paired Island Shunt to Relay Box"), false);
                } else {
                    shuntIsland.removePairedRelayBox(relay.getBlockPos());
                    player.displayClientMessage(Component.literal("Unpaired Island Shunt from Relay Box"), false);
                }
            }
        }

        if (pairedTE instanceof RTC400BlockEntity controller) {
            if (te instanceof TrafficLightBlockEntity) {
                // Handled by tryPairRtc400ToFrame via BlockBaseTrafficLight.useItemOn; keep as fallback.
                tryPairRtc400ToFrame(level, player, stack, te.getBlockPos(), controller);
            } else if (te instanceof RTC400BlockEntity || CreateRtcSignalAccess.isCreateSignalBlockEntity(te)
                    || CreateRtcSignalAccess.isCreateSignalBlock(level, te.getBlockPos())) {
                tryPairRtc400RouteSignal(level, player, stack, te.getBlockPos(), controller);
            }
        }

        if (pairedTE instanceof WarnSignalBlockEntity warn) {
            if (te instanceof TrafficLightBlockEntity) {
                tryPairWarnSignalToFrame(level, player, stack, te.getBlockPos(), warn);
            } else if (te instanceof RTC400BlockEntity) {
                tryPairWarnSignalRtc(level, player, stack, te.getBlockPos(), warn);
            }
        }

        if (pairedTE instanceof TrafficLightControlBoxBlockEntity controlBox) {
            if (te instanceof TrafficLightBlockEntity) {
                BlockState state = level.getBlockState(te.getBlockPos());
                if (state.getBlock() instanceof BlockBaseTrafficLight) {
                    Direction approach = TrafficLightFacingResolver.resolveApproachFacing(
                            (TrafficLightBlockEntity) te);
                    boolean pairedLight;
                    if (TrafficLightControlBoxBlockEntity.isNorthSouthApproach(approach)) {
                        pairedLight = controlBox.addOrRemoveNorthSouthTrafficLight(te.getBlockPos());
                    } else {
                        pairedLight = controlBox.addOrRemoveWestEastTrafficLight(te.getBlockPos());
                    }
                    player.displayClientMessage(Component.literal(pairedLight
                            ? "Paired Traffic Light to Traffic Light Control Box"
                            : "Unpaired Traffic Light from Traffic Light Control Box"), false);
                }
            }

            if (te instanceof PedestrianButtonBlockEntity pedTE) {
                BlockState state = level.getBlockState(te.getBlockPos());
                if (state.getBlock() instanceof BlockPedestrianButton) {
                    int rotation = state.getValue(RTCProperties.ROTATION);
                    boolean operationResult;
                    if (!CustomAngleCalculator.isNorthSouth(rotation)) {
                        operationResult = controlBox.addOrRemoveNorthSouthPedButton(te.getBlockPos());
                    } else {
                        operationResult = controlBox.addOrRemoveWestEastPedButton(te.getBlockPos());
                    }
                    if (operationResult) {
                        pedTE.addPairedBox(controlBox.getBlockPos());
                        player.displayClientMessage(Component.literal("Paired Pedestrian Button to Traffic Light Control Box"), false);
                    } else {
                        pedTE.removePairedBox(controlBox.getBlockPos());
                        player.displayClientMessage(Component.literal("Unpaired Pedestrian Button from Traffic Light Control Box"), false);
                    }
                }
            }
        }

        if (pairedTE instanceof DigitalSignControllerBlockEntity controller
                && te instanceof DigitalSignBlockEntity) {
            player.displayClientMessage(Component.literal(controller.getLinkedSigns().contains(te.getBlockPos())
                    ? (controller.unlinkSign(te.getBlockPos()) ? "Unpaired Digital Sign" : "Could not unpair Digital Sign")
                    : (controller.linkSign(te.getBlockPos()) ? "Paired Digital Sign" : "Could not pair Digital Sign")), false);
        }
        if (pairedTE instanceof MessageBoardBlockEntity master
                && te instanceof MessageBoardBlockEntity follower
                && !master.getBlockPos().equals(follower.getBlockPos())) {
            player.displayClientMessage(Component.literal(master.getLinkedBoards().contains(te.getBlockPos())
                    ? (master.unlinkBoard(te.getBlockPos()) ? "Unpaired Message Board" : "Could not unpair Message Board")
                    : (master.linkBoard(te.getBlockPos()) ? "Paired Message Board" : "Could not pair Message Board")), false);
        }
    }

    /** Distinguish vertical vs horizontal wig-wags. */
    private static boolean isVerticalWigWag(BlockEntity te) {
        return te instanceof VerticalWigWagBlockEntity;
    }

    /**
     * Complete RTC-400 ↔ traffic-light frame pairing from a frame click (called by the traffic-light
     * block so the tuner always receives the click).
     */
    public static boolean tryPairRtc400ToFrame(Level level, Player player, ItemStack stack, BlockPos framePos) {
        if (level == null || level.isClientSide || player == null || framePos == null) {
            return false;
        }
        if (!(level.getBlockEntity(framePos) instanceof TrafficLightBlockEntity)) {
            player.displayClientMessage(Component.literal("Click an RTC traffic-light frame to finish pairing"), false);
            return false;
        }
        RTC400BlockEntity controller = null;
        WarnSignalBlockEntity warn = null;
        if (stack != null) {
            int[] pairing = getPairingPos(stack);
            if (pairing != null) {
                BlockEntity be = level.getBlockEntity(new BlockPos(pairing[0], pairing[1], pairing[2]));
                if (be instanceof RTC400BlockEntity rtc) {
                    controller = rtc;
                } else if (be instanceof WarnSignalBlockEntity warnBe) {
                    warn = warnBe;
                } else {
                    clearPairingPos(stack);
                    player.displayClientMessage(Component.literal(
                            "Pairing cancelled — click the RTC-400 or Warn Signal first"),
                            false);
                    return false;
                }
            }
        }
        if (warn != null) {
            return tryPairWarnSignalToFrame(level, player, stack, framePos, warn);
        }
        if (controller == null) {
            player.displayClientMessage(Component.literal(
                    "Signal pairing: click the RTC-400 or Warn Signal first, then the frame"),
                    false);
            return false;
        }
        return tryPairRtc400ToFrame(level, player, stack, framePos, controller);
    }

    private static boolean tryPairWarnSignalRtc(Level level, Player player, ItemStack stack, BlockPos rtcPos,
            WarnSignalBlockEntity warn) {
        if (rtcPos.equals(warn.getPairedRtcPos())) {
            warn.unlinkRtc400();
            if (stack != null) {
                clearPairingPos(stack);
            }
            player.displayClientMessage(Component.literal("Warn Signal unpaired RTC-400"), false);
            return true;
        }
        boolean ok = warn.linkRtc400(rtcPos);
        if (stack != null) {
            clearPairingPos(stack);
        }
        player.displayClientMessage(Component.literal(
                ok ? "Warn Signal paired RTC-400 @ " + rtcPos.toShortString()
                        : "Warn Signal: click an RTC-400 to watch"),
                false);
        return ok;
    }

    private static boolean tryPairWarnSignalToFrame(Level level, Player player, ItemStack stack, BlockPos framePos,
            WarnSignalBlockEntity warn) {
        for (RTCSignalPairingManager.LinkHead head : RTCSignalPairingManager.LinkHead.values()) {
            if (framePos.equals(warn.getHeadPos(head.zeroIndex()))) {
                warn.unlinkHead(head);
                if (stack != null) {
                    clearPairingPos(stack);
                }
                player.displayClientMessage(Component.literal("Warn Signal unpaired " + head.label()), false);
                return true;
            }
        }
        RTCSignalPairingManager.LinkHead free = null;
        for (RTCSignalPairingManager.LinkHead head : RTCSignalPairingManager.LinkHead.values()) {
            if (warn.getHeadPos(head.zeroIndex()) == null) {
                free = head;
                break;
            }
        }
        if (free == null) {
            if (stack != null) {
                clearPairingPos(stack);
            }
            player.displayClientMessage(Component.literal(
                    "Warn Signal already has all 4 heads paired — click one to unpair it first"), false);
            return false;
        }
        boolean ok = warn.linkHead(free, framePos, player.getUUID());
        if (stack != null) {
            clearPairingPos(stack);
        }
        player.displayClientMessage(Component.literal(
                ok ? "Warn Signal paired " + free.label() + " @ " + framePos.toShortString()
                        : "Warn Signal pairing failed"),
                false);
        return ok;
    }

    /**
     * Pair a Create signal (or another RTC-400) as the aspect source for heads 1–4.
     */
    private static boolean tryPairRtc400RouteSignal(Level level, Player player, ItemStack stack, BlockPos targetPos,
            RTC400BlockEntity controller) {
        if (targetPos.equals(controller.getBlockPos())) {
            player.displayClientMessage(Component.literal("RTC-400: pick a Create signal or RTC-400 down a route"),
                    false);
            return false;
        }
        // Toggle unpair if already linked to any slot.
        for (RTCSignalPairingManager.LinkHead head : RTCSignalPairingManager.LinkHead.values()) {
            BlockPos stored = controller.getRouteSignalPos(head.zeroIndex());
            if (stored != null && RTC400BlockEntity.isSameRouteTarget(level, targetPos, stored)) {
                controller.unlinkRouteSignal(head);
                if (stack != null) {
                    clearPairingPos(stack);
                }
                player.displayClientMessage(Component.literal("RTC-400 unpaired " + head.label() + " route signal"),
                        false);
                return true;
            }
        }
        RTCSignalPairingManager.LinkHead free = null;
        for (RTCSignalPairingManager.LinkHead head : RTCSignalPairingManager.LinkHead.values()) {
            if (controller.getRouteSignalPos(head.zeroIndex()) == null) {
                free = head;
                break;
            }
        }
        if (free == null) {
            if (stack != null) {
                clearPairingPos(stack);
            }
            player.displayClientMessage(Component.literal(
                    "RTC-400 already has all 4 route signals paired — click one to unpair it first"), false);
            return false;
        }
        boolean ok = controller.linkRouteSignal(free, targetPos);
        if (stack != null) {
            clearPairingPos(stack);
        }
        player.displayClientMessage(Component.literal(
                ok ? "RTC-400 paired " + free.label() + " route signal @ " + targetPos.toShortString()
                        : "RTC-400: not a Create signal / RTC-400 (or same as this mast)"),
                false);
        return ok;
    }

    private static boolean tryPairRtc400ToFrame(Level level, Player player, ItemStack stack, BlockPos framePos,
            RTC400BlockEntity controller) {
        // Unpair if this frame is already linked to any slot (1–4).
        for (RTCSignalPairingManager.LinkHead head : RTCSignalPairingManager.LinkHead.values()) {
            if (framePos.equals(controller.getHeadPos(head.zeroIndex()))) {
                controller.unlinkHead(head);
                if (stack != null) {
                    clearPairingPos(stack);
                }
                player.displayClientMessage(Component.literal("RTC-400 unpaired " + head.label()), false);
                return true;
            }
        }
        RTCSignalPairingManager.LinkHead free = null;
        for (RTCSignalPairingManager.LinkHead head : RTCSignalPairingManager.LinkHead.values()) {
            if (controller.getHeadPos(head.zeroIndex()) == null) {
                free = head;
                break;
            }
        }
        if (free == null) {
            if (stack != null) {
                clearPairingPos(stack);
            }
            player.displayClientMessage(Component.literal(
                    "RTC-400 already has all 4 heads paired — click one to unpair it first"), false);
            return false;
        }
        boolean ok = controller.linkHead(free, framePos, player.getUUID());
        if (stack != null) {
            clearPairingPos(stack);
        }
        player.displayClientMessage(Component.literal(
                ok ? "RTC-400 paired " + free.label() + " @ " + framePos.toShortString() : "RTC-400 pairing failed"),
                false);
        return ok;
    }

    private static int[] getPairingPos(ItemStack stack) {
        var tag = stack.get(com.gamearoosdevelopment.realistictrafficcontrol.RTCDataComponents.TUNER_PAIRING_DATA.get());
        if (tag == null || !tag.contains("pairingpos")) {
            return null;
        }
        return tag.getIntArray("pairingpos");
    }

    private static void setPairingPos(ItemStack stack, BlockPos pos) {
        var tag = new net.minecraft.nbt.CompoundTag();
        tag.putIntArray("pairingpos", new int[] { pos.getX(), pos.getY(), pos.getZ() });
        stack.set(com.gamearoosdevelopment.realistictrafficcontrol.RTCDataComponents.TUNER_PAIRING_DATA.get(), tag);
    }

    private static void clearPairingPos(ItemStack stack) {
        stack.remove(com.gamearoosdevelopment.realistictrafficcontrol.RTCDataComponents.TUNER_PAIRING_DATA.get());
    }
}
