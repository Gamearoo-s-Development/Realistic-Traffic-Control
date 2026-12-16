package com.gamearoosdevelopment.realistictrafficcontrol.signals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.gamearoosdevelopment.realistictrafficcontrol.signals.RTCSignalAspectCalculator.CreateAspect;

class RTCSignalAspectCalculatorTest {

    @Test
    void currentRedIsStop() {
        assertEquals(RTCSignalAspect.RED, RTCSignalAspectCalculator.calculate(
                CreateAspect.RED, CreateAspect.GREEN, CreateAspect.GREEN, true, true, false));
    }

    @Test
    void biDiMergeUnforcedRedRefinesToClear() {
        CreateAspect refined = RTCSignalAspectCalculator.refineCreateCurrent(
                CreateAspect.RED, false, true);
        assertEquals(CreateAspect.GREEN, refined);
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.mimicCreate(refined));
        assertEquals(CreateAspect.RED, RTCSignalAspectCalculator.refineCreateCurrent(
                CreateAspect.RED, true, true));
    }

    @Test
    void mimicCreateMapsLampsDirectly() {
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.mimicCreate(CreateAspect.GREEN));
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.mimicCreate(CreateAspect.YELLOW));
        assertEquals(RTCSignalAspect.RED, RTCSignalAspectCalculator.mimicCreate(CreateAspect.RED));
    }

    @Test
    void approachTreatsCreateSwitchYellowAsGreen() {
        assertEquals(RTCSignalAspect.GREEN,
                RTCSignalAspectCalculator.mimicCreateApproach(CreateAspect.YELLOW, false));
        assertEquals(RTCSignalAspect.GREEN,
                RTCSignalAspectCalculator.mimicCreateApproach(CreateAspect.GREEN, false));
        assertEquals(RTCSignalAspect.RED,
                RTCSignalAspectCalculator.mimicCreateApproach(CreateAspect.RED, false));
        assertEquals(RTCSignalAspect.RED,
                RTCSignalAspectCalculator.mimicCreateApproach(CreateAspect.YELLOW, true));
    }

    @Test
    void dualForkLampHonorsInnersEvenWhenCreateWhite() {
        // Create white must not force G/G when inners are already stop.
        RTCSignalAspect[] bothRed = RTCSignalAspectCalculator.dualFromCreateForkLamp(
                CreateAspect.GREEN, false, true, true);
        assertEquals(RTCSignalAspect.RED, bothRed[0]);
        assertEquals(RTCSignalAspect.RED, bothRed[1]);

        RTCSignalAspect[] mainRed = RTCSignalAspectCalculator.dualFromCreateForkLamp(
                CreateAspect.GREEN, false, true, false);
        assertEquals(RTCSignalAspect.RED, mainRed[0]);
        assertEquals(RTCSignalAspect.GREEN, mainRed[1]);

        RTCSignalAspect[] yellowMain = RTCSignalAspectCalculator.dualFromCreateForkLamp(
                CreateAspect.YELLOW, false, true, false);
        assertEquals(RTCSignalAspect.RED, yellowMain[0]);
        assertEquals(RTCSignalAspect.GREEN, yellowMain[1]);

        RTCSignalAspect[] yellowDiv = RTCSignalAspectCalculator.dualFromCreateForkLamp(
                CreateAspect.YELLOW, false, false, true);
        assertEquals(RTCSignalAspect.GREEN, yellowDiv[0]);
        assertEquals(RTCSignalAspect.RED, yellowDiv[1]);

        RTCSignalAspect[] red = RTCSignalAspectCalculator.dualFromCreateForkLamp(
                CreateAspect.RED, false, false, false);
        assertEquals(RTCSignalAspect.RED, red[0]);
        assertEquals(RTCSignalAspect.RED, red[1]);
    }

    @Test
    void invalidGraphIsRed() {
        assertEquals(RTCSignalAspect.RED, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.GREEN, CreateAspect.GREEN, false, true, false));
    }

    @Test
    void createYellowWithClearAheadIsGreen() {
        // Create switch / 1-way often paints yellow while the block is clear — refine to Clear.
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.calculate(
                CreateAspect.YELLOW, CreateAspect.GREEN, CreateAspect.GREEN, true, true, false));
    }

    @Test
    void createYellowWithNextStopIsApproach() {
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.YELLOW, CreateAspect.RED, CreateAspect.GREEN, true, true, false));
    }

    @Test
    void createYellowWithNextYellowIsApproachMedium() {
        assertEquals(RTCSignalAspect.FLASHING_YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.YELLOW, CreateAspect.YELLOW, CreateAspect.RED, true, true, false));
    }

    @Test
    void createYellowWithoutLookaheadStaysCautiousUnlessEndConfirmed() {
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.YELLOW, null, null, true, false, false));
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.calculate(
                CreateAspect.YELLOW, null, null, true, true, false));
    }

    @Test
    void nextStopYieldsYellow() {
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.RED, CreateAspect.GREEN, true, true, false));
    }

    @Test
    void nextYellowYieldsFlashingYellow() {
        assertEquals(RTCSignalAspect.FLASHING_YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.YELLOW, CreateAspect.RED, true, true, false));
    }

    @Test
    void secondStopYieldsFlashingYellow() {
        assertEquals(RTCSignalAspect.FLASHING_YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.GREEN, CreateAspect.RED, true, true, false));
    }

    @Test
    void clearAheadIsGreen() {
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.GREEN, CreateAspect.GREEN, true, true, false));
    }

    @Test
    void missingLookaheadWithCreateGreenIsYellowNotGreen() {
        // Empty/unreliable lookahead must not claim clear — only confirmed track end may be green.
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, null, null, true, false, false));
    }

    @Test
    void confirmedEndOfTrackCanBeGreen() {
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, null, null, true, true, false));
    }

    @Test
    void unresolvedJunctionIsRed() {
        assertEquals(RTCSignalAspect.RED, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.GREEN, CreateAspect.GREEN, true, true, true));
    }

    @Test
    void pathClearBothGreen() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.pathClearDualHeads(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN);
        assertEquals(RTCSignalAspect.GREEN, dual[0]);
        assertEquals(RTCSignalAspect.GREEN, dual[1]);
    }

    @Test
    void pathClearGreenOverYellow() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.pathClearDualHeads(
                RTCSignalAspect.GREEN, RTCSignalAspect.YELLOW);
        assertEquals(RTCSignalAspect.GREEN, dual[0]);
        assertEquals(RTCSignalAspect.YELLOW, dual[1]);
    }

    @Test
    void cascadeNextRedIsYellowBehind() {
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.cascadeFromInners(
                CreateAspect.GREEN, CreateAspect.RED, null, true, true, false));
    }

    @Test
    void cascadeNextYellowIsFlashingYellow() {
        assertEquals(RTCSignalAspect.FLASHING_YELLOW, RTCSignalAspectCalculator.cascadeFromInners(
                CreateAspect.GREEN, CreateAspect.YELLOW, CreateAspect.RED, true, true, false));
    }

    @Test
    void switchStylePassesThroughFlashingYellowAndRed() {
        assertEquals(RTCSignalAspect.FLASHING_YELLOW, RTCSignalAspectCalculator.cascadeFromInners(
                CreateAspect.GREEN, CreateAspect.YELLOW, CreateAspect.RED, true, true, false, true));
        assertEquals(RTCSignalAspect.RED, RTCSignalAspectCalculator.cascadeFromInners(
                CreateAspect.GREEN, CreateAspect.RED, null, true, true, false, true));
        // Green inner stays green — do not yellow-paint from a red further beyond.
        assertEquals(RTCSignalAspect.GREEN, RTCSignalAspectCalculator.cascadeFromInners(
                CreateAspect.GREEN, CreateAspect.GREEN, CreateAspect.RED, true, true, false, true));
    }

    @Test
    void dualHeadIgnoresAuthShowsBothPaths() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.YELLOW, true, false, false);
        assertEquals(RTCSignalAspect.GREEN, dual[0]);
        assertEquals(RTCSignalAspect.YELLOW, dual[1]);
    }

    @Test
    void dualHeadConflictBothRed() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN, true, false, true);
        assertEquals(RTCSignalAspect.RED, dual[0]);
        assertEquals(RTCSignalAspect.RED, dual[1]);
    }

    @Test
    void dualHeadAllowsTwoPermissive() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN, true, true, false);
        assertEquals(RTCSignalAspect.GREEN, dual[0]);
        assertEquals(RTCSignalAspect.GREEN, dual[1]);
    }

    @Test
    void flashingYellowTimingTenOnTenOff() {
        assertTrue(RTCSignalAspectCalculator.flashingYellowLit(0));
        assertTrue(RTCSignalAspectCalculator.flashingYellowLit(9));
        assertFalse(RTCSignalAspectCalculator.flashingYellowLit(10));
        assertFalse(RTCSignalAspectCalculator.flashingYellowLit(19));
        assertTrue(RTCSignalAspectCalculator.flashingYellowLit(20));
        assertTrue(RTCSignalAspectCalculator.flashingYellowLit(100));
        assertFalse(RTCSignalAspectCalculator.flashingYellowLit(110));
    }

    @Test
    void opposingSignalConceptIsSameDirectionOnly() {
        // Calculator inputs are pre-filtered to same-direction signals; feeding a "next" stop
        // (as if opposing were incorrectly included) must still produce approach yellow — callers
        // must not pass opposing aspects. This documents the contract.
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.RED, null, true, true, false));
    }
}
