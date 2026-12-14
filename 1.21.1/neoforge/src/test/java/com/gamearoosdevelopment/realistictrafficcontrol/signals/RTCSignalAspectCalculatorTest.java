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
    void invalidGraphIsRed() {
        assertEquals(RTCSignalAspect.RED, RTCSignalAspectCalculator.calculate(
                CreateAspect.GREEN, CreateAspect.GREEN, CreateAspect.GREEN, false, true, false));
    }

    @Test
    void createYellowNeverBecomesGreen() {
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
                CreateAspect.YELLOW, CreateAspect.GREEN, CreateAspect.GREEN, true, true, false));
        assertEquals(RTCSignalAspect.YELLOW, RTCSignalAspectCalculator.calculate(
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
    void dualHeadMainAuthorizedOnly() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN, true, false, false);
        assertEquals(RTCSignalAspect.GREEN, dual[0]);
        assertEquals(RTCSignalAspect.RED, dual[1]);
        assertFalse(dual[0].isPermissive() && dual[1].isPermissive());
    }

    @Test
    void dualHeadDivergeAuthorizedOnly() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.YELLOW, RTCSignalAspect.FLASHING_YELLOW, false, true, false);
        assertEquals(RTCSignalAspect.RED, dual[0]);
        assertEquals(RTCSignalAspect.FLASHING_YELLOW, dual[1]);
    }

    @Test
    void dualHeadNeitherAuthorizedBothRed() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN, false, false, false);
        assertEquals(RTCSignalAspect.RED, dual[0]);
        assertEquals(RTCSignalAspect.RED, dual[1]);
    }

    @Test
    void dualHeadConflictBothRed() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN, true, false, true);
        assertEquals(RTCSignalAspect.RED, dual[0]);
        assertEquals(RTCSignalAspect.RED, dual[1]);
    }

    @Test
    void dualHeadNeverTwoPermissive() {
        RTCSignalAspect[] dual = RTCSignalAspectCalculator.dualHeadAspects(
                RTCSignalAspect.GREEN, RTCSignalAspect.GREEN, true, true, false);
        assertEquals(RTCSignalAspect.RED, dual[0]);
        assertEquals(RTCSignalAspect.RED, dual[1]);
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
