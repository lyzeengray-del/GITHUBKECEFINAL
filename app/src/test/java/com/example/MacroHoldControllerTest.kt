package com.example

import com.example.model.MacroTapMode
import com.example.model.MacroTapTiming
import com.example.overlay.MacroTriggerHoldController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroHoldControllerTest {

    @Test
    fun repeatTap_startsOnActionDown_stopsCleanlyOnActionUp_andCanReTriggerRepeatedly() {
        var currentMode = MacroTapMode.REPEAT_TAP
        val controller = MacroTriggerHoldController { currentMode }

        // First press-and-hold
        val start1 = controller.onActionDown(pointerId = 0)
        assertTrue(controller.isHolding)
        assertTrue(controller.isShrunk)
        assertEquals(16L, start1.initialDelayMs)
        assertEquals(0, start1.pointerId)
        assertFalse(start1.replacedStaleHold)

        // Release
        val up1 = controller.onActionUp(isBurstRunning = false) as MacroTriggerHoldController.UpOutcome.ReleaseHold
        assertFalse(controller.isHolding)
        assertFalse(controller.isShrunk)
        assertEquals(MacroTriggerHoldController.INVALID_POINTER_ID, controller.activePointerId)
        assertTrue(up1.wasShrunk)

        // Second press-and-hold without restarting the app
        val start2 = controller.onActionDown(pointerId = 1)
        assertTrue(controller.isHolding)
        assertTrue(controller.isShrunk)
        assertEquals(1, start2.pointerId)
        assertTrue(start2.generation > up1.generation)
        assertFalse(start2.replacedStaleHold)

        // Pointer up on non-trigger finger must NOT stop macro
        val ignoredOtherFinger = controller.onPointerUp(liftedPointerId = 0, isBurstRunning = false)
        assertTrue(ignoredOtherFinger is MacroTriggerHoldController.UpOutcome.Ignored)
        assertTrue(controller.isHolding)

        // Pointer up on trigger finger DOES stop macro
        val up2 = controller.onPointerUp(liftedPointerId = 1, isBurstRunning = false)
        assertTrue(up2 is MacroTriggerHoldController.UpOutcome.ReleaseHold)
        assertFalse(controller.isHolding)
        assertEquals(MacroTriggerHoldController.INVALID_POINTER_ID, controller.activePointerId)
    }

    @Test
    fun actionCancel_withoutMonitorAbortsHoldCleanly_withMonitorHandsOffOnlyWhenRepeatRunning() {
        val controller = MacroTriggerHoldController { MacroTapMode.REPEAT_TAP }

        // Touch stays on triggerView (no monitor needed): cancel aborts cleanly
        controller.onActionDown(pointerId = 2)
        val aborted = controller.onActionCancel(
            monitorReady = false,
            isRepeatRunning = true,
            isFiniteBurstRunning = false
        )
        assertTrue(aborted is MacroTriggerHoldController.CancelOutcome.AbortHold)
        assertFalse(controller.isHolding)
        assertFalse(controller.isShrunk)

        // With monitor ready & repeat actively running: hands off to monitor cleanly
        val start2 = controller.onActionDown(pointerId = 3)
        val handOff = controller.onActionCancel(
            monitorReady = true,
            isRepeatRunning = true,
            isFiniteBurstRunning = false
        )
        assertTrue(handOff is MacroTriggerHoldController.CancelOutcome.HandOffToMonitor)
        assertTrue(controller.heldUnderMonitorCancel)
        val (ended, wasShrunk) = controller.onRepeatLoopEnded(start2.generation)
        assertTrue(ended)
        assertTrue(wasShrunk)
        assertFalse(controller.isHolding)
    }

    @Test
    fun tapDoubleTapAndReleaseTapModes_behaveCorrectly() {
        var mode = MacroTapMode.RELEASE_TAP
        val controller = MacroTriggerHoldController { mode }

        // Release tap does NOT shrink on down; dispatches release burst on up
        val relStart = controller.onActionDown(pointerId = 0)
        assertFalse(relStart.shouldShrinkImmediately)
        val relUp = controller.onActionUp(isBurstRunning = false) as MacroTriggerHoldController.UpOutcome.ReleaseHold
        assertTrue(relUp.shouldDispatchReleaseBurst)

        // Tap / Double tap keeps finite burst running when finger lifts early
        mode = MacroTapMode.DOUBLE_TAP
        controller.onActionDown(pointerId = 0)
        val dtUp = controller.onActionUp(isBurstRunning = true) as MacroTriggerHoldController.UpOutcome.ReleaseHold
        assertTrue(dtUp.keepFiniteBurstRunning)
        assertFalse(dtUp.shouldDispatchReleaseBurst)
    }

    @Test
    fun buildThreeTapPoints_producesThreeDistinctPointsClearOfShrunkCornerAndClampsInterval() {
        val screenW = 1080
        val screenH = 2400

        // Normal center produces 3 distinct coordinates within screen bounds
        val centerPoints = MacroTapTiming.buildThreeTapPoints(
            centerXPx = 540f,
            centerYPx = 1200f,
            spreadPx = 36f,
            screenW = screenW,
            screenH = screenH
        )
        assertEquals(3, centerPoints.size)
        assertEquals(3, centerPoints.distinct().size)

        // Point near shrunk trigger corner (0, 2399) must stay at least 2px clear of 1x1 corner
        val cornerPoints = MacroTapTiming.buildThreeTapPoints(
            centerXPx = 1f,
            centerYPx = 2399f,
            spreadPx = 36f,
            screenW = screenW,
            screenH = screenH
        )
        assertEquals(3, cornerPoints.size)
        for (pt in cornerPoints) {
            assertTrue("x=${pt.xPx} must stay >= 2px away from corner", pt.xPx >= 2f && pt.xPx <= screenW - 2f)
            assertTrue("y=${pt.yPx} must stay <= H-2 away from corner", pt.yPx >= 2f && pt.yPx <= screenH - 2f)
        }

        // Clamped interval range 50..100ms
        assertEquals(50, MacroTapTiming.clampIntervalMs(1))
        assertEquals(50, MacroTapTiming.clampIntervalMs(50))
        assertEquals(85, MacroTapTiming.clampIntervalMs(85))
        assertEquals(100, MacroTapTiming.clampIntervalMs(235))
    }
}
