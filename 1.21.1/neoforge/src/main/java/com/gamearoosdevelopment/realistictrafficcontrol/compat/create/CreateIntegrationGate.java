package com.gamearoosdevelopment.realistictrafficcontrol.compat.create;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

/**
 * Cheap Create work always runs. Expensive entity / graph scans share a <b>per-tick budget</b>
 * so many relays/RTC-400s cannot freeze a single tick (load or play).
 * <p>
 * This is not a time delay — callers that fail the budget should reuse last cached results.
 */
public final class CreateIntegrationGate {

    /** Max expensive Create scans (approach/island/RTC evaluate) per server tick. */
    public static final int EXPENSIVE_OPS_PER_TICK = 4;

    private static int budgetTick = -1;
    private static int budgetRemaining;

    private CreateIntegrationGate() {
    }

    /** True for any server level (client never runs Create shunt/RTC scans). */
    public static boolean allowCreateWork(Level level) {
        return level != null && !level.isClientSide && level.getServer() != null;
    }

    /**
     * Consumes one expensive-op slot for this server tick. Returns false when the tick is
     * already saturated — caller must skip the scan and keep prior state.
     */
    public static boolean tryConsumeExpensiveOp(Level level) {
        if (!allowCreateWork(level)) {
            return false;
        }
        MinecraftServer server = level.getServer();
        int tick = server.getTickCount();
        if (tick != budgetTick) {
            budgetTick = tick;
            budgetRemaining = EXPENSIVE_OPS_PER_TICK;
        }
        if (budgetRemaining <= 0) {
            return false;
        }
        budgetRemaining--;
        return true;
    }
}
