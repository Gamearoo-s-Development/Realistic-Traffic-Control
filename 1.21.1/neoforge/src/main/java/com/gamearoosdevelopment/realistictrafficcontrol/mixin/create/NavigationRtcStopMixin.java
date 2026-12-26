package com.gamearoosdevelopment.realistictrafficcontrol.mixin.create;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gamearoosdevelopment.realistictrafficcontrol.compat.create.CreateRtcSignalAccess;

import net.minecraft.world.level.Level;

/**
 * Create signals without an RTC-400 keep normal train stopping. An RTC-400 can turn
 * that stop off with AI STOP. Signal type and model stay unchanged.
 */
@Mixin(targets = "com.simibubi.create.content.trains.entity.Navigation", remap = false)
public abstract class NavigationRtcStopMixin {

    @Unique
    private Level rtc$level;

    @Inject(method = "tick", at = @At("HEAD"))
    private void rtc$releaseBeforeBrake(Level level, CallbackInfo ci) {
        rtc$level = level;
        CreateRtcSignalAccess.releasePassableTrainStop(level, this);
    }

    @Inject(method = "lambda$tick$0", at = @At("RETURN"), cancellable = true)
    private void rtc$continuePastUnsignaled(CallbackInfoReturnable<Boolean> cir) {
        if (rtc$level == null) {
            return;
        }
        if (CreateRtcSignalAccess.releasePassableTrainStop(rtc$level, this)) {
            cir.setReturnValue(false);
        }
    }
}
