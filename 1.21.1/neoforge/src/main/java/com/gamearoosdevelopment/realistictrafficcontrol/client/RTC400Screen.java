package com.gamearoosdevelopment.realistictrafficcontrol.client;

import com.gamearoosdevelopment.realistictrafficcontrol.menu.RTC400Menu;
import com.gamearoosdevelopment.realistictrafficcontrol.network.RTC400LinkPayload;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspect;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalControllerMode;
import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalPairingManager;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

public class RTC400Screen extends AbstractContainerScreen<RTC400Menu> {

    private boolean showDiagnostics;
    private Button aiStopButton;

    public RTC400Screen(RTC400Menu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.imageWidth = 256;
        this.imageHeight = 220;
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos + 8;
        int y = topPos + 70;
        addRenderableWidget(Button.builder(Component.literal("Mode"), b -> cycleMode())
                .bounds(x, y, 60, 16).build());
        aiStopButton = addRenderableWidget(Button.builder(Component.literal(aiStopLabel()), b -> toggleAiStop())
                .bounds(leftPos + 128, topPos + 46, 120, 16).build());
        addRenderableWidget(Button.builder(Component.literal("LINK 1"), b -> startLink(1))
                .bounds(x, y + 40, 48, 16).build());
        addRenderableWidget(Button.builder(Component.literal("UNLINK 1"), b -> action("unlink1"))
                .bounds(x + 52, y + 40, 56, 16).build());
        addRenderableWidget(Button.builder(Component.literal("LINK 2"), b -> startLink(2))
                .bounds(x, y + 90, 48, 16).build());
        addRenderableWidget(Button.builder(Component.literal("UNLINK 2"), b -> action("unlink2"))
                .bounds(x + 52, y + 90, 56, 16).build());
        addRenderableWidget(Button.builder(Component.literal("SWAP HEADS"), b -> action("swapHeads"))
                .bounds(x, y + 120, 80, 16).build());
        addRenderableWidget(Button.builder(Component.literal("SWAP ROUTES"), b -> action("swapRoutes"))
                .bounds(x + 84, y + 120, 80, 16).build());
        addRenderableWidget(Button.builder(Component.literal("DIAGNOSTICS"), b -> showDiagnostics = !showDiagnostics)
                .bounds(x, y + 140, 80, 16).build());
        addRenderableWidget(Button.builder(Component.literal("DEBUG LOG"), b -> toggleDebug())
                .bounds(x + 84, y + 140, 70, 16).build());
        addRenderableWidget(Button.builder(Component.literal("DONE"), b -> onClose())
                .bounds(leftPos + imageWidth - 60, topPos + imageHeight - 24, 52, 16).build());
    }

    private String aiStopLabel() {
        RTC400BlockEntity c = menu.getController();
        boolean stop = c == null || c.isAiStop();
        return stop ? "AI STOP: ON" : "AI STOP: OFF";
    }

    private void toggleAiStop() {
        RTC400BlockEntity c = menu.getController();
        if (c == null) {
            return;
        }
        c.setAiStop(!c.isAiStop());
        c.performClientToServerSync();
        if (aiStopButton != null) {
            aiStopButton.setMessage(Component.literal(aiStopLabel()));
        }
    }

    private void toggleDebug() {
        RTC400BlockEntity c = menu.getController();
        if (c == null) {
            return;
        }
        c.setDebugLogging(!c.isDebugLogging());
        c.performClientToServerSync();
    }

    private void cycleMode() {
        RTC400BlockEntity c = menu.getController();
        if (c == null) {
            return;
        }
        RTCSignalControllerMode[] values = RTCSignalControllerMode.values();
        int next = (c.getMode().ordinal() + 1) % values.length;
        c.setMode(values[next]);
        c.performClientToServerSync();
    }

    private void startLink(int head) {
        RTC400BlockEntity c = menu.getController();
        if (c == null || minecraft == null || minecraft.player == null) {
            return;
        }
        RTCSignalPairingManager.LinkHead which = RTCSignalPairingManager.LinkHead.fromIndex(head);
        // Local pending for immediate click acceptance + dedicated C2S packet (reliable).
        RTCSignalPairingManager.beginLink(minecraft.player.getStringUUID(), c.getBlockPos(), which);
        PacketDistributor.sendToServer(RTC400LinkPayload.begin(c.getBlockPos(), head));
        minecraft.player.displayClientMessage(
                Component.literal("RTC-400: Right-click an RTC traffic-light frame for Head " + head + "."), true);
        onClose();
    }

    private void action(String name) {
        RTC400BlockEntity c = menu.getController();
        if (c != null) {
            c.queueGuiActionFromClient(name);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xFF2A2A2A);
        graphics.fill(leftPos + 2, topPos + 2, leftPos + imageWidth - 2, topPos + imageHeight - 2, 0xFF3A3A3A);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, "RTC-400 SIGNAL CONTROLLER", 8, 6, 0xE0E0E0, false);
        RTC400BlockEntity c = menu.getController();
        if (c == null) {
            return;
        }
        BlockPos signal = c.getAttachedSignalPos();
        String connected = signal != null ? "CONNECTED" : "DISCONNECTED";
        graphics.drawString(font, "CREATE SIGNAL  [" + connected + "]", 8, 20, 0xA0C0A0, false);
        graphics.drawString(font, "STATUS  [" + c.getStatus().name() + "]", 8, 32, statusColor(c), false);
        if (aiStopButton != null) {
            aiStopButton.setMessage(Component.literal(aiStopLabel()));
        }
        graphics.drawString(font, "Mode: " + c.getMode().name(), 72, 72, 0xFFFFFF, false);

        drawHeadPanel(graphics, 8, 88, "HEAD 1 - MAIN", c.getHead1Pos(), c.getHead1Aspect());
        drawHeadPanel(graphics, 8, 138, "HEAD 2 - DIVERGING", c.getHead2Pos(), c.getHead2Aspect());

        graphics.drawString(font, "Current: " + aspectName(c.getCreateCurrent())
                + "  Next: " + aspectName(c.getCreateNext())
                + "  Second: " + aspectName(c.getCreateSecond()), 8, 198, 0xC0C0C0, false);
        graphics.drawString(font, "Route: " + c.getSelectedRoute(), 8, 208, 0xC0C0C0, false);

        if (showDiagnostics) {
            int dx = 128;
            graphics.fill(dx - 4, 18, imageWidth - 2, imageHeight - 28, 0xF0101010);
            graphics.drawString(font, "DIAGNOSTICS" + (c.isDebugLogging() ? " [LOG ON]" : ""), dx, 20, 0xFFCC66, false);
            int ly = 30;
            ly = diag(graphics, dx, ly, "Controller", formatPos(c.getBlockPos()));
            ly = diag(graphics, dx, ly, "Facing", c.getPanelFacing().getSerializedName());
            ly = diag(graphics, dx, ly, "Create signal", formatPos(signal));
            ly = diag(graphics, dx, ly, "AI stop", c.isAiStop() ? "ON" : "OFF");
            ly = diag(graphics, dx, ly, "Create detected", String.valueOf(c.isCreateSignalDetected()));
            ly = diag(graphics, dx, ly, "Create state", aspectName(c.getCreateCurrent()));
            ly = diag(graphics, dx, ly, "Graph found", String.valueOf(c.isRailwayGraphFound()));
            ly = diag(graphics, dx, ly, "Diag msg", trim(nullToDash(c.getDiagnosticMessage()), 30));
            ly = diag(graphics, dx, ly, "Boundary UUID", trim(c.getBoundaryUuid(), 22));
            ly = diag(graphics, dx, ly, "Boundary side", c.getBoundarySide());
            ly = diag(graphics, dx, ly, "Protected travel", trim(c.getProtectedTravel(), 28));
            ly = diag(graphics, dx, ly, "Incoming node", trim(c.getIncomingNode(), 28));
            ly = diag(graphics, dx, ly, "Outgoing node", trim(c.getOutgoingNode(), 28));
            ly = diag(graphics, dx, ly, "Approach train", trim(c.getApproachingTrain(), 24));
            ly = diag(graphics, dx, ly, "Train move", c.getTrainMoving());
            ly = diag(graphics, dx, ly, "Selected route", c.getSelectedRoute());
            ly = diag(graphics, dx, ly, "TRAVEL DIRECTION", trim(c.getTravelDirection(), 30));
            ly = diag(graphics, dx, ly, "PRIMARY CHECK", trim(c.getPrimaryConsistency(), 30));
            ly = diag(graphics, dx, ly, "SIGNALS FOUND", String.valueOf(c.getSignalsFound()));
            ly = diag(graphics, dx, ly, "NEXT SIGNAL", trim(c.getNextSignalReport(), 30));
            ly = diag(graphics, dx, ly, "SECOND SIGNAL", trim(c.getSecondSignalReport(), 30));
            ly = diag(graphics, dx, ly, "NEXT SIGNAL POWERED", String.valueOf(c.isNextSignalPowered()));
            ly = diag(graphics, dx, ly, "SECOND SIGNAL POWERED", String.valueOf(c.isSecondSignalPowered()));
            ly = diag(graphics, dx, ly, "TRAVERSAL END REASON", trim(c.getTraversalEndReason(), 28));
            ly = diag(graphics, dx, ly, "REJECTION REASON", trim(c.getRejectionReason(), 30));
            ly = diag(graphics, dx, ly, "H1 aspect", c.getHead1Aspect().name());
            ly = diag(graphics, dx, ly, "Red reason", trim(nullToDash(c.getRedReason()), 28));
            if (ly < imageHeight - 46) {
                ly = diag(graphics, dx, ly, "Last error", trim(nullToDash(c.getLastError()), 28));
            }
        }
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "—";
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private void drawHeadPanel(GuiGraphics graphics, int x, int y, String title, BlockPos pos,
            RTCSignalAspect aspect) {
        graphics.fill(x, y, x + 120, y + 36, 0xFF252525);
        graphics.drawString(font, title, x + 4, y + 4, 0xDDDDDD, false);
        graphics.drawString(font, "Signal: " + formatPos(pos), x + 4, y + 14, 0xAAAAAA, false);
        graphics.drawString(font, "Aspect: " + aspect.name(), x + 4, y + 24, aspectColor(aspect), false);
    }

    private int diag(GuiGraphics graphics, int x, int y, String k, String v) {
        graphics.drawString(font, k + ": " + v, x, y, 0xCCCCCC, false);
        return y + 10;
    }

    private static String formatPos(BlockPos pos) {
        return pos == null ? "—" : "X:" + pos.getX() + " Y:" + pos.getY() + " Z:" + pos.getZ();
    }

    private static String aspectName(Object aspect) {
        return aspect == null ? "—" : aspect.toString();
    }

    private static String nullToDash(String s) {
        return s == null || s.isEmpty() ? "—" : s;
    }

    private static int aspectColor(RTCSignalAspect aspect) {
        return switch (aspect) {
            case RED -> 0xFF5555;
            case YELLOW, FLASHING_YELLOW -> 0xFFDD55;
            case GREEN -> 0x55FF55;
        };
    }

    private static int statusColor(RTC400BlockEntity c) {
        return switch (c.getStatus()) {
            case OPERATIONAL -> 0x55FF55;
            case WAITING -> 0xFFDD55;
            case ERROR -> 0xFF5555;
        };
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }
}
