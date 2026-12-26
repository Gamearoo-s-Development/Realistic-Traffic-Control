package com.gamearoosdevelopment.realistictrafficcontrol.signals;

import net.minecraft.core.BlockPos;

/** Controller that can exclusively own RTC traffic-light heads. */
public interface SignalHeadController {
    boolean ownsHead(BlockPos headPos);
}
