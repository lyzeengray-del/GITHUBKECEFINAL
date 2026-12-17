package com.example.shizuku

/**
 * Pure-Kotlin coordinator for Android Framework MotionEvent pointer streams.
 *
 * Layer separation:
 * - Linux kernel `ABS_MT_SLOT` exists solely inside `/dev/input/eventX` and is translated by
 *   Android's `InputReader` into `MotionEvent` physical `pointerId`s (typically `0..14`).
 * - This coordinator manages Framework `MotionEvent.PointerProperties.id` (`0..31`) only, never
 *   touching kernel `ABS_MT_SLOT`, and isolates virtual IDs cleanly from physical contacts:
 *   - `0..14` : Physical touchscreen contacts (observed via `InputMonitor`)
 *   - `15`    : Macro (`MACRO_POINTER_ID`)
 *   - `16`    : WASD Virtual Joystick (`WASD_POINTER_ID`)
 *   - `17`    : FPS Look (`MOUSE_AIM_POINTER_ID`)
 *   - `18`    : AimPan Fire+Drag (`AIM_PAN_POINTER_ID`)
 *   - `19..31`: Sentuh / Tap key nodes (`KEY_SLOT_BASE..MAX_VIRTUAL_POINTER_ID`)
 *
 * Non-preemption guarantees:
 * - Physical contacts are extracted from mixed monitor events; virtual IDs are ignored
 *   individually rather than causing the entire mixed event to be discarded.
 * - Solo `ACTION_DOWN` is NEVER emitted while any physical or virtual contact is active.
 * - Full `ACTION_UP` is emitted ONLY when `remainingTotal == 0` (last active pointer lifts).
 * - Releasing a single virtual button emits `ACTION_POINTER_UP` for that pointer index only.
 */
class PointerStreamCoordinator {

    data class PointerSnapshot(
        val id: Int,
        val x: Float,
        val y: Float,
        val pressure: Float = 1.0f,
        val size: Float = 0.08f,
        val touchMajor: Float = 12f,
        val touchMinor: Float = 12f,
        val toolType: Int = TOOL_TYPE_FINGER
    )

    data class PlannedMotionEvent(
        val downTime: Long,
        val eventTime: Long,
        val action: Int,
        val pointers: List<PointerSnapshot>,
        val deviceId: Int,
        val source: Int,
        val displayId: Int,
        val waitForResult: Boolean
    )

    sealed class UpsertPlan {
        data class JoinOrDown(
            val pointer: PointerSnapshot,
            val event: PlannedMotionEvent,
            val isFreshDown: Boolean
        ) : UpsertPlan()

        data class MoveExisting(
            val event: PlannedMotionEvent
        ) : UpsertPlan()
    }

    data class PhysicalEventResult(
        val accepted: Boolean,
        val reason: String,
        val physicalStateSeq: Long
    )

    private data class InjectedSignature(
        val eventTime: Long,
        val downTime: Long,
        val action: Int,
        val deviceId: Int,
        val source: Int,
        val displayId: Int,
        val pointerIds: List<Int>
    )

    private val physicalPointers = LinkedHashMap<Int, PointerSnapshot>()
    // Physical pointer belonging to LVNG's floating macro trigger is consumed by the overlay,
    // not by the game window. It must not be included in injected game pointer streams.
    private val ignoredOverlayPointerIds = LinkedHashSet<Int>()
    private var physicalDownTime: Long = 0L
    private var physicalDeviceId: Int = 0
    private var physicalSource: Int = SOURCE_TOUCHSCREEN
    private var physicalDisplayId: Int = DEFAULT_DISPLAY
    private var lastPhysicalEventTimeMs: Long = 0L
    private var physicalStateSeqCounter: Long = 0L

    private val virtualPointers = LinkedHashMap<Int, PointerSnapshot>()
    private var virtualGestureDownTime: Long = 0L
    private var lastEventTimeMs: Long = 0L

    private val recentInjected = arrayOfNulls<InjectedSignature>(32)
    private var recentInjectedCursor: Int = 0

    var preferZeroDevIdForSolo: Boolean = false
    private var activeSoloDeviceId: Int? = null

    fun activePhysicalIds(): Set<Int> = physicalPointers.keys.toSet()

    fun hasIgnoredOverlayPointers(): Boolean = ignoredOverlayPointerIds.isNotEmpty()

    fun setIgnoredOverlayPointerId(pointerId: Int, ignored: Boolean) {
        if (pointerId < 0) return
        if (ignored) {
            ignoredOverlayPointerIds.add(pointerId)
            physicalPointers.remove(pointerId)
            if (physicalPointers.isEmpty()) physicalDownTime = 0L
            physicalStateSeqCounter++
        } else {
            ignoredOverlayPointerIds.remove(pointerId)
        }
    }

    fun clearIgnoredOverlayPointerIds() {
        ignoredOverlayPointerIds.clear()
    }

    fun activeVirtualIds(): Set<Int> = virtualPointers.keys.toSet()

    fun activePhysicalCount(): Int = physicalPointers.size

    fun activeVirtualCount(): Int = virtualPointers.size

    fun hasPhysicalContacts(): Boolean = physicalPointers.isNotEmpty()

    fun hasAnyActiveContact(): Boolean = physicalPointers.isNotEmpty() || virtualPointers.isNotEmpty()

    fun isVirtualActive(pointerId: Int): Boolean = virtualPointers.containsKey(pointerId)

    fun activeVirtualPointer(pointerId: Int): PointerSnapshot? = virtualPointers[pointerId]

    fun activePhysicalPointer(pointerId: Int): PointerSnapshot? = physicalPointers[pointerId]

    fun physicalStateSeq(): Long = physicalStateSeqCounter

    fun recordInjectedEvent(event: PlannedMotionEvent) {
        recentInjected[recentInjectedCursor] = InjectedSignature(
            eventTime = event.eventTime,
            downTime = event.downTime,
            action = event.action,
            deviceId = event.deviceId,
            source = event.source,
            displayId = event.displayId,
            pointerIds = event.pointers.map { it.id }
        )
        recentInjectedCursor = (recentInjectedCursor + 1) % recentInjected.size
    }

    private fun isSyntheticEcho(
        eventTime: Long,
        downTime: Long,
        fullAction: Int,
        deviceId: Int,
        source: Int,
        displayId: Int,
        eventPointers: List<PointerSnapshot>
    ): Boolean {
        if (eventTime <= 0L) return false
        // Timestamps/action alone are not a unique event identity. A physical finger can
        // legitimately produce the same DOWN/POINTER_DOWN action in the same millisecond
        // as a synthetic macro event. Compare the full input stream shape as well, so a
        // hardware event is never discarded just because its clock values collide.
        val pointerIds = eventPointers.map { it.id }
        for (sig in recentInjected) {
            if (sig != null &&
                sig.eventTime == eventTime &&
                sig.downTime == downTime &&
                sig.action == fullAction &&
                sig.deviceId == deviceId &&
                sig.source == source &&
                sig.displayId == displayId &&
                sig.pointerIds == pointerIds
            ) {
                return true
            }
        }
        return false
    }

    private fun monotonicEventTime(nowMs: Long, downTime: Long): Long {
        val safe = maxOf(nowMs, downTime, lastEventTimeMs)
        lastEventTimeMs = safe
        return safe
    }

    fun clearAll() {
        physicalPointers.clear()
        ignoredOverlayPointerIds.clear()
        physicalDownTime = 0L
        lastPhysicalEventTimeMs = 0L
        physicalStateSeqCounter = 0L
        virtualPointers.clear()
        virtualGestureDownTime = 0L
        activeSoloDeviceId = null
        lastEventTimeMs = 0L
        recentInjected.fill(null)
        recentInjectedCursor = 0
    }

    fun clearPhysicalOnly() {
        physicalPointers.clear()
        physicalDownTime = 0L
        lastPhysicalEventTimeMs = 0L
        physicalStateSeqCounter++
    }

    fun onPhysicalEvent(
        actionMasked: Int,
        actionIndex: Int,
        downTime: Long,
        deviceId: Int,
        source: Int,
        displayId: Int,
        eventPointers: List<PointerSnapshot>,
        eventTime: Long = 0L
    ): PhysicalEventResult {
        if (eventPointers.isEmpty()) {
            return PhysicalEventResult(false, "empty_pointers", physicalStateSeqCounter)
        }

        val fullAction = if (actionMasked == ACTION_POINTER_DOWN || actionMasked == ACTION_POINTER_UP) {
            actionMasked or (actionIndex shl ACTION_POINTER_INDEX_SHIFT)
        } else {
            actionMasked
        }
        if (isSyntheticEcho(
                eventTime = eventTime,
                downTime = downTime,
                fullAction = fullAction,
                deviceId = deviceId,
                source = source,
                displayId = displayId,
                eventPointers = eventPointers
            )
        ) {
            return PhysicalEventResult(false, "synthetic_echo", physicalStateSeqCounter)
        }

        // Hardware touchscreens never emit ACTION_POINTER_DOWN or ACTION_POINTER_UP for virtual IDs (15..31).
        if ((actionMasked == ACTION_POINTER_DOWN || actionMasked == ACTION_POINTER_UP) &&
            actionIndex in eventPointers.indices &&
            isVirtualPointerId(eventPointers[actionIndex].id)
        ) {
            return PhysicalEventResult(false, "virtual_pointer_transition_echo", physicalStateSeqCounter)
        }

        val changedPointerId = when (actionMasked) {
            ACTION_DOWN, ACTION_UP -> eventPointers.firstOrNull()?.id ?: -1
            ACTION_POINTER_DOWN, ACTION_POINTER_UP -> eventPointers.getOrNull(actionIndex)?.id ?: -1
            else -> -1
        }
        if (changedPointerId in ignoredOverlayPointerIds) {
            when (actionMasked) {
                ACTION_POINTER_DOWN, ACTION_POINTER_UP -> {
                    // Keep coordinates of already-active game fingers, but do not let the
                    // overlay-owned trigger finger enter or leave the game's input stream.
                    recordPhysicalPointers(eventPointers, allowNew = false, excludeId = changedPointerId)
                    if (actionMasked == ACTION_POINTER_UP) ignoredOverlayPointerIds.remove(changedPointerId)
                }
                ACTION_UP -> ignoredOverlayPointerIds.remove(changedPointerId)
                ACTION_DOWN, ACTION_CANCEL -> Unit
            }
            return PhysicalEventResult(false, "overlay_trigger_pointer_ignored", physicalStateSeqCounter)
        }
        if (actionMasked == ACTION_CANCEL && eventPointers.all { it.id in ignoredOverlayPointerIds }) {
            return PhysicalEventResult(false, "overlay_trigger_cancel_ignored", physicalStateSeqCounter)
        }

        val hasPhysical = eventPointers.any { it.id in 0..MAX_PHYSICAL_POINTER_ID && it.id !in ignoredOverlayPointerIds }
        val hasVirtual = eventPointers.any { isVirtualPointerId(it.id) }
        if (!hasPhysical) {
            // NEVER clear physicalPointers on a virtual-only event (e.g. echoed solo ACTION_UP [15]).
            return if (hasVirtual) {
                PhysicalEventResult(false, "virtual_only_event", physicalStateSeqCounter)
            } else {
                PhysicalEventResult(false, "no_physical_pointers", physicalStateSeqCounter)
            }
        }

        // If a synthetic ACTION_UP / ACTION_CANCEL from a virtual-started stream somehow carried a physical
        // ID while virtualGestureDownTime != physicalDownTime, ignore it so virtual lifecycle never cancels physical.
        if (hasVirtual &&
            (actionMasked == ACTION_DOWN || actionMasked == ACTION_UP || actionMasked == ACTION_CANCEL) &&
            virtualGestureDownTime > 0L &&
            downTime == virtualGestureDownTime &&
            virtualGestureDownTime != physicalDownTime
        ) {
            return PhysicalEventResult(false, "virtual_gesture_echo", physicalStateSeqCounter)
        }

        if (eventTime > 0L && lastPhysicalEventTimeMs > 0L && eventTime < lastPhysicalEventTimeMs) {
            return PhysicalEventResult(false, "stale_physical_timestamp", physicalStateSeqCounter)
        }

        if (deviceId > 0) {
            physicalDeviceId = deviceId
        }
        if (source != 0) {
            physicalSource = source
        }
        if (displayId >= 0) {
            physicalDisplayId = displayId
        }
        if (eventTime > 0L) {
            lastPhysicalEventTimeMs = eventTime
        }

        when (actionMasked) {
            ACTION_DOWN -> {
                physicalPointers.clear()
                physicalDownTime = downTime
                recordPhysicalPointers(eventPointers, allowNew = true)
                physicalStateSeqCounter++
            }

            ACTION_POINTER_DOWN -> {
                if (physicalPointers.isEmpty()) {
                    physicalDownTime = downTime
                }
                recordPhysicalPointers(eventPointers, allowNew = true)
                physicalStateSeqCounter++
            }

            ACTION_MOVE -> {
                if (physicalPointers.isEmpty()) {
                    physicalDownTime = downTime
                    recordPhysicalPointers(eventPointers, allowNew = true)
                    physicalStateSeqCounter++
                } else {
                    // Only update already-active physical pointers on ACTION_MOVE so stale or mixed
                    // frames can never resurrect a lifted physical pointer.
                    recordPhysicalPointers(eventPointers, allowNew = false)
                }
            }

            ACTION_POINTER_UP -> {
                val liftedId = if (actionIndex in eventPointers.indices) {
                    eventPointers[actionIndex].id
                } else {
                    -1
                }
                recordPhysicalPointers(eventPointers, allowNew = false, excludeId = liftedId)
                if (liftedId in 0..MAX_PHYSICAL_POINTER_ID) {
                    physicalPointers.remove(liftedId)
                }
                if (physicalPointers.isEmpty()) {
                    physicalDownTime = 0L
                }
                physicalStateSeqCounter++
            }

            ACTION_UP, ACTION_CANCEL -> {
                physicalPointers.clear()
                physicalDownTime = 0L
                physicalStateSeqCounter++
                // Deliberately NEVER clear virtualPointers here: virtual joystick / buttons
                // remain alive until their owner explicitly releases them.
            }

            else -> {
                return PhysicalEventResult(false, "unsupported_action", physicalStateSeqCounter)
            }
        }
        return PhysicalEventResult(true, "accepted", physicalStateSeqCounter)
    }

    private fun recordPhysicalPointers(
        eventPointers: List<PointerSnapshot>,
        allowNew: Boolean,
        excludeId: Int = -1
    ) {
        for (p in eventPointers) {
            if (p.id < 0 || isVirtualPointerId(p.id) || p.id == excludeId || p.id in ignoredOverlayPointerIds) continue
            if (allowNew || physicalPointers.containsKey(p.id)) {
                physicalPointers[p.id] = p
            }
        }
    }

    fun planUpsert(
        pointerId: Int,
        xPx: Float,
        yPx: Float,
        nowMs: Long,
        fallbackTouchDeviceId: Int,
        forcedSoloDeviceId: Int? = null
    ): UpsertPlan {
        if (virtualPointers.containsKey(pointerId)) {
            val moveEv = planMove(pointerId, xPx, yPx, nowMs, fallbackTouchDeviceId)
            if (moveEv != null) {
                return UpsertPlan.MoveExisting(moveEv)
            }
        }

        val safePtr = fingerPointer(pointerId, xPx, yPx)
        val soloLocked = activeSoloDeviceId != null && virtualPointers.isNotEmpty()
        val hasPhys = !soloLocked && physicalPointers.isNotEmpty() && physicalDownTime > 0L
        val hasVirt = virtualPointers.isNotEmpty()

        return if (hasPhys || hasVirt) {
            val resolvedDownTime = when {
                hasPhys -> physicalDownTime
                virtualGestureDownTime > 0L -> virtualGestureDownTime
                else -> nowMs
            }
            val combined = ArrayList<PointerSnapshot>((if (hasPhys) physicalPointers.size else 0) + virtualPointers.size + 1).apply {
                if (hasPhys) addAll(physicalPointers.values)
                addAll(virtualPointers.values)
                add(safePtr)
            }
            val newIdx = combined.size - 1
            val action = ACTION_POINTER_DOWN or (newIdx shl ACTION_POINTER_INDEX_SHIFT)
            val resolvedDevId = when {
                hasPhys -> if (physicalDeviceId > 0) physicalDeviceId else fallbackTouchDeviceId
                activeSoloDeviceId != null -> activeSoloDeviceId!!
                preferZeroDevIdForSolo || ignoredOverlayPointerIds.isNotEmpty() -> 0
                physicalDeviceId > 0 -> physicalDeviceId
                else -> fallbackTouchDeviceId
            }
            val safeEventTime = monotonicEventTime(nowMs, resolvedDownTime)
            UpsertPlan.JoinOrDown(
                pointer = safePtr,
                event = PlannedMotionEvent(
                    downTime = resolvedDownTime,
                    eventTime = safeEventTime,
                    action = action,
                    pointers = combined,
                    deviceId = resolvedDevId,
                    source = physicalSource,
                    displayId = physicalDisplayId,
                    waitForResult = true
                ),
                isFreshDown = false
            )
        } else {
            val resolvedDevId = forcedSoloDeviceId
                ?: if (preferZeroDevIdForSolo || ignoredOverlayPointerIds.isNotEmpty()) 0 else {
                    if (physicalDeviceId > 0) physicalDeviceId else fallbackTouchDeviceId
                }
            val safeEventTime = monotonicEventTime(nowMs, nowMs)
            UpsertPlan.JoinOrDown(
                pointer = safePtr,
                event = PlannedMotionEvent(
                    downTime = safeEventTime,
                    eventTime = safeEventTime,
                    action = ACTION_DOWN,
                    pointers = listOf(safePtr),
                    deviceId = resolvedDevId,
                    source = physicalSource,
                    displayId = physicalDisplayId,
                    waitForResult = true
                ),
                isFreshDown = true
            )
        }
    }

    fun commitUpsert(plan: UpsertPlan.JoinOrDown) {
        if (plan.isFreshDown) {
            virtualGestureDownTime = plan.event.downTime
            activeSoloDeviceId = plan.event.deviceId
        } else if (virtualGestureDownTime <= 0L) {
            virtualGestureDownTime = plan.event.downTime
        }
        virtualPointers[plan.pointer.id] = plan.pointer
    }

    fun planMove(
        pointerId: Int,
        xPx: Float,
        yPx: Float,
        nowMs: Long,
        fallbackTouchDeviceId: Int
    ): PlannedMotionEvent? {
        if (!virtualPointers.containsKey(pointerId)) return null
        virtualPointers[pointerId] = fingerPointer(pointerId, xPx, yPx)

        val soloLocked = activeSoloDeviceId != null && virtualPointers.isNotEmpty()
        val hasPhys = !soloLocked && physicalPointers.isNotEmpty() && physicalDownTime > 0L
        val combined = ArrayList<PointerSnapshot>((if (hasPhys) physicalPointers.size else 0) + virtualPointers.size).apply {
            if (hasPhys) addAll(physicalPointers.values)
            addAll(virtualPointers.values)
        }
        if (combined.isEmpty()) return null

        val downTime = when {
            hasPhys -> physicalDownTime
            virtualGestureDownTime > 0L -> virtualGestureDownTime
            else -> nowMs
        }
        if (virtualGestureDownTime <= 0L) {
            virtualGestureDownTime = downTime
        }
        val devId = when {
            hasPhys -> if (physicalDeviceId > 0) physicalDeviceId else fallbackTouchDeviceId
            activeSoloDeviceId != null -> activeSoloDeviceId!!
            preferZeroDevIdForSolo || ignoredOverlayPointerIds.isNotEmpty() -> 0
            physicalDeviceId > 0 -> physicalDeviceId
            else -> fallbackTouchDeviceId
        }
        return PlannedMotionEvent(
            downTime = downTime,
            eventTime = monotonicEventTime(nowMs, downTime),
            action = ACTION_MOVE,
            pointers = combined,
            deviceId = devId,
            source = physicalSource,
            displayId = physicalDisplayId,
            waitForResult = false
        )
    }

    fun planRemove(
        pointerId: Int,
        nowMs: Long,
        fallbackTouchDeviceId: Int
    ): PlannedMotionEvent? {
        if (!virtualPointers.containsKey(pointerId)) return null

        val soloLocked = activeSoloDeviceId != null && virtualPointers.isNotEmpty()
        val hasPhys = !soloLocked && physicalPointers.isNotEmpty() && physicalDownTime > 0L
        val combined = ArrayList<PointerSnapshot>((if (hasPhys) physicalPointers.size else 0) + virtualPointers.size).apply {
            if (hasPhys) addAll(physicalPointers.values)
            addAll(virtualPointers.values)
        }
        val idx = combined.indexOfFirst { it.id == pointerId }
        if (idx < 0 || combined.isEmpty()) return null

        val downTime = when {
            hasPhys -> physicalDownTime
            virtualGestureDownTime > 0L -> virtualGestureDownTime
            else -> nowMs
        }
        val devId = when {
            hasPhys -> if (physicalDeviceId > 0) physicalDeviceId else fallbackTouchDeviceId
            activeSoloDeviceId != null -> activeSoloDeviceId!!
            preferZeroDevIdForSolo || ignoredOverlayPointerIds.isNotEmpty() -> 0
            physicalDeviceId > 0 -> physicalDeviceId
            else -> fallbackTouchDeviceId
        }

        // Full ACTION_UP is ONLY emitted when 0 contacts remain in the entire stream!
        val action = if (combined.size == 1) {
            ACTION_UP
        } else {
            ACTION_POINTER_UP or (idx shl ACTION_POINTER_INDEX_SHIFT)
        }

        return PlannedMotionEvent(
            downTime = downTime,
            eventTime = monotonicEventTime(nowMs, downTime),
            action = action,
            pointers = combined,
            deviceId = devId,
            source = physicalSource,
            displayId = physicalDisplayId,
            waitForResult = true
        )
    }

    fun commitRemove(pointerId: Int) {
        virtualPointers.remove(pointerId)
        if (virtualPointers.isEmpty()) {
            virtualGestureDownTime = 0L
            activeSoloDeviceId = null
        }
    }

    fun removeVirtual(
        pointerId: Int,
        nowMs: Long,
        fallbackTouchDeviceId: Int
    ): PlannedMotionEvent? {
        val planned = planRemove(pointerId, nowMs, fallbackTouchDeviceId)
        commitRemove(pointerId)
        return planned
    }

    companion object {
        const val MAX_PHYSICAL_POINTER_ID = 14
        const val MACRO_POINTER_ID = 15
        const val WASD_POINTER_ID = 16
        const val MOUSE_AIM_POINTER_ID = 17
        const val AIM_PAN_POINTER_ID = 18
        const val KEY_SLOT_BASE = 19
        const val MAX_VIRTUAL_POINTER_ID = 31
        const val KEY_SLOT_COUNT = (MAX_VIRTUAL_POINTER_ID - KEY_SLOT_BASE) + 1 // 13 slots: 19..31
        const val SENSI_POINTER_ID = 20

        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6
        const val ACTION_POINTER_INDEX_SHIFT = 8

        const val TOOL_TYPE_FINGER = 1
        const val SOURCE_TOUCHSCREEN = 0x00001002
        const val DEFAULT_DISPLAY = 0

        fun isVirtualPointerId(pid: Int): Boolean =
            pid in MACRO_POINTER_ID..MAX_VIRTUAL_POINTER_ID

        fun fingerPointer(id: Int, xPx: Float, yPx: Float): PointerSnapshot {
            return PointerSnapshot(
                id = id,
                x = xPx.coerceAtLeast(0f),
                y = yPx.coerceAtLeast(0f),
                pressure = 1.0f,
                size = 0.08f,
                touchMajor = 12f,
                touchMinor = 12f,
                toolType = TOOL_TYPE_FINGER
            )
        }

        fun allocateSentuhSlot(
            nodeId: String,
            assignedMap: MutableMap<String, Int>,
            reservedIds: Set<Int> = emptySet()
        ): Int {
            assignedMap[nodeId]?.let { existing ->
                if (existing in KEY_SLOT_BASE..MAX_VIRTUAL_POINTER_ID) return existing
            }
            val used = HashSet<Int>(assignedMap.values).apply { addAll(reservedIds) }
            for (slot in KEY_SLOT_BASE..MAX_VIRTUAL_POINTER_ID) {
                if (!used.contains(slot)) {
                    assignedMap[nodeId] = slot
                    return slot
                }
            }
            val wrapped = KEY_SLOT_BASE + (assignedMap.size % KEY_SLOT_COUNT)
            assignedMap[nodeId] = wrapped
            return wrapped
        }
    }
}

/**
 * Pure-Kotlin lifecycle gate preventing stale stop requests (queued by an earlier release
 * or InputMonitor lift) from killing a newly started Macro press-and-hold session.
 */
class MacroRepeatLifecycleTracker {
    private var generation: Long = 0L
    private var activeSeqId: Long = 0L
    private var highestStoppedSeq: Long = 0L

    fun currentGeneration(): Long = generation
    fun currentActiveSeqId(): Long = activeSeqId

    fun beginStart(seqId: Long): Long? {
        if (seqId > 0L && seqId <= highestStoppedSeq) {
            return null
        }
        activeSeqId = seqId
        generation += 1L
        return generation
    }

    fun bumpGenerationOnPhysicalRelease(): Long {
        generation += 1L
        return generation
    }

    fun stopIfGenerationMatches(expectedGen: Long): Boolean {
        if (generation != expectedGen) {
            return false
        }
        activeSeqId = 0L
        generation += 1L
        return true
    }

    fun stopForSeq(seqId: Long = 0L): Boolean {
        if (seqId > 0L) {
            if (seqId > highestStoppedSeq) {
                highestStoppedSeq = seqId
            }
            if (activeSeqId > 0L && seqId < activeSeqId) {
                return false
            }
        }
        activeSeqId = 0L
        generation += 1L
        return true
    }
}

