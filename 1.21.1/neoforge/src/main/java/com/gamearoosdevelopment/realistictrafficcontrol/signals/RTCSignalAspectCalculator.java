package com.gamearoosdevelopment.realistictrafficcontrol.signals;

/**
 * Pure four-aspect calculation. Inputs are already filtered to the same direction of travel.
 * Create native YELLOW is treated as caution and never upgraded to GREEN.
 */
public final class RTCSignalAspectCalculator {

    public enum CreateAspect {
        RED,
        YELLOW,
        GREEN,
        INVALID,
        UNKNOWN
    }

    private RTCSignalAspectCalculator() {
    }

    /**
     * @param current   Create aspect for this controller's signal (same travel direction)
     * @param next      first same-direction signal ahead, or null if none / end of reliable data
     * @param second    second same-direction signal ahead, or null
     * @param graphValid false when railway graph / signal attachment is unavailable
     * @param endOfTrackConfirmed true when traversal reached a confirmed track end with no further signal
     * @param unresolvedJunction true when a junction cannot authorize a route for this head
     */
    public static RTCSignalAspect calculate(CreateAspect current, CreateAspect next, CreateAspect second,
            boolean graphValid, boolean endOfTrackConfirmed, boolean unresolvedJunction) {
        if (!graphValid || unresolvedJunction || current == CreateAspect.INVALID
                || current == CreateAspect.UNKNOWN || current == CreateAspect.RED) {
            return RTCSignalAspect.RED;
        }

        // Create YELLOW (typically chain / CROSS_SIGNAL caution) must never become GREEN.
        if (current == CreateAspect.YELLOW) {
            if (isStop(next) || isStop(second)) {
                // Still caution; second-ahead stop with yellow current → solid yellow is enough;
                // if next itself is yellow-like clear of stop, keep yellow.
                return RTCSignalAspect.YELLOW;
            }
            return RTCSignalAspect.YELLOW;
        }

        // Current Create GREEN — refine with same-direction lookahead.
        if (isStop(next)) {
            return RTCSignalAspect.YELLOW;
        }
        if (next == CreateAspect.YELLOW || isStop(second)) {
            return RTCSignalAspect.FLASHING_YELLOW;
        }
        if (next == null) {
            // Unsuccessful / empty lookahead must NOT claim clear green unless track end confirmed.
            return endOfTrackConfirmed ? RTCSignalAspect.GREEN : RTCSignalAspect.YELLOW;
        }
        return RTCSignalAspect.GREEN;
    }

    /**
     * Dual-head junction policy: only the authorized route may show a permissive aspect.
     * Geometry assigns which head is MAIN vs DIVERGING; authorization comes from Create.
     */
    public static RTCSignalAspect[] dualHeadAspects(RTCSignalAspect mainCalculated,
            RTCSignalAspect divergeCalculated, boolean mainAuthorized, boolean divergeAuthorized,
            boolean anyOtherConflict) {
        RTCSignalAspect head1 = RTCSignalAspect.RED;
        RTCSignalAspect head2 = RTCSignalAspect.RED;
        if (anyOtherConflict || (!mainAuthorized && !divergeAuthorized)) {
            return new RTCSignalAspect[] { RTCSignalAspect.RED, RTCSignalAspect.RED };
        }
        if (mainAuthorized && divergeAuthorized) {
            // Never illuminate two permissive heads; fail safe.
            return new RTCSignalAspect[] { RTCSignalAspect.RED, RTCSignalAspect.RED };
        }
        if (mainAuthorized) {
            head1 = mainCalculated.isPermissive() || mainCalculated == RTCSignalAspect.RED
                    ? mainCalculated : RTCSignalAspect.RED;
            if (head1.isPermissive() && divergeAuthorized) {
                head1 = RTCSignalAspect.RED;
            }
        }
        if (divergeAuthorized) {
            head2 = divergeCalculated.isPermissive() || divergeCalculated == RTCSignalAspect.RED
                    ? divergeCalculated : RTCSignalAspect.RED;
        }
        if (head1.isPermissive() && head2.isPermissive()) {
            return new RTCSignalAspect[] { RTCSignalAspect.RED, RTCSignalAspect.RED };
        }
        return new RTCSignalAspect[] { head1, head2 };
    }

    /** Synchronized flashing-yellow phase from world game time (10 on / 10 off). */
    public static boolean flashingYellowLit(long gameTime) {
        long phase = Math.floorMod(gameTime, 20L);
        return phase < 10L;
    }

    private static boolean isStop(CreateAspect aspect) {
        return aspect == CreateAspect.RED || aspect == CreateAspect.INVALID;
    }
}
