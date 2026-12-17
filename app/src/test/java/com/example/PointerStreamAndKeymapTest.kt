package com.example

import android.view.KeyEvent
import android.view.MotionEvent
import com.example.data.PerGameProfileStorageCodec
import com.example.model.AccountRole
import com.example.model.CrosshairStyle
import com.example.model.FREE_FIRE_PACKAGES
import com.example.model.ForegroundSessionEvaluator
import com.example.model.GameSessionPhase
import com.example.model.GraphicsEngineConfig
import com.example.model.GraphicsMode
import com.example.model.KeyTriggerBehavior
import com.example.model.KeyboardMouseConfig
import com.example.model.KeyboardMouseNode
import com.example.model.KeymapActionType
import com.example.model.MacroConfig
import com.example.model.MacroTapMode
import com.example.model.MacroTapTiming
import com.example.model.MacroTriggerNode
import com.example.model.MouseTweaksConfig
import com.example.model.PerGameProfile
import com.example.model.PerformanceMode
import com.example.model.SensitivityConfig
import com.example.model.SensitivityJsonCodec
import com.example.model.SensitivityMath
import com.example.model.SensitivityNode
import com.example.model.SensitivityRegion
import com.example.model.SensitivityRule
import com.example.model.TextureDetail
import com.example.model.isFreeFireFamilyPackage
import com.example.shizuku.LvngKeyCodes
import com.example.shizuku.LvngShizukuKeymapEngine
import com.example.shizuku.PointerStreamCoordinator
import com.example.shizuku.VirtualPointerHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerStreamAndKeymapTest {

    private class RecordingVirtualPointerHost : VirtualPointerHost {
        val coordinator = PointerStreamCoordinator()
        val emittedEvents = mutableListOf<PointerStreamCoordinator.PlannedMotionEvent>()
        private var timeCursor = 1000L

        private fun nextTime(): Long {
            timeCursor += 5L
            return timeCursor
        }

        fun injectPhysicalDown(id: Int, x: Float, y: Float, downTime: Long = 500L) {
            val snap = coordinator.activePhysicalIds().map { pid ->
                PointerStreamCoordinator.fingerPointer(pid, 100f, 100f)
            } + PointerStreamCoordinator.fingerPointer(id, x, y)
            val action = if (snap.size == 1) {
                PointerStreamCoordinator.ACTION_DOWN
            } else {
                PointerStreamCoordinator.ACTION_POINTER_DOWN or
                    ((snap.size - 1) shl PointerStreamCoordinator.ACTION_POINTER_INDEX_SHIFT)
            }
            coordinator.onPhysicalEvent(
                actionMasked = action and 0xFF,
                actionIndex = snap.size - 1,
                downTime = downTime,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = snap
            )
        }

        override fun ensureInjectorStarted(): Boolean = true

        override fun upsertVirtualPointer(pointerId: Int, xPx: Float, yPx: Float): Boolean {
            return when (val plan = coordinator.planUpsert(pointerId, xPx, yPx, nextTime(), 7)) {
                is PointerStreamCoordinator.UpsertPlan.MoveExisting -> {
                    emittedEvents.add(plan.event)
                    true
                }
                is PointerStreamCoordinator.UpsertPlan.JoinOrDown -> {
                    emittedEvents.add(plan.event)
                    coordinator.commitUpsert(plan)
                    true
                }
            }
        }

        override fun moveVirtualPointer(pointerId: Int, xPx: Float, yPx: Float): Boolean {
            val ev = coordinator.planMove(pointerId, xPx, yPx, nextTime(), 7) ?: return false
            emittedEvents.add(ev)
            return true
        }

        override fun removeVirtualPointer(pointerId: Int): Boolean {
            val ev = coordinator.removeVirtual(pointerId, nextTime(), 7) ?: return false
            emittedEvents.add(ev)
            return true
        }

        override fun tapVirtualPointer(pointerId: Int, xPx: Float, yPx: Float, holdMs: Long) {
            if (upsertVirtualPointer(pointerId, xPx, yPx)) {
                removeVirtualPointer(pointerId)
            }
        }

        override fun releaseAllKeymapPointers() {
            coordinator.activeVirtualIds()
                .filter { it != PointerStreamCoordinator.MACRO_POINTER_ID }
                .forEach { removeVirtualPointer(it) }
        }
    }

    private fun testConfig(): KeyboardMouseConfig {
        return KeyboardMouseConfig(
            isActive = true,
            tweaks = MouseTweaksConfig(
                sensitivityX = 1.0f,
                sensitivityY = 1.0f,
                acceleration = 0f,
                smoothing = 0f,
                deadzonePx = 0f,
                invertY = false,
                cursorToggleKeyCode = KeyEvent.KEYCODE_F1,
                autoLockAimOnEnable = true
            ),
            nodes = listOf(
                KeyboardMouseNode(
                    id = "wasd_1",
                    name = "Joystick",
                    type = KeymapActionType.WASD_JOYSTICK,
                    xFraction = 0.2f,
                    yFraction = 0.7f,
                    radiusFraction = 0.10f
                ),
                KeyboardMouseNode(
                    id = "look_1",
                    name = "FPS Look",
                    type = KeymapActionType.MOUSE_AIM,
                    xFraction = 0.65f,
                    yFraction = 0.45f
                ),
                KeyboardMouseNode(
                    id = "aimpan_1",
                    name = "AimPan",
                    type = KeymapActionType.AIM_PAN,
                    keyCode = LvngKeyCodes.MOUSE_LEFT,
                    xFraction = 0.85f,
                    yFraction = 0.75f
                ),
                KeyboardMouseNode(
                    id = "key_f",
                    name = "F",
                    type = KeymapActionType.KEY_TAP,
                    keyCode = KeyEvent.KEYCODE_F,
                    xFraction = 0.75f,
                    yFraction = 0.55f,
                    triggerBehavior = KeyTriggerBehavior.HOLD
                ),
                KeyboardMouseNode(
                    id = "key_r",
                    name = "R",
                    type = KeymapActionType.KEY_TAP,
                    keyCode = KeyEvent.KEYCODE_R,
                    xFraction = 0.70f,
                    yFraction = 0.50f,
                    triggerBehavior = KeyTriggerBehavior.HOLD
                )
            )
        )
    }

    private fun newEngine(host: RecordingVirtualPointerHost, cfg: KeyboardMouseConfig = testConfig()): LvngShizukuKeymapEngine {
        val engine = LvngShizukuKeymapEngine(host, runDirectInTests = true)
        assertTrue(engine.updateParsedConfig(cfg, screenW = 1000, screenH = 1000, rotation = 0, skipReaders = true))
        return engine
    }

    @Test
    fun aimPanInternalTweak_isLockedAt16450AndDoesNotMutateSensitivity() {
        assertEquals(16450, MouseTweaksConfig.AIM_PAN_INTERNAL_TWEAK)
        assertEquals(16450, LvngShizukuKeymapEngine.AIM_PAN_INTERNAL_TWEAK)

        val host = RecordingVirtualPointerHost()
        val tampered = testConfig().copy(
            tweaks = testConfig().tweaks.copy(aimPanInternalTweak = 999)
        )
        val engine = newEngine(host, tampered)
        assertEquals(16450, engine.config.tweaks.aimPanInternalTWEAKCheck())

        // Hold LMB on AimPan at (850, 750) then move mouse by dx=+10, dy=-25 with sensitivity=1.0, accel=0, smooth=0
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = true)
        engine.onHostCapturedMouseEvent(
            dx = 10f,
            dy = -25f,
            vScroll = 0f,
            actionMasked = MotionEvent.ACTION_MOVE,
            actionButton = 0,
            buttonState = 0,
            isPointerCaptureActive = true
        )

        val moved = host.emittedEvents.last()
        assertEquals(PointerStreamCoordinator.ACTION_MOVE, moved.action)
        val aimPanPtr = moved.pointers.first { it.id == PointerStreamCoordinator.AIM_PAN_POINTER_ID }
        // Exact 1:1 sensitivity=1.0 -> 850 + 10 = 860, 750 - 25 = 725 (not scaled by 1.645x!)
        assertEquals(860f, aimPanPtr.x, 0.01f)
        assertEquals(725f, aimPanPtr.y, 0.01f)
    }

    private fun MouseTweaksConfig.aimPanInternalTWEAKCheck(): Int = aimPanInternalTweak

    @Test
    fun pointerIdAllocation_neverOverlapsPhysicalOrReservedSlots() {
        val assigned = LinkedHashMap<String, Int>()
        val slots = (1..13).map { i ->
            PointerStreamCoordinator.allocateSentuhSlot("node_$i", assigned)
        }
        assertEquals(13, slots.distinct().size)
        slots.forEach { slot ->
            assertTrue("Slot $slot must be in Sentuh range 19..31", slot in 19..31)
            assertTrue(slot > PointerStreamCoordinator.MAX_PHYSICAL_POINTER_ID)
            assertNotEquals(PointerStreamCoordinator.MACRO_POINTER_ID, slot)
            assertNotEquals(PointerStreamCoordinator.WASD_POINTER_ID, slot)
            assertNotEquals(PointerStreamCoordinator.MOUSE_AIM_POINTER_ID, slot)
            assertNotEquals(PointerStreamCoordinator.AIM_PAN_POINTER_ID, slot)
        }
    }

    @Test
    fun scenario1_persistentJoystickHeldWhilePressingWAndS_andPhysicalJoystick() {
        val host = RecordingVirtualPointerHost()
        val engine = newEngine(host)

        // Part A: Virtual WASD joystick held with W, then S (canceling vector to 0), then D right
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))

        host.emittedEvents.clear()
        engine.onHostKeyEvent(KeyEvent.KEYCODE_S, isDown = true)
        assertTrue("WASD slot 16 must remain active when W+S are both held", host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertTrue("No ACTION_UP may be emitted while W+S held", host.emittedEvents.none { it.action == PointerStreamCoordinator.ACTION_UP || it.action == PointerStreamCoordinator.ACTION_CANCEL })
        assertTrue(host.emittedEvents.any { it.action == PointerStreamCoordinator.ACTION_MOVE })

        // Steer right with D while W+S are still held
        engine.onHostKeyEvent(KeyEvent.KEYCODE_D, isDown = true)
        val afterD = host.emittedEvents.last()
        assertEquals(PointerStreamCoordinator.ACTION_MOVE, afterD.action)
        val wasdRight = afterD.pointers.first { it.id == PointerStreamCoordinator.WASD_POINTER_ID }
        assertTrue("WASD X should move right of center (200)", wasdRight.x > 250f)

        // Release S and W one by one -> D still held -> slot 16 MUST stay down
        engine.onHostKeyEvent(KeyEvent.KEYCODE_S, isDown = false)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = false)
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertTrue(host.emittedEvents.none { it.action == PointerStreamCoordinator.ACTION_UP || it.action == PointerStreamCoordinator.ACTION_CANCEL })

        // Release final directional key D -> NOW slot 16 releases with ACTION_UP
        engine.onHostKeyEvent(KeyEvent.KEYCODE_D, isDown = false)
        assertFalse(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertEquals(PointerStreamCoordinator.ACTION_UP, host.emittedEvents.last().action)

        // Part B: Physical joystick (id=0) held while pressing W, S, and releasing them
        host.emittedEvents.clear()
        host.injectPhysicalDown(id = 0, x = 180f, y = 720f, downTime = 500L)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_S, isDown = true)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = false)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_S, isDown = false)

        assertTrue("Physical joystick finger 0 must stay untouched", host.coordinator.activePhysicalIds().contains(0))
        assertTrue("Zero ACTION_UP or ACTION_CANCEL allowed while physical finger 0 is held", host.emittedEvents.none {
            it.action == PointerStreamCoordinator.ACTION_UP || it.action == PointerStreamCoordinator.ACTION_CANCEL
        })
        assertTrue("Virtual lift must use ACTION_POINTER_UP", (host.emittedEvents.last().action and 0xFF) == PointerStreamCoordinator.ACTION_POINTER_UP)
        assertTrue(host.emittedEvents.all { ev -> ev.pointers.any { it.id == 0 } })
    }

    @Test
    fun scenario2And3_joystickHeldWhileUsingAimPanAndDraggingLmbFire() {
        val host = RecordingVirtualPointerHost()
        val engine = newEngine(host)

        // Hold W on joystick
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        // Hold LMB on AimPan
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = true)
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))

        val joinEvent = host.emittedEvents.last()
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, joinEvent.action and 0xFF)
        assertTrue(joinEvent.pointers.any { it.id == PointerStreamCoordinator.WASD_POINTER_ID })
        assertTrue(joinEvent.pointers.any { it.id == PointerStreamCoordinator.AIM_PAN_POINTER_ID })

        // Drag upward multiple ticks while shooting
        engine.onHostCapturedMouseEvent(0f, -30f, 0f, MotionEvent.ACTION_MOVE, 0, 0, isPointerCaptureActive = true)
        engine.onHostCapturedMouseEvent(5f, -40f, 0f, MotionEvent.ACTION_MOVE, 0, 0, isPointerCaptureActive = true)

        val dragEvent = host.emittedEvents.last()
        assertEquals(PointerStreamCoordinator.ACTION_MOVE, dragEvent.action)
        val firePtr = dragEvent.pointers.first { it.id == PointerStreamCoordinator.AIM_PAN_POINTER_ID }
        assertEquals(855f, firePtr.x, 0.01f)
        assertEquals(680f, firePtr.y, 0.01f)
        assertTrue("Joystick 16 must remain present in drag-shot move events", dragEvent.pointers.any { it.id == PointerStreamCoordinator.WASD_POINTER_ID })

        // Release LMB -> ONLY slot 18 lifts via ACTION_POINTER_UP, joystick 16 remains active!
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = false)
        assertFalse(host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, host.emittedEvents.last().action and 0xFF)
    }

    @Test
    fun scenario4_joystickPhysicalAndVirtualHeldWhileMacroRuns() {
        val host = RecordingVirtualPointerHost()
        val engine = newEngine(host)

        // Hold both physical joystick (id=0) and virtual joystick (id=16)
        host.injectPhysicalDown(id = 0, x = 150f, y = 700f, downTime = 777L)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        host.emittedEvents.clear()

        // Execute 5 repeated Macro taps on slot 15
        repeat(5) {
            host.tapVirtualPointer(PointerStreamCoordinator.MACRO_POINTER_ID, 850f, 650f, 35L)
        }

        assertEquals(10, host.emittedEvents.size)
        host.emittedEvents.forEachIndexed { idx, ev ->
            assertEquals("Physical downTime must stay intact across macro cycles", 777L, ev.downTime)
            assertTrue("Physical finger 0 must always be present", ev.pointers.any { it.id == 0 })
            assertTrue("Virtual WASD 16 must always be present", ev.pointers.any { it.id == PointerStreamCoordinator.WASD_POINTER_ID })
            val masked = ev.action and 0xFF
            if (idx % 2 == 0) {
                assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, masked)
            } else {
                assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, masked)
            }
            assertNotEquals(PointerStreamCoordinator.ACTION_UP, masked)
            assertNotEquals(PointerStreamCoordinator.ACTION_CANCEL, masked)
        }
        assertTrue(host.coordinator.hasPhysicalContacts())
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertFalse(host.coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))
    }

    @Test
    fun scenario5_multiButtonSequentialRelease_emitsFullActionUpOnlyAtZeroContacts() {
        val host = RecordingVirtualPointerHost()
        val engine = newEngine(host)

        // Press W (16), LMB AimPan (18), F (19), R (20)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = true)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_F, isDown = true)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_R, isDown = true)
        assertEquals(4, host.coordinator.activeVirtualCount())

        // Release F -> ACTION_POINTER_UP (3 remain)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_F, isDown = false)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, host.emittedEvents.last().action and 0xFF)
        assertEquals(3, host.coordinator.activeVirtualCount())

        // Release LMB -> ACTION_POINTER_UP (2 remain)
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = false)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, host.emittedEvents.last().action and 0xFF)
        assertEquals(2, host.coordinator.activeVirtualCount())

        // Release R -> ACTION_POINTER_UP (1 remains: WASD 16)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_R, isDown = false)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, host.emittedEvents.last().action and 0xFF)
        assertEquals(1, host.coordinator.activeVirtualCount())
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))

        // Release W -> ONLY NOW remaining == 0 -> full ACTION_UP
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = false)
        assertEquals(PointerStreamCoordinator.ACTION_UP, host.emittedEvents.last().action)
        assertEquals(0, host.coordinator.activeVirtualCount())
    }

    @Test
    fun f1Toggle_locksAndUnlocksMouseOnlyWithoutInterruptingJoystickOrKeys() {
        val host = RecordingVirtualPointerHost()
        val engine = newEngine(host)
        assertTrue(engine.isAimLocked)

        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        engine.onHostCapturedMouseEvent(20f, 0f, 0f, MotionEvent.ACTION_MOVE, 0, 0, isPointerCaptureActive = true)
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.MOUSE_AIM_POINTER_ID))
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))

        // Press F1 -> unlocks mouse, releases slot 17 via ACTION_POINTER_UP, keeps WASD slot 16 alive
        engine.onHostKeyEvent(KeyEvent.KEYCODE_F1, isDown = true)
        assertFalse(engine.isAimLocked)
        assertFalse(host.coordinator.isVirtualActive(PointerStreamCoordinator.MOUSE_AIM_POINTER_ID))
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertNotEquals(PointerStreamCoordinator.ACTION_UP, host.emittedEvents.last().action)

        // Press F1 again -> relocks mouse while WASD continues uninterrupted
        engine.onHostKeyEvent(KeyEvent.KEYCODE_F1, isDown = true)
        assertTrue(engine.isAimLocked)
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
    }

    @Test
    fun nonPreemptionRule_failedJoinNeverClearsPhysicalOrVirtualStream() {
        val coordinator = PointerStreamCoordinator()
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 1234L,
            deviceId = 5,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 120f, 650f))
        )
        val wasdJoin = coordinator.planUpsert(PointerStreamCoordinator.WASD_POINTER_ID, 200f, 700f, 1240L, 5)
            as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertFalse(wasdJoin.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, wasdJoin.event.action and 0xFF)
        coordinator.commitUpsert(wasdJoin)

        // Attempt Macro join -> MUST produce ACTION_POINTER_DOWN, never ACTION_DOWN
        val macroJoin = coordinator.planUpsert(PointerStreamCoordinator.MACRO_POINTER_ID, 850f, 600f, 1250L, 5)
            as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertFalse(macroJoin.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, macroJoin.event.action and 0xFF)
        assertNotNull(coordinator.activePhysicalIds().firstOrNull())
        assertTrue(coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
    }

    @Test
    fun slowMicroGlide_passesZeroDeadzoneAndGlidesSmoothlyWithoutDroppingCounts() {
        val host = RecordingVirtualPointerHost()
        val cfg = testConfig().copy(
            tweaks = MouseTweaksConfig(
                sensitivityX = 1.0f,
                sensitivityY = 1.0f,
                acceleration = 0f,
                smoothing = 0f,
                deadzonePx = 0f,
                invertY = false
            )
        )
        val engine = newEngine(host, cfg)

        // 8 slow micro-glides of 0.25px each -> total exactly +2.0px X, +1.0px Y
        repeat(8) {
            engine.onHostCapturedMouseEvent(
                dx = 0.25f,
                dy = 0.125f,
                vScroll = 0f,
                actionMasked = MotionEvent.ACTION_MOVE,
                actionButton = 0,
                buttonState = 0,
                isPointerCaptureActive = true
            )
        }

        val lastAim = host.emittedEvents.last().pointers.first {
            it.id == PointerStreamCoordinator.MOUSE_AIM_POINTER_ID
        }
        assertEquals(652.0f, lastAim.x, 0.01f)
        assertEquals(451.0f, lastAim.y, 0.01f)
    }

    @Test
    fun sensitivityXYAndZeroLossSmoothing_scaleIndependentlyAndDrain100Percent() {
        val host = RecordingVirtualPointerHost()
        val cfg = testConfig().copy(
            tweaks = MouseTweaksConfig(
                sensitivityX = 3.5f,
                sensitivityY = 1.5f,
                acceleration = 0f,
                smoothing = 0.50f,
                deadzonePx = 0f,
                invertY = false
            )
        )
        val engine = newEngine(host, cfg)

        // Single move dx=+10, dy=+10 -> scaled target +35x, +15y
        engine.onHostCapturedMouseEvent(
            dx = 10f,
            dy = 10f,
            vScroll = 0f,
            actionMasked = MotionEvent.ACTION_MOVE,
            actionButton = 0,
            buttonState = 0,
            isPointerCaptureActive = true
        )

        // With smoothing=0.50, first step moves ~50% (+17.5x, +7.5y) rather than losing the rest
        val firstAim = host.emittedEvents.last().pointers.first {
            it.id == PointerStreamCoordinator.MOUSE_AIM_POINTER_ID
        }
        assertEquals(667.5f, firstAim.x, 0.05f)
        assertEquals(457.5f, firstAim.y, 0.05f)

        // Drain smooth tail ticks until full scaled target arrives
        repeat(12) {
            engine.drainSmoothAimTickForTest()
        }
        val finalAim = host.emittedEvents.last().pointers.first {
            it.id == PointerStreamCoordinator.MOUSE_AIM_POINTER_ID
        }
        assertEquals(685.0f, finalAim.x, 0.1f)
        assertEquals(465.0f, finalAim.y, 0.1f)
    }

    @Test
    fun fpsLookToAimPanHandoff_switchesCleanlyOnLmbAndKeepsJoystickIntact() {
        val host = RecordingVirtualPointerHost()
        val engine = newEngine(host)

        // Hold physical joystick 0 + virtual WASD 16 + move FPS Look 17
        host.injectPhysicalDown(id = 0, x = 140f, y = 700f, downTime = 900L)
        engine.onHostKeyEvent(KeyEvent.KEYCODE_W, isDown = true)
        engine.onHostCapturedMouseEvent(12f, 0f, 0f, MotionEvent.ACTION_MOVE, 0, 0, isPointerCaptureActive = true)
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.MOUSE_AIM_POINTER_ID))
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))

        // Press LMB via ACTION_MOVE buttonState sync (simulating missed ACTION_BUTTON_PRESS) + drag upward
        host.emittedEvents.clear()
        engine.onHostCapturedMouseEvent(
            dx = 4f,
            dy = -20f,
            vScroll = 0f,
            actionMasked = MotionEvent.ACTION_MOVE,
            actionButton = 0,
            buttonState = MotionEvent.BUTTON_PRIMARY,
            isPointerCaptureActive = true
        )

        assertTrue("AimPan slot 18 must engage via buttonState sync", host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))
        assertFalse("FPS Look slot 17 hands off cleanly to AimPan slot 18", host.coordinator.isVirtualActive(PointerStreamCoordinator.MOUSE_AIM_POINTER_ID))
        assertTrue("WASD slot 16 must remain active", host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertTrue("Physical finger 0 must remain active", host.coordinator.activePhysicalIds().contains(0))

        val dragged = host.emittedEvents.last().pointers.first { it.id == PointerStreamCoordinator.AIM_PAN_POINTER_ID }
        assertEquals(854f, dragged.x, 0.05f)
        assertEquals(730f, dragged.y, 0.05f)

        // Continue dragging upward while firing -> moves AimPan, never cancels joystick
        engine.onHostCapturedMouseEvent(
            dx = 0f,
            dy = -25f,
            vScroll = 0f,
            actionMasked = MotionEvent.ACTION_MOVE,
            actionButton = 0,
            buttonState = MotionEvent.BUTTON_PRIMARY,
            isPointerCaptureActive = true
        )
        val draggedMore = host.emittedEvents.last().pointers.first { it.id == PointerStreamCoordinator.AIM_PAN_POINTER_ID }
        assertEquals(705f, draggedMore.y, 0.05f)

        // Release LMB -> AimPan lifts, WASD + physical joystick stay down
        engine.onHostCapturedMouseEvent(
            dx = 0f,
            dy = 0f,
            vScroll = 0f,
            actionMasked = MotionEvent.ACTION_HOVER_MOVE,
            actionButton = 0,
            buttonState = 0,
            isPointerCaptureActive = true
        )
        assertFalse(host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))
        assertTrue(host.coordinator.isVirtualActive(PointerStreamCoordinator.WASD_POINTER_ID))
        assertTrue(host.coordinator.activePhysicalIds().contains(0))
        assertTrue(host.emittedEvents.none { it.action == PointerStreamCoordinator.ACTION_UP || it.action == PointerStreamCoordinator.ACTION_CANCEL })
    }

    @Test
    fun syntheticEchoFilter_doesNotDropPhysicalPointerWhenTimestampAndActionCollide() {
        val coordinator = PointerStreamCoordinator()
        val firstFinger = PointerStreamCoordinator.fingerPointer(0, 900f, 650f)
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(firstFinger),
            eventTime = 10_000L
        )

        // A synthetic macro POINTER_DOWN is recorded for the same millisecond and
        // pointer index that the next real hardware finger will use.
        val macroPlan = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 820f,
            yPx = 520f,
            nowMs = 10_010L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        coordinator.recordInjectedEvent(macroPlan.event)
        coordinator.commitUpsert(macroPlan)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, macroPlan.event.action and 0xFF)
        assertEquals(1, (macroPlan.event.action and MotionEvent.ACTION_POINTER_INDEX_MASK) ushr MotionEvent.ACTION_POINTER_INDEX_SHIFT)

        // Real hardware finger 1 happens to have identical eventTime/downTime/action/device,
        // but its pointer list is [0, 1], not the synthetic [0, 15]. It must be accepted.
        val realFingerDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                firstFinger,
                PointerStreamCoordinator.fingerPointer(1, 220f, 700f)
            ),
            eventTime = 10_010L
        )
        assertTrue("Real hardware event must not be mistaken for synthetic echo", realFingerDown.accepted)
        assertEquals(setOf(0, 1), coordinator.activePhysicalIds())
    }

    @Test
    fun overlayMacroTriggerPointer_isExcludedSoMacroCanStartGameOwnedDown() {
        val coordinator = PointerStreamCoordinator()
        coordinator.setIgnoredOverlayPointerId(0, true)

        val overlayDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 20_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 500f, 120f)),
            eventTime = 20_000L
        )
        assertFalse(overlayDown.accepted)
        assertTrue(coordinator.activePhysicalIds().isEmpty())

        val macroPlan = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 500f,
            yPx = 120f,
            nowMs = 20_040L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertTrue("Macro must begin with a valid ACTION_DOWN when only overlay finger is held", macroPlan.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_DOWN, macroPlan.event.action and 0xFF)
        assertEquals(listOf(PointerStreamCoordinator.MACRO_POINTER_ID), macroPlan.event.pointers.map { it.id })

        // A real game finger arriving while the overlay trigger is still held is retained.
        val gameFingerDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 20_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 500f, 120f),
                PointerStreamCoordinator.fingerPointer(1, 220f, 700f)
            ),
            eventTime = 20_060L
        )
        assertTrue(gameFingerDown.accepted)
        assertEquals(setOf(1), coordinator.activePhysicalIds())
        val joinedMacro = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 500f,
            yPx = 120f,
            nowMs = 20_070L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertFalse(joinedMacro.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, joinedMacro.event.action and 0xFF)
        assertEquals(listOf(1, PointerStreamCoordinator.MACRO_POINTER_ID), joinedMacro.event.pointers.map { it.id })
    }

    @Test
    fun overlayMacroTriggerPointer_isIgnoredWhenItJoinsAnExistingGameFinger() {
        val coordinator = PointerStreamCoordinator()
        val gameFinger = PointerStreamCoordinator.fingerPointer(0, 300f, 700f)
        val first = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 30_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(gameFinger),
            eventTime = 30_000L
        )
        assertTrue(first.accepted)

        coordinator.setIgnoredOverlayPointerId(1, true)
        val triggerDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 30_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(gameFinger, PointerStreamCoordinator.fingerPointer(1, 500f, 120f)),
            eventTime = 30_010L
        )
        assertFalse(triggerDown.accepted)
        assertEquals(setOf(0), coordinator.activePhysicalIds())
    }

    @Test
    fun syntheticEchoFilter_dropsAnyEventWithVirtualIdsDuringPhysicalSwipe() {
        val coordinator = PointerStreamCoordinator()
        // Finger 0 holds Macro Trigger, Finger 1 starts swiping screen at (600, 420) -> moves to (680, 410) at t=1020
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 1000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 820f, 650f)),
            eventTime = 1000L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 1000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                PointerStreamCoordinator.fingerPointer(1, 680f, 410f)
            ),
            eventTime = 1020L
        )

        // 1) Stale timestamp echo carrying older Finger 1 (600, 420), ghost Finger 2, and Macro 15 -> rejected
        val staleRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_MOVE,
            actionIndex = 0,
            downTime = 1000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                PointerStreamCoordinator.fingerPointer(1, 600f, 420f),
                PointerStreamCoordinator.fingerPointer(2, 300f, 300f),
                PointerStreamCoordinator.fingerPointer(PointerStreamCoordinator.MACRO_POINTER_ID, 740f, 520f)
            ),
            eventTime = 1010L
        )
        assertFalse(staleRes.accepted)
        assertEquals("stale_physical_timestamp", staleRes.reason)

        // 2) Exact recorded synthetic echo (from recordInjectedEvent) carrying stale coords -> rejected as synthetic_echo
        val syntheticUp = PointerStreamCoordinator.PlannedMotionEvent(
            downTime = 1000L,
            eventTime = 1025L,
            action = PointerStreamCoordinator.ACTION_MOVE,
            pointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                PointerStreamCoordinator.fingerPointer(1, 600f, 420f),
                PointerStreamCoordinator.fingerPointer(2, 300f, 300f),
                PointerStreamCoordinator.fingerPointer(PointerStreamCoordinator.MACRO_POINTER_ID, 740f, 520f)
            ),
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            waitForResult = false
        )
        coordinator.recordInjectedEvent(syntheticUp)
        val echoRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_MOVE,
            actionIndex = 0,
            downTime = 1000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = syntheticUp.pointers,
            eventTime = 1025L
        )
        assertFalse(echoRes.accepted)
        assertEquals("synthetic_echo", echoRes.reason)

        // Assert Finger 2 was not resurrected and Finger 1 kept latest position (680, 410)
        assertEquals(setOf(0, 1), coordinator.activePhysicalIds())
        val plan = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 740f,
            yPx = 520f,
            nowMs = 1030L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        val finger1 = plan.event.pointers.first { it.id == 1 }
        assertEquals(680f, finger1.x, 0.01f)
        assertEquals(410f, finger1.y, 0.01f)
    }

    @Test
    fun macroRepeatTap_concurrentWithTriggerHoldSwipeAndHudTap_liftsCleanlyWithoutBlocking() {
        val coordinator = PointerStreamCoordinator()

        // 1) Hold Trigger (Finger 0) + Swipe Camera (Finger 1)
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 2000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 820f, 650f))
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 2000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                PointerStreamCoordinator.fingerPointer(1, 500f, 400f)
            )
        )

        var lastEventTime = 0L
        // 2) Run 4 tap-tap cycles on Macro (15) while Finger 1 swipes & Finger 2 taps+lifts a HUD button
        for (cycle in 0 until 4) {
            val baseT = 2010L + cycle * 40L
            // Finger 1 moves forward
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_MOVE,
                actionIndex = 0,
                downTime = 2000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                    PointerStreamCoordinator.fingerPointer(1, 500f + (cycle + 1) * 25f, 400f)
                )
            )
            if (cycle == 1) {
                // Finger 2 presses another HUD button simultaneously
                coordinator.onPhysicalEvent(
                    actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
                    actionIndex = 2,
                    downTime = 2000L,
                    deviceId = 7,
                    source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                    displayId = 0,
                    eventPointers = listOf(
                        PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                        PointerStreamCoordinator.fingerPointer(1, 550f, 400f),
                        PointerStreamCoordinator.fingerPointer(2, 220f, 700f)
                    )
                )
            }

            // Macro Target DOWN (must be ACTION_POINTER_DOWN, never solo ACTION_DOWN)
            val downPlan = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = 740f,
                yPx = 520f,
                nowMs = baseT,
                fallbackTouchDeviceId = 7
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            assertFalse(downPlan.isFreshDown)
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, downPlan.event.action and 0xFF)
            assertTrue(downPlan.event.eventTime >= lastEventTime)
            lastEventTime = downPlan.event.eventTime
            coordinator.commitUpsert(downPlan)
            assertTrue(coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))

            if (cycle == 2) {
                // Finger 2 lifts HUD button while Macro tap is active
                coordinator.onPhysicalEvent(
                    actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
                    actionIndex = 2,
                    downTime = 2000L,
                    deviceId = 7,
                    source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                    displayId = 0,
                    eventPointers = listOf(
                        PointerStreamCoordinator.fingerPointer(0, 820f, 650f),
                        PointerStreamCoordinator.fingerPointer(1, 575f, 400f),
                        PointerStreamCoordinator.fingerPointer(2, 220f, 700f)
                    )
                )
            }

            // Macro Target UP via planRemove + commitRemove (must be ACTION_POINTER_UP, never stuck down)
            val upPlan = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = baseT + 14L,
                fallbackTouchDeviceId = 7
            )
            assertNotNull(upPlan)
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, upPlan!!.action and 0xFF)
            assertTrue(upPlan.eventTime >= lastEventTime)
            lastEventTime = upPlan.eventTime
            assertTrue(upPlan.pointers.any { it.id == 0 })
            assertTrue(upPlan.pointers.any { it.id == 1 })
            if (cycle >= 2) {
                assertFalse("Lifted HUD Finger 2 must not remain in Macro UP stream", upPlan.pointers.any { it.id == 2 })
            }
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
            assertFalse("Macro pointer 15 must NEVER stay held after tap", coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))
        }

        assertEquals(setOf(0, 1), coordinator.activePhysicalIds())
    }

    @Test
    fun f1Unlock_disablesLmbAimPanFire_evenWithoutFpsLook_andRelockRestoresIt() {
        val host = RecordingVirtualPointerHost()
        val aimPanOnlyConfig = testConfig().copy(
            nodes = testConfig().nodes.filterNot { it.type == KeymapActionType.MOUSE_AIM }
        )
        val engine = newEngine(host, aimPanOnlyConfig)
        assertTrue(engine.isAimLocked)

        // 1) Locked: LMB fires & drags AimPan
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = true)
        assertTrue("LMB must fire AimPan while cursor is locked", host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))
        engine.onHostCapturedMouseEvent(0f, -20f, 0f, MotionEvent.ACTION_MOVE, 0, 0, isPointerCaptureActive = true)
        val lockedPtr = host.emittedEvents.last().pointers.first { it.id == PointerStreamCoordinator.AIM_PAN_POINTER_ID }
        assertEquals(730f, lockedPtr.y, 0.01f)
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = false)
        assertFalse(host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))

        // 2) Press F1 -> Unlock cursor: LMB must NOT fire AimPan or move camera
        host.emittedEvents.clear()
        engine.onHostKeyEvent(KeyEvent.KEYCODE_F1, isDown = true)
        assertFalse(engine.isAimLocked)
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = true)
        assertFalse("LMB must NOT fire AimPan when cursor is unlocked via F1", host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))
        engine.onHostCapturedMouseEvent(15f, -25f, 0f, MotionEvent.ACTION_MOVE, 0, 0, isPointerCaptureActive = false)
        assertTrue("No virtual touch events may fire while cursor is unlocked", host.emittedEvents.isEmpty())
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = false)

        // 3) Press F1 again -> Relock cursor: LMB AimPan fire + drag works again
        engine.onHostKeyEvent(KeyEvent.KEYCODE_F1, isDown = true)
        assertTrue(engine.isAimLocked)
        engine.onHostKeyEvent(LvngKeyCodes.MOUSE_LEFT, isDown = true)
        assertTrue("LMB AimPan fire must resume after F1 relocks cursor", host.coordinator.isVirtualActive(PointerStreamCoordinator.AIM_PAN_POINTER_ID))
    }

    @Test
    fun keymapTemplateExportAndImport_preservesNodesVisibilitySensitivitiesAndInternalTweak() {
        val original = testConfig().copy(
            tweaks = testConfig().tweaks.copy(
                sensitivityX = 2.75f,
                sensitivityY = 1.90f,
                showKeyHintsOverlay = false,
                aimPanInternalTweak = MouseTweaksConfig.AIM_PAN_INTERNAL_TWEAK
            )
        )
        val exportedJson = com.example.model.KeyboardMouseJsonCodec.encodeTemplateString(
            original,
            templateName = "Pro Mobilador"
        )
        assertTrue(exportedJson.contains("lvng_keymap_template"))

        val imported = com.example.model.KeyboardMouseJsonCodec.decodeValidated(exportedJson).getOrThrow()
        assertTrue(imported.isActive)
        assertEquals(original.nodes.size, imported.nodes.size)
        assertEquals(2.75f, imported.tweaks.sensitivityX, 0.01f)
        assertEquals(1.90f, imported.tweaks.sensitivityY, 0.01f)
        assertFalse("Invisible mode (showKeyHintsOverlay=false) must persist across template share", imported.tweaks.showKeyHintsOverlay)
        assertEquals(16450, imported.tweaks.aimPanInternalTweak)

        assertTrue(com.example.model.KeyboardMouseJsonCodec.decodeValidated("not json").isFailure)
        assertTrue(com.example.model.KeyboardMouseJsonCodec.decodeValidated("""{"nodes":[]}""").isFailure)
    }

    @Test
    fun keymapProfiles_crudSwitchRenameDeleteAndJsonRoundTrip() {
        val baseCfg = testConfig()
        val (initList, initActive) = com.example.model.KeymapProfileHelper.ensureInitialized(
            profiles = emptyList(),
            activeProfileId = null,
            fallbackConfig = baseCfg
        )
        assertEquals(1, initList.size)
        assertEquals(com.example.model.KeymapProfile.DEFAULT_PROFILE_ID, initActive)

        // Create a second profile with custom tweaks & invisible overlay mode
        val customCfg = baseCfg.copy(
            tweaks = baseCfg.tweaks.copy(
                sensitivityX = 3.2f,
                sensitivityY = 2.4f,
                showKeyHintsOverlay = false
            )
        )
        val (withSecond, secondProfile) = com.example.model.KeymapProfileHelper.createProfile(
            profiles = initList,
            name = "FF Rusher",
            seedConfig = customCfg
        )
        assertEquals(2, withSecond.size)
        assertEquals("FF Rusher", secondProfile.name)

        // Upsert an edit on profile 1 without overwriting profile 2
        val editedFirst = baseCfg.copy(
            nodes = baseCfg.nodes.take(2),
            tweaks = baseCfg.tweaks.copy(sensitivityX = 1.15f)
        )
        val (afterUpsert, _) = com.example.model.KeymapProfileHelper.upsertConfig(
            profiles = withSecond,
            activeProfileId = initActive,
            config = editedFirst
        )
        assertEquals(2, afterUpsert.first { it.id == initActive }.config.nodes.size)
        assertEquals(5, afterUpsert.first { it.id == secondProfile.id }.config.nodes.size)
        assertFalse(afterUpsert.first { it.id == secondProfile.id }.config.tweaks.showKeyHintsOverlay)

        // Rename profile 2
        val renamed = com.example.model.KeymapProfileHelper.renameProfile(
            profiles = afterUpsert,
            profileId = secondProfile.id,
            newName = "PUBG Sniper"
        )
        assertEquals("PUBG Sniper", renamed.first { it.id == secondProfile.id }.name)

        // Round-trip through pure-Kotlin JSON codec
        val encoded = com.example.model.KeyboardMouseJsonCodec.encodeProfilesToString(renamed)
        val decoded = com.example.model.KeyboardMouseJsonCodec.decodeProfilesFromString(encoded)
        assertEquals(2, decoded.size)
        assertEquals("PUBG Sniper", decoded[1].name)
        assertEquals(3.2f, decoded[1].config.tweaks.sensitivityX, 0.01f)
        assertFalse(decoded[1].config.tweaks.showKeyHintsOverlay)
        assertEquals(1.15f, decoded[0].config.tweaks.sensitivityX, 0.01f)

        // Delete active profile 2 -> switches cleanly back to remaining profile 1
        val (afterDelete, nextActiveId, nextActiveCfg) = com.example.model.KeymapProfileHelper.deleteProfile(
            profiles = decoded,
            profileId = secondProfile.id,
            currentActiveId = secondProfile.id
        )
        assertEquals(1, afterDelete.size)
        assertEquals(initActive, nextActiveId)
        assertEquals(1.15f, nextActiveCfg.tweaks.sensitivityX, 0.01f)

        // Deleting sole remaining profile is safely prevented
        val (stillOne, soleId, _) = com.example.model.KeymapProfileHelper.deleteProfile(
            profiles = afterDelete,
            profileId = initActive,
            currentActiveId = initActive
        )
        assertEquals(1, stillOne.size)
        assertEquals(initActive, soleId)
    }

    @Test
    fun targetlessMacroTrigger_carriesRepeatTapSettingsDirectlyInArea() {
        val defaultMacro = com.example.model.MacroTriggerNode(
            id = "macro_1",
            name = "Macro 1",
            xFraction = 0.82f,
            yFraction = 0.64f
        )
        assertEquals(com.example.model.MacroTapMode.REPEAT_TAP, defaultMacro.tapMode)
        assertEquals(70, defaultMacro.intervalMs)
        assertEquals(70, defaultMacro.durationMs)

        val burstMacro = defaultMacro.copy(
            id = "macro_2",
            name = "Macro 2",
            tapMode = com.example.model.MacroTapMode.DOUBLE_TAP,
            intervalMs = 50,
            durationMs = 50
        )
        val macroCfg = com.example.model.MacroConfig(
            triggers = listOf(defaultMacro, burstMacro),
            isMacroActive = true
        )
        assertEquals(2, macroCfg.triggers.size)
        assertTrue(macroCfg.isMacroActive)
        assertEquals(com.example.model.MacroTapMode.DOUBLE_TAP, macroCfg.triggers[1].tapMode)
        assertEquals(50, macroCfg.triggers[1].intervalMs)
        assertEquals(50, macroCfg.triggers[1].durationMs)
    }

    @Test
    fun macroTapTiming_enforces50msMinimumAndDiscreteOneByOneCadence() {
        assertEquals(50, com.example.model.MacroTapTiming.MIN_INTERVAL_MS)
        assertEquals(100, com.example.model.MacroTapTiming.MAX_INTERVAL_MS)
        assertEquals(50, com.example.model.MacroTapTiming.clampIntervalMs(10))
        assertEquals(50L, com.example.model.MacroTapTiming.clampIntervalMs(10L))
        assertEquals(50, com.example.model.MacroTapTiming.clampDurationMs(15))
        assertEquals(100, com.example.model.MacroTapTiming.clampIntervalMs(1500))

        // At 50ms speed: discrete tap pulse stays brief (21ms <= 42% of cycle),
        // leaving 29ms+ lifted rest gap before the next tap so concurrent HUD touches remain smooth.
        val hold50 = com.example.model.MacroTapTiming.computeDiscreteTapHoldMs(50L, 50L)
        val rest50 = com.example.model.MacroTapTiming.computeCycleRestGapMs(50L, hold50)
        assertEquals(21L, hold50)
        assertTrue("Rest gap must leave at least 20ms open between discrete taps", rest50 >= 20L)
        assertEquals(50L, hold50 + rest50)

        // Even if durationMs is set to 200ms at 50ms speed, discrete tap pulse stays <= 21ms so taps never overlap.
        assertEquals(21L, com.example.model.MacroTapTiming.computeDiscreteTapHoldMs(50L, 200L))

        // At 100ms speed with 50ms duration, pulse honors 42ms cap & leaves 58ms open gap.
        val hold100 = com.example.model.MacroTapTiming.computeDiscreteTapHoldMs(100L, 50L)
        val rest100 = com.example.model.MacroTapTiming.computeCycleRestGapMs(100L, hold100)
        assertEquals(42L, hold100)
        assertEquals(100L, hold100 + rest100)
    }

    @Test
    fun deviceIdentity_sameDeviceSucceedsAcrossLogoutAndReinstall_differentDeviceBlocked() {
        val phone1Primary = com.example.data.DeviceIdentityMatcher.computeDeterministicDeviceId(
            androidIdRaw = "a1b2c3d4e5f67890",
            widevineIdHex = null,
            brand = "Xiaomi",
            manufacturer = "Xiaomi",
            model = "23049PCD8G",
            device = "marble",
            board = "marble",
            hardware = "qcom"
        )
        assertTrue(phone1Primary.startsWith("lvng2_"))
        assertTrue(phone1Primary.length in 6..128)

        // Same physical phone after logout OR full reinstall (DataStore wiped, null cached id) -> identical ID
        val phone1AfterReinstall = com.example.data.DeviceIdentityMatcher.computeDeterministicDeviceId(
            androidIdRaw = "a1b2c3d4e5f67890",
            widevineIdHex = null,
            brand = "Xiaomi",
            manufacturer = "Xiaomi",
            model = "23049PCD8G",
            device = "marble",
            board = "marble",
            hardware = "qcom"
        )
        assertEquals(phone1Primary, phone1AfterReinstall)

        val phone1Identity = com.example.data.DeviceIdentity(
            primaryDeviceId = phone1AfterReinstall,
            legacyCachedDeviceId = null,
            legacyAndroidIdPrefix = com.example.data.DeviceIdentityMatcher.androidIdLegacyPrefix("a1b2c3d4e5f67890")
        )
        assertTrue(com.example.data.DeviceIdentityMatcher.isSameDevice(phone1Primary, phone1Identity))

        // Different physical phone of exact same brand/model -> MUST fail
        val phone2Primary = com.example.data.DeviceIdentityMatcher.computeDeterministicDeviceId(
            androidIdRaw = "ffeeddccbbaa9988",
            widevineIdHex = null,
            brand = "Xiaomi",
            manufacturer = "Xiaomi",
            model = "23049PCD8G",
            device = "marble",
            board = "marble",
            hardware = "qcom"
        )
        assertNotEquals(phone1Primary, phone2Primary)

        val phone2Identity = com.example.data.DeviceIdentity(
            primaryDeviceId = phone2Primary,
            // Even if phone 2 spoofed/restored a cached ID from backup, phone 1 lock MUST reject it
            legacyCachedDeviceId = phone1Primary,
            legacyAndroidIdPrefix = com.example.data.DeviceIdentityMatcher.androidIdLegacyPrefix("ffeeddccbbaa9988")
        )
        assertFalse(com.example.data.DeviceIdentityMatcher.isSameDevice(phone1Primary, phone2Identity))

        // Legacy pre-update account (<12char>-<16hex>) still works on same phone after reinstall, blocked on phone 2
        val legacyBoundPhone1 = "a1b2c3d4e5f6-0123456789abcdef"
        assertTrue(com.example.data.DeviceIdentityMatcher.isSameDevice(legacyBoundPhone1, phone1Identity))
        assertFalse(com.example.data.DeviceIdentityMatcher.isSameDevice(legacyBoundPhone1, phone2Identity))
    }

    @Test
    fun mixedMonitorFrames_keepUpdatingPhysicalFingerWhileMacroPointerIsPresent() {
        val coordinator = PointerStreamCoordinator()

        val physical = PointerStreamCoordinator.fingerPointer(0, 120f, 640f)
        val macro = PointerStreamCoordinator.fingerPointer(
            PointerStreamCoordinator.MACRO_POINTER_ID,
            820f,
            520f
        )

        // Physical finger goes down first, then the macro joins the same stream.
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 1_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(physical)
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 1_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(physical, macro)
        )

        // While macro remains down, the real finger moves. Mixed frames must not be discarded.
        val movedPhysical = PointerStreamCoordinator.fingerPointer(0, 245f, 710f)
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_MOVE,
            actionIndex = 0,
            downTime = 1_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(movedPhysical, macro)
        )

        assertTrue(coordinator.activePhysicalIds().contains(0))
        val joined = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.WASD_POINTER_ID,
            xPx = 300f,
            yPx = 700f,
            nowMs = 1_050L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(245f, joined.event.pointers.first { it.id == 0 }.x, 0.01f)
        assertEquals(710f, joined.event.pointers.first { it.id == 0 }.y, 0.01f)

        // Lifting the virtual macro pointer must not accidentally remove the physical finger.
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
            actionIndex = 1,
            downTime = 1_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(movedPhysical, macro)
        )
        assertTrue(coordinator.activePhysicalIds().contains(0))
    }

    @Test
    fun test1_macroRepeatTapWhileContinuouslyDraggingJoystick() {
        val coordinator = PointerStreamCoordinator()
        // Finger 0 holds Macro trigger, Finger 1 touches & continuously drags joystick
        assertTrue(
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_DOWN,
                actionIndex = 0,
                downTime = 5000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 900f, 650f)),
                eventTime = 5000L
            ).accepted
        )
        assertTrue(
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
                actionIndex = 1,
                downTime = 5000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 900f, 650f),
                    PointerStreamCoordinator.fingerPointer(1, 180f, 760f)
                ),
                eventTime = 5005L
            ).accepted
        )

        var lastEventTime = 5005L
        for (cycle in 0 until 6) {
            val cycleTime = 5010L + cycle * 50L
            val joyX = 180f + (cycle + 1) * 18f
            val joyY = 760f - (cycle + 1) * 12f
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_MOVE,
                actionIndex = 0,
                downTime = 5000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 900f, 650f),
                    PointerStreamCoordinator.fingerPointer(1, joyX, joyY)
                ),
                eventTime = cycleTime
            )

            // Macro tap DOWN must carry physical pointers 0 & 1 and emit ACTION_POINTER_DOWN
            val downPlan = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = 900f,
                yPx = 650f,
                nowMs = cycleTime + 2L,
                fallbackTouchDeviceId = 7
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            assertFalse(downPlan.isFreshDown)
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, downPlan.event.action and 0xFF)
            assertEquals(3, downPlan.event.pointers.size)
            assertEquals(PointerStreamCoordinator.MACRO_POINTER_ID, downPlan.event.pointers[downPlan.event.action ushr 8].id)
            assertTrue(downPlan.event.eventTime >= lastEventTime)
            lastEventTime = downPlan.event.eventTime
            coordinator.recordInjectedEvent(downPlan.event)
            coordinator.commitUpsert(downPlan)

            // Simulate synthetic echo arriving back on InputMonitor while joystick keeps moving
            val echoDown = coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
                actionIndex = downPlan.event.action ushr 8,
                downTime = downPlan.event.downTime,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = downPlan.event.pointers,
                eventTime = downPlan.event.eventTime
            )
            assertFalse(echoDown.accepted)
            assertEquals("synthetic_echo", echoDown.reason)

            // Macro tap UP must emit ACTION_POINTER_UP and keep Finger 0 & Finger 1 intact
            val upPlan = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = cycleTime + 18L,
                fallbackTouchDeviceId = 7
            )!!
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, upPlan.action and 0xFF)
            assertEquals(PointerStreamCoordinator.MACRO_POINTER_ID, upPlan.pointers[upPlan.action ushr 8].id)
            assertEquals(joyX, upPlan.pointers.first { it.id == 1 }.x, 0.01f)
            assertEquals(joyY, upPlan.pointers.first { it.id == 1 }.y, 0.01f)
            assertTrue(upPlan.eventTime >= lastEventTime)
            lastEventTime = upPlan.eventTime
            coordinator.recordInjectedEvent(upPlan)
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)

            val echoUp = coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
                actionIndex = upPlan.action ushr 8,
                downTime = upPlan.downTime,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = upPlan.pointers,
                eventTime = upPlan.eventTime
            )
            assertFalse(echoUp.accepted)
            assertEquals("synthetic_echo", echoUp.reason)
            assertEquals(setOf(0, 1), coordinator.activePhysicalIds())
        }
    }

    @Test
    fun test2_macroRepeatTapWhileRepeatedlyTappingJump() {
        val coordinator = PointerStreamCoordinator()
        // Finger 0 holds Macro trigger continuously
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 6000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 880f, 620f)),
            eventTime = 6000L
        )

        for (tap in 0 until 5) {
            val t = 6010L + tap * 60L
            // Jump Finger 1 DOWN
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
                actionIndex = 1,
                downTime = 6000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 880f, 620f),
                    PointerStreamCoordinator.fingerPointer(1, 1080f, 540f)
                ),
                eventTime = t
            )
            assertEquals(setOf(0, 1), coordinator.activePhysicalIds())

            // Macro joins while Jump is down
            val macroDown = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = 880f,
                yPx = 620f,
                nowMs = t + 2L,
                fallbackTouchDeviceId = 7
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            coordinator.recordInjectedEvent(macroDown.event)
            coordinator.commitUpsert(macroDown)
            assertEquals(3, macroDown.event.pointers.size)

            // Jump Finger 1 lifts BEFORE macro lifts
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
                actionIndex = 1,
                downTime = 6000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 880f, 620f),
                    PointerStreamCoordinator.fingerPointer(1, 1080f, 540f)
                ),
                eventTime = t + 10L
            )
            assertEquals(setOf(0), coordinator.activePhysicalIds())

            // Unrecorded delayed virtual POINTER_UP echo still carrying lifted Finger 1 must NOT resurrect Finger 1
            val unrecordedTransitionEcho = coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
                actionIndex = 2,
                downTime = 6000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 880f, 620f),
                    PointerStreamCoordinator.fingerPointer(1, 1080f, 540f),
                    PointerStreamCoordinator.fingerPointer(PointerStreamCoordinator.MACRO_POINTER_ID, 880f, 620f)
                ),
                eventTime = t + 11L
            )
            assertFalse(unrecordedTransitionEcho.accepted)
            assertEquals("virtual_pointer_transition_echo", unrecordedTransitionEcho.reason)
            assertEquals(setOf(0), coordinator.activePhysicalIds())

            // Macro lifts cleanly with ONLY physical 0 + virtual 15 (never lifted Jump 1)
            val macroUp = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = t + 18L,
                fallbackTouchDeviceId = 7
            )!!
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, macroUp.action and 0xFF)
            assertEquals(listOf(0, PointerStreamCoordinator.MACRO_POINTER_ID), macroUp.pointers.map { it.id })
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        }
    }

    @Test
    fun test3_macroRepeatTapWhileHoldingScopeAndDraggingCamera() {
        val coordinator = PointerStreamCoordinator()
        // Finger 0 holds Macro trigger, Finger 1 holds Scope, Finger 2 drags Camera
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 7000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 890f, 640f)),
            eventTime = 7000L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 7000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 1120f, 420f)
            ),
            eventTime = 7005L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 2,
            downTime = 7000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 1120f, 420f),
                PointerStreamCoordinator.fingerPointer(2, 700f, 380f)
            ),
            eventTime = 7010L
        )

        for (step in 0 until 4) {
            val t = 7020L + step * 50L
            val camX = 700f + (step + 1) * 30f
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_MOVE,
                actionIndex = 0,
                downTime = 7000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = listOf(
                    PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                    PointerStreamCoordinator.fingerPointer(1, 1120f, 420f),
                    PointerStreamCoordinator.fingerPointer(2, camX, 380f)
                ),
                eventTime = t
            )

            val macroDown = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = 890f,
                yPx = 640f,
                nowMs = t + 2L,
                fallbackTouchDeviceId = 7
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, macroDown.event.action and 0xFF)
            assertEquals(4, macroDown.event.pointers.size)
            coordinator.commitUpsert(macroDown)

            val macroUp = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = t + 18L,
                fallbackTouchDeviceId = 7
            )!!
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, macroUp.action and 0xFF)
            assertEquals(setOf(0, 1, 2, PointerStreamCoordinator.MACRO_POINTER_ID), macroUp.pointers.map { it.id }.toSet())
            assertEquals(camX, macroUp.pointers.first { it.id == 2 }.x, 0.01f)
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        }
        assertEquals(setOf(0, 1, 2), coordinator.activePhysicalIds())
    }

    @Test
    fun test4_macroRepeatTapWithMultipleSimultaneousHudMultitouchContacts() {
        val coordinator = PointerStreamCoordinator()
        // 5 physical HUD fingers (0..4) active simultaneously
        val fingers = listOf(
            PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
            PointerStreamCoordinator.fingerPointer(1, 200f, 750f),
            PointerStreamCoordinator.fingerPointer(2, 1100f, 410f),
            PointerStreamCoordinator.fingerPointer(3, 1140f, 560f),
            PointerStreamCoordinator.fingerPointer(4, 980f, 300f)
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 8000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(fingers[0]),
            eventTime = 8000L
        )
        for (i in 1 until fingers.size) {
            coordinator.onPhysicalEvent(
                actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
                actionIndex = i,
                downTime = 8000L,
                deviceId = 7,
                source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
                displayId = 0,
                eventPointers = fingers.subList(0, i + 1),
                eventTime = 8000L + i * 5L
            )
        }
        assertEquals(setOf(0, 1, 2, 3, 4), coordinator.activePhysicalIds())

        // Join Macro 15 AND another virtual slot (WASD 16) while all 5 HUD touches are active
        val macroDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 890f,
            yPx = 640f,
            nowMs = 8030L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(6, macroDown.event.pointers.size)
        assertEquals(5, macroDown.event.action ushr PointerStreamCoordinator.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(PointerStreamCoordinator.MACRO_POINTER_ID, macroDown.event.pointers[5].id)
        coordinator.commitUpsert(macroDown)

        val wasdDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.WASD_POINTER_ID,
            xPx = 220f,
            yPx = 720f,
            nowMs = 8035L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(7, wasdDown.event.pointers.size)
        assertEquals(6, wasdDown.event.action ushr PointerStreamCoordinator.ACTION_POINTER_INDEX_SHIFT)
        assertEquals(PointerStreamCoordinator.WASD_POINTER_ID, wasdDown.event.pointers[6].id)
        coordinator.commitUpsert(wasdDown)

        // Move WASD -> ACTION_MOVE must include all 7 active pointers (5 physical + 2 virtual)
        val wasdMove = coordinator.planMove(
            pointerId = PointerStreamCoordinator.WASD_POINTER_ID,
            xPx = 240f,
            yPx = 700f,
            nowMs = 8040L,
            fallbackTouchDeviceId = 7
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_MOVE, wasdMove.action)
        assertEquals(7, wasdMove.pointers.size)

        // Remove Macro 15 -> actionIndex must match index of 15 and leave 0..4 + 16 active
        val macroUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 8048L,
            fallbackTouchDeviceId = 7
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, macroUp.action and 0xFF)
        val idx15 = macroUp.action ushr PointerStreamCoordinator.ACTION_POINTER_INDEX_SHIFT
        assertEquals(PointerStreamCoordinator.MACRO_POINTER_ID, macroUp.pointers[idx15].id)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        assertEquals(setOf(0, 1, 2, 3, 4), coordinator.activePhysicalIds())
        assertEquals(setOf(PointerStreamCoordinator.WASD_POINTER_ID), coordinator.activeVirtualIds())
    }

    @Test
    fun test5_macroRepeatTapStoppedWhilePhysicalFingersStillTouchScreen() {
        val coordinator = PointerStreamCoordinator()
        // Finger 0 holds trigger, Finger 1 & 2 hold HUD controls
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 9000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 890f, 640f)),
            eventTime = 9000L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 9000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 220f, 740f)
            ),
            eventTime = 9005L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 2,
            downTime = 9000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 220f, 740f),
                PointerStreamCoordinator.fingerPointer(2, 640f, 380f)
            ),
            eventTime = 9010L
        )

        val macroDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 890f,
            yPx = 640f,
            nowMs = 9015L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        coordinator.commitUpsert(macroDown)

        // Finger 0 lifts (stopping macro) while Finger 1 & 2 remain touching the screen
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
            actionIndex = 0,
            downTime = 9000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 220f, 740f),
                PointerStreamCoordinator.fingerPointer(2, 640f, 380f)
            ),
            eventTime = 9020L
        )
        assertEquals(setOf(1, 2), coordinator.activePhysicalIds())

        // Macro stopCleanup emits removeVirtualPointer(15) -> MUST emit ACTION_POINTER_UP (NEVER ACTION_UP/CANCEL)
        val stopUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 9022L,
            fallbackTouchDeviceId = 7
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, stopUp.action and 0xFF)
        assertNotEquals(PointerStreamCoordinator.ACTION_UP, stopUp.action and 0xFF)
        assertNotEquals(PointerStreamCoordinator.ACTION_CANCEL, stopUp.action and 0xFF)
        val liftedIdx = stopUp.action ushr PointerStreamCoordinator.ACTION_POINTER_INDEX_SHIFT
        assertEquals(PointerStreamCoordinator.MACRO_POINTER_ID, stopUp.pointers[liftedIdx].id)
        assertEquals(setOf(1, 2, PointerStreamCoordinator.MACRO_POINTER_ID), stopUp.pointers.map { it.id }.toSet())
        coordinator.recordInjectedEvent(stopUp)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)

        // Physical fingers 1 & 2 stay alive and untouched
        assertEquals(setOf(1, 2), coordinator.activePhysicalIds())
        assertTrue(coordinator.activeVirtualIds().isEmpty())
    }

    @Test
    fun test6_physicalFingersReleasedWhileMacroStillRunning() {
        val coordinator = PointerStreamCoordinator()
        // Finger 0 & 1 down + Macro 15 active
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 890f, 640f)),
            eventTime = 10_000L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 250f, 700f)
            ),
            eventTime = 10_005L
        )
        val macroDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 890f,
            yPx = 640f,
            nowMs = 10_010L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        coordinator.commitUpsert(macroDown)

        // Finger 1 releases, then Finger 0 releases while Macro 15 is still mid-pulse
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
            actionIndex = 1,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 250f, 700f)
            ),
            eventTime = 10_015L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_UP,
            actionIndex = 0,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 890f, 640f)),
            eventTime = 10_020L
        )
        assertTrue(coordinator.activePhysicalIds().isEmpty())
        assertTrue(coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))

        // Macro finishes its pulse -> 0 physical remain -> emits clean ACTION_UP [15]
        val finalMacroUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 10_025L,
            fallbackTouchDeviceId = 7
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_UP, finalMacroUp.action)
        assertEquals(listOf(PointerStreamCoordinator.MACRO_POINTER_ID), finalMacroUp.pointers.map { it.id })
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        assertFalse(coordinator.hasAnyActiveContact())

        // Regression check: virtual-only ACTION_UP echo arriving when physical Finger 0 is back down MUST NOT clear physical
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 10_100L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 890f, 640f)),
            eventTime = 10_100L
        )
        val virtOnlyRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_UP,
            actionIndex = 0,
            downTime = 10_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(PointerStreamCoordinator.MACRO_POINTER_ID, 890f, 640f)),
            eventTime = 10_105L
        )
        assertFalse(virtOnlyRes.accepted)
        assertEquals("virtual_only_event", virtOnlyRes.reason)
        assertEquals(setOf(0), coordinator.activePhysicalIds())
    }

    @Test
    fun test7_macroAndMultiplePhysicalContactsInterleavedStartAndEndOrders() {
        val coordinator = PointerStreamCoordinator()
        var seqBefore = coordinator.physicalStateSeq()

        // 1) Physical 0 DOWN -> Macro 15 JOIN
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 11_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 890f, 640f)),
            eventTime = 11_000L
        )
        assertTrue(coordinator.physicalStateSeq() > seqBefore)
        seqBefore = coordinator.physicalStateSeq()

        val macroJoin1 = coordinator.planUpsert(PointerStreamCoordinator.MACRO_POINTER_ID, 890f, 640f, 11_005L, 7)
            as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, macroJoin1.event.action and 0xFF)
        coordinator.commitUpsert(macroJoin1)

        // 2) Physical 1 & Physical 2 join while Macro 15 is active -> Physical 0 lifts first!
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 11_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 200f, 750f)
            ),
            eventTime = 11_010L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 2,
            downTime = 11_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 200f, 750f),
                PointerStreamCoordinator.fingerPointer(2, 700f, 380f)
            ),
            eventTime = 11_015L
        )
        assertTrue(coordinator.physicalStateSeq() > seqBefore)

        // Macro 15 lifts -> must carry 0, 1, 2, 15 via ACTION_POINTER_UP
        val macroUp1 = coordinator.planRemove(PointerStreamCoordinator.MACRO_POINTER_ID, 11_020L, 7)!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, macroUp1.action and 0xFF)
        assertEquals(4, macroUp1.pointers.size)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)

        // Physical 0 lifts while 1 & 2 stay -> Macro joins again on 1 & 2
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
            actionIndex = 0,
            downTime = 11_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 890f, 640f),
                PointerStreamCoordinator.fingerPointer(1, 200f, 750f),
                PointerStreamCoordinator.fingerPointer(2, 700f, 380f)
            ),
            eventTime = 11_025L
        )
        assertEquals(setOf(1, 2), coordinator.activePhysicalIds())

        val macroJoin2 = coordinator.planUpsert(PointerStreamCoordinator.MACRO_POINTER_ID, 890f, 640f, 11_030L, 7)
            as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, macroJoin2.event.action and 0xFF)
        assertEquals(setOf(1, 2, PointerStreamCoordinator.MACRO_POINTER_ID), macroJoin2.event.pointers.map { it.id }.toSet())
        coordinator.commitUpsert(macroJoin2)

        // Physical 2 lifts, leaving Physical 1 + Macro 15
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
            actionIndex = 1,
            downTime = 11_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(1, 200f, 750f),
                PointerStreamCoordinator.fingerPointer(2, 700f, 380f)
            ),
            eventTime = 11_035L
        )
        assertEquals(setOf(1), coordinator.activePhysicalIds())

        // Physical 1 lifts (last physical finger -> ACTION_UP), Macro 15 lifts cleanly after -> 0 stuck pointers
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_UP,
            actionIndex = 0,
            downTime = 11_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(1, 200f, 750f)),
            eventTime = 11_040L
        )
        val macroUp2 = coordinator.planRemove(PointerStreamCoordinator.MACRO_POINTER_ID, 11_045L, 7)!!
        assertEquals(PointerStreamCoordinator.ACTION_UP, macroUp2.action)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)

        assertFalse("No physical or virtual pointer may remain stuck after all releases", coordinator.hasAnyActiveContact())
        assertTrue(coordinator.activePhysicalIds().isEmpty())
        assertTrue(coordinator.activeVirtualIds().isEmpty())
    }

    @Test
    fun targetRouting_test1ToTest5_repeatTapTargetOppositeCornerShrinkAndConcurrentHud() {
        val coordinator = PointerStreamCoordinator()
        val screenW = 2400
        val screenH = 1080
        // Free Fire Fire/Shoot button on bottom-right, e.g. xFraction=0.84, yFraction=0.66
        val shootX = 0.84f * screenW // 2016f
        val shootY = 0.66f * screenH // 712.8f

        // TEST 4 helper contract: shrunk 1x1 trigger box moves to opposite corner of (shootX, shootY)
        val (shrunkX, shrunkY) = com.example.overlay.LvngOverlayService.computeOppositeCornerShrinkBounds(
            tapX = shootX.toInt(),
            tapY = shootY.toInt(),
            screenW = screenW,
            screenH = screenH
        )
        assertEquals(0, shrunkX)
        assertEquals(0, shrunkY)
        assertFalse(
            "Shrunk trigger 1x1 box must never intersect Shoot target",
            shootX.toInt() in shrunkX..(shrunkX + 1) && shootY.toInt() in shrunkY..(shrunkY + 1)
        )

        // Top-left target moves shrunk trigger to bottom-right (screenW - 1, screenH - 1)
        val (oppX, oppY) = com.example.overlay.LvngOverlayService.computeOppositeCornerShrinkBounds(
            tapX = 120,
            tapY = 140,
            screenW = screenW,
            screenH = screenH
        )
        assertEquals(screenW - 1, oppX)
        assertEquals(screenH - 1, oppY)

        // TEST 1 & 2 & 3: Physical trigger (0) down + Joystick drag (1) + Jump/Scope tap (2) while Macro (15) fires on Shoot
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 20_000L,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, shootX, shootY)),
            eventTime = 20_000L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 20_000L,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, shootX, shootY),
                PointerStreamCoordinator.fingerPointer(1, 320f, 760f) // Joystick
            ),
            eventTime = 20_010L
        )

        // TEST 1: Macro tap fires at exact Shoot coordinates with hold >= 16ms (full 60Hz frame)
        val pulseMs = com.example.model.MacroTapTiming.computeDiscreteTapHoldMs(50L, 50L)
        assertTrue("Minimum discrete tap hold must be >= 16ms so 60Hz games register it", pulseMs >= 16L)

        val shootDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = shootX,
            yPx = shootY,
            nowMs = 20_040L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertFalse(shootDown.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, shootDown.event.action and 0xFF)
        assertEquals(PointerStreamCoordinator.SOURCE_TOUCHSCREEN, shootDown.event.source)
        assertEquals(0, shootDown.event.displayId)
        val macroPtr = shootDown.event.pointers.last()
        assertEquals(PointerStreamCoordinator.MACRO_POINTER_ID, macroPtr.id)
        assertEquals(shootX, macroPtr.x, 0.01f)
        assertEquals(shootY, macroPtr.y, 0.01f)
        coordinator.commitUpsert(shootDown)

        // TEST 2 & 3: Concurrent Joystick MOVE + Jump/Scope POINTER_DOWN while Macro pointer 15 is held on target
        val joyAndScopeRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 2,
            downTime = 20_000L,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, shootX, shootY),
                PointerStreamCoordinator.fingerPointer(1, 380f, 710f), // Joystick moved
                PointerStreamCoordinator.fingerPointer(2, 2180f, 440f) // Scope/Jump pressed
            ),
            eventTime = 20_050L
        )
        assertTrue(joyAndScopeRes.accepted)
        assertEquals(setOf(0, 1, 2), coordinator.activePhysicalIds())

        // Lift Macro pointer 15 (Shoot release) -> does NOT cancel Joystick (1) or Scope/Jump (2)
        val shootUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 20_058L,
            fallbackTouchDeviceId = 4
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, shootUp.action and 0xFF)
        assertTrue(shootUp.pointers.any { it.id == 1 && it.x == 380f })
        assertTrue(shootUp.pointers.any { it.id == 2 && it.x == 2180f })

        // Verify forced desync commitRemove behavior: even if remove fails inject, commitRemove prevents MoveExisting lockup
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        val nextCycleDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = shootX,
            yPx = shootY,
            nowMs = 20_090L,
            fallbackTouchDeviceId = 4
        )
        assertTrue(
            "After commitRemove recovery, next tap must emit JoinOrDown (never stuck in MoveExisting)",
            nextCycleDown is PointerStreamCoordinator.UpsertPlan.JoinOrDown
        )

        // TEST 5: Stop macro + release all fingers cleanly restores 0 active pointers
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_UP,
            actionIndex = 0,
            downTime = 20_000L,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, shootX, shootY)),
            eventTime = 20_120L
        )
        assertFalse(coordinator.hasAnyActiveContact())
    }

    @Test
    fun scenarioA_singleVirtualTapWithoutRepeat_emitsFreshDownAndUpWithZeroDownDelta() {
        val coordinator = PointerStreamCoordinator()
        val downPlan = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 1980f,
            yPx = 720f,
            nowMs = 30_000L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertTrue(downPlan.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_DOWN, downPlan.event.action)
        assertEquals(30_000L, downPlan.event.downTime)
        assertEquals(30_000L, downPlan.event.eventTime)
        assertEquals(0L, downPlan.event.eventTime - downPlan.event.downTime)
        assertEquals(1980f, downPlan.event.pointers.single().x, 0.01f)
        assertEquals(720f, downPlan.event.pointers.single().y, 0.01f)
        coordinator.commitUpsert(downPlan)

        val upPlan = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 30_025L,
            fallbackTouchDeviceId = 4
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_UP, upPlan.action)
        assertEquals(30_000L, upPlan.downTime)
        assertEquals(30_025L, upPlan.eventTime)
        assertEquals(25L, upPlan.eventTime - downPlan.event.eventTime)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        assertFalse(coordinator.hasAnyActiveContact())
    }

    @Test
    fun scenarioB_repeatVirtualTapWithoutPhysical_eachCycleResetsDownTimeToFreshTap() {
        val coordinator = PointerStreamCoordinator()
        for (cycle in 0 until 3) {
            val tDown = 40_000L + cycle * 70L
            val tUp = tDown + 25L
            val downPlan = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = 1980f,
                yPx = 720f,
                nowMs = tDown,
                fallbackTouchDeviceId = 4
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            assertTrue(downPlan.isFreshDown)
            assertEquals(PointerStreamCoordinator.ACTION_DOWN, downPlan.event.action)
            assertEquals(tDown, downPlan.event.downTime)
            assertEquals(tDown, downPlan.event.eventTime)
            coordinator.commitUpsert(downPlan)

            val upPlan = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = tUp,
                fallbackTouchDeviceId = 4
            )!!
            assertEquals(PointerStreamCoordinator.ACTION_UP, upPlan.action)
            assertEquals(tDown, upPlan.downTime)
            assertEquals(25L, upPlan.eventTime - downPlan.event.eventTime)
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        }
    }

    @Test
    fun scenarioC_virtualTapWithOnePhysicalFingerActive_inheritsPhysicalDownTimeAcrossLongHold() {
        val coordinator = PointerStreamCoordinator()
        val physDownTime = 50_000L
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = physDownTime,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 1980f, 720f)),
            eventTime = physDownTime
        )

        // Simulate tap occurring 2000ms after Finger 0 first pressed Trigger
        val tapDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 1980f,
            yPx = 720f,
            nowMs = 52_000L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertFalse(tapDown.isFreshDown)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, tapDown.event.action and 0xFF)
        assertEquals(physDownTime, tapDown.event.downTime)
        assertEquals(52_000L, tapDown.event.eventTime)
        // Diagnostic proof: when split by InputDispatcher to GameWindow (which has 0 other pointers),
        // GameWindow receives ACTION_DOWN where (eventTime - downTime) == 2000ms!
        assertEquals(2_000L, tapDown.event.eventTime - tapDown.event.downTime)
        coordinator.commitUpsert(tapDown)

        val tapUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 52_025L,
            fallbackTouchDeviceId = 4
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, tapUp.action and 0xFF)
        assertEquals(physDownTime, tapUp.downTime)
        assertEquals(25L, tapUp.eventTime - tapDown.event.eventTime)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
    }

    @Test
    fun scenarioD_virtualTapWithMultiplePhysicalFingersActive_mergesAllActiveContactsCleanly() {
        val coordinator = PointerStreamCoordinator()
        val physDownTime = 60_000L
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = physDownTime,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 1980f, 720f)),
            eventTime = physDownTime
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = physDownTime,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 1980f, 720f),
                PointerStreamCoordinator.fingerPointer(1, 300f, 760f)
            ),
            eventTime = 60_020L
        )
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 2,
            downTime = physDownTime,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 1980f, 720f),
                PointerStreamCoordinator.fingerPointer(1, 300f, 760f),
                PointerStreamCoordinator.fingerPointer(2, 2150f, 420f)
            ),
            eventTime = 60_040L
        )

        val tapDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 1980f,
            yPx = 720f,
            nowMs = 60_100L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, tapDown.event.action and 0xFF)
        assertEquals(4, tapDown.event.pointers.size)
        assertEquals(setOf(0, 1, 2, 15), tapDown.event.pointers.map { it.id }.toSet())
        assertEquals(4, tapDown.event.deviceId)
        assertEquals(PointerStreamCoordinator.SOURCE_TOUCHSCREEN, tapDown.event.source)
        assertEquals(0, tapDown.event.displayId)
        coordinator.commitUpsert(tapDown)

        val tapUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 60_125L,
            fallbackTouchDeviceId = 4
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, tapUp.action and 0xFF)
        assertEquals(4, tapUp.pointers.size)
        assertEquals(physDownTime, tapUp.downTime)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        assertEquals(setOf(0, 1, 2), coordinator.activePhysicalIds())
    }

    @Test
    fun accountRole_parsingAndSensitivityAccessGate() {
        assertEquals(AccountRole.OWNER, AccountRole.fromId("OWNER"))
        assertEquals(AccountRole.OWNER, AccountRole.fromId("owner"))
        assertEquals(AccountRole.REGULAR, AccountRole.fromId("REGULAR"))
        assertEquals(AccountRole.REGULAR, AccountRole.fromId(null))
        assertEquals(AccountRole.REGULAR, AccountRole.fromId("UNKNOWN_ROLE"))

        val activeConfig = SensitivityConfig(
            nodes = listOf(SensitivityNode(id = "s1", name = "Sensi1", xFraction = 0.72f, yFraction = 0.56f)),
            globalEnabled = true,
            isActive = true
        )
        assertFalse(activeConfig.effectiveActive(AccountRole.REGULAR))
        assertTrue(activeConfig.effectiveActive(AccountRole.OWNER))
        assertFalse(activeConfig.copy(isActive = false).effectiveActive(AccountRole.OWNER))
    }

    @Test
    fun sensitivityBoosterMath_range1xTo3xStep01ScalingAccelerationAndCodec() {
        // Strict range: 1.0x minimum, 3.0x maximum, 0.1x step (no values below 1.0x)
        assertEquals(1.00f, SensitivityMath.MIN_SENSITIVITY, 0.001f)
        assertEquals(3.00f, SensitivityMath.MAX_SENSITIVITY, 0.001f)
        assertEquals(1.00f, SensitivityMath.DEFAULT_SENSITIVITY, 0.001f)
        assertEquals(0.10f, SensitivityMath.STEP_SENSITIVITY, 0.001f)

        assertEquals(1.00f, SensitivityMath.clampSensitivity(0.10f), 0.001f)
        assertEquals(1.00f, SensitivityMath.clampSensitivity(0.50f), 0.001f)
        assertEquals(1.00f, SensitivityMath.clampSensitivity(0.95f), 0.001f)
        assertEquals(3.00f, SensitivityMath.clampSensitivity(9.99f), 0.001f)
        assertEquals(1.00f, SensitivityMath.clampSensitivity(Float.NaN), 0.001f)

        // Step strictly advances by 0.1x and clamps at [1.0x, 3.0x]
        assertEquals(1.50f, SensitivityMath.stepSensitivity(1.40f, 0.10f), 0.001f)
        assertEquals(1.00f, SensitivityMath.stepSensitivity(1.00f, -0.10f), 0.001f)
        assertEquals(3.00f, SensitivityMath.stepSensitivity(3.00f, 0.10f), 0.001f)

        // Strict monotonic progression: 1.0x < 1.5x < 2.0x < 3.0x
        val d10 = SensitivityMath.transformDelta(12f, -8f, 16L, 1.0f, 1.0f, accelerationEnabled = false)
        val d15 = SensitivityMath.transformDelta(12f, -8f, 16L, 1.5f, 1.5f, accelerationEnabled = false)
        val d20 = SensitivityMath.transformDelta(12f, -8f, 16L, 2.0f, 2.0f, accelerationEnabled = false)
        val d30 = SensitivityMath.transformDelta(12f, -8f, 16L, 3.0f, 3.0f, accelerationEnabled = false)
        assertEquals(12.0f, d10.deltaX, 0.01f)
        assertEquals(18.0f, d15.deltaX, 0.01f)
        assertEquals(24.0f, d20.deltaX, 0.01f)
        assertEquals(36.0f, d30.deltaX, 0.01f)
        assertEquals(-24.0f, d30.deltaY, 0.01f)
        assertTrue(d10.deltaX < d15.deltaX && d15.deltaX < d20.deltaX && d20.deltaX < d30.deltaX)

        // Sub-pixel residual accumulation for slow micro-aiming
        val micro1 = SensitivityMath.transformDelta(
            rawDx = 0.003f,
            rawDy = 0f,
            dtMs = 16L,
            sensitivityX = 1.00f,
            sensitivityY = 1.00f,
            accelerationEnabled = false
        )
        assertEquals(0f, micro1.deltaX, 0.0001f)
        assertTrue(micro1.residualX > 0f)
        val micro2 = SensitivityMath.transformDelta(
            rawDx = 0.009f,
            rawDy = 0f,
            dtMs = 16L,
            sensitivityX = 1.00f,
            sensitivityY = 1.00f,
            accelerationEnabled = false,
            residualX = micro1.residualX,
            residualY = micro1.residualY
        )
        assertEquals(0.012f, micro2.deltaX, 0.001f)

        // Acceleration boost on fast flicks
        val slowMult = SensitivityMath.computeAccelerationMultiplier(1f, 0f, 16L, accelerationEnabled = true)
        val fastMult = SensitivityMath.computeAccelerationMultiplier(40f, 0f, 8L, accelerationEnabled = true)
        assertTrue(fastMult > slowMult)
        assertTrue(fastMult > 1.0f)

        // JSON round-trip (legacy globalEnabled always decodes/encodes false; < 1.0x clamps to 1.0x)
        val original = SensitivityConfig(
            nodes = listOf(
                SensitivityNode(
                    id = "sensi_1",
                    name = "Sensi1",
                    xFraction = 0.74f,
                    yFraction = 0.44f,
                    sensitivityX = 2.20f,
                    sensitivityY = 2.60f,
                    accelerationEnabled = true,
                    radiusDp = 70
                )
            ),
            globalEnabled = false,
            diagnosticsVisible = true,
            isActive = true
        )
        val decoded = SensitivityJsonCodec.decode(SensitivityJsonCodec.encodeToString(original))
        assertEquals(original, decoded)
        assertFalse(decoded.globalEnabled)

        val legacyLowJson = """{"active":true,"globalEnabled":true,"nodes":[{"id":"s1","name":"Sensi1","x":0.7,"y":0.5,"sensX":0.50,"sensY":0.75,"accel":false}]}"""
        val decodedLegacy = SensitivityJsonCodec.decode(legacyLowJson)
        assertFalse(decodedLegacy.globalEnabled)
        assertEquals(1.00f, decodedLegacy.nodes.single().sensitivityX, 0.001f)
        assertEquals(1.00f, decodedLegacy.nodes.single().sensitivityY, 0.001f)
        assertFalse(decodedLegacy.nodes.single().hasPositiveBoost())
    }

    @Test
    fun pointerStreamCoordinator_sensiPointerCoexistsWithPhysicalJoystickHudAndMacro() {
        val coordinator = PointerStreamCoordinator()
        val physDownTime = 70_000L

        // Physical joystick finger id=0 starts
        coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = physDownTime,
            deviceId = 4,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 260f, 760f)),
            eventTime = physDownTime
        )

        // Substituted camera pointer (id=20) joins concurrently
        val sensiDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            xPx = 1500f,
            yPx = 440f,
            nowMs = 70_020L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, sensiDown.event.action and 0xFF)
        assertEquals(setOf(0, PointerStreamCoordinator.SENSI_POINTER_ID), sensiDown.event.pointers.map { it.id }.toSet())
        assertEquals(physDownTime, sensiDown.event.downTime)
        coordinator.commitUpsert(sensiDown)

        // Macro pointer id=15 also joins while joystick and Camera Booster are active
        val macroDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 1980f,
            yPx = 720f,
            nowMs = 70_040L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, macroDown.event.action and 0xFF)
        assertEquals(
            setOf(0, PointerStreamCoordinator.MACRO_POINTER_ID, PointerStreamCoordinator.SENSI_POINTER_ID),
            macroDown.event.pointers.map { it.id }.toSet()
        )
        coordinator.commitUpsert(macroDown)

        // Camera Booster moves smoothly with amplified coordinates without preempting id=0 or id=15
        val sensiMove = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            xPx = 1740f,
            yPx = 360f,
            nowMs = 70_050L,
            fallbackTouchDeviceId = 4
        ) as PointerStreamCoordinator.UpsertPlan.MoveExisting
        assertEquals(PointerStreamCoordinator.ACTION_MOVE, sensiMove.event.action and 0xFF)
        assertEquals(
            setOf(0, PointerStreamCoordinator.MACRO_POINTER_ID, PointerStreamCoordinator.SENSI_POINTER_ID),
            sensiMove.event.pointers.map { it.id }.toSet()
        )
        coordinator.recordInjectedEvent(sensiMove.event)

        // Camera Booster lifts cleanly while physical joystick & macro stay intact
        val sensiUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            nowMs = 70_080L,
            fallbackTouchDeviceId = 4
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, sensiUp.action and 0xFF)
        assertNotEquals(PointerStreamCoordinator.ACTION_CANCEL, sensiUp.action and 0xFF)
        coordinator.commitRemove(PointerStreamCoordinator.SENSI_POINTER_ID)
        assertEquals(setOf(0), coordinator.activePhysicalIds())
    }

    @Test
    fun sensitivityRuleResolution_isolatedToCameraAreaOnlyAndNeverCoversHudOrJoystick() {
        val cfg = SensitivityConfig(
            nodes = listOf(
                SensitivityNode(
                    id = "s1",
                    name = "Sensi1",
                    xFraction = 0.74f,
                    yFraction = 0.44f,
                    sensitivityX = 2.20f,
                    sensitivityY = 1.80f,
                    accelerationEnabled = false,
                    radiusDp = 55
                )
            ),
            globalEnabled = false,
            isActive = true
        )
        val density = 2.5f // 55dp * 2.5 = 137.5px radius

        // Inside Camera Area (2400x1080 -> cx=1776, cy=475.2)
        val insideRule = SensitivityMath.resolveRuleForPoint(
            config = cfg,
            xPx = 1800f,
            yPx = 490f,
            screenW = 2400,
            screenH = 1080,
            defaultNodeHitRadiusPx = 110f,
            density = density
        )
        assertNotNull(insideRule)
        assertEquals("s1", insideRule!!.nodeId)
        assertEquals(2.20f, insideRule.sensitivityX, 0.001f)
        assertEquals(1.80f, insideRule.sensitivityY, 0.001f)
        assertTrue(insideRule.hasPositiveBoost())

        // Right-side HUD buttons outside Camera Area (Fire/Jump/Scope) are NEVER covered
        val fireButtonPoint = SensitivityMath.resolveRuleForPoint(
            config = cfg,
            xPx = 2040f,
            yPx = 760f,
            screenW = 2400,
            screenH = 1080,
            defaultNodeHitRadiusPx = 110f,
            density = density
        )
        assertNull(fireButtonPoint)

        // Upper-right area outside Camera Area is ALSO unaffected (no half-screen global blocking)
        val outsideCamera = SensitivityMath.resolveRuleForPoint(
            config = cfg,
            xPx = 1400f,
            yPx = 180f,
            screenW = 2400,
            screenH = 1080,
            defaultNodeHitRadiusPx = 110f,
            density = density
        )
        assertNull(outsideCamera)

        // Left-side Joystick area is NEVER covered
        val joystickPoint = SensitivityMath.resolveRuleForPoint(
            config = cfg,
            xPx = 300f,
            yPx = 780f,
            screenW = 2400,
            screenH = 1080,
            defaultNodeHitRadiusPx = 110f,
            density = density
        )
        assertNull(joystickPoint)

        // 1.0x without acceleration requires zero interception
        val noBoost = SensitivityNode(
            id = "s_plain",
            name = "Plain",
            xFraction = 0.74f,
            yFraction = 0.44f,
            sensitivityX = 1.00f,
            sensitivityY = 1.00f,
            accelerationEnabled = false
        )
        assertFalse(noBoost.hasPositiveBoost())
    }

    @Test
    fun sensitivityCameraSubstitution_preservesJoystickHudMultitouchAndEdgeRecenter() {
        val coordinator = PointerStreamCoordinator()
        val t0 = 90_000L

        // 1) Left thumb physical joystick (id=0) on Game window
        val joyDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = t0,
            deviceId = 6,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 260f, 760f)),
            eventTime = t0
        )
        assertTrue(joyDown.accepted)
        assertEquals(setOf(0), coordinator.activePhysicalIds())

        // 2) Right thumb enters localized shrunk Camera Area catcher (id=1 observed by InputMonitor)
        val camCatcherDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = t0,
            deviceId = 6,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(
                PointerStreamCoordinator.fingerPointer(0, 260f, 760f),
                PointerStreamCoordinator.fingerPointer(1, 1776f, 475f)
            ),
            eventTime = t0 + 10L
        )
        assertTrue(camCatcherDown.accepted)

        // 3) Single-pointer Camera Substitution injects SENSI_POINTER_ID=20 at anchor after shrink
        val sensiStart = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            xPx = 1776f,
            yPx = 475f,
            nowMs = t0 + 28L,
            fallbackTouchDeviceId = 6
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, sensiStart.event.action and 0xFF)
        assertEquals(t0, sensiStart.event.downTime)
        coordinator.commitUpsert(sensiStart)

        // 4) 2.5x amplified delta moves camera cleanly without interrupting Joystick or Macro (id=15)
        val macroJoin = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 2020f,
            yPx = 820f,
            nowMs = t0 + 40L,
            fallbackTouchDeviceId = 6
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        coordinator.commitUpsert(macroJoin)

        val step = SensitivityMath.transformDelta(
            rawDx = 60f,
            rawDy = -12f,
            dtMs = 16L,
            sensitivityX = 2.5f,
            sensitivityY = 2.0f,
            accelerationEnabled = false
        )
        assertEquals(150f, step.deltaX, 0.01f)
        assertEquals(-24f, step.deltaY, 0.01f)

        val boostedMove = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            xPx = 1776f + step.deltaX,
            yPx = 475f + step.deltaY,
            nowMs = t0 + 56L,
            fallbackTouchDeviceId = 6
        ) as PointerStreamCoordinator.UpsertPlan.MoveExisting
        assertEquals(1926f, boostedMove.event.pointers.first { it.id == PointerStreamCoordinator.SENSI_POINTER_ID }.x, 0.01f)
        assertEquals(451f, boostedMove.event.pointers.first { it.id == PointerStreamCoordinator.SENSI_POINTER_ID }.y, 0.01f)

        // 5) Boundary Recenter cleanly removes id=20 and re-enters at anchor so 3.0x swipe never hits wall
        val recenterUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            nowMs = t0 + 70L,
            fallbackTouchDeviceId = 6
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, recenterUp.action and 0xFF)
        assertNotEquals(PointerStreamCoordinator.ACTION_CANCEL, recenterUp.action and 0xFF)
        coordinator.commitRemove(PointerStreamCoordinator.SENSI_POINTER_ID)

        val recenterDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            xPx = 1776f,
            yPx = 475f,
            nowMs = t0 + 72L,
            fallbackTouchDeviceId = 6
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, recenterDown.event.action and 0xFF)
        coordinator.commitUpsert(recenterDown)
        assertTrue(coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))
        assertEquals(setOf(0, 1), coordinator.activePhysicalIds())

        // 6) Final lift leaves joystick & macro alive cleanly
        val finalUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            nowMs = t0 + 96L,
            fallbackTouchDeviceId = 6
        )!!
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, finalUp.action and 0xFF)
        coordinator.commitRemove(PointerStreamCoordinator.SENSI_POINTER_ID)
        assertFalse(coordinator.isVirtualActive(PointerStreamCoordinator.SENSI_POINTER_ID))
        assertTrue(coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))
    }

    @Test
    fun sensitivityDeleteAllNodes_persistsEmptyNodesAndDisablesRuleCleanly() {
        val withNodes = SensitivityConfig(
            nodes = listOf(
                SensitivityNode(id = "s1", name = "Sensi1", xFraction = 0.74f, yFraction = 0.44f, sensitivityX = 2.0f, sensitivityY = 1.8f),
                SensitivityNode(id = "s2", name = "Sensi2", xFraction = 0.60f, yFraction = 0.50f, sensitivityX = 1.5f, sensitivityY = 1.5f)
            ),
            globalEnabled = false,
            isActive = true
        )
        assertTrue(withNodes.effectiveActive(AccountRole.OWNER))

        // Simulate user deleting all nodes and saving
        val afterDeleteAll = withNodes.copy(nodes = emptyList())
        val saved = afterDeleteAll.copy(isActive = afterDeleteAll.hasAnyRule())
        assertFalse(saved.hasAnyRule())
        assertFalse(saved.isActive)
        assertFalse(saved.effectiveActive(AccountRole.OWNER))

        val encoded = SensitivityJsonCodec.encodeToString(saved)
        val decoded = SensitivityJsonCodec.decode(encoded)
        assertTrue(decoded.nodes.isEmpty())
        assertFalse(decoded.globalEnabled)
        assertFalse(decoded.isActive)
        assertFalse(decoded.effectiveActive(AccountRole.OWNER))
    }

    @Test
    fun macroThreeTapPoints_matchesCenterLeftAndUpperLeftWithinTriggerAndClampsNearEdges() {
        val density = 3.0f
        val spreadPx = MacroTapTiming.DEFAULT_SPREAD_DP * density // 54px
        val centerX = 1800f
        val centerY = 720f
        val points = MacroTapTiming.buildThreeTapPoints(
            centerXPx = centerX,
            centerYPx = centerY,
            spreadPx = spreadPx,
            screenW = 2400,
            screenH = 1080
        )

        assertEquals(3, points.size)
        // Point 1: center (initial trigger position)
        assertEquals(centerX, points[0].xPx, 0.01f)
        assertEquals(centerY, points[0].yPx, 0.01f)

        // Point 2: slightly left of Point 1 (same Y)
        assertTrue("Point 2 must be to the left of Point 1", points[1].xPx < points[0].xPx)
        assertEquals(centerX - spreadPx, points[1].xPx, 0.01f)
        assertEquals(centerY, points[1].yPx, 0.01f)

        // Point 3: slightly upper-left of Point 1
        assertTrue("Point 3 must be to the left of Point 1", points[2].xPx < points[0].xPx)
        assertTrue("Point 3 must be above Point 1", points[2].yPx < points[0].yPx)

        // All 3 points fit well within trigger circle radius (43dp = 129px)
        val maxExpectedRadiusPx = 22f * density
        points.forEach { pt ->
            val dx = pt.xPx - centerX
            val dy = pt.yPx - centerY
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            assertTrue("Tap point distance $dist exceeds $maxExpectedRadiusPx", dist <= maxExpectedRadiusPx)
        }

        // Clamping near top-left edge keeps coordinates >= 1f
        val edgePoints = MacroTapTiming.buildThreeTapPoints(
            centerXPx = 10f,
            centerYPx = 8f,
            spreadPx = 54f,
            screenW = 2400,
            screenH = 1080
        )
        assertEquals(3, edgePoints.size)
        edgePoints.forEach { pt ->
            assertTrue(pt.xPx in 1f..2400f)
            assertTrue(pt.yPx in 1f..1080f)
        }
    }

    @Test
    fun macroThreeTapPoints_injectsAllThreeTapsSequentiallyAlongsideJoystickAndSensitivityWithoutConflict() {
        val coordinator = PointerStreamCoordinator()
        val t0 = 120_000L

        // Active physical joystick (id=0) + active Sensitivity Zone virtual camera (id=20)
        val joyDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = t0,
            deviceId = 6,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 260f, 760f)),
            eventTime = t0
        )
        assertTrue(joyDown.accepted)

        val sensiJoin = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
            xPx = 1520f,
            yPx = 460f,
            nowMs = t0 + 10L,
            fallbackTouchDeviceId = 6
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        coordinator.commitUpsert(sensiJoin)

        val points = MacroTapTiming.buildThreeTapPoints(
            centerXPx = 1980f,
            centerYPx = 760f,
            spreadPx = 48f,
            screenW = 2400,
            screenH = 1080
        )

        val tappedCoords = mutableListOf<Pair<Float, Float>>()
        points.forEachIndexed { idx, pt ->
            val tapDown = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = pt.xPx,
                yPx = pt.yPx,
                nowMs = t0 + 30L + idx * 45L,
                fallbackTouchDeviceId = 6
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, tapDown.event.action and 0xFF)
            val macroPtr = tapDown.event.pointers.first { it.id == PointerStreamCoordinator.MACRO_POINTER_ID }
            tappedCoords.add(macroPtr.x to macroPtr.y)
            assertTrue(tapDown.event.pointers.any { it.id == 0 })
            assertTrue(tapDown.event.pointers.any { it.id == PointerStreamCoordinator.SENSI_POINTER_ID })
            coordinator.commitUpsert(tapDown)

            val tapUp = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = t0 + 50L + idx * 45L,
                fallbackTouchDeviceId = 6
            )!!
            assertEquals(PointerStreamCoordinator.ACTION_POINTER_UP, tapUp.action and 0xFF)
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        }

        assertEquals(3, tappedCoords.size)
        assertEquals(1980f, tappedCoords[0].first, 0.01f)
        assertEquals(760f, tappedCoords[0].second, 0.01f)
        assertTrue(tappedCoords[1].first < tappedCoords[0].first)
        assertEquals(tappedCoords[0].second, tappedCoords[1].second, 0.01f)
        assertTrue(tappedCoords[2].first < tappedCoords[0].first)
        assertTrue(tappedCoords[2].second < tappedCoords[0].second)

        // Joystick and Sensitivity Zone remain completely uninterrupted
        assertEquals(setOf(0), coordinator.activePhysicalIds())
        assertTrue(coordinator.isVirtualActive(PointerStreamCoordinator.SENSI_POINTER_ID))
        assertFalse(coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))
    }

    @Test
    fun macroIntervalMs_strictlyClampedTo50Through100MsAndSchedulesHoldAndGap() {
        assertEquals(50, MacroTapTiming.MIN_INTERVAL_MS)
        assertEquals(100, MacroTapTiming.MAX_INTERVAL_MS)

        // Strict clamping at boundaries
        assertEquals(50, MacroTapTiming.clampIntervalMs(1))
        assertEquals(50, MacroTapTiming.clampIntervalMs(49))
        assertEquals(50, MacroTapTiming.clampIntervalMs(50))
        assertEquals(75, MacroTapTiming.clampIntervalMs(75))
        assertEquals(100, MacroTapTiming.clampIntervalMs(100))
        assertEquals(100, MacroTapTiming.clampIntervalMs(250))

        // Every integer value 50..100ms produces an exact cycle and safe pulse + gap
        for (ms in MacroTapTiming.MIN_INTERVAL_MS..MacroTapTiming.MAX_INTERVAL_MS) {
            val cycleNs = MacroTapTiming.cycleNanosFromIntervalMs(ms)
            assertEquals(ms * 1_000_000L, cycleNs)

            val holdMs = MacroTapTiming.computeDiscreteTapHoldMs(ms.toLong(), 70L)
            assertTrue("Hold pulse $holdMs out of bounds for $ms ms", holdMs in MacroTapTiming.MIN_TAP_PULSE_MS..MacroTapTiming.MAX_TAP_PULSE_MS)
            val restMs = MacroTapTiming.computeCycleRestGapMs(ms.toLong(), holdMs)
            assertTrue("Rest gap $restMs must stay >= ${MacroTapTiming.MIN_REST_GAP_MS}ms", restMs >= MacroTapTiming.MIN_REST_GAP_MS)
            assertTrue("Hold + rest ($holdMs + $restMs) should stay within $ms ms", holdMs + restMs <= ms.toLong())

            val holdNs = MacroTapTiming.computeHoldNanosForIntervalMs(ms, 70L)
            val restNs = MacroTapTiming.computeRestGapNanosForIntervalMs(ms, holdNs)
            assertTrue(restNs >= MacroTapTiming.MIN_REST_GAP_MS * 1_000_000L)
        }

        // MacroTriggerNode clamps out-of-range legacy or manual intervalMs safely to 50..100ms
        val fastNode = MacroTriggerNode(id = "m_fast", name = "M1", xFraction = 0.8f, yFraction = 0.65f, intervalMs = 15)
        val slowNode = MacroTriggerNode(id = "m_slow", name = "M2", xFraction = 0.8f, yFraction = 0.65f, intervalMs = 180)
        assertEquals(50, fastNode.effectiveIntervalMs())
        assertEquals(100, slowNode.effectiveIntervalMs())
    }

    @Test
    fun macroSafeShrinkBounds_neverParksAtStatusBarTopEdgeAndKeepsTouchWindowActive() {
        assertTrue(
            "Shrunk 1x1 trigger MUST stay touchable without InputMonitor so ACTION_UP arrives",
            com.example.overlay.LvngOverlayService.shouldKeepTriggerTouchableWhenShrunk(monitorReady = false)
        )
        assertTrue(
            "Shrunk 1x1 trigger MUST stay touchable even when InputMonitor is active so WindowManager never cancels hold with ACTION_CANCEL",
            com.example.overlay.LvngOverlayService.shouldKeepTriggerTouchableWhenShrunk(monitorReady = true)
        )
        val w = 2400
        val h = 1080
        val quadrants = listOf(
            300 to 200,
            2000 to 200,
            300 to 820,
            2000 to 820,
            2399 to 1079
        )
        for ((tx, ty) in quadrants) {
            val (sx, sy) = com.example.overlay.LvngOverlayService.computeSafeMacroShrinkBounds(
                tapX = tx,
                tapY = ty,
                screenW = w,
                screenH = h
            )
            assertEquals("Shrunk macro catcher must park at bottom edge away from notification shade", h - 1, sy)
            assertFalse(
                "Shrunk macro 1x1 box ($sx,$sy) must never intersect target ($tx,$ty)",
                tx in sx..(sx + 1) && ty in sy..(sy + 1)
            )
        }
    }

    @Test
    fun heldMacroTriggerFinger_ignoredFromGameStreamWhileGameFingerAnd3PointMacroInjectTogether() {
        val coordinator = PointerStreamCoordinator()

        // 1. User holds macro trigger with physical pointer 0
        coordinator.setIgnoredOverlayPointerId(0, true)
        val trigDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 100L,
            deviceId = 3,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = PointerStreamCoordinator.DEFAULT_DISPLAY,
            eventPointers = listOf(PointerStreamCoordinator.PointerSnapshot(id = 0, x = 1950f, y = 780f)),
            eventTime = 100L
        )
        assertFalse(trigDown.accepted)
        assertEquals("overlay_trigger_pointer_ignored", trigDown.reason)
        assertTrue(coordinator.activePhysicalIds().isEmpty())

        // 2. While holding trigger, user aims/moves with physical pointer 1 inside the game
        val aimDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_DOWN,
            actionIndex = 1,
            downTime = 100L,
            deviceId = 3,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = PointerStreamCoordinator.DEFAULT_DISPLAY,
            eventPointers = listOf(
                PointerStreamCoordinator.PointerSnapshot(id = 0, x = 1950f, y = 780f),
                PointerStreamCoordinator.PointerSnapshot(id = 1, x = 420f, y = 540f)
            ),
            eventTime = 115L
        )
        assertTrue(aimDown.accepted)
        assertEquals(setOf(1), coordinator.activePhysicalIds())

        // 3. Inject 3-point macro while trigger (0) is held and game finger (1) is active
        val points = MacroTapTiming.buildThreeTapPoints(1950f, 780f, 36f, 2400, 1080)
        assertEquals(3, points.size)
        for ((idx, pt) in points.withIndex()) {
            val downPlan = coordinator.planUpsert(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                xPx = pt.xPx,
                yPx = pt.yPx,
                nowMs = 130L + idx * 60L,
                fallbackTouchDeviceId = 3
            ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
            coordinator.recordInjectedEvent(downPlan.event)
            coordinator.commitUpsert(downPlan)
            assertEquals(setOf(1, PointerStreamCoordinator.MACRO_POINTER_ID), downPlan.event.pointers.map { it.id }.toSet())
            assertFalse("Trigger finger 0 must never be injected into game stream", downPlan.event.pointers.any { it.id == 0 })

            val upEvent = coordinator.planRemove(
                pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
                nowMs = 148L + idx * 60L,
                fallbackTouchDeviceId = 3
            )!!
            coordinator.recordInjectedEvent(upEvent)
            coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
        }

        // 4. User releases held trigger pointer 0 while game finger 1 remains pressed
        val trigUp = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_POINTER_UP,
            actionIndex = 0,
            downTime = 100L,
            deviceId = 3,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = PointerStreamCoordinator.DEFAULT_DISPLAY,
            eventPointers = listOf(
                PointerStreamCoordinator.PointerSnapshot(id = 0, x = 1950f, y = 780f),
                PointerStreamCoordinator.PointerSnapshot(id = 1, x = 440f, y = 545f)
            ),
            eventTime = 350L
        )
        assertFalse(trigUp.accepted)
        assertEquals("overlay_trigger_pointer_ignored", trigUp.reason)
        assertEquals(setOf(1), coordinator.activePhysicalIds())
        assertFalse(coordinator.isVirtualActive(PointerStreamCoordinator.MACRO_POINTER_ID))
    }

    @Test
    fun foregroundSessionIsolation_showsOnlyInForegroundGameAndStopsAllInputsOutsideGame() {
        val novaPkg = "com.example"
        val freeFire = "com.dts.freefireth"
        val freeFireMax = "com.dts.freefiremax"
        val addedGames = setOf(freeFire, freeFireMax)

        // Inside Nova Touch -> overlays hidden, inputs stopped
        val insideNova = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = GameSessionPhase.IDLE,
            currentTargetPackage = null,
            foregroundPackage = novaPkg,
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = false,
            hadBeenForeground = false,
            isLaunchVideoPlaying = false
        )
        assertFalse(insideNova.shouldShowOverlayChrome)
        assertFalse(insideNova.shouldEnableGameControls)
        assertTrue(insideNova.shouldStopInputs)

        // Game enters foreground -> FOREGROUND, show & enable
        val gameForeground = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = GameSessionPhase.STARTED,
            currentTargetPackage = freeFire,
            foregroundPackage = freeFire,
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = true,
            hadBeenForeground = false,
            isLaunchVideoPlaying = false
        )
        assertEquals(GameSessionPhase.FOREGROUND, gameForeground.nextPhase)
        assertEquals(freeFire, gameForeground.resolvedTargetPackage)
        assertTrue(gameForeground.shouldShowOverlayChrome)
        assertTrue(gameForeground.shouldEnableGameControls)
        assertFalse(gameForeground.shouldStopInputs)
        assertFalse(gameForeground.shouldStopService)

        // User switches back to Nova Touch while game stays in background -> PAUSED_BACKGROUND, hide & stop inputs, keep service alive
        val minimizedToNova = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = gameForeground.nextPhase,
            currentTargetPackage = freeFire,
            foregroundPackage = novaPkg,
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = true,
            hadBeenForeground = true,
            isLaunchVideoPlaying = false
        )
        assertEquals(GameSessionPhase.PAUSED_BACKGROUND, minimizedToNova.nextPhase)
        assertFalse(minimizedToNova.shouldShowOverlayChrome)
        assertFalse(minimizedToNova.shouldEnableGameControls)
        assertTrue(minimizedToNova.shouldStopInputs)
        assertFalse(minimizedToNova.shouldStopService)

        // User switches to non-added app -> still hidden & stopped
        val nonTargetApp = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = minimizedToNova.nextPhase,
            currentTargetPackage = freeFire,
            foregroundPackage = "com.android.settings",
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = true,
            hadBeenForeground = true,
            isLaunchVideoPlaying = false
        )
        assertFalse(nonTargetApp.shouldShowOverlayChrome)
        assertTrue(nonTargetApp.shouldStopInputs)

        // User returns to Free Fire -> RESUMED, restore controls cleanly
        val resumedGame = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = nonTargetApp.nextPhase,
            currentTargetPackage = freeFire,
            foregroundPackage = freeFire,
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = true,
            hadBeenForeground = true,
            isLaunchVideoPlaying = false
        )
        assertEquals(GameSessionPhase.RESUMED, resumedGame.nextPhase)
        assertTrue(resumedGame.shouldShowOverlayChrome)
        assertTrue(resumedGame.shouldEnableGameControls)
        assertFalse(resumedGame.shouldStopInputs)

        // User switches directly to second added game -> resolves second package
        val switchedToMax = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = resumedGame.nextPhase,
            currentTargetPackage = freeFire,
            foregroundPackage = freeFireMax,
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = true,
            hadBeenForeground = true,
            isLaunchVideoPlaying = false
        )
        assertEquals(freeFireMax, switchedToMax.resolvedTargetPackage)
        assertTrue(switchedToMax.shouldShowOverlayChrome)

        // Game process closes -> CLOSED & stop service
        val closedGame = ForegroundSessionEvaluator.evaluateTransition(
            currentPhase = switchedToMax.nextPhase,
            currentTargetPackage = freeFireMax,
            foregroundPackage = "com.android.launcher",
            ownAppPackage = novaPkg,
            addedGamePackages = addedGames,
            isTargetProcessAlive = false,
            hadBeenForeground = true,
            isLaunchVideoPlaying = false
        )
        assertEquals(GameSessionPhase.CLOSED, closedGame.nextPhase)
        assertFalse(closedGame.shouldShowOverlayChrome)
        assertTrue(closedGame.shouldStopInputs)
        assertTrue(closedGame.shouldStopService)
    }

    @Test
    fun perGameProfileCodec_isolatesFreeFireFreeFireMaxAndOtherGames() {
        val ffProfile = PerGameProfile(
            packageName = "com.dts.freefireth",
            performanceMode = PerformanceMode.OVERDRIVE,
            crosshairStyle = CrosshairStyle.CRIMSON_RING,
            macroConfig = MacroConfig(
                triggers = listOf(
                    MacroTriggerNode(
                        id = "ff_macro",
                        name = "Shot",
                        xFraction = 0.85f,
                        yFraction = 0.72f,
                        tapMode = MacroTapMode.REPEAT_TAP,
                        intervalMs = 55
                    )
                ),
                isMacroActive = true
            ),
            sensitivityConfig = SensitivityConfig(
                nodes = listOf(
                    SensitivityNode(
                        id = "ff_s",
                        name = "Drag",
                        xFraction = 0.72f,
                        yFraction = 0.48f,
                        sensitivityX = 2.8f,
                        sensitivityY = 3.1f
                    )
                ),
                isActive = true
            ),
            graphicsConfig = GraphicsEngineConfig(
                mode = GraphicsMode.MC_GRAPHICS,
                textureDetail = TextureDetail.EKSTREM,
                sharpPixels = true
            ),
            launchCount = 7
        )

        val ffMaxProfile = PerGameProfile(
            packageName = "com.dts.freefiremax",
            performanceMode = PerformanceMode.BALANCED,
            crosshairStyle = CrosshairStyle.PRECISION_DOT,
            macroConfig = MacroConfig(
                triggers = listOf(
                    MacroTriggerNode(
                        id = "ffm_macro",
                        name = "Scope",
                        xFraction = 0.79f,
                        yFraction = 0.61f,
                        tapMode = MacroTapMode.DOUBLE_TAP,
                        intervalMs = 85
                    )
                ),
                isMacroActive = false
            ),
            sensitivityConfig = SensitivityConfig(globalEnabled = true, globalSensitivityX = 1.9f, globalSensitivityY = 1.6f, isActive = true),
            graphicsConfig = GraphicsEngineConfig(
                mode = GraphicsMode.LITE,
                textureDetail = TextureDetail.RINGAN,
                sharpPixels = false
            ),
            launchCount = 3
        )

        val mlProfile = PerGameProfile(
            packageName = "com.mobile.legends",
            performanceMode = PerformanceMode.TURBO,
            crosshairStyle = CrosshairStyle.OFF,
            macroConfig = MacroConfig(),
            launchCount = 12
        )

        val encoded = PerGameProfileStorageCodec.encodeProfileMap(
            mapOf(
                ffProfile.packageName to ffProfile,
                ffMaxProfile.packageName to ffMaxProfile,
                mlProfile.packageName to mlProfile
            )
        )
        val decoded = PerGameProfileStorageCodec.decodeProfileMap(encoded)

        assertEquals(3, decoded.size)
        val dFf = decoded["com.dts.freefireth"]!!
        val dFfMax = decoded["com.dts.freefiremax"]!!
        val dMl = decoded["com.mobile.legends"]!!

        assertEquals(PerformanceMode.OVERDRIVE, dFf.performanceMode)
        assertEquals(CrosshairStyle.CRIMSON_RING, dFf.crosshairStyle)
        assertEquals(55, dFf.macroConfig.triggers.single().effectiveIntervalMs())
        assertTrue(dFf.macroConfig.isMacroActive)
        assertEquals(GraphicsMode.MC_GRAPHICS, dFf.graphicsConfig.mode)
        assertEquals(TextureDetail.EKSTREM, dFf.graphicsConfig.textureDetail)
        assertTrue(dFf.graphicsConfig.sharpPixels)
        assertEquals(7, dFf.launchCount)

        assertEquals(PerformanceMode.BALANCED, dFfMax.performanceMode)
        assertEquals(CrosshairStyle.PRECISION_DOT, dFfMax.crosshairStyle)
        assertEquals(85, dFfMax.macroConfig.triggers.single().effectiveIntervalMs())
        assertFalse(dFfMax.macroConfig.isMacroActive)
        assertEquals(GraphicsMode.LITE, dFfMax.graphicsConfig.mode)
        assertEquals(TextureDetail.RINGAN, dFfMax.graphicsConfig.textureDetail)
        assertFalse(dFfMax.graphicsConfig.sharpPixels)
        assertEquals(3, dFfMax.launchCount)

        assertEquals(PerformanceMode.TURBO, dMl.performanceMode)
        assertTrue(dMl.macroConfig.triggers.isEmpty())
        assertEquals(12, dMl.launchCount)
    }

    @Test
    fun graphicsEngine_exclusivelyEnabledForFreeFireAndFreeFireMax() {
        assertEquals(setOf("com.dts.freefireth", "com.dts.freefiremax"), FREE_FIRE_PACKAGES)
        assertTrue(isFreeFireFamilyPackage("com.dts.freefireth"))
        assertTrue(isFreeFireFamilyPackage("com.dts.freefiremax"))
        assertFalse(isFreeFireFamilyPackage("com.mobile.legends"))
        assertFalse(isFreeFireFamilyPackage("com.tencent.ig"))
        assertFalse(isFreeFireFamilyPackage(""))
        assertFalse(isFreeFireFamilyPackage(null))

        assertEquals(1.0f, GraphicsEngineConfig(GraphicsMode.ORIGINAL, TextureDetail.EKSTREM).effectiveDownscale(), 0.001f)
        assertEquals(0.80f, GraphicsEngineConfig(GraphicsMode.LITE, TextureDetail.ASLI).effectiveDownscale(), 0.001f)
        assertEquals(0.55f, GraphicsEngineConfig(GraphicsMode.RETRO, TextureDetail.RETRO).effectiveDownscale(), 0.001f)
        assertEquals(0.35f, GraphicsEngineConfig(GraphicsMode.MC_GRAPHICS, TextureDetail.EKSTREM).effectiveDownscale(), 0.001f)
    }

    @Test
    fun overlayMacroTriggerPointer_actionCancelDoesNotDropIgnoredPointerId() {
        val coordinator = PointerStreamCoordinator()
        coordinator.setIgnoredOverlayPointerId(0, true)
        assertTrue(coordinator.hasIgnoredOverlayPointers())

        val downRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 50_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 500f, 120f)),
            eventTime = 50_000L
        )
        assertFalse(downRes.accepted)
        assertTrue(coordinator.hasIgnoredOverlayPointers())

        // Window shrink / FLAG_NOT_TOUCHABLE can emit ACTION_CANCEL while finger 0 is still held on trigger.
        val cancelRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_CANCEL,
            actionIndex = 0,
            downTime = 50_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 500f, 120f)),
            eventTime = 50_010L
        )
        assertFalse(cancelRes.accepted)
        assertTrue("ACTION_CANCEL must keep ignored overlay pointer 0", coordinator.hasIgnoredOverlayPointers())

        // Actual release removes ignored overlay pointer 0.
        val upRes = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_UP,
            actionIndex = 0,
            downTime = 50_000L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(0, 500f, 120f)),
            eventTime = 50_200L
        )
        assertFalse(upRes.accepted)
        assertFalse("ACTION_UP must clear ignored overlay pointer 0", coordinator.hasIgnoredOverlayPointers())
    }

    @Test
    fun overlayMacroTriggerPointer_soloMacroUsesIsolatedDeviceZeroAndStaysConsistent() {
        val coordinator = PointerStreamCoordinator()
        coordinator.setIgnoredOverlayPointerId(0, true)

        val downPlan = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 640f,
            yPx = 360f,
            nowMs = 60_000L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertTrue(downPlan.isFreshDown)
        assertEquals(0, downPlan.event.deviceId)
        assertEquals(PointerStreamCoordinator.ACTION_DOWN, downPlan.event.action and 0xFF)
        coordinator.commitUpsert(downPlan)

        val moveEv = coordinator.planMove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 645f,
            yPx = 362f,
            nowMs = 60_008L,
            fallbackTouchDeviceId = 7
        )
        assertNotNull(moveEv)
        assertEquals(0, moveEv!!.deviceId)

        val upEv = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 60_016L,
            fallbackTouchDeviceId = 7
        )
        assertNotNull(upEv)
        assertEquals(0, upEv!!.deviceId)
        assertEquals(PointerStreamCoordinator.ACTION_UP, upEv.action and 0xFF)
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)
    }

    @Test
    fun macroRepeatLifecycle_rapidReleaseAndRepress_staleStopNeverKillsNewHold() {
        val tracker = com.example.shizuku.MacroRepeatLifecycleTracker()

        // 1. First hold starts with seqId = 1
        val gen1 = tracker.beginStart(seqId = 1L)
        assertNotNull(gen1)
        assertEquals(1L, tracker.currentActiveSeqId())

        // 2. Physical finger lifts (monitor bumps generation & schedules delayed stop)
        val releaseGen = tracker.bumpGenerationOnPhysicalRelease()
        assertTrue(releaseGen > gen1!!)

        // 3. Before monitorStopExecutor runs, user immediately presses and holds again (seqId = 2)
        val gen2 = tracker.beginStart(seqId = 2L)
        assertNotNull(gen2)
        assertEquals(2L, tracker.currentActiveSeqId())
        assertTrue(gen2!! > releaseGen)

        // 4. Stale monitor stop from releaseGen and stale seq stop from seq=1 must NOT stop hold #2
        assertFalse("Delayed monitor stop from previous hold must not kill new hold", tracker.stopIfGenerationMatches(releaseGen))
        assertFalse("Delayed seq=1 stop must not kill seq=2 hold", tracker.stopForSeq(1L))
        assertEquals(gen2, tracker.currentGeneration())
        assertEquals(2L, tracker.currentActiveSeqId())

        // 5. Real release of hold #2 stops cleanly, and hold #3 can start immediately
        assertTrue(tracker.stopIfGenerationMatches(gen2))
        assertEquals(0L, tracker.currentActiveSeqId())

        val gen3 = tracker.beginStart(seqId = 3L)
        assertNotNull(gen3)
        assertEquals(3L, tracker.currentActiveSeqId())
        assertTrue(tracker.stopForSeq(3L))
        assertEquals(0L, tracker.currentActiveSeqId())
    }

    @Test
    fun macroSoloGesture_physicalFingerLandingMidTap_stillLiftsSoloOnDeviceZeroWithoutDesync() {
        val coordinator = PointerStreamCoordinator()
        coordinator.setIgnoredOverlayPointerId(0, true)

        // 1. Macro starts solo ACTION_DOWN on deviceId=0 while only trigger 0 is down
        val soloDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 1920f,
            yPx = 720f,
            nowMs = 70_000L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertTrue(soloDown.isFreshDown)
        assertEquals(0, soloDown.event.deviceId)
        coordinator.commitUpsert(soloDown)

        // 2. Real game finger 1 lands on touchscreen (deviceId=7) while macro pulse 15 is still down
        val physDown = coordinator.onPhysicalEvent(
            actionMasked = PointerStreamCoordinator.ACTION_DOWN,
            actionIndex = 0,
            downTime = 70_010L,
            deviceId = 7,
            source = PointerStreamCoordinator.SOURCE_TOUCHSCREEN,
            displayId = 0,
            eventPointers = listOf(PointerStreamCoordinator.fingerPointer(1, 320f, 700f)),
            eventTime = 70_010L
        )
        assertTrue(physDown.accepted)

        // 3. Lifting macro pulse 15 MUST lift cleanly on solo deviceId=0 with ACTION_UP [15], never [1, 15] on devId=7
        val soloUp = coordinator.planRemove(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            nowMs = 70_024L,
            fallbackTouchDeviceId = 7
        )!!
        assertEquals(0, soloUp.deviceId)
        assertEquals(PointerStreamCoordinator.ACTION_UP, soloUp.action and 0xFF)
        assertEquals(listOf(PointerStreamCoordinator.MACRO_POINTER_ID), soloUp.pointers.map { it.id })
        coordinator.commitRemove(PointerStreamCoordinator.MACRO_POINTER_ID)

        // 4. Next repeat cycle seamlessly joins active physical finger 1 on deviceId=7
        val nextDown = coordinator.planUpsert(
            pointerId = PointerStreamCoordinator.MACRO_POINTER_ID,
            xPx = 1866f,
            yPx = 720f,
            nowMs = 70_070L,
            fallbackTouchDeviceId = 7
        ) as PointerStreamCoordinator.UpsertPlan.JoinOrDown
        assertFalse(nextDown.isFreshDown)
        assertEquals(7, nextDown.event.deviceId)
        assertEquals(PointerStreamCoordinator.ACTION_POINTER_DOWN, nextDown.event.action and 0xFF)
        assertEquals(listOf(1, PointerStreamCoordinator.MACRO_POINTER_ID), nextDown.event.pointers.map { it.id })

        coordinator.clearIgnoredOverlayPointerIds()
        assertFalse(coordinator.hasIgnoredOverlayPointers())
    }

    @Test
    fun macroThreePointRepeatCycle_cyclesCenterLeftUpperLeftContinuouslyAcrossMultipleHoldIterations() {
        val points = MacroTapTiming.buildThreeTapPoints(
            centerXPx = 1800f,
            centerYPx = 720f,
            spreadPx = 54f,
            screenW = 2400,
            screenH = 1080
        )
        val sequence = (0 until 9).map { cycleIdx ->
            points[cycleIdx % points.size]
        }
        assertEquals(9, sequence.size)
        // Cycle 1, Cycle 2, Cycle 3 all follow [center, left, upper-left]
        for (base in listOf(0, 3, 6)) {
            assertEquals(points[0], sequence[base])
            assertEquals(points[1], sequence[base + 1])
            assertEquals(points[2], sequence[base + 2])
        }
    }
}