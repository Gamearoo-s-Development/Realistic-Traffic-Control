package com.gamearoosdevelopment.realistictrafficcontrol.client.render;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.gamearoosdevelopment.realistictrafficcontrol.blocks.RTC400Block;
import com.gamearoosdevelopment.realistictrafficcontrol.tileentity.RTC400BlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;

/**
 * Renders dynamic diagnostic LEDs. Static lens elements were stripped from the block model.
 * Atlas tiles per README; model was shifted so rear sits at z=0 (original LED z -= 1.3).
 */
public class RTC400BlockEntityRenderer implements BlockEntityRenderer<RTC400BlockEntity> {

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
            ModRealisticTrafficControl.MODID, "textures/block/rtc_400.png");
    private static final float SHIFT_Z = 1.3f;

    public RTC400BlockEntityRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(RTC400BlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers,
            int packedLight, int packedOverlay) {
        BlockState state = be.getBlockState();
        Direction facing = state.hasProperty(RTC400Block.FACING)
                ? state.getValue(RTC400Block.FACING) : Direction.SOUTH;

        pose.pushPose();
        // Model faces SOUTH; rotate Y so panel faces `facing`.
        pose.translate(0.5, 0, 0.5);
        float yRot = switch (facing) {
            case NORTH -> 180f;
            case WEST -> 90f;
            case EAST -> -90f;
            default -> 0f;
        };
        pose.mulPose(Axis.YP.rotationDegrees(yRot));
        pose.translate(-0.5, 0, -0.5);

        VertexConsumer buffer = buffers.getBuffer(RenderType.entityCutout(TEXTURE));
        // status_green off10/on11, amber 15/12, red 14/13, head 10/17
        renderLed(pose, buffer, 5.55f, 8.22f, 11.07f - SHIFT_Z, 6.3f, 8.97f, 11.19f - SHIFT_Z,
                be.isStatusGreen() ? 11 : 10, be.isStatusGreen());
        renderLed(pose, buffer, 7.45f, 8.22f, 11.07f - SHIFT_Z, 8.2f, 8.97f, 11.19f - SHIFT_Z,
                be.isStatusAmber() ? 12 : 15, be.isStatusAmber());
        renderLed(pose, buffer, 9.35f, 8.22f, 11.07f - SHIFT_Z, 10.1f, 8.97f, 11.19f - SHIFT_Z,
                be.isStatusRed() ? 13 : 14, be.isStatusRed());
        renderLed(pose, buffer, 6.15f, 7.4f, 10.91f - SHIFT_Z, 7.0f, 7.71f, 11.07f - SHIFT_Z,
                be.isHead1PairedLed() ? 17 : 10, be.isHead1PairedLed());
        renderLed(pose, buffer, 8.65f, 7.4f, 10.91f - SHIFT_Z, 9.5f, 7.71f, 11.07f - SHIFT_Z,
                be.isHead2PairedLed() ? 17 : 10, be.isHead2PairedLed());
        pose.popPose();
    }

    private static void renderLed(PoseStack pose, VertexConsumer buffer,
            float x0, float y0, float z0, float x1, float y1, float z1, int tile, boolean lit) {
        float u0 = (4f * (tile % 4)) / 16f;
        float v0 = (3f * (tile / 4)) / 16f;
        // Preserve ~0.25 x 0.25 UV face size in atlas units (tile is 4x3 in model UV on 16-grid of 256tex)
        // Model UV uses 0-16 space over 256 texture → divide by 16 for 0-1.
        float u1 = u0 + 0.25f / 16f;
        float v1 = v0 + 0.25f / 16f;
        // Convert block-pixel coords (0-16) to block fractions
        float fx0 = x0 / 16f;
        float fy0 = y0 / 16f;
        float fz0 = z0 / 16f;
        float fx1 = x1 / 16f;
        float fy1 = y1 / 16f;
        float fz1 = z1 / 16f;
        int light = lit ? 0xF000F0 : 0x00F000F0;
        Matrix4f mat = pose.last().pose();
        // South face (panel)
        vertex(buffer, mat, fx0, fy0, fz1, u0, v1, light);
        vertex(buffer, mat, fx1, fy0, fz1, u1, v1, light);
        vertex(buffer, mat, fx1, fy1, fz1, u1, v0, light);
        vertex(buffer, mat, fx0, fy1, fz1, u0, v0, light);
    }

    private static void vertex(VertexConsumer buffer, Matrix4f mat, float x, float y, float z,
            float u, float v, int light) {
        buffer.addVertex(mat, x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(0, 0, 1);
    }
}
