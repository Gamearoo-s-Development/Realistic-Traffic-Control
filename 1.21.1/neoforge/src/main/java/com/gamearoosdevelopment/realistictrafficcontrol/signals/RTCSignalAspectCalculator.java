package com.gamearoosdevelopment.realistictrafficcontrol.signals;

/**
 * Pure four-aspect calculation (Clear / Approach Medium / Approach / Stop).
 * Inputs are already filtered to the same direction of travel.
 * <p>
 * Create often paints {@code YELLOW} for switch / one-way / CROSS_SIGNAL caution while the
 * protected block is still clear — that is refined with lookahead the same way as GREEN
 * (Clear → flashing yellow → yellow), not frozen as solid yellow.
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
        return calculate(current, next, second, graphValid, endOfTrackConfirmed, unresolvedJunction, false);
    }

    /**
     * Nixie-style mimic of a Create signal lamp: GREEN/YELLOW/RED as shown (no lookahead cascade).
     */
    public static RTCSignalAspect mimicCreate(CreateAspect current) {
        if (current == CreateAspect.GREEN) {
            return RTCSignalAspect.GREEN;
        }
        if (current == CreateAspect.YELLOW) {
            return RTCSignalAspect.YELLOW;
        }
        return RTCSignalAspect.RED;
    }

    /**
     * Approach to a Create fork: Create paints yellow for “switch ahead” — show green so the
     * single track stays clear until the dual/switch mast.
     */
    public static RTCSignalAspect mimicCreateApproach(CreateAspect current, boolean createForcedRed) {
        if (createForcedRed || current == CreateAspect.RED || current == CreateAspect.INVALID
                || current == CreateAspect.UNKNOWN) {
            return RTCSignalAspect.RED;
        }
        // GREEN or YELLOW (switch caution) → green on the approach.
        return RTCSignalAspect.GREEN;
    }

    /**
     * Dual mast at a Create fork. Create red/forced → both stop. Otherwise each head follows
     * whether that route’s first signal is restricted — never force G/G from Create white when
     * an inner is already red.
     */
    public static RTCSignalAspect[] dualFromCreateForkLamp(CreateAspect lamp, boolean createForcedRed,
            boolean mainRestricted, boolean divergeRestricted) {
        if (createForcedRed || lamp == CreateAspect.RED || lamp == CreateAspect.INVALID
                || lamp == CreateAspect.UNKNOWN) {
            return new RTCSignalAspect[] { RTCSignalAspect.RED, RTCSignalAspect.RED };
        }
        // GREEN (white) or YELLOW: per-route from inners.
        return new RTCSignalAspect[] {
                mainRestricted ? RTCSignalAspect.RED : RTCSignalAspect.GREEN,
                divergeRestricted ? RTCSignalAspect.RED : RTCSignalAspect.GREEN
        };
    }

    /**
     * Create often paints RED/INVALID at bi-di merges (tracks joining) even when the path is clear.
     * When not redstone-forced, treat that like a clear Create aspect for mimic/copy.
     */
    public static CreateAspect refineCreateCurrent(CreateAspect current, boolean createForcedRed,
            boolean atCreateFork) {
        if (createForcedRed) {
            return CreateAspect.RED;
        }
        if (atCreateFork && (current == CreateAspect.RED || current == CreateAspect.INVALID
                || current == CreateAspect.UNKNOWN)) {
            return CreateAspect.GREEN;
        }
        return current == null ? CreateAspect.UNKNOWN : current;
    }

    /**
     * @param switchStyle when true (signal at a switch), pass through the ahead aspect:
     *                    next red → red, next yellow → flashing yellow (match the inner).
     *                    Elsewhere keeps Approach (red ahead → yellow behind).
     */
    public static RTCSignalAspect calculate(CreateAspect current, CreateAspect next, CreateAspect second,
            boolean graphValid, boolean endOfTrackConfirmed, boolean unresolvedJunction, boolean switchStyle) {
        if (!graphValid || unresolvedJunction || current == CreateAspect.INVALID
                || current == CreateAspect.UNKNOWN || current == CreateAspect.RED) {
            return RTCSignalAspect.RED;
        }

        if (switchStyle) {
            // At switches: mimic only the immediate inner Create aspect (one deep).
            // Do not cascade past a green inner — that wrongly painted main yellow while diverge was FY.
            if (next == null) {
                return endOfTrackConfirmed ? RTCSignalAspect.GREEN : RTCSignalAspect.YELLOW;
            }
            if (isStop(next)) {
                return RTCSignalAspect.RED;
            }
            if (next == CreateAspect.YELLOW) {
                return RTCSignalAspect.FLASHING_YELLOW;
            }
            if (next == CreateAspect.GREEN) {
                return RTCSignalAspect.GREEN;
            }
            return RTCSignalAspect.YELLOW;
        }

        // GREEN or Create YELLOW (switch / 1-way caution) — Clear / Approach Medium / Approach chain.
        if (current == CreateAspect.GREEN || current == CreateAspect.YELLOW) {
            if (isStop(next)) {
                return RTCSignalAspect.YELLOW; // Approach — one behind a red
            }
            if (next == CreateAspect.YELLOW || isStop(second)) {
                return RTCSignalAspect.FLASHING_YELLOW; // Approach Medium
            }
            if (next == null) {
                // Empty/unreliable lookahead must not claim clear unless track end confirmed.
                return endOfTrackConfirmed ? RTCSignalAspect.GREEN : RTCSignalAspect.YELLOW;
            }
            // next is GREEN (or otherwise clear) — Create yellow was switch/chain caution only.
            return RTCSignalAspect.GREEN; // Clear
        }

        return RTCSignalAspect.RED;
    }

    /**
     * Per-route cascade from the inner Create signals ahead.
     * At switches ({@code switchStyle}): pass through red / flashing yellow from the inner.
     * Elsewhere: next red → yellow behind; next yellow → flashing yellow; next green → green.
     */
    public static RTCSignalAspect cascadeFromInners(CreateAspect current, CreateAspect next,
            CreateAspect second, boolean graphValid, boolean endOfTrackConfirmed, boolean unresolved) {
        return cascadeFromInners(current, next, second, graphValid, endOfTrackConfirmed, unresolved, false);
    }

    public static RTCSignalAspect cascadeFromInners(CreateAspect current, CreateAspect next,
            CreateAspect second, boolean graphValid, boolean endOfTrackConfirmed, boolean unresolved,
            boolean switchStyle) {
        return calculate(current, next, second, graphValid, endOfTrackConfirmed, unresolved, switchStyle);
    }

    /**
     * Dual-head path indicators: each head runs the cascade for its own route’s inners.
     * Both clear → green over green; diverge next yellow → green over flashing yellow; etc.
     */
    public static RTCSignalAspect[] pathClearDualHeads(RTCSignalAspect mainCalculated,
            RTCSignalAspect divergeCalculated) {
        RTCSignalAspect main = mainCalculated == null ? RTCSignalAspect.RED : mainCalculated;
        RTCSignalAspect diverge = divergeCalculated == null ? RTCSignalAspect.RED : divergeCalculated;
        return new RTCSignalAspect[] { main, diverge };
    }

    /**
     * Dual heads with optional conflict hold. Authorization flags are ignored — each head still
     * shows its path; only {@code anyOtherConflict} forces stop on both.
     */
    public static RTCSignalAspect[] dualHeadAspects(RTCSignalAspect mainCalculated,
            RTCSignalAspect divergeCalculated, boolean mainAuthorized, boolean divergeAuthorized,
            boolean anyOtherConflict) {
        if (anyOtherConflict) {
            return new RTCSignalAspect[] { RTCSignalAspect.RED, RTCSignalAspect.RED };
        }
        return pathClearDualHeads(mainCalculated, divergeCalculated);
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
