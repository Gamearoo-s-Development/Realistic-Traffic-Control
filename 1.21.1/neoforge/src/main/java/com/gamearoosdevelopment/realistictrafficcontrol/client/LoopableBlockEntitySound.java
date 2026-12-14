package com.gamearoosdevelopment.realistictrafficcontrol.client;

import com.gamearoosdevelopment.realistictrafficcontrol.util.ILoopableSoundTileEntity;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Client-side looping positioned sound tied to a block entity's lifetime. Port of the 1.12.2
 * {@code LoopableTileEntitySound} ({@code MovingSound}/{@code ITickableSound} -&gt;
 * {@link AbstractTickableSoundInstance}). Stops itself once the block entity is removed or reports it is
 * done playing. Hard-caps audible range so crossing bells cannot be heard across the map.
 */
public class LoopableBlockEntitySound extends AbstractTickableSoundInstance {

    private final ILoopableSoundTileEntity tileEntity;
    private final float baseVolume;
    private final float maxHearDistance;

    public LoopableBlockEntitySound(SoundEvent sound, ILoopableSoundTileEntity tileEntity, BlockPos pos,
            float volume, float pitch) {
        this(sound, tileEntity, pos, volume, pitch, 20.0F);
    }

    public LoopableBlockEntitySound(SoundEvent sound, ILoopableSoundTileEntity tileEntity, BlockPos pos,
            float volume, float pitch, float maxHearDistance) {
        super(sound, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
        this.tileEntity = tileEntity;
        this.looping = true;
        this.delay = 0;
        this.baseVolume = volume;
        this.volume = volume;
        this.pitch = pitch;
        this.maxHearDistance = Math.max(1.0F, maxHearDistance);
        this.attenuation = SoundInstance.Attenuation.LINEAR;
        this.relative = false;
        this.x = pos.getX() + 0.5D;
        this.y = pos.getY() + 0.5D;
        this.z = pos.getZ() + 0.5D;
    }

    @Override
    public float getVolume() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return 0.0F;
        }
        double distSqr = mc.player.distanceToSqr(this.x, this.y, this.z);
        double maxSqr = (double) this.maxHearDistance * (double) this.maxHearDistance;
        if (distSqr >= maxSqr) {
            return 0.0F;
        }
        float dist = (float) Math.sqrt(distSqr);
        float fade = 1.0F - (dist / this.maxHearDistance);
        return this.baseVolume * fade;
    }

    @Override
    public void tick() {
        if (tileEntity instanceof BlockEntity be && be.isRemoved()) {
            stop();
            return;
        }
        if (tileEntity.isDonePlayingSound()) {
            stop();
            return;
        }
        // Keep the emitter pinned to the block so distance attenuation stays correct.
        if (tileEntity instanceof BlockEntity be) {
            BlockPos pos = be.getBlockPos();
            this.x = pos.getX() + 0.5D;
            this.y = pos.getY() + 0.5D;
            this.z = pos.getZ() + 0.5D;
        }
        // Drop the channel once out of range so it cannot keep a world-wide stream alive.
        this.volume = getVolume();
        if (this.volume <= 0.0F) {
            // Keep instance alive while ringing so walking back into range hears it again;
            // volume 0 is enough to silence at distance.
        }
    }
}
