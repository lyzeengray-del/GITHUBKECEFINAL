package com.example.overlay

import com.example.model.MacroTapMode

/**
 * Deterministic state machine for Macro trigger press-and-hold, mode dispatch,
 * pointer tracking, and clean reset so repeated holds always start and stop cleanly.
 */
class MacroTriggerHoldController(
    private val modeProvider: () -> MacroTapMode
) {
    companion object {
        const val INVALID_POINTER_ID = -1
    }

    sealed interface DownOutcome {
        data class StartHold(
            val pointerId: Int,
            val generation: Long,
            val mode: MacroTapMode,
            val shouldShrinkImmediately: Boolean,
            val initialDelayMs: Long,
            val replacedStaleHold: Boolean
        ) : DownOutcome
    }

    sealed interface UpOutcome {
        data object Ignored : UpOutcome
        data class ReleaseHold(
            val pointerId: Int,
            val generation: Long,
            val mode: MacroTapMode,
            val wasShrunk: Boolean,
            val shouldDispatchReleaseBurst: Boolean,
            val keepFiniteBurstRunning: Boolean
        ) : UpOutcome
    }

    sealed interface CancelOutcome {
        data object Ignored : CancelOutcome
        data class HandOffToMonitor(
            val pointerId: Int,
            val generation: Long
        ) : CancelOutcome
        data class KeepFiniteBurst(
            val pointerId: Int,
            val generation: Long
        ) : CancelOutcome
        data class AbortHold(
            val pointerId: Int,
            val generation: Long,
            val wasShrunk: Boolean
        ) : CancelOutcome
    }

    var activePointerId: Int = INVALID_POINTER_ID
        private set

    var generation: Long = 0L
        private set

    var isHolding: Boolean = false
        private set

    var isShrunk: Boolean = false
        private set

    var heldUnderMonitorCancel: Boolean = false
        private set

    fun onActionDown(pointerId: Int): DownOutcome.StartHold {
        val replacedStale = isHolding || activePointerId != INVALID_POINTER_ID || heldUnderMonitorCancel
        val mode = modeProvider()
        generation++
        activePointerId = pointerId
        isHolding = true
        heldUnderMonitorCancel = false
        val shrinkNow = mode != MacroTapMode.RELEASE_TAP
        isShrunk = shrinkNow
        val initialDelay = if (shrinkNow) 16L else 0L
        return DownOutcome.StartHold(
            pointerId = pointerId,
            generation = generation,
            mode = mode,
            shouldShrinkImmediately = shrinkNow,
            initialDelayMs = initialDelay,
            replacedStaleHold = replacedStale
        )
    }

    fun onPointerUp(liftedPointerId: Int, isBurstRunning: Boolean): UpOutcome {
        if (!isHolding && activePointerId == INVALID_POINTER_ID) {
            return UpOutcome.Ignored
        }
        if (activePointerId != INVALID_POINTER_ID && liftedPointerId != activePointerId) {
            return UpOutcome.Ignored
        }
        return releaseCurrent(isBurstRunning)
    }

    fun onActionUp(isBurstRunning: Boolean): UpOutcome {
        if (!isHolding && activePointerId == INVALID_POINTER_ID) {
            return UpOutcome.Ignored
        }
        return releaseCurrent(isBurstRunning)
    }

    private fun releaseCurrent(isBurstRunning: Boolean): UpOutcome.ReleaseHold {
        val mode = modeProvider()
        val pid = activePointerId
        val wasShrunkNow = isShrunk
        val dispatchReleaseBurst = mode == MacroTapMode.RELEASE_TAP && pid != INVALID_POINTER_ID
        val keepFinite = isBurstRunning && (mode == MacroTapMode.TAP || mode == MacroTapMode.DOUBLE_TAP)
        val effectiveShrunk = wasShrunkNow || dispatchReleaseBurst
        generation++
        val relGen = generation
        activePointerId = INVALID_POINTER_ID
        isHolding = false
        isShrunk = false
        heldUnderMonitorCancel = false
        return UpOutcome.ReleaseHold(
            pointerId = pid,
            generation = relGen,
            mode = mode,
            wasShrunk = effectiveShrunk,
            shouldDispatchReleaseBurst = dispatchReleaseBurst,
            keepFiniteBurstRunning = keepFinite
        )
    }

    fun onActionCancel(monitorReady: Boolean, isRepeatRunning: Boolean, isFiniteBurstRunning: Boolean): CancelOutcome {
        if (!isHolding && activePointerId == INVALID_POINTER_ID) {
            return CancelOutcome.Ignored
        }
        val mode = modeProvider()
        val pid = activePointerId
        val wasShrunkNow = isShrunk
        if (mode == MacroTapMode.REPEAT_TAP && wasShrunkNow && monitorReady && isRepeatRunning && pid != INVALID_POINTER_ID) {
            activePointerId = INVALID_POINTER_ID
            heldUnderMonitorCancel = true
            return CancelOutcome.HandOffToMonitor(pointerId = pid, generation = generation)
        }
        if ((mode == MacroTapMode.TAP || mode == MacroTapMode.DOUBLE_TAP) && wasShrunkNow && isFiniteBurstRunning) {
            generation++
            val relGen = generation
            activePointerId = INVALID_POINTER_ID
            isHolding = false
            isShrunk = false
            heldUnderMonitorCancel = false
            return CancelOutcome.KeepFiniteBurst(pointerId = pid, generation = relGen)
        }
        generation++
        val relGen = generation
        activePointerId = INVALID_POINTER_ID
        isHolding = false
        isShrunk = false
        heldUnderMonitorCancel = false
        return CancelOutcome.AbortHold(pointerId = pid, generation = relGen, wasShrunk = wasShrunkNow)
    }

    fun onRepeatLoopEnded(loopGeneration: Long): Pair<Boolean, Boolean> {
        if (loopGeneration != generation) return false to false
        val wasShrunkNow = isShrunk
        activePointerId = INVALID_POINTER_ID
        isHolding = false
        isShrunk = false
        heldUnderMonitorCancel = false
        return true to wasShrunkNow
    }

    fun onDetached(): Pair<Boolean, Int> {
        val pid = activePointerId
        val wasActive = isHolding || pid != INVALID_POINTER_ID || heldUnderMonitorCancel || isShrunk
        generation++
        activePointerId = INVALID_POINTER_ID
        isHolding = false
        isShrunk = false
        heldUnderMonitorCancel = false
        return wasActive to pid
    }
}
