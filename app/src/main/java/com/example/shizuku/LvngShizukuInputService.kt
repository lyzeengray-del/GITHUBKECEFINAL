package com.example.shizuku

import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process as AndroidProcess
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.InputMonitor
import android.view.MotionEvent
import androidx.annotation.Keep
import com.example.model.SensiInjectResult
import com.example.model.SensitivityConfig
import com.example.model.SensitivityJsonCodec
import com.example.model.SensitivityMath
import com.example.model.SensitivityRule
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.math.hypot

/**
 * Isolated helper for `InputMonitor` / `InputEventReceiver` so ART only loads/verifies
 * hidden `android.view.Input*` types AFTER `VMRuntime.setHiddenApiExemptions` has run.
 */
private class LvngInputMonitorHost private constructor(
    private val monitor: InputMonitor,
    private val thread: HandlerThread,
    private val handler: Handler,
    private val receiver: InputEventReceiver,
    val sourceDescription: String
) {
    fun drainPendingEvents(timeoutMs: Long = 2L) {
        val looper = runCatching { thread.looper }.getOrNull() ?: return
        if (!thread.isAlive || Looper.myLooper() == looper) return
        val latch = CountDownLatch(1)
        val posted = runCatching {
            handler.post { latch.countDown() }
        }.getOrDefault(false)
        if (posted) {
            runCatching { latch.await(timeoutMs.coerceIn(1L, 10L), TimeUnit.MILLISECONDS) }
        }
    }

    fun dispose() {
        val looper = runCatching { thread.looper }.getOrNull()
        if (looper != null && thread.isAlive && Looper.myLooper() != looper) {
            val latch = CountDownLatch(1)
            val posted = runCatching {
                handler.post {
                    runCatching { receiver.dispose() }
                    runCatching { monitor.dispose() }
                    runCatching { thread.quitSafely() }
                    latch.countDown()
                }
            }.getOrDefault(false)
            if (posted) {
                runCatching { latch.await(300L, TimeUnit.MILLISECONDS) }
                return
            }
        }
        runCatching { receiver.dispose() }
        runCatching { monitor.dispose() }
        runCatching { thread.quitSafely() }
    }

    companion object {
        private const val MONITOR_NAME = "lvng-macro"

        private fun unwrap(t: Throwable): Throwable {
            return if (t is InvocationTargetException) (t.targetException ?: t) else t
        }

        fun open(
            iInputManagerObj: Any?,
            onMotionEvent: (MotionEvent) -> Unit
        ): Pair<LvngInputMonitorHost?, String> {
            val attempts = mutableListOf<String>()
            var monitor: InputMonitor? = null
            var sourceName = ""

            // 1) Android 14–16 (API 34–36): InputManagerGlobal.getInstance().monitorGestureInput(name, displayId)
            if (monitor == null) {
                try {
                    val imgClass = Class.forName("android.hardware.input.InputManagerGlobal")
                    val inst = imgClass.getMethod("getInstance").invoke(null)
                    val m = imgClass.getMethod(
                        "monitorGestureInput",
                        String::class.java,
                        Int::class.javaPrimitiveType
                    ).apply { isAccessible = true }
                    val res = m.invoke(inst, MONITOR_NAME, Display.DEFAULT_DISPLAY) as? InputMonitor
                    if (res != null) {
                        monitor = res
                        sourceName = "InputManagerGlobal"
                    }
                } catch (t: Throwable) {
                    val u = unwrap(t)
                    attempts.add("InputManagerGlobal=${u.javaClass.simpleName}:${u.message}")
                }
            }

            // 2) Android 12–13 (API 31–33): InputManager.getInstance().monitorGestureInput(name, displayId)
            if (monitor == null) {
                try {
                    val imClass = Class.forName("android.hardware.input.InputManager")
                    val inst = imClass.getMethod("getInstance").invoke(null)
                    val m = imClass.getMethod(
                        "monitorGestureInput",
                        String::class.java,
                        Int::class.javaPrimitiveType
                    ).apply { isAccessible = true }
                    val res = m.invoke(inst, MONITOR_NAME, Display.DEFAULT_DISPLAY) as? InputMonitor
                    if (res != null) {
                        monitor = res
                        sourceName = "InputManager"
                    }
                } catch (t: Throwable) {
                    val u = unwrap(t)
                    attempts.add("InputManager=${u.javaClass.simpleName}:${u.message}")
                }
            }

            // 3) Direct Binder: IInputManager.monitorGestureInput (3-arg with token or 2-arg)
            if (monitor == null && iInputManagerObj != null) {
                val resPair = tryBinderMonitorGestureInput(iInputManagerObj, "IInputManager")
                if (resPair.first != null) {
                    monitor = resPair.first
                    sourceName = resPair.second
                } else {
                    attempts.add(resPair.second)
                }
            }

            // 4) Android 11–13: IWindowManager.monitorGestureInput (2-arg on API 30, 3-arg on API 31–33)
            if (monitor == null) {
                try {
                    val smClass = Class.forName("android.os.ServiceManager")
                    val getService = smClass.getMethod("getService", String::class.java)
                    val wmBinder = getService.invoke(null, "window") as? IBinder
                    if (wmBinder != null) {
                        val wmStub = Class.forName("android.view.IWindowManager\$Stub")
                        val wm = wmStub.getMethod("asInterface", IBinder::class.java).invoke(null, wmBinder)
                        if (wm != null) {
                            val resPair = tryBinderMonitorGestureInput(wm, "IWindowManager")
                            if (resPair.first != null) {
                                monitor = resPair.first
                                sourceName = resPair.second
                            } else {
                                attempts.add(resPair.second)
                            }
                        } else {
                            attempts.add("IWindowManager=null")
                        }
                    } else {
                        attempts.add("windowBinder=null")
                    }
                } catch (t: Throwable) {
                    val u = unwrap(t)
                    attempts.add("IWindowManager=${u.javaClass.simpleName}:${u.message}")
                }
            }

            val resolvedMonitor = monitor
                ?: return null to "monitorGestureInput gagal [${attempts.joinToString("; ")}]"

            val channel: InputChannel = try {
                resolvedMonitor.inputChannel
            } catch (t: Throwable) {
                runCatching { resolvedMonitor.dispose() }
                val u = unwrap(t)
                return null to "InputMonitor.getInputChannel gagal: ${u.javaClass.simpleName}: ${u.message}"
            }

            val thread = HandlerThread("LvngInputMonitor", AndroidProcess.THREAD_PRIORITY_URGENT_DISPLAY)
            thread.start()
            val looper: Looper = thread.looper

            val createdReceiver = arrayOfNulls<InputEventReceiver>(1)
            val initError = arrayOfNulls<Throwable>(1)
            val initLatch = CountDownLatch(1)

            val monitorHandler = Handler(looper)
            monitorHandler.post {
                try {
                    createdReceiver[0] = object : InputEventReceiver(channel, looper) {
                        override fun onInputEvent(event: InputEvent) {
                            try {
                                if (event is MotionEvent) {
                                    onMotionEvent(event)
                                }
                            } finally {
                                finishInputEvent(event, false)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    initError[0] = t
                } finally {
                    initLatch.countDown()
                }
            }

            runCatching { initLatch.await(1_000L, TimeUnit.MILLISECONDS) }
            val receiver = createdReceiver[0]
            if (receiver == null) {
                val err = initError[0]?.let { unwrap(it) }
                runCatching { resolvedMonitor.dispose() }
                runCatching { thread.quitSafely() }
                val reason = if (err != null) {
                    "InputEventReceiver gagal: ${err.javaClass.simpleName}: ${err.message}"
                } else {
                    "InputEventReceiver timeout"
                }
                return null to reason
            }

            return LvngInputMonitorHost(resolvedMonitor, thread, monitorHandler, receiver, sourceName) to sourceName
        }

        private fun tryBinderMonitorGestureInput(service: Any, tag: String): Pair<InputMonitor?, String> {
            val methods = service.javaClass.methods.filter { it.name == "monitorGestureInput" }
            if (methods.isEmpty()) return null to "$tag=noMethod"
            val errors = mutableListOf<String>()
            for (m in methods.sortedByDescending { it.parameterTypes.size }) {
                try {
                    m.isAccessible = true
                    val params = m.parameterTypes
                    val res = when {
                        params.size == 3 &&
                            IBinder::class.java.isAssignableFrom(params[0]) &&
                            params[1] == String::class.java &&
                            params[2] == Int::class.javaPrimitiveType -> {
                            m.invoke(service, Binder(), MONITOR_NAME, Display.DEFAULT_DISPLAY)
                        }
                        params.size == 2 &&
                            params[0] == String::class.java &&
                            params[1] == Int::class.javaPrimitiveType -> {
                            m.invoke(service, MONITOR_NAME, Display.DEFAULT_DISPLAY)
                        }
                        params.size == 3 &&
                            params[0] == String::class.java &&
                            params[1] == Int::class.javaPrimitiveType &&
                            IBinder::class.java.isAssignableFrom(params[2]) -> {
                            m.invoke(service, MONITOR_NAME, Display.DEFAULT_DISPLAY, Binder())
                        }
                        else -> continue
                    }
                    if (res is InputMonitor) {
                        return res to "$tag(${params.size}arg)"
                    }
                } catch (t: Throwable) {
                    val u = unwrap(t)
                    errors.add("${m.parameterTypes.size}arg:${u.javaClass.simpleName}:${u.message}")
                }
            }
            return null to "$tag=[${errors.joinToString(",")}]"
        }
    }
}

/**
 * Privileged UserService executed inside Shizuku's process (uid 2000 shell).
 *
 * Cross-Android (Android 11–16 / API 30–36) Multi-Touch Macro Backend:
 * - Unlocks hidden APIs immediately upon service construction.
 * - Uses `IInputManager.injectInputEvent` (with `InputManagerGlobal` / `InputManager` fallback)
 *   paired with `LvngInputMonitorHost` (`InputMonitor` + `InputEventReceiver`) to merge virtual
 *   macro touches (`MACRO_POINTER_ID = 29`) seamlessly onto active physical touches using
 *   `ACTION_POINTER_DOWN` / `ACTION_POINTER_UP` with matching `deviceId`, `source`, `displayId`,
 *   and `downTime`.
 */
@Keep
class LvngShizukuInputService : Binder() {

    private fun toSnapshot(me: MotionEvent, index: Int, id: Int): PointerStreamCoordinator.PointerSnapshot {
        return PointerStreamCoordinator.PointerSnapshot(
            id = id,
            x = me.getX(index),
            y = me.getY(index),
            pressure = me.getPressure(index).coerceIn(0.05f, 1.0f),
            size = me.getSize(index).coerceAtLeast(0.04f),
            touchMajor = me.getTouchMajor(index).let { if (it > 0f) it else 12f },
            touchMinor = me.getTouchMinor(index).let { if (it > 0f) it else 12f },
            toolType = me.getToolType(index).let {
                if (it == MotionEvent.TOOL_TYPE_UNKNOWN) MotionEvent.TOOL_TYPE_FINGER else it
            }
        )
    }

    private data class ActiveSensiSession(
        val generation: Long,
        val physPointerId: Int,
        val rule: SensitivityRule,
        val screenW: Int,
        val screenH: Int,
        val startPhysX: Float,
        val startPhysY: Float,
        var lastPhysX: Float,
        var lastPhysY: Float,
        var lastPhysTimeMs: Long,
        var virtualX: Float,
        var virtualY: Float,
        var remX: Float = 0f,
        var remY: Float = 0f,
        var started: Boolean = false
    )

    private data class MacroPhaseDiag(
        val action: String,
        val pointerId: Int,
        val x: Float,
        val y: Float,
        val downTime: Long,
        val eventTime: Long,
        val deviceId: Int,
        val source: Int,
        val displayId: Int,
        val ok: Boolean,
        val injectElapsedUs: Long
    )

    private object HiddenApiHelper {
        private val initDone = AtomicBoolean(false)

        @Volatile
        var unlockError: String? = null
            private set

        fun unlock(): String? {
            if (!initDone.compareAndSet(false, true)) return unlockError
            val err = runUnlock()
            unlockError = err
            if (err != null) {
                Log.w(DIAG_TAG, "unlockHiddenApis warning: $err")
            } else {
                Log.i(DIAG_TAG, "unlockHiddenApis OK (API ${Build.VERSION.SDK_INT})")
            }
            return err
        }

        private fun runUnlock(): String? {
            return try {
                val classArrayType = emptyArray<Class<*>>()::class.java
                val stringArrayType = emptyArray<String>()::class.java
                val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
                val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                    "getDeclaredMethod",
                    String::class.java,
                    classArrayType
                )
                val vmRuntimeClass = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
                val getRuntime = getDeclaredMethod.invoke(
                    vmRuntimeClass,
                    "getRuntime",
                    emptyArray<Class<*>>()
                ) as Method
                val setExemptions = getDeclaredMethod.invoke(
                    vmRuntimeClass,
                    "setHiddenApiExemptions",
                    arrayOf<Class<*>>(stringArrayType)
                ) as Method
                getRuntime.isAccessible = true
                setExemptions.isAccessible = true
                val runtime = getRuntime.invoke(null)
                setExemptions.invoke(runtime, arrayOf("L"))
                null
            } catch (t1: Throwable) {
                try {
                    val stringArrayType = emptyArray<String>()::class.java
                    val vmRuntimeClass = Class.forName("dalvik.system.VMRuntime")
                    val getRuntime = vmRuntimeClass.getDeclaredMethod("getRuntime").apply { isAccessible = true }
                    val setExemptions = vmRuntimeClass.getDeclaredMethod(
                        "setHiddenApiExemptions",
                        stringArrayType
                    ).apply { isAccessible = true }
                    setExemptions.invoke(getRuntime.invoke(null), arrayOf("L"))
                    null
                } catch (t2: Throwable) {
                    val u1 = unwrap(t1)
                    val u2 = unwrap(t2)
                    "meta=${u1.javaClass.simpleName}:${u1.message}; direct=${u2.javaClass.simpleName}:${u2.message}"
                }
            }
        }
    }

    private inner class FrameworkTouchInjector : VirtualPointerHost {
        private val lifecycleLock = Any()
        private val injectLock = Any()
        private val streamLock = Any()

        private val ready = AtomicBoolean(false)

        @Volatile
        var status: String = COMPOSITOR_STOPPED
            private set

        @Volatile
        var detail: String = "InputInjector belum dimulai"
            private set

        @Volatile
        private var inputInjectorObj: Any? = null

        @Volatile
        private var iInputManagerObj: Any? = null

        @Volatile
        private var injectInputEventMethod: Method? = null

        @Volatile
        private var setDisplayIdMethod: Method? = null

        @Volatile
        private var getDisplayIdMethod: Method? = null

        @Volatile
        private var monitorHost: LvngInputMonitorHost? = null

        @Volatile
        private var monitorWarning: String? = null

        @Volatile
        private var resolvedTouchDeviceId: Int = 0

        @Volatile
        private var lastInjectFailureDetail: String? = null

        @Volatile
        private var hasVerifiedTouchInjection: Boolean = false

        // Single coordinated stream state guarded by streamLock:
        // physical 0..14 | macro 15 | wasd 16 | mouseAim 17 | aimPan 18 | sentuh 19..31
        private val streamCoordinator = PointerStreamCoordinator()

        private fun updateState(newStatus: String, newDetail: String, isError: Boolean = false) {
            status = newStatus
            detail = newDetail
            if (isError) {
                Log.e(DIAG_TAG, "Injector status=$newStatus | $newDetail")
            } else {
                Log.i(DIAG_TAG, "Injector status=$newStatus | $newDetail")
            }
        }

        fun isReady(): Boolean = ready.get() && status == COMPOSITOR_GRABBED && inputInjectorObj != null

        fun start(): Boolean {
            synchronized(lifecycleLock) {
                if (isReady()) {
                    if (monitorHost == null) {
                        openMonitorLocked()
                        val monInfo = monitorHost?.sourceDescription ?: "no-monitor (${monitorWarning ?: "unknown"})"
                        updateState(
                            COMPOSITOR_GRABBED,
                            "Aktif (API ${Build.VERSION.SDK_INT}, $monInfo, devId=$resolvedTouchDeviceId)"
                        )
                    }
                    return true
                }

                updateState(COMPOSITOR_STARTING, "Menyiapkan Android ${Build.VERSION.RELEASE} InputInjector...")
                HiddenApiHelper.unlock()

                if (!ensureBinderMethods()) {
                    ready.set(false)
                    return false
                }

                if (resolvedTouchDeviceId <= 0) {
                    resolvedTouchDeviceId = discoverPhysicalTouchDeviceId()
                }

                openMonitorLocked()

                lastInjectFailureDetail = null
                ready.set(true)
                val monInfo = monitorHost?.sourceDescription ?: "no-monitor (${monitorWarning ?: "unknown"})"
                updateState(
                    COMPOSITOR_GRABBED,
                    "Aktif (API ${Build.VERSION.SDK_INT}, $monInfo, devId=$resolvedTouchDeviceId)"
                )
                return true
            }
        }

        // Membuka InputMonitor bila belum ada. Wajib dipanggil di dalam lifecycleLock.
        private fun openMonitorLocked() {
            if (monitorHost != null) return
            val (host, monitorDesc) = runCatching {
                LvngInputMonitorHost.open(iInputManagerObj) { me ->
                    onMonitorMotionEvent(me)
                }
            }.getOrElse { t ->
                val u = unwrap(t)
                null to "LvngInputMonitorHost exception: ${u.javaClass.simpleName}: ${u.message}"
            }

            if (host != null) {
                monitorHost = host
                monitorWarning = null
            } else {
                monitorWarning = monitorDesc
                Log.w(DIAG_TAG, "InputMonitor tidak tersedia, lanjut single-pointer fallback: $monitorDesc")
            }
        }

        /** Coba buka ulang monitor (mis. gagal saat warmup) sebelum loop Macro berjalan. */
        fun ensureMonitorOpen() {
            if (monitorHost != null) return
            synchronized(lifecycleLock) { openMonitorLocked() }
        }

        // True while a Macro repeat loop is running. The overlay trigger pointer itself is
        // excluded from game-owned contacts by PointerStreamCoordinator.
        @Volatile
        private var macroLoopActive = false
        private val consecutiveSoloSkips = AtomicInteger(0)
        private val macroHoldWakeSeq = AtomicLong(0L)
        private val macroWorkerThread = AtomicReference<Thread?>(null)
        private val lastMonitorMoveLogMs = AtomicLong(0L)
        private val lastInjectMoveLogMs = AtomicLong(0L)
        private val lastMacroDiagLogMs = AtomicLong(0L)
        private val lastSkipLogMs = AtomicLong(0L)
        private val macroCycleSeq = AtomicLong(0L)

        // Tracks raw hardware down/up state for the overlay trigger pointer so REPEAT_TAP stays
        // active when triggerView receives ACTION_CANCEL after shrinking/FLAG_NOT_TOUCHABLE,
        // and stops within <1ms the instant the physical finger lifts off the touchscreen.
        private val hardwareDownIds = LinkedHashSet<Int>()
        @Volatile
        private var watchedTriggerPointerId: Int = -1
        @Volatile
        private var watchedTriggerReleased: Boolean = false
        private var watchEpoch: Long = 0L
        private var releasedEpoch: Long = -1L
        @Volatile
        private var activeRepeatTriggerPointerId: Int = -1
        @Volatile
        private var armMonitorReleaseForRepeat: Boolean = false
        private val monitorStopExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "LvngMonitorMacroStop").apply { isDaemon = true }
        }

        @Volatile
        private var lastMacroDownDiag: MacroPhaseDiag? = null

        @Volatile
        private var lastMacroUpDiag: MacroPhaseDiag? = null

        fun hasMonitor(): Boolean = monitorHost != null

        fun setMacroLoopActive(active: Boolean) {
            macroLoopActive = active
            if (!active) {
                consecutiveSoloSkips.set(0)
                armMonitorReleaseForRepeat = false
            }
        }

        fun setActiveRepeatTriggerPointerId(pointerId: Int, monitorReleaseEnabled: Boolean = false) {
            synchronized(streamLock) {
                activeRepeatTriggerPointerId = pointerId
                armMonitorReleaseForRepeat = pointerId >= 0 && monitorReleaseEnabled
            }
        }

        fun armMonitorReleaseForPointer(pointerId: Int): Boolean {
            if (pointerId < 0 || monitorHost == null) return false
            synchronized(streamLock) {
                if (watchedTriggerPointerId == pointerId && watchedTriggerReleased && releasedEpoch == watchEpoch) {
                    return false
                }
                activeRepeatTriggerPointerId = pointerId
                armMonitorReleaseForRepeat = true
                return true
            }
        }

        fun wasWatchedTriggerReleased(pointerId: Int): Boolean {
            if (pointerId < 0 || monitorHost == null) return false
            synchronized(streamLock) {
                return watchedTriggerPointerId == pointerId &&
                    watchedTriggerReleased &&
                    releasedEpoch == watchEpoch
            }
        }

        fun isMonitorReleaseArmed(): Boolean = armMonitorReleaseForRepeat

        fun setMacroTriggerPointerId(pointerId: Int, ignored: Boolean) {
            // Flush the monitor queue first so DOWN/UP from the overlay trigger cannot race
            // with the exclusion update. The trigger finger belongs to LVNG's overlay window,
            // not to the game window, and must not become the first pointer of the game's stream.
            monitorHost?.drainPendingEvents(12L)
            synchronized(streamLock) {
                streamCoordinator.setIgnoredOverlayPointerId(pointerId, ignored)
                if (ignored && pointerId >= 0) {
                    watchEpoch++
                    watchedTriggerPointerId = pointerId
                    watchedTriggerReleased = false
                    releasedEpoch = -1L
                } else if (!ignored && (pointerId < 0 || pointerId == watchedTriggerPointerId)) {
                    if (pointerId < 0) {
                        streamCoordinator.clearIgnoredOverlayPointerIds()
                    }
                    watchEpoch++
                    watchedTriggerPointerId = -1
                    watchedTriggerReleased = true
                    releasedEpoch = -1L
                    armMonitorReleaseForRepeat = false
                    if (activeRepeatTriggerPointerId == pointerId || pointerId < 0) {
                        activeRepeatTriggerPointerId = -1
                    }
                }
            }
        }

        fun ensureTriggerPointerWatched(pointerId: Int, forceArm: Boolean = false) {
            if (pointerId < 0) return
            monitorHost?.drainPendingEvents(6L)
            synchronized(streamLock) {
                streamCoordinator.setIgnoredOverlayPointerId(pointerId, true)
                if (forceArm || watchedTriggerPointerId != pointerId) {
                    watchEpoch++
                    watchedTriggerPointerId = pointerId
                    watchedTriggerReleased = false
                    releasedEpoch = -1L
                }
            }
        }

        private fun sleepMacroHoldWithWakeupNanos(holdNs: Long, startWakeSeq: Long, genCheck: Long?) {
            if (holdNs <= 0L) return
            val startNs = System.nanoTime()
            val minConcurrentPulseNs = minOf(holdNs, 16_000_000L)
            val deadlineNs = startNs + holdNs
            while (true) {
                if (genCheck != null && repeatGeneration.get() != genCheck) return
                val nowNs = System.nanoTime()
                if (nowNs >= deadlineNs) return
                if ((nowNs - startNs) >= minConcurrentPulseNs && macroHoldWakeSeq.get() != startWakeSeq) {
                    return
                }
                val remainingNs = deadlineNs - nowNs
                LockSupport.parkNanos(remainingNs.coerceAtMost(2_000_000L))
            }
        }

        override fun ensureInjectorStarted(): Boolean = isReady() || start()

        fun stop() {
            synchronized(lifecycleLock) {
                releaseMacroIfActive()
                releaseAllKeymapPointers()
                ready.set(false)
                hasVerifiedTouchInjection = false
                val prevHost = monitorHost
                monitorHost = null
                prevHost?.dispose()
                synchronized(streamLock) {
                    streamCoordinator.clearAll()
                }
                if (status != COMPOSITOR_FAILED) {
                    updateState(COMPOSITOR_STOPPED, "InputInjector dihentikan")
                }
            }
        }

        fun markFailed(reason: String) {
            ready.set(false)
            updateState(COMPOSITOR_FAILED, reason, isError = true)
        }

        private fun ensureBinderMethods(): Boolean {
            if (inputInjectorObj != null && injectInputEventMethod != null) return true
            val errors = mutableListOf<String>()

            // Resolve displayId helpers
            setDisplayIdMethod = runCatching {
                MotionEvent::class.java.methods.firstOrNull {
                    it.name == "setDisplayId" && it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == Int::class.javaPrimitiveType
                }?.apply { isAccessible = true }
            }.getOrNull()

            getDisplayIdMethod = runCatching {
                InputEvent::class.java.methods.firstOrNull {
                    it.name == "getDisplayId" && it.parameterTypes.isEmpty()
                }?.apply { isAccessible = true }
            }.getOrNull()

            // 1) Try direct IInputManager Binder via ServiceManager
            try {
                val smClass = Class.forName("android.os.ServiceManager")
                val getService = smClass.getMethod("getService", String::class.java)
                val inputBinder = getService.invoke(null, "input") as? IBinder
                if (inputBinder != null) {
                    val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
                    val im = stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, inputBinder)
                    if (im != null) {
                        iInputManagerObj = im
                        val m = runCatching {
                            im.javaClass.getMethod(
                                "injectInputEvent",
                                InputEvent::class.java,
                                Int::class.javaPrimitiveType
                            ).apply { isAccessible = true }
                        }.getOrNull()
                        if (m != null) {
                            inputInjectorObj = im
                            injectInputEventMethod = m
                            return true
                        }
                        errors.add("IInputManager.injectInputEvent tidak ditemukan")
                    } else {
                        errors.add("IInputManager.Stub.asInterface=null")
                    }
                } else {
                    errors.add("ServiceManager.getService(input)=null")
                }
            } catch (t: Throwable) {
                val u = unwrap(t)
                errors.add("IInputManager=${u.javaClass.simpleName}:${u.message}")
            }

            // 2) Try InputManagerGlobal.getInstance() (Android 14–16)
            try {
                val imgClass = Class.forName("android.hardware.input.InputManagerGlobal")
                val inst = imgClass.getMethod("getInstance").invoke(null)
                val m = imgClass.methods.firstOrNull {
                    it.name == "injectInputEvent" &&
                        it.parameterTypes.size == 2 &&
                        InputEvent::class.java.isAssignableFrom(it.parameterTypes[0]) &&
                        it.parameterTypes[1] == Int::class.javaPrimitiveType
                }?.apply { isAccessible = true }
                if (inst != null && m != null) {
                    inputInjectorObj = inst
                    injectInputEventMethod = m
                    return true
                }
            } catch (t: Throwable) {
                val u = unwrap(t)
                errors.add("InputManagerGlobal=${u.javaClass.simpleName}:${u.message}")
            }

            // 3) Try InputManager.getInstance() (Android 11–13)
            try {
                val imClass = Class.forName("android.hardware.input.InputManager")
                val inst = imClass.getMethod("getInstance").invoke(null)
                val m = imClass.methods.firstOrNull {
                    it.name == "injectInputEvent" &&
                        it.parameterTypes.size == 2 &&
                        InputEvent::class.java.isAssignableFrom(it.parameterTypes[0]) &&
                        it.parameterTypes[1] == Int::class.javaPrimitiveType
                }?.apply { isAccessible = true }
                if (inst != null && m != null) {
                    inputInjectorObj = inst
                    injectInputEventMethod = m
                    return true
                }
            } catch (t: Throwable) {
                val u = unwrap(t)
                errors.add("InputManager=${u.javaClass.simpleName}:${u.message}")
            }

            updateState(
                COMPOSITOR_FAILED,
                "IInputManager tidak tersedia [${errors.joinToString("; ")}]",
                isError = true
            )
            return false
        }

        private fun formatMotionAction(action: Int): String {
            val masked = action and MotionEvent.ACTION_MASK
            val idx = (action and MotionEvent.ACTION_POINTER_INDEX_MASK) ushr MotionEvent.ACTION_POINTER_INDEX_SHIFT
            return when (masked) {
                MotionEvent.ACTION_DOWN -> "DOWN"
                MotionEvent.ACTION_UP -> "UP"
                MotionEvent.ACTION_MOVE -> "MOVE"
                MotionEvent.ACTION_CANCEL -> "CANCEL"
                MotionEvent.ACTION_POINTER_DOWN -> "PTR_DOWN($idx)"
                MotionEvent.ACTION_POINTER_UP -> "PTR_UP($idx)"
                else -> "0x${action.toString(16)}"
            }
        }

        private fun formatPointerIds(pointers: List<PointerStreamCoordinator.PointerSnapshot>): String {
            if (pointers.isEmpty()) return "[]"
            val sb = StringBuilder(pointers.size * 3 + 2).append('[')
            for (i in pointers.indices) {
                if (i > 0) sb.append(',')
                sb.append(pointers[i].id)
            }
            return sb.append(']').toString()
        }

        private fun onMonitorMotionEvent(me: MotionEvent) {
            if ((me.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                (me.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
            ) {
                keymapEngine.onFrameworkMouseEvent(me)
                return
            }
            if ((me.source and InputDevice.SOURCE_TOUCHSCREEN) != InputDevice.SOURCE_TOUCHSCREEN) return

            val pointerCount = me.pointerCount
            if (pointerCount <= 0) return

            val actionMasked = me.actionMasked
            if (actionMasked != MotionEvent.ACTION_DOWN &&
                actionMasked != MotionEvent.ACTION_POINTER_DOWN &&
                actionMasked != MotionEvent.ACTION_MOVE &&
                actionMasked != MotionEvent.ACTION_POINTER_UP &&
                actionMasked != MotionEvent.ACTION_UP &&
                actionMasked != MotionEvent.ACTION_CANCEL
            ) {
                return
            }

            // Keep the complete pointer list here. PointerStreamCoordinator filters our own
            // injected echoes via (eventTime, downTime, action) and virtual transition checks,
            // while isolating physical IDs (0..14) from virtual IDs (15..31).
            val snapshots = ArrayList<PointerStreamCoordinator.PointerSnapshot>(pointerCount)
            for (i in 0 until pointerCount) {
                val pid = me.getPointerId(i)
                snapshots.add(toSnapshot(me, i, pid))
            }
            if (snapshots.isEmpty()) return

            val actionIdx = me.actionIndex
            val eventTime = me.eventTime
            val downTime = me.downTime
            val devId = me.deviceId

            val observedDisp = runCatching {
                (getDisplayIdMethod?.invoke(me) as? Int) ?: Display.DEFAULT_DISPLAY
            }.getOrDefault(Display.DEFAULT_DISPLAY)

            if (devId > 0) {
                resolvedTouchDeviceId = devId
            }

            val result: PointerStreamCoordinator.PhysicalEventResult
            val activePhysIds: Set<Int>
            val activeVirtIds: Set<Int>
            val shouldWakeMacroHold: Boolean
            var triggerJustReleasedInMonitor = false
            synchronized(streamLock) {
                result = streamCoordinator.onPhysicalEvent(
                    actionMasked = actionMasked,
                    actionIndex = actionIdx,
                    downTime = downTime,
                    deviceId = devId,
                    source = me.source,
                    displayId = observedDisp,
                    eventPointers = snapshots,
                    eventTime = eventTime
                )
                val containsVirtualId = snapshots.any { PointerStreamCoordinator.isVirtualPointerId(it.id) }
                val isSingleFingerEdge = actionMasked == MotionEvent.ACTION_DOWN || actionMasked == MotionEvent.ACTION_UP
                val isGenuinePhysical = (!isSingleFingerEdge || !containsVirtualId) && (
                    result.accepted ||
                        result.reason == "overlay_trigger_pointer_ignored" ||
                        result.reason == "overlay_trigger_cancel_ignored"
                    )
                if (isGenuinePhysical) {
                    when (actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            hardwareDownIds.clear()
                            val downId = snapshots[0].id
                            if (downId in 0..PointerStreamCoordinator.MAX_PHYSICAL_POINTER_ID) {
                                hardwareDownIds.add(downId)
                                if (downId == watchedTriggerPointerId) {
                                    watchedTriggerReleased = false
                                    releasedEpoch = -1L
                                }
                            }
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            val idxId = snapshots.getOrNull(actionIdx)?.id ?: -1
                            if (idxId in 0..PointerStreamCoordinator.MAX_PHYSICAL_POINTER_ID) {
                                hardwareDownIds.add(idxId)
                                if (idxId == watchedTriggerPointerId) {
                                    watchedTriggerReleased = false
                                    releasedEpoch = -1L
                                }
                            }
                        }
                        MotionEvent.ACTION_POINTER_UP -> {
                            val liftedId = snapshots.getOrNull(actionIdx)?.id ?: -1
                            if (liftedId >= 0) {
                                hardwareDownIds.remove(liftedId)
                                if (liftedId == watchedTriggerPointerId) {
                                    watchedTriggerReleased = true
                                    releasedEpoch = watchEpoch
                                    if (armMonitorReleaseForRepeat && liftedId == activeRepeatTriggerPointerId) {
                                        triggerJustReleasedInMonitor = true
                                    }
                                }
                            }
                        }
                        MotionEvent.ACTION_UP -> {
                            val watchedId = watchedTriggerPointerId
                            hardwareDownIds.clear()
                            if (watchedId >= 0) {
                                watchedTriggerReleased = true
                                releasedEpoch = watchEpoch
                                if (armMonitorReleaseForRepeat && watchedId == activeRepeatTriggerPointerId) {
                                    triggerJustReleasedInMonitor = true
                                }
                            }
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            // Window cancellation during shrink must not terminate a physically held
                            // macro trigger; real lift arrives via UP/POINTER_UP.
                            Log.d(
                                DIAG_TAG,
                                "[Monitor] ACTION_CANCEL observed while watchedTrigger=$watchedTriggerPointerId (ignored for hold release)"
                            )
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val watchedId = watchedTriggerPointerId
                            if (watchedId >= 0 &&
                                snapshots.any { it.id in 0..PointerStreamCoordinator.MAX_PHYSICAL_POINTER_ID } &&
                                snapshots.none { it.id == watchedId } &&
                                hardwareDownIds.remove(watchedId)
                            ) {
                                watchedTriggerReleased = true
                                releasedEpoch = watchEpoch
                                if (armMonitorReleaseForRepeat && watchedId == activeRepeatTriggerPointerId) {
                                    triggerJustReleasedInMonitor = true
                                }
                            }
                        }
                    }
                }
                activePhysIds = streamCoordinator.activePhysicalIds()
                activeVirtIds = streamCoordinator.activeVirtualIds()
                // A finger landing on the game while the macro trigger is held can arrive as
                // ACTION_DOWN (split-touch: it is a new target window stream), not only as
                // ACTION_POINTER_DOWN. Wake the macro hold for every accepted physical contact
                // lifecycle edge so the current synthetic pulse is lifted promptly; the next
                // repeat cycle can then join the live physical stream instead of leaving a stale
                // solo macro DOWN active over the user's HUD interaction.
                shouldWakeMacroHold = result.accepted &&
                    (actionMasked == MotionEvent.ACTION_DOWN ||
                        actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
                        actionMasked == MotionEvent.ACTION_POINTER_UP ||
                        actionMasked == MotionEvent.ACTION_UP ||
                        actionMasked == MotionEvent.ACTION_CANCEL) &&
                    streamCoordinator.isVirtualActive(MACRO_POINTER_ID)
            }

            if (triggerJustReleasedInMonitor) {
                val releaseGen = repeatGeneration.incrementAndGet()
                repeatThread?.let { t ->
                    LockSupport.unpark(t)
                    t.interrupt()
                }
                monitorStopExecutor.execute {
                    stopRepeatTapIfGeneration(releaseGen)
                }
            }

            if (shouldWakeMacroHold) {
                macroHoldWakeSeq.incrementAndGet()
                macroWorkerThread.get()?.let { LockSupport.unpark(it) }
            }

            if (actionMasked != MotionEvent.ACTION_MOVE) {
                if (result.accepted || result.reason != "synthetic_echo") {
                    Log.d(
                        DIAG_TAG,
                        "[Monitor] action=${formatMotionAction(me.action)} idx=$actionIdx count=$pointerCount " +
                            "t=$eventTime down=$downTime dev=$devId disp=$observedDisp " +
                            "res=${result.reason} seq=${result.physicalStateSeq} " +
                            "inPtrs=${formatPointerIds(snapshots)} phys=$activePhysIds virt=$activeVirtIds"
                    )
                } else if (snapshots.any { it.id == MACRO_POINTER_ID }) {
                    Log.i(
                        DIAG_TAG,
                        "[MonitorEcho] action=${formatMotionAction(me.action)} idx=$actionIdx t=$eventTime down=$downTime " +
                            "dev=$devId disp=$observedDisp res=${result.reason} inPtrs=${formatPointerIds(snapshots)}"
                    )
                }
            } else {
                val nowLog = SystemClock.uptimeMillis()
                val prevLog = lastMonitorMoveLogMs.get()
                if (nowLog - prevLog >= 250L && lastMonitorMoveLogMs.compareAndSet(prevLog, nowLog)) {
                    Log.d(
                        DIAG_TAG,
                        "[Monitor] action=MOVE count=$pointerCount t=$eventTime down=$downTime dev=$devId " +
                            "res=${result.reason} phys=$activePhysIds virt=$activeVirtIds"
                    )
                }
            }
        }

        private fun discoverPhysicalTouchDeviceId(): Int {
            return runCatching {
                val ids = InputDevice.getDeviceIds()
                var bestId = 0
                var bestArea = -1f
                for (id in ids) {
                    val dev = InputDevice.getDevice(id) ?: continue
                    if (!dev.isEnabled || dev.isVirtual) continue
                    val sources = dev.sources
                    if ((sources and InputDevice.SOURCE_TOUCHSCREEN) != InputDevice.SOURCE_TOUCHSCREEN) continue
                    if (dev.name.equals(LEGACY_VIRTUAL_NAME, ignoreCase = true)) continue
                    val rx = dev.getMotionRange(MotionEvent.AXIS_X)
                    val ry = dev.getMotionRange(MotionEvent.AXIS_Y)
                    val area = if (rx != null && ry != null) rx.max * ry.max else 0f
                    if (bestId == 0 || area > bestArea) {
                        bestId = id
                        bestArea = area
                    }
                }
                bestId
            }.getOrDefault(0)
        }

        fun tapOnce(
            xPx: Float,
            yPx: Float,
            holdMs: Long,
            genCheck: Long?
        ): Boolean = tapOnceNanos(xPx, yPx, holdMs * 1_000_000L, genCheck, logDiag = true)

        fun tapOnceNanos(
            xPx: Float,
            yPx: Float,
            holdNs: Long,
            genCheck: Long?,
            logDiag: Boolean = true
        ): Boolean {
            if (!isReady() && !start()) return false

            val cycleId = macroCycleSeq.incrementAndGet()
            val kind = if (genCheck == null) "SINGLE" else "REPEAT"
            val cycleStartNs = System.nanoTime()
            if (logDiag) {
                val physPre = synchronized(streamLock) { streamCoordinator.activePhysicalIds() }
                val virtPre = synchronized(streamLock) { streamCoordinator.activeVirtualIds() }
                Log.i(
                    DIAG_TAG,
                    "[MacroTap] START cycle=$cycleId kind=$kind xy=(${"%.1f".format(xPx)},${"%.1f".format(yPx)}) " +
                        "reqHoldNs=$holdNs phys=$physPre virt=$virtPre"
                )
            }

            var downSent = false
            var upSent = false
            lastMacroDownDiag = null
            lastMacroUpDiag = null
            var downNs = 0L
            macroWorkerThread.set(Thread.currentThread())
            try {
                val startWakeSeq = macroHoldWakeSeq.get()
                downSent = upsertVirtualPointerInternal(MACRO_POINTER_ID, xPx, yPx, markFailedOnZeroContacts = true)
                downNs = System.nanoTime()
                if (logDiag || !downSent) {
                    val dDiag = lastMacroDownDiag
                    Log.i(
                        DIAG_TAG,
                        "[MacroDown] cycle=$cycleId sent=$downSent action=${dDiag?.action ?: "SKIPPED"} " +
                            "ptr=${dDiag?.pointerId ?: MACRO_POINTER_ID} xy=(${"%.1f".format(dDiag?.x ?: xPx)},${"%.1f".format(dDiag?.y ?: yPx)}) " +
                            "downTime=${dDiag?.downTime ?: -1L} eventTime=${dDiag?.eventTime ?: -1L} " +
                            "dev=${dDiag?.deviceId ?: -1} src=0x${(dDiag?.source ?: 0).toString(16)} " +
                            "disp=${dDiag?.displayId ?: -1} ok=${dDiag?.ok ?: false}"
                    )
                }
                if (!downSent) {
                    return false
                }
                if (holdNs > 0L) {
                    sleepMacroHoldWithWakeupNanos(holdNs, startWakeSeq, genCheck)
                }
            } finally {
                macroWorkerThread.compareAndSet(Thread.currentThread(), null)
                if (downSent) {
                    upSent = removeVirtualPointer(MACRO_POINTER_ID)
                    if (logDiag || !upSent) {
                        val upNs = System.nanoTime()
                        val downToUpWallMs = ((upNs - downNs) / 1_000_000L).coerceAtLeast(0L)
                        val dDiag = lastMacroDownDiag
                        val uDiag = lastMacroUpDiag
                        val eventDeltaMs = if (dDiag != null && uDiag != null && uDiag.eventTime >= dDiag.eventTime) {
                            uDiag.eventTime - dDiag.eventTime
                        } else {
                            -1L
                        }
                        Log.i(
                            DIAG_TAG,
                            "[MacroUp] cycle=$cycleId sent=$upSent action=${uDiag?.action ?: "NONE"} " +
                                "ptr=${uDiag?.pointerId ?: MACRO_POINTER_ID} xy=(${"%.1f".format(uDiag?.x ?: xPx)},${"%.1f".format(uDiag?.y ?: yPx)}) " +
                                "downTime=${uDiag?.downTime ?: -1L} eventTime=${uDiag?.eventTime ?: -1L} " +
                                "downToUpMs=$downToUpWallMs eventDeltaMs=$eventDeltaMs " +
                                "dev=${uDiag?.deviceId ?: -1} src=0x${(uDiag?.source ?: 0).toString(16)} " +
                                "disp=${uDiag?.displayId ?: -1} ok=${uDiag?.ok ?: false}"
                        )
                    }
                }
                if (logDiag) {
                    val totalMs = ((System.nanoTime() - cycleStartNs) / 1_000_000L).coerceAtLeast(0L)
                    val physPost = synchronized(streamLock) { streamCoordinator.activePhysicalIds() }
                    val virtPost = synchronized(streamLock) { streamCoordinator.activeVirtualIds() }
                    Log.i(
                        DIAG_TAG,
                        "[MacroTap] END cycle=$cycleId kind=$kind downSent=$downSent upSent=$upSent totalMs=$totalMs " +
                            "phys=$physPost virt=$virtPost"
                    )
                }
            }
            return true
        }

        fun releaseMacroIfActive() {
            removeVirtualPointer(MACRO_POINTER_ID)
        }

        private fun upsertVirtualPointerInternal(
            pointerId: Int,
            xPx: Float,
            yPx: Float,
            markFailedOnZeroContacts: Boolean,
            allowRetryAfterDrain: Boolean = true,
            allowSoloDown: Boolean = true
        ): Boolean {
            if (!isReady() && !start()) return false
            synchronized(injectLock) {
                monitorHost?.drainPendingEvents(2L)
                val firstPlan = synchronized(streamLock) {
                    streamCoordinator.planUpsert(
                        pointerId = pointerId,
                        xPx = xPx,
                        yPx = yPx,
                        nowMs = SystemClock.uptimeMillis(),
                        fallbackTouchDeviceId = resolvedTouchDeviceId
                    ).also { plan ->
                        when (plan) {
                            is PointerStreamCoordinator.UpsertPlan.MoveExisting ->
                                streamCoordinator.recordInjectedEvent(plan.event)
                            is PointerStreamCoordinator.UpsertPlan.JoinOrDown ->
                                if (!plan.isFreshDown) streamCoordinator.recordInjectedEvent(plan.event)
                        }
                    }
                }

                if (firstPlan is PointerStreamCoordinator.UpsertPlan.MoveExisting) {
                    return injectPlannedEvent(firstPlan.event, INJECT_MODE_ASYNC)
                }

                var joinPlan = firstPlan as PointerStreamCoordinator.UpsertPlan.JoinOrDown
                if (!joinPlan.isFreshDown) {
                    // Non-preemption rule: while ANY physical or virtual contact is active,
                    // NEVER fall back to solo ACTION_DOWN or clear active pointers.
                    for (attempt in 0 until 5) {
                        val preSeq = synchronized(streamLock) { streamCoordinator.physicalStateSeq() }
                        if (injectPlannedEvent(joinPlan.event, INJECT_MODE_WAIT_FOR_RESULT)) {
                            hasVerifiedTouchInjection = true
                            synchronized(streamLock) { streamCoordinator.commitUpsert(joinPlan) }
                            if (pointerId == MACRO_POINTER_ID) consecutiveSoloSkips.set(0)
                            return true
                        }
                        if (!isReady() || attempt >= 4) break
                        Log.w(
                            DIAG_TAG,
                            "[Upsert] Rejected action=${formatMotionAction(joinPlan.event.action)} ptr=$pointerId " +
                                "attempt=$attempt preSeq=$preSeq reason=inject_rejected_replan"
                        )
                        monitorHost?.drainPendingEvents(2L)
                        LockSupport.parkNanos(1_500_000L)
                        val replanned = synchronized(streamLock) {
                            streamCoordinator.planUpsert(
                                pointerId = pointerId,
                                xPx = xPx,
                                yPx = yPx,
                                nowMs = SystemClock.uptimeMillis(),
                                fallbackTouchDeviceId = resolvedTouchDeviceId
                            ).also { plan ->
                                when (plan) {
                                    is PointerStreamCoordinator.UpsertPlan.MoveExisting ->
                                        streamCoordinator.recordInjectedEvent(plan.event)
                                    is PointerStreamCoordinator.UpsertPlan.JoinOrDown ->
                                        if (!plan.isFreshDown) streamCoordinator.recordInjectedEvent(plan.event)
                                }
                            }
                        }
                        when (replanned) {
                            is PointerStreamCoordinator.UpsertPlan.MoveExisting ->
                                return injectPlannedEvent(replanned.event, INJECT_MODE_ASYNC)
                            is PointerStreamCoordinator.UpsertPlan.JoinOrDown -> {
                                if (replanned.isFreshDown) {
                                    joinPlan = replanned
                                    break
                                }
                                joinPlan = replanned
                            }
                        }
                    }
                    if (!joinPlan.isFreshDown) {
                        return false
                    }
                }

                // Reached ONLY when 0 active contacts exist across both physical and virtual streams.
                if (!allowSoloDown) {
                    return false
                }
                // If no game-owned physical contact exists, this macro tap must start a fresh
                // ACTION_DOWN. The overlay's own trigger pointer is excluded by the coordinator;
                // blocking solo DOWN here would make the visual macro pulse without reaching the game.

                var joinedDuringSoloCheck = false
                val preferredDevId = joinPlan.event.deviceId
                val candidateDevIds = when {
                    preferredDevId == 0 && resolvedTouchDeviceId > 0 -> intArrayOf(0, resolvedTouchDeviceId)
                    preferredDevId != 0 -> intArrayOf(preferredDevId, 0)
                    else -> intArrayOf(0)
                }
                for (candDevId in candidateDevIds) {
                    if (!isReady()) break
                    val soloOrJoined = synchronized(streamLock) {
                        if (streamCoordinator.hasAnyActiveContact()) {
                            joinedDuringSoloCheck = true
                            streamCoordinator.planUpsert(
                                pointerId = pointerId,
                                xPx = xPx,
                                yPx = yPx,
                                nowMs = SystemClock.uptimeMillis(),
                                fallbackTouchDeviceId = resolvedTouchDeviceId
                            ).also { plan ->
                                when (plan) {
                                    is PointerStreamCoordinator.UpsertPlan.MoveExisting ->
                                        streamCoordinator.recordInjectedEvent(plan.event)
                                    is PointerStreamCoordinator.UpsertPlan.JoinOrDown ->
                                        if (!plan.isFreshDown) streamCoordinator.recordInjectedEvent(plan.event)
                                }
                            }
                        } else {
                            streamCoordinator.planUpsert(
                                pointerId = pointerId,
                                xPx = xPx,
                                yPx = yPx,
                                nowMs = SystemClock.uptimeMillis(),
                                fallbackTouchDeviceId = resolvedTouchDeviceId,
                                forcedSoloDeviceId = candDevId
                            ).also { plan ->
                                if (plan is PointerStreamCoordinator.UpsertPlan.JoinOrDown) {
                                    streamCoordinator.recordInjectedEvent(plan.event)
                                }
                            }
                        }
                    }
                    when (soloOrJoined) {
                        is PointerStreamCoordinator.UpsertPlan.MoveExisting -> {
                            return injectPlannedEvent(soloOrJoined.event, INJECT_MODE_ASYNC)
                        }
                        is PointerStreamCoordinator.UpsertPlan.JoinOrDown -> {
                            if (injectPlannedEvent(soloOrJoined.event, INJECT_MODE_WAIT_FOR_RESULT)) {
                                hasVerifiedTouchInjection = true
                                synchronized(streamLock) {
                                    if (soloOrJoined.isFreshDown && candDevId == 0 && preferredDevId != 0) {
                                        streamCoordinator.preferZeroDevIdForSolo = true
                                    }
                                    streamCoordinator.commitUpsert(soloOrJoined)
                                }
                                return true
                            }
                            if (joinedDuringSoloCheck && !soloOrJoined.isFreshDown) {
                                // New physical contact arrived mid-flight; retry next candidate or return without tripping failed state.
                                joinedDuringSoloCheck = false
                            }
                        }
                    }
                }

                if (markFailedOnZeroContacts && status != COMPOSITOR_FAILED && !macroLoopActive) {
                    val reason = lastInjectFailureDetail
                        ?: "IInputManager.injectInputEvent ditolak sistem (aktifkan Debugging USB - Setelan keamanan di Opsi Developer)"
                    markFailed(reason)
                }
                return false
            }
        }

        override fun upsertVirtualPointer(pointerId: Int, xPx: Float, yPx: Float): Boolean =
            upsertVirtualPointerInternal(pointerId, xPx, yPx, markFailedOnZeroContacts = false)

        override fun moveVirtualPointer(pointerId: Int, xPx: Float, yPx: Float): Boolean {
            if (!isReady()) return false
            synchronized(injectLock) {
                val planned = synchronized(streamLock) {
                    streamCoordinator.planMove(
                        pointerId = pointerId,
                        xPx = xPx,
                        yPx = yPx,
                        nowMs = SystemClock.uptimeMillis(),
                        fallbackTouchDeviceId = resolvedTouchDeviceId
                    )?.also { streamCoordinator.recordInjectedEvent(it) }
                } ?: return false
                return injectPlannedEvent(planned, INJECT_MODE_ASYNC)
            }
        }

        override fun removeVirtualPointer(pointerId: Int): Boolean {
            synchronized(injectLock) {
                monitorHost?.drainPendingEvents(2L)
                for (attempt in 0 until 6) {
                    val planned = synchronized(streamLock) {
                        streamCoordinator.planRemove(
                            pointerId = pointerId,
                            nowMs = SystemClock.uptimeMillis(),
                            fallbackTouchDeviceId = resolvedTouchDeviceId
                        )?.also { streamCoordinator.recordInjectedEvent(it) }
                    } ?: return false

                    if (injectPlannedEvent(planned, INJECT_MODE_WAIT_FOR_RESULT)) {
                        synchronized(streamLock) {
                            streamCoordinator.commitRemove(pointerId)
                        }
                        return true
                    }
                    if (!isReady() || attempt >= 5) break
                    Log.w(
                        DIAG_TAG,
                        "[Remove] Rejected action=${formatMotionAction(planned.action)} ptr=$pointerId " +
                            "attempt=$attempt reason=inject_rejected_replan"
                    )
                    monitorHost?.drainPendingEvents(2L)
                    LockSupport.parkNanos(1_500_000L)
                }
                if (pointerId == MACRO_POINTER_ID && isReady()) {
                    monitorHost?.drainPendingEvents(2L)
                    val finalPlan = synchronized(streamLock) {
                        streamCoordinator.planRemove(
                            pointerId = pointerId,
                            nowMs = SystemClock.uptimeMillis(),
                            fallbackTouchDeviceId = resolvedTouchDeviceId
                        )?.also { streamCoordinator.recordInjectedEvent(it) }
                    }
                    if (finalPlan != null && injectPlannedEvent(finalPlan, INJECT_MODE_WAIT_FOR_RESULT)) {
                        synchronized(streamLock) {
                            streamCoordinator.commitRemove(pointerId)
                        }
                        return true
                    }
                }
                val committed = synchronized(streamLock) {
                    val physEmpty = !streamCoordinator.hasPhysicalContacts()
                    when {
                        physEmpty || !isReady() -> {
                            streamCoordinator.commitRemove(pointerId)
                            true
                        }
                        pointerId == MACRO_POINTER_ID -> {
                            Log.w(
                                DIAG_TAG,
                                "[Remove] force_clear_desync ptr=$pointerId reason=prevent_move_only_lockup " +
                                    "phys=${streamCoordinator.activePhysicalIds()} virt=${streamCoordinator.activeVirtualIds()}"
                            )
                            streamCoordinator.commitRemove(pointerId)
                            false
                        }
                        else -> {
                            Log.w(
                                DIAG_TAG,
                                "[Remove] Keeping virtual pointer=$pointerId active after retries failed while " +
                                    "physical=${streamCoordinator.activePhysicalIds()} active (reason=prevent_stuck_desync)"
                            )
                            false
                        }
                    }
                }
                return committed
            }
        }

        override fun tapVirtualPointer(pointerId: Int, xPx: Float, yPx: Float, holdMs: Long) {
            if (upsertVirtualPointer(pointerId, xPx, yPx)) {
                try {
                    Thread.sleep(holdMs.coerceIn(15L, 400L))
                } catch (_: InterruptedException) {
                } finally {
                    removeVirtualPointer(pointerId)
                }
            }
        }

        override fun releaseAllKeymapPointers() {
            synchronized(injectLock) {
                val ids = synchronized(streamLock) {
                    streamCoordinator.activeVirtualIds().filter {
                        it != MACRO_POINTER_ID && it != PointerStreamCoordinator.SENSI_POINTER_ID
                    }
                }
                ids.forEach { removeVirtualPointer(it) }
            }
        }

        private val sensiSessionLock = Any()
        @Volatile
        private var configuredSensi: SensitivityConfig = SensitivityConfig()
        @Volatile
        private var sensiScreenW: Int = 0
        @Volatile
        private var sensiScreenH: Int = 0
        @Volatile
        private var sensiNodeHitRadiusPx: Float = 0f

        fun updateSensitivityConfig(
            config: SensitivityConfig,
            screenW: Int,
            screenH: Int,
            nodeHitRadiusPx: Float
        ) {
            var shouldEndExisting = false
            synchronized(sensiSessionLock) {
                configuredSensi = config
                sensiScreenW = screenW
                sensiScreenH = screenH
                sensiNodeHitRadiusPx = nodeHitRadiusPx
                if (!config.isActive || !config.hasAnyRule() || screenW <= 0 || screenH <= 0) {
                    shouldEndExisting = synchronized(streamLock) {
                        streamCoordinator.isVirtualActive(PointerStreamCoordinator.SENSI_POINTER_ID)
                    }
                }
            }
            if (shouldEndExisting) {
                endSensiTouch()
            }
        }

        private fun startCompanionSensiTouch(xPx: Float, yPx: Float): SensiInjectResult {
            if (!isReady() && !start()) {
                return SensiInjectResult(
                    ok = false,
                    statusDetail = "Injector belum siap ($status)",
                    errorDetail = detail
                )
            }
            ensureMonitorOpen()
            if (monitorHost == null) {
                val warn = monitorWarning ?: "InputMonitor tidak tersedia"
                Log.w(DIAG_TAG, "[SensiDiag] START gagal: $warn")
                return SensiInjectResult(
                    ok = false,
                    statusDetail = "InputMonitor gagal",
                    errorDetail = warn
                )
            }
            for (waitTry in 0 until 4) {
                if (synchronized(streamLock) { streamCoordinator.hasPhysicalContacts() }) break
                monitorHost?.drainPendingEvents(3L)
                if (synchronized(streamLock) { streamCoordinator.hasPhysicalContacts() }) break
                LockSupport.parkNanos(1_500_000L)
            }
            if (!synchronized(streamLock) { streamCoordinator.hasPhysicalContacts() }) {
                val warn = "Kontak fisik belum terdeteksi InputMonitor (monitor=${monitorHost?.sourceDescription ?: "none"})"
                Log.w(DIAG_TAG, "[SensiDiag] START gagal: $warn")
                return SensiInjectResult(
                    ok = false,
                    statusDetail = "Kontak fisik kosong",
                    errorDetail = warn
                )
            }
            lastInjectFailureDetail = null
            val ok = upsertVirtualPointerInternal(
                pointerId = PointerStreamCoordinator.SENSI_POINTER_ID,
                xPx = xPx,
                yPx = yPx,
                markFailedOnZeroContacts = false,
                allowSoloDown = false
            )
            return if (ok) {
                SensiInjectResult(
                    ok = true,
                    statusDetail = "OK (PTR_DOWN id=${PointerStreamCoordinator.SENSI_POINTER_ID} dev=$resolvedTouchDeviceId)",
                    errorDetail = null
                )
            } else {
                val err = lastInjectFailureDetail ?: detail
                SensiInjectResult(
                    ok = false,
                    statusDetail = "Injeksi ditolak",
                    errorDetail = err
                )
            }
        }

        fun startSensiTouch(xPx: Float, yPx: Float): SensiInjectResult =
            startCompanionSensiTouch(xPx, yPx)

        fun startSensiSession(
            startX: Float,
            startY: Float,
            curX: Float,
            curY: Float,
            sensX: Float,
            sensY: Float,
            accelEnabled: Boolean,
            physPointerId: Int,
            screenW: Int,
            screenH: Int
        ): SensiInjectResult {
            val safeW = screenW.coerceAtLeast(2)
            val safeH = screenH.coerceAtLeast(2)
            val clampedStartX = SensitivityMath.clampScreenCoord(startX, safeW)
            val clampedStartY = SensitivityMath.clampScreenCoord(startY, safeH)
            val res = startCompanionSensiTouch(clampedStartX, clampedStartY)
            Log.i(
                DIAG_TAG,
                "[SensiDiag] START ptr=${PointerStreamCoordinator.SENSI_POINTER_ID} phys=$physPointerId " +
                    "start=(${"%.1f".format(clampedStartX)},${"%.1f".format(clampedStartY)}) " +
                    "sens=(${"%.1f".format(sensX)}x,${"%.1f".format(sensY)}y,accel=$accelEnabled) " +
                    "ok=${res.ok} status=${res.statusDetail} err=${res.errorDetail ?: "none"}"
            )
            if (res.ok && (kotlin.math.abs(curX - clampedStartX) > 0.5f || kotlin.math.abs(curY - clampedStartY) > 0.5f)) {
                val clampedCurX = SensitivityMath.clampScreenCoord(curX, safeW)
                val clampedCurY = SensitivityMath.clampScreenCoord(curY, safeH)
                moveSensiTouch(clampedCurX, clampedCurY)
            }
            return res
        }

        fun moveSensiTouch(xPx: Float, yPx: Float): Boolean {
            return moveVirtualPointer(PointerStreamCoordinator.SENSI_POINTER_ID, xPx, yPx)
        }

        fun lastFailureOrDetail(): String? = lastInjectFailureDetail ?: if (!isReady()) detail else null

        fun recenterSensiTouch(
            anchorX: Float,
            anchorY: Float,
            nextX: Float,
            nextY: Float,
            screenW: Int,
            screenH: Int
        ): SensiInjectResult {
            val safeW = screenW.coerceAtLeast(2)
            val safeH = screenH.coerceAtLeast(2)
            val ax = SensitivityMath.clampScreenCoord(anchorX, safeW)
            val ay = SensitivityMath.clampScreenCoord(anchorY, safeH)
            val nx = SensitivityMath.clampScreenCoord(nextX, safeW)
            val ny = SensitivityMath.clampScreenCoord(nextY, safeH)
            removeVirtualPointer(PointerStreamCoordinator.SENSI_POINTER_ID)
            LockSupport.parkNanos(1_200_000L)
            val startRes = startCompanionSensiTouch(ax, ay)
            if (startRes.ok) {
                moveSensiTouch(nx, ny)
            }
            Log.d(
                DIAG_TAG,
                "[SensiDiag] RECENTER anchor=(${"%.1f".format(ax)},${"%.1f".format(ay)}) " +
                    "next=(${"%.1f".format(nx)},${"%.1f".format(ny)}) ok=${startRes.ok}"
            )
            return startRes
        }

        fun endSensiTouch(): Boolean {
            val wasActive = synchronized(streamLock) {
                streamCoordinator.isVirtualActive(PointerStreamCoordinator.SENSI_POINTER_ID)
            }
            if (!wasActive) return true
            val ok = removeVirtualPointer(PointerStreamCoordinator.SENSI_POINTER_ID)
            Log.i(DIAG_TAG, "[SensiDiag] END ptr=${PointerStreamCoordinator.SENSI_POINTER_ID} ok=$ok")
            return ok
        }

        private fun injectPlannedEvent(
            planned: PointerStreamCoordinator.PlannedMotionEvent,
            modeOverride: Int? = null
        ): Boolean {
            val mode = modeOverride ?: if (planned.waitForResult) INJECT_MODE_WAIT_FOR_RESULT else INJECT_MODE_ASYNC
            return injectSyntheticEvent(
                downTime = planned.downTime,
                eventTime = planned.eventTime,
                action = planned.action,
                pointers = planned.pointers,
                deviceId = planned.deviceId,
                source = planned.source,
                displayId = planned.displayId,
                mode = mode
            )
        }

        private fun injectSyntheticEvent(
            downTime: Long,
            eventTime: Long,
            action: Int,
            pointers: List<PointerStreamCoordinator.PointerSnapshot>,
            deviceId: Int,
            source: Int,
            displayId: Int,
            mode: Int
        ): Boolean {
            val target = inputInjectorObj ?: return false
            val method = injectInputEventMethod ?: return false
            if (pointers.isEmpty()) return false

            val count = pointers.size
            val props = Array(count) { i ->
                val p = pointers[i]
                MotionEvent.PointerProperties().apply {
                    id = p.id
                    toolType = p.toolType
                }
            }
            val coords = Array(count) { i ->
                val p = pointers[i]
                MotionEvent.PointerCoords().apply {
                    x = p.x
                    y = p.y
                    pressure = p.pressure
                    size = p.size
                    touchMajor = p.touchMajor
                    touchMinor = p.touchMinor
                }
            }

            val ev = MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                count,
                props,
                coords,
                0,
                0,
                1.0f,
                1.0f,
                deviceId,
                0,
                source,
                0
            ) ?: return false

            return try {
                if (displayId >= 0) {
                    setDisplayIdMethod?.invoke(ev, displayId)
                }
                val injectStartNs = System.nanoTime()
                val res = (method.invoke(target, ev, mode) as? Boolean) ?: false
                val injectElapsedUs = ((System.nanoTime() - injectStartNs) / 1_000L).coerceAtLeast(0L)
                val masked = action and MotionEvent.ACTION_MASK
                val actionIdx = (action and MotionEvent.ACTION_POINTER_INDEX_MASK) ushr MotionEvent.ACTION_POINTER_INDEX_SHIFT
                val actualDisp = runCatching {
                    (getDisplayIdMethod?.invoke(ev) as? Int) ?: -1
                }.getOrDefault(-1)
                val targetPtr = if (actionIdx in pointers.indices &&
                    (masked == MotionEvent.ACTION_POINTER_DOWN || masked == MotionEvent.ACTION_POINTER_UP)
                ) {
                    pointers[actionIdx]
                } else {
                    pointers.firstOrNull { it.id == MACRO_POINTER_ID } ?: pointers[0]
                }
                val srcHex = "0x${ev.source.toString(16)}"
                val coordInfo = "ptr=${targetPtr.id} xy=(${"%.1f".format(targetPtr.x)},${"%.1f".format(targetPtr.y)}) src=$srcHex disp=$actualDisp(req=$displayId)"
                val isMacroEvent = pointers.any { it.id == MACRO_POINTER_ID } && masked != MotionEvent.ACTION_MOVE
                if (isMacroEvent) {
                    val actionStr = formatMotionAction(action)
                    val phaseDiag = MacroPhaseDiag(
                        action = actionStr,
                        pointerId = targetPtr.id,
                        x = targetPtr.x,
                        y = targetPtr.y,
                        downTime = downTime,
                        eventTime = eventTime,
                        deviceId = deviceId,
                        source = ev.source,
                        displayId = actualDisp,
                        ok = res,
                        injectElapsedUs = injectElapsedUs
                    )
                    if (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_POINTER_DOWN) {
                        lastMacroDownDiag = phaseDiag
                    } else if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_POINTER_UP || masked == MotionEvent.ACTION_CANCEL) {
                        lastMacroUpDiag = phaseDiag
                    }
                    val nowDiagMs = SystemClock.uptimeMillis()
                    val prevDiagMs = lastMacroDiagLogMs.get()
                    val shouldLogMacroDiag = !macroLoopActive || !res ||
                        (nowDiagMs - prevDiagMs >= 350L && lastMacroDiagLogMs.compareAndSet(prevDiagMs, nowDiagMs))
                    if (shouldLogMacroDiag) {
                        val devName = runCatching { InputDevice.getDevice(deviceId)?.name ?: "null" }.getOrDefault("err")
                        val physNow = synchronized(streamLock) { streamCoordinator.activePhysicalIds() }
                        val virtNow = synchronized(streamLock) { streamCoordinator.activeVirtualIds() }
                        Log.i(
                            DIAG_TAG,
                            "[MacroInject] action=$actionStr mode=$mode(${if (mode == INJECT_MODE_WAIT_FOR_RESULT) "WAIT_FOR_RESULT" else "ASYNC"}) " +
                                "ok=$res elapsedUs=$injectElapsedUs ptrs=${formatPointerIds(pointers)}"
                        )
                        Log.i(
                            DIAG_TAG,
                            "[MacroDisplay] reqDisp=$displayId evDisp=$actualDisp setDisplayId=${setDisplayIdMethod != null} " +
                                "getDisplayId=${getDisplayIdMethod != null} monitorOpen=${monitorHost != null} " +
                                "monitorSrc=${monitorHost?.sourceDescription ?: "none"}"
                        )
                        Log.i(
                            DIAG_TAG,
                            "[MacroPointer] action=$actionStr idx=$actionIdx ptr=${targetPtr.id} " +
                                "xy=(${"%.1f".format(targetPtr.x)},${"%.1f".format(targetPtr.y)}) " +
                                "downTime=$downTime eventTime=$eventTime dtSinceDown=${eventTime - downTime}ms " +
                                "devId=$deviceId($devName) src=$srcHex tool=${targetPtr.toolType} " +
                                "pressure=${targetPtr.pressure} major=${targetPtr.touchMajor} " +
                                "phys=$physNow virt=$virtNow"
                        )
                    }
                }
                if (masked != MotionEvent.ACTION_MOVE) {
                    if (res) {
                        Log.d(
                            DIAG_TAG,
                            "[Inject] action=${formatMotionAction(action)} idx=$actionIdx count=$count " +
                                "$coordInfo t=$eventTime down=$downTime dev=$deviceId mode=$mode " +
                                "ok=true ptrs=${formatPointerIds(pointers)}"
                        )
                    } else {
                        lastInjectFailureDetail =
                            "injectInputEvent=false (action=${formatMotionAction(action)}, idx=$actionIdx, count=$count, $coordInfo, devId=$deviceId, t=$eventTime, down=$downTime)"
                        Log.w(
                            DIAG_TAG,
                            "[Inject] FAILED ${lastInjectFailureDetail!!} ptrs=${formatPointerIds(pointers)}"
                        )
                    }
                } else {
                    val nowLog = SystemClock.uptimeMillis()
                    val prevLog = lastInjectMoveLogMs.get()
                    if (!res || (nowLog - prevLog >= 250L && lastInjectMoveLogMs.compareAndSet(prevLog, nowLog))) {
                        Log.d(
                            DIAG_TAG,
                            "[Inject] action=MOVE count=$count $coordInfo t=$eventTime down=$downTime dev=$deviceId " +
                                "ok=$res ptrs=${formatPointerIds(pointers)}"
                        )
                    }
                }
                res
            } catch (t: Throwable) {
                val u = unwrap(t)
                val msg = "injectInputEvent ${u.javaClass.simpleName}: ${u.message}"
                lastInjectFailureDetail = msg
                Log.e(DIAG_TAG, msg, u)
                if (u is SecurityException) {
                    markFailed(
                        "Izin INJECT_EVENTS ditolak sistem (di MIUI/HyperOS aktifkan 'Debugging USB - Setelan keamanan'): ${u.message}"
                    )
                }
                false
            } finally {
                ev.recycle()
            }
        }
    }

    init {
        HiddenApiHelper.unlock()
    }

    private val shellLock = Any()
    private val repeatThreadLock = Any()

    private var shellProcess: Process? = null
    private var shellWriter: BufferedWriter? = null
    private var shellReader: BufferedReader? = null

    private val touchInjector by lazy { FrameworkTouchInjector() }
    private val keymapEngine by lazy { LvngShizukuKeymapEngine(touchInjector) }

    @Volatile
    private var warmupStarted = false

    private val repeatGeneration = AtomicLong(0L)
    private val repeatLifecycle = MacroRepeatLifecycleTracker()
    @Volatile
    private var lastRepeatReleasedEarly: Boolean = false
    private var repeatThread: Thread? = null

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        return when (code) {
            TRANSACTION_TAP -> {
                data.enforceInterface(DESCRIPTOR)
                val x = data.readFloat()
                val y = data.readFloat()
                val durationMs = data.readLong()
                val screenW = if (data.dataAvail() >= 12) data.readInt() else 0
                val screenH = if (data.dataAvail() >= 8) data.readInt() else 0
                val rotation = if (data.dataAvail() >= 4) data.readInt() else 0
                val ok = performTap(x, y, durationMs, screenW, screenH, rotation)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                reply?.writeInt(if (touchInjector.isReady()) 1 else 0)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                true
            }

            TRANSACTION_PING -> {
                data.enforceInterface(DESCRIPTOR)
                HiddenApiHelper.unlock()
                if (!touchInjector.isReady()) {
                    touchInjector.start()
                } else {
                    touchInjector.ensureMonitorOpen()
                }
                reply?.writeNoException()
                reply?.writeInt(if (touchInjector.isReady()) 2 else 1)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                true
            }

            TRANSACTION_DESTROY -> {
                data.enforceInterface(DESCRIPTOR)
                stopRepeatTap()
                touchInjector.endSensiTouch()
                keymapEngine.stop()
                touchInjector.stop()
                cleanupShell()
                reply?.writeNoException()
                true
            }

            TRANSACTION_START_REPEAT -> {
                data.enforceInterface(DESCRIPTOR)
                val x = data.readFloat()
                val y = data.readFloat()
                val intervalMs = data.readLong()
                val durationMs = data.readLong()
                val screenW = if (data.dataAvail() >= 12) data.readInt() else 0
                val screenH = if (data.dataAvail() >= 8) data.readInt() else 0
                val rotation = if (data.dataAvail() >= 4) data.readInt() else 0
                val seqId = if (data.dataAvail() >= 8) data.readLong() else 0L
                val randomRadiusPx = if (data.dataAvail() >= 4) data.readFloat() else 0f
                val clampedIntervalMs = com.example.model.MacroTapTiming.clampIntervalMs(
                    if (data.dataAvail() >= 4) data.readInt() else intervalMs.toInt()
                )
                val triggerPointerId = if (data.dataAvail() >= 4) data.readInt() else -1
                val triggerWatchArmed = if (data.dataAvail() >= 4) data.readInt() != 0 else true
                val stopOnMonitorRelease = if (data.dataAvail() >= 4) data.readInt() != 0 else false
                val ok = startRepeatTap(
                    x = x,
                    y = y,
                    intervalMs = clampedIntervalMs.toLong(),
                    durationMs = durationMs,
                    screenW = screenW,
                    screenH = screenH,
                    rotation = rotation,
                    seqId = seqId,
                    randomRadiusPx = randomRadiusPx,
                    triggerPointerId = triggerPointerId,
                    triggerWatchArmed = triggerWatchArmed,
                    stopOnMonitorRelease = stopOnMonitorRelease
                )
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                reply?.writeInt(if (touchInjector.isReady()) 1 else 0)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                reply?.writeInt(if (!ok && lastRepeatReleasedEarly) 1 else 0)
                true
            }

            TRANSACTION_STOP_REPEAT -> {
                data.enforceInterface(DESCRIPTOR)
                val seqId = if (data.dataAvail() >= 8) data.readLong() else 0L
                stopRepeatTap(seqId)
                reply?.writeNoException()
                true
            }

            TRANSACTION_SET_MACRO_TRIGGER_POINTER -> {
                data.enforceInterface(DESCRIPTOR)
                val pointerId = if (data.dataAvail() >= 8) data.readInt() else -1
                val ignored = if (data.dataAvail() >= 4) data.readInt() != 0 else false
                if (ignored) {
                    if (!touchInjector.isReady()) {
                        touchInjector.start()
                    } else {
                        touchInjector.ensureMonitorOpen()
                    }
                }
                touchInjector.setMacroTriggerPointerId(pointerId, ignored)
                reply?.writeNoException()
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                true
            }

            TRANSACTION_ARM_MACRO_MONITOR_RELEASE -> {
                data.enforceInterface(DESCRIPTOR)
                val pointerId = if (data.dataAvail() >= 4) data.readInt() else -1
                val armed = touchInjector.armMonitorReleaseForPointer(pointerId)
                if (!armed && pointerId >= 0 && touchInjector.wasWatchedTriggerReleased(pointerId)) {
                    stopRepeatTap(0L)
                }
                reply?.writeNoException()
                reply?.writeInt(if (armed) 1 else 0)
                true
            }

            TRANSACTION_SET_SETTING -> {
                data.enforceInterface(DESCRIPTOR)
                val namespace = data.readString().orEmpty()
                val key = data.readString().orEmpty()
                val value = data.readInt()
                val ok = setSystemSetting(namespace, key, value)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                true
            }

            TRANSACTION_BOOST -> {
                data.enforceInterface(DESCRIPTOR)
                val activeGamePkg = data.readString().orEmpty()
                val callerPkg = data.readString().orEmpty()
                val candidatePkgs = data.createStringArray() ?: emptyArray()
                val boostedCount = performRealDeviceBoost(activeGamePkg, callerPkg, candidatePkgs)
                reply?.writeNoException()
                reply?.writeInt(boostedCount)
                true
            }

            TRANSACTION_IS_REPEAT_ACTIVE -> {
                data.enforceInterface(DESCRIPTOR)
                val isRunning = synchronized(repeatThreadLock) {
                    repeatThread?.isAlive == true && touchInjector.isReady()
                }
                reply?.writeNoException()
                reply?.writeInt(if (isRunning) 1 else 0)
                reply?.writeInt(if (touchInjector.isReady()) 1 else 0)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                true
            }

            TRANSACTION_SET_COMPOSITOR_ACTIVE -> {
                data.enforceInterface(DESCRIPTOR)
                val enabled = data.readInt() == 1
                if (data.dataAvail() >= 4) data.readInt()
                val activeNow = setInjectorActive(enabled)
                reply?.writeNoException()
                reply?.writeInt(if (activeNow) 1 else 0)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                true
            }

            TRANSACTION_IS_COMPOSITOR_ACTIVE -> {
                data.enforceInterface(DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeInt(if (touchInjector.isReady()) 1 else 0)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                true
            }

            TRANSACTION_GET_COMPOSITOR_DIAGNOSTIC -> {
                data.enforceInterface(DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeInt(if (touchInjector.isReady()) 1 else 0)
                reply?.writeString(touchInjector.status)
                reply?.writeString(touchInjector.detail)
                reply?.writeInt(if (touchInjector.hasMonitor()) 1 else 0)
                true
            }

            TRANSACTION_SET_KEYMAP_CONFIG -> {
                data.enforceInterface(DESCRIPTOR)
                val configJson = data.readString().orEmpty()
                val screenW = if (data.dataAvail() >= 4) data.readInt() else 0
                val screenH = if (data.dataAvail() >= 4) data.readInt() else 0
                val rotation = if (data.dataAvail() >= 4) data.readInt() else 0
                val captureOnly = if (data.dataAvail() >= 4) data.readInt() == 1 else false
                val callerPkg = if (data.dataAvail() > 0) data.readString().orEmpty() else ""
                val activeNow = keymapEngine.updateConfig(configJson, screenW, screenH, rotation, captureOnly)
                if ((activeNow || captureOnly) && callerPkg.isNotBlank()) {
                    ensureKeyboardAccessibilityBridgeAsync(callerPkg)
                }
                reply?.writeNoException()
                reply?.writeInt(if (activeNow) 1 else 0)
                reply?.writeInt(if (keymapEngine.isAimLocked) 1 else 0)
                reply?.writeString(keymapEngine.inputSummary)
                reply?.writeInt(if (keymapEngine.hasEvdevKeyboard()) 1 else 0)
                reply?.writeInt(if (keymapEngine.hasEvdevMouse()) 1 else 0)
                true
            }

            TRANSACTION_GET_KEYMAP_STATUS -> {
                data.enforceInterface(DESCRIPTOR)
                val (lastKey, lastSeq) = keymapEngine.getLastCapturedKey()
                reply?.writeNoException()
                reply?.writeInt(if (keymapEngine.isAimLocked) 1 else 0)
                reply?.writeString(keymapEngine.inputSummary)
                reply?.writeInt(lastKey)
                reply?.writeLong(lastSeq)
                reply?.writeInt(if (keymapEngine.hasEvdevKeyboard()) 1 else 0)
                reply?.writeInt(if (keymapEngine.hasEvdevMouse()) 1 else 0)
                true
            }

            TRANSACTION_KEYMAP_KEY_EVENT -> {
                data.enforceInterface(DESCRIPTOR)
                val keyCode = data.readInt()
                val isDown = data.readInt() == 1
                keymapEngine.onHostKeyEvent(keyCode, isDown)
                reply?.writeNoException()
                true
            }

            TRANSACTION_KEYMAP_MOUSE_EVENT -> {
                data.enforceInterface(DESCRIPTOR)
                val dx = data.readFloat()
                val dy = data.readFloat()
                val vScroll = data.readFloat()
                val actionMasked = data.readInt()
                val actionButton = data.readInt()
                val buttonState = data.readInt()
                val captureActive = data.readInt() == 1
                keymapEngine.onHostCapturedMouseEvent(
                    dx = dx,
                    dy = dy,
                    vScroll = vScroll,
                    actionMasked = actionMasked,
                    actionButton = actionButton,
                    buttonState = buttonState,
                    isPointerCaptureActive = captureActive
                )
                reply?.writeNoException()
                true
            }

            TRANSACTION_SENSI_DOWN -> {
                data.enforceInterface(DESCRIPTOR)
                val x = data.readFloat()
                val y = data.readFloat()
                val res = if (data.dataAvail() >= 32) {
                    val curX = data.readFloat()
                    val curY = data.readFloat()
                    val sensX = data.readFloat()
                    val sensY = data.readFloat()
                    val accel = data.readInt() == 1
                    val physPid = data.readInt()
                    val screenW = data.readInt()
                    val screenH = data.readInt()
                    touchInjector.startSensiSession(
                        startX = x,
                        startY = y,
                        curX = curX,
                        curY = curY,
                        sensX = sensX,
                        sensY = sensY,
                        accelEnabled = accel,
                        physPointerId = physPid,
                        screenW = screenW,
                        screenH = screenH
                    )
                } else {
                    touchInjector.startSensiTouch(x, y)
                }
                reply?.writeNoException()
                reply?.writeInt(if (res.ok) 1 else 0)
                reply?.writeString(res.statusDetail)
                reply?.writeString(res.errorDetail.orEmpty())
                true
            }

            TRANSACTION_SENSI_MOVE -> {
                data.enforceInterface(DESCRIPTOR)
                val x = data.readFloat()
                val y = data.readFloat()
                val ok = touchInjector.moveSensiTouch(x, y)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                reply?.writeString(if (ok) "" else touchInjector.lastFailureOrDetail().orEmpty())
                true
            }

            TRANSACTION_SENSI_UP -> {
                data.enforceInterface(DESCRIPTOR)
                val ok = touchInjector.endSensiTouch()
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                true
            }

            TRANSACTION_UPDATE_SENSI_CONFIG -> {
                data.enforceInterface(DESCRIPTOR)
                val configJson = data.readString()
                val screenW = data.readInt()
                val screenH = data.readInt()
                val nodeHitRadiusPx = data.readFloat()
                val decoded = SensitivityJsonCodec.decode(configJson)
                touchInjector.updateSensitivityConfig(decoded, screenW, screenH, nodeHitRadiusPx)
                reply?.writeNoException()
                reply?.writeInt(1)
                true
            }

            TRANSACTION_SENSI_RECENTER -> {
                data.enforceInterface(DESCRIPTOR)
                val anchorX = data.readFloat()
                val anchorY = data.readFloat()
                val nextX = data.readFloat()
                val nextY = data.readFloat()
                val screenW = data.readInt()
                val screenH = data.readInt()
                val res = touchInjector.recenterSensiTouch(
                    anchorX = anchorX,
                    anchorY = anchorY,
                    nextX = nextX,
                    nextY = nextY,
                    screenW = screenW,
                    screenH = screenH
                )
                reply?.writeNoException()
                reply?.writeInt(if (res.ok) 1 else 0)
                reply?.writeString(res.statusDetail)
                reply?.writeString(res.errorDetail.orEmpty())
                true
            }

            TRANSACTION_GET_FOREGROUND_STATE -> {
                data.enforceInterface(DESCRIPTOR)
                val targetPkg = data.readString().orEmpty()
                val (fgPkg, targetAlive) = queryForegroundState(targetPkg)
                reply?.writeNoException()
                reply?.writeString(fgPkg.orEmpty())
                reply?.writeInt(if (targetAlive) 1 else 0)
                true
            }

            TRANSACTION_CHECK_GRAPHICS_COMPAT -> {
                data.enforceInterface(DESCRIPTOR)
                val targetPkg = data.readString().orEmpty()
                val compat = checkGraphicsCompatibility(targetPkg)
                reply?.writeNoException()
                reply?.writeInt(compat.androidSdk)
                reply?.writeString(compat.androidRelease)
                reply?.writeString(compat.deviceManufacturer)
                reply?.writeString(compat.deviceModel)
                reply?.writeInt(if (compat.supportsGameManagerDownscale) 1 else 0)
                reply?.writeInt(if (compat.supportsGameModeSwitch) 1 else 0)
                reply?.writeInt(if (compat.supportsSurfaceRenderHint) 1 else 0)
                reply?.writeInt(if (compat.isFeatureCompatible) 1 else 0)
                reply?.writeStringArray(compat.supportedModes.map { it.id }.toTypedArray())
                reply?.writeString(compat.activeMethodSummary)
                reply?.writeString(compat.incompatibilityReason)
                true
            }

            TRANSACTION_APPLY_GRAPHICS_ENGINE -> {
                data.enforceInterface(DESCRIPTOR)
                val targetPkg = data.readString().orEmpty()
                val modeId = data.readString().orEmpty()
                val detailId = data.readString().orEmpty()
                val sharpPixels = data.readInt() != 0
                val res = applyGraphicsEngine(
                    targetPkg = targetPkg,
                    mode = com.example.model.GraphicsMode.fromId(modeId),
                    detail = com.example.model.TextureDetail.fromId(detailId),
                    sharpPixels = sharpPixels
                )
                reply?.writeNoException()
                reply?.writeInt(if (res.ok) 1 else 0)
                reply?.writeString(res.summary)
                reply?.writeFloat(res.appliedDownscale)
                reply?.writeString(res.appliedGameMode)
                reply?.writeString(res.detail)
                true
            }

            TRANSACTION_RESTORE_GRAPHICS_ENGINE -> {
                data.enforceInterface(DESCRIPTOR)
                val targetPkg = data.readString().orEmpty()
                val res = restoreGraphicsEngine(targetPkg)
                reply?.writeNoException()
                reply?.writeInt(if (res.ok) 1 else 0)
                reply?.writeString(res.summary)
                reply?.writeFloat(res.appliedDownscale)
                reply?.writeString(res.appliedGameMode)
                reply?.writeString(res.detail)
                true
            }

            else -> super.onTransact(code, data, reply, flags)
        }
    }

    private fun triggerAsyncWarmup() {
        if (warmupStarted) return
        warmupStarted = true
        Thread({
            HiddenApiHelper.unlock()
            touchInjector.start()
        }, "LvngInputWarmup").apply {
            isDaemon = true
            start()
        }
    }

    private fun setInjectorActive(enabled: Boolean): Boolean {
        if (!enabled) {
            stopRepeatTap()
            if (!keymapEngine.isActiveEngine()) {
                touchInjector.stop()
            }
            return touchInjector.isReady()
        }
        return touchInjector.start()
    }

    private fun sleepPreciseNs(ns: Long, genCheck: Long? = null) {
        if (ns <= 0L) return
        val deadlineNs = System.nanoTime() + ns
        while (true) {
            if (genCheck != null && repeatGeneration.get() != genCheck) return
            val remainingNs = deadlineNs - System.nanoTime()
            if (remainingNs <= 0L) return
            LockSupport.parkNanos(remainingNs.coerceAtMost(2_000_000L))
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun performTap(
        x: Float,
        y: Float,
        durationMs: Long,
        screenW: Int,
        screenH: Int,
        rotation: Int
    ): Boolean {
        if (screenW <= 0 || screenH <= 0) return false
        val safeX = x.coerceIn(1f, screenW.toFloat())
        val safeY = y.coerceIn(1f, screenH.toFloat())
        val holdMs = durationMs.coerceIn(10L, 400L)

        if (!touchInjector.isReady() && !touchInjector.start()) {
            return false
        }
        Log.i(
            DIAG_TAG,
            "[MacroCoordinate] service=SINGLE inXY=(${"%.1f".format(x)},${"%.1f".format(y)}) " +
                "safeXY=(${"%.1f".format(safeX)},${"%.1f".format(safeY)}) screen=${screenW}x${screenH} rot=$rotation holdMs=$holdMs"
        )
        return touchInjector.tapOnce(safeX, safeY, holdMs, null)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun startRepeatTap(
        x: Float,
        y: Float,
        intervalMs: Long,
        durationMs: Long,
        screenW: Int,
        screenH: Int,
        rotation: Int,
        seqId: Long = 0L,
        randomRadiusPx: Float = 0f,
        triggerPointerId: Int = -1,
        triggerWatchArmed: Boolean = true,
        stopOnMonitorRelease: Boolean = false
    ): Boolean {
        lastRepeatReleasedEarly = false
        if (screenW <= 0 || screenH <= 0) return false
        val safeX = x.coerceIn(1f, screenW.toFloat())
        val safeY = y.coerceIn(1f, screenH.toFloat())
        val safeIntervalMs = com.example.model.MacroTapTiming.clampIntervalMs(intervalMs).toInt()
        val effectiveHoldNs = com.example.model.MacroTapTiming.computeHoldNanosForIntervalMs(
            intervalMs = safeIntervalMs,
            durationMs = durationMs
        )
        val cycleNs = com.example.model.MacroTapTiming.cycleNanosFromIntervalMs(safeIntervalMs)

        if (!touchInjector.isReady() && !touchInjector.start()) {
            return false
        }
        touchInjector.ensureMonitorOpen()
        if (triggerPointerId >= 0) {
            if (triggerWatchArmed && stopOnMonitorRelease && touchInjector.wasWatchedTriggerReleased(triggerPointerId)) {
                lastRepeatReleasedEarly = true
                Log.i(DIAG_TAG, "[MacroStart] Skipped repeat start: trigger ptr=$triggerPointerId already released under monitor")
                return false
            }
            touchInjector.ensureTriggerPointerWatched(
                pointerId = triggerPointerId,
                forceArm = !triggerWatchArmed || !stopOnMonitorRelease
            )
        }
        Log.i(
            DIAG_TAG,
            "[MacroCoordinate] service=REPEAT inXY=(${"%.1f".format(x)},${"%.1f".format(y)}) " +
                "safeXY=(${"%.1f".format(safeX)},${"%.1f".format(safeY)}) screen=${screenW}x${screenH} rot=$rotation"
        )
        Log.i(
            DIAG_TAG,
            "[MacroStart] target=(${"%.1f".format(safeX)},${"%.1f".format(safeY)}) " +
                "intervalMs=$safeIntervalMs cycleNs=$cycleNs holdNs=$effectiveHoldNs triggerPtr=$triggerPointerId " +
                "watchArmed=$triggerWatchArmed monitorStop=$stopOnMonitorRelease screen=${screenW}x${screenH} rot=$rotation injector=${touchInjector.detail}"
        )

        synchronized(repeatThreadLock) {
            val lifecycleGen = repeatLifecycle.beginStart(seqId)
            if (lifecycleGen == null) {
                lastRepeatReleasedEarly = true
                return false
            }

            repeatThread?.let { prev ->
                repeatGeneration.incrementAndGet()
                LockSupport.unpark(prev)
                prev.interrupt()
                runCatching { prev.join(180L) }
            }

            if (stopOnMonitorRelease && triggerPointerId >= 0 && touchInjector.wasWatchedTriggerReleased(triggerPointerId)) {
                repeatLifecycle.stopForSeq(seqId)
                repeatGeneration.incrementAndGet()
                lastRepeatReleasedEarly = true
                return false
            }

            val myGen = maxOf(repeatGeneration.get(), lifecycleGen) + 1L
            repeatGeneration.set(myGen)
            touchInjector.setActiveRepeatTriggerPointerId(triggerPointerId, monitorReleaseEnabled = stopOnMonitorRelease)
            touchInjector.setMacroLoopActive(true)

            val worker = Thread({
                try {
                    runCatching {
                        AndroidProcess.setThreadPriority(AndroidProcess.THREAD_PRIORITY_URGENT_DISPLAY)
                    }

                    val spreadPx = if (randomRadiusPx > 0f) randomRadiusPx else 42f
                    val tapPoints = com.example.model.MacroTapTiming.buildThreeTapPoints(
                        centerXPx = safeX,
                        centerYPx = safeY,
                        spreadPx = spreadPx,
                        screenW = screenW,
                        screenH = screenH
                    )
                    var tapPointIndex = 0
                    var repeatCycle = 0L
                    var consecutiveFailures = 0

                    while (repeatGeneration.get() == myGen && !Thread.currentThread().isInterrupted) {
                        if (!touchInjector.isReady()) {
                            Log.e(
                                DIAG_TAG,
                                "LvngMacroLoop dihentikan (${touchInjector.status}: ${touchInjector.detail})"
                            )
                            break
                        }
                        if (touchInjector.isMonitorReleaseArmed() &&
                            triggerPointerId >= 0 &&
                            touchInjector.wasWatchedTriggerReleased(triggerPointerId)
                        ) {
                            break
                        }
                        val tapStartNs = System.nanoTime()
                        val targetPoint = tapPoints[tapPointIndex]
                        tapPointIndex = (tapPointIndex + 1) % tapPoints.size
                        val shouldLogCycle = repeatCycle < 3L || (repeatCycle % 40L == 0L)
                        repeatCycle++
                        val tapped = touchInjector.tapOnceNanos(
                            targetPoint.xPx,
                            targetPoint.yPx,
                            effectiveHoldNs,
                            myGen,
                            logDiag = shouldLogCycle
                        )
                        if (tapped) {
                            consecutiveFailures = 0
                        } else {
                            if (!touchInjector.isReady()) break
                            consecutiveFailures++
                            if (consecutiveFailures >= 6) {
                                val failReason = touchInjector.lastFailureOrDetail()
                                    ?: "injectInputEvent sementara gagal"
                                Log.w(DIAG_TAG, "LvngMacroLoop transient pause after $consecutiveFailures failed injections: $failReason")
                                consecutiveFailures = 0
                            }
                        }

                        if (repeatGeneration.get() != myGen) break
                        val sleepNs = if (tapped) {
                            val elapsedNs = (System.nanoTime() - tapStartNs).coerceAtLeast(0L)
                            com.example.model.MacroTapTiming.computeRestGapNanosForIntervalMs(
                                intervalMs = safeIntervalMs,
                                elapsedTapNs = elapsedNs
                            )
                        } else {
                            20_000_000L
                        }
                        sleepPreciseNs(sleepNs, myGen)
                    }
                } finally {
                    synchronized(repeatThreadLock) {
                        if (repeatThread === Thread.currentThread()) {
                            repeatThread = null
                            touchInjector.setActiveRepeatTriggerPointerId(-1, monitorReleaseEnabled = false)
                            touchInjector.setMacroLoopActive(false)
                            touchInjector.releaseMacroIfActive()
                        }
                    }
                }
            }, "LvngMacroLoop").apply {
                priority = Thread.MAX_PRIORITY
                isDaemon = true
            }
            repeatThread = worker
            worker.start()
        }
        return true
    }

    private fun stopRepeatTapIfGeneration(expectedGen: Long) {
        synchronized(repeatThreadLock) {
            if (repeatGeneration.get() != expectedGen) {
                return
            }
            repeatLifecycle.stopForSeq(0L)
            repeatGeneration.incrementAndGet()
            repeatThread?.let { thread ->
                LockSupport.unpark(thread)
                thread.interrupt()
                runCatching { thread.join(180L) }
            }
            repeatThread = null
            touchInjector.setActiveRepeatTriggerPointerId(-1)
            touchInjector.setMacroLoopActive(false)
            touchInjector.releaseMacroIfActive()
        }
    }

    private fun stopRepeatTap(seqId: Long = 0L) {
        synchronized(repeatThreadLock) {
            if (!repeatLifecycle.stopForSeq(seqId)) {
                return
            }
            repeatGeneration.incrementAndGet()
            repeatThread?.let { thread ->
                LockSupport.unpark(thread)
                thread.interrupt()
                runCatching { thread.join(180L) }
            }
            repeatThread = null
            touchInjector.setActiveRepeatTriggerPointerId(-1)
            touchInjector.setMacroLoopActive(false)
            touchInjector.releaseMacroIfActive()
        }
    }

    @Volatile
    private var lastBridgeCheckAtMs: Long = 0L

    private fun ensureKeyboardAccessibilityBridgeAsync(callerPkg: String) {
        val safePkg = callerPkg.trim()
        if (!safePkg.matches(Regex("[a-zA-Z0-9_.]+"))) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBridgeCheckAtMs < 5_000L) return
        lastBridgeCheckAtMs = now
        Thread({
            val svc = "$safePkg/com.example.input.LvngKeyboardBridgeService"
            runShellBatch(
                listOf(
                    "cur=\$(settings get secure enabled_accessibility_services 2>/dev/null); " +
                        "case \":\$cur:\" in *\":$svc:\"*) ;; *) " +
                        "if [ -z \"\$cur\" ] || [ \"\$cur\" = \"null\" ]; then " +
                        "settings put secure enabled_accessibility_services \"$svc\"; " +
                        "else " +
                        "settings put secure enabled_accessibility_services \"\$cur:$svc\"; " +
                        "fi;; esac",
                    "settings put secure accessibility_enabled 1"
                )
            )
        }, "LvngBridgeEnable").apply {
            isDaemon = true
            start()
        }
    }

    private fun setSystemSetting(namespace: String, key: String, value: Int): Boolean {
        val safeNs = when (namespace) {
            "system", "secure", "global" -> namespace
            else -> return false
        }
        val allowedKeys = setOf("show_touches", "pointer_location", "accelerometer_rotation")
        if (key !in allowedKeys) return false
        val safeVal = if (value != 0) 1 else 0
        val out = runShellBatch(listOf("settings put $safeNs $key $safeVal"))
        return out != null
    }

    private fun performRealDeviceBoost(
        activeGamePackage: String,
        callerPackage: String,
        candidatePackages: Array<String>
    ): Int {
        val protectedExact = HashSet<String>().apply {
            add("android")
            add("com.android.systemui")
            add("com.android.phone")
            add("com.android.bluetooth")
            add("com.android.settings")
            add("com.google.android.gms")
            add("com.google.android.gsf")
            add("moe.shizuku.privileged.api")
            if (callerPackage.isNotBlank()) add(callerPackage)
            if (activeGamePackage.isNotBlank()) add(activeGamePackage)
        }

        val envInfo = runShellBatch(
            listOf(
                "cmd package resolve-activity --brief -c android.intent.category.HOME 2>/dev/null | tail -n 1",
                "settings get secure default_input_method 2>/dev/null"
            )
        ).orEmpty()

        envInfo.forEach { line ->
            val pkg = line.trim().substringBefore('/').trim()
            if (pkg.contains('.') && !pkg.contains(' ')) {
                protectedExact.add(pkg)
            }
        }

        val sanitizedTargets = candidatePackages
            .map { it.trim() }
            .filter { pkg ->
                pkg.isNotBlank() &&
                    pkg !in protectedExact &&
                    pkg.matches(Regex("[a-zA-Z0-9_\\.]+"))
            }
            .distinct()
            .take(60)

        val commands = mutableListOf<String>()
        commands.add("am kill-all 2>/dev/null")
        sanitizedTargets.forEach { pkg ->
            commands.add("am send-trim-memory $pkg COMPLETE 2>/dev/null; am kill $pkg 2>/dev/null")
        }
        commands.add("pm trim-caches 1024M 2>/dev/null")
        commands.add("cmd power set-fixed-performance-mode-enabled true 2>/dev/null")
        commands.add("sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null")

        runShellBatch(commands)
        return sanitizedTargets.size
    }

    private fun extractPackageFromShellLine(line: String): String? {
        val m = Regex("([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)/").find(line)
        if (m != null) return m.groupValues[1]
        val mWindow = Regex("Window\\{[^}]*\\s([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)(?:/|\\})").find(line)
        return mWindow?.groupValues?.getOrNull(1)
    }

    private fun queryForegroundState(targetPkg: String): Pair<String?, Boolean> {
        val safeTarget = targetPkg.trim().takeIf { it.matches(Regex("[a-zA-Z0-9_.]+")) }
        val cmds = mutableListOf(
            "dumpsys activity activities 2>/dev/null | grep -E \"topResumedActivity|mResumedActivity|ResumedActivity\" | head -n 5",
            "echo \"___WIN_SPLIT___\"",
            "dumpsys window windows 2>/dev/null | grep -E \"mCurrentFocus|mFocusedApp\" | head -n 4"
        )
        if (safeTarget != null) {
            cmds.add("echo \"___PID_SPLIT___\"")
            cmds.add("pidof $safeTarget 2>/dev/null")
        }
        val lines = runShellBatch(cmds).orEmpty()
        var section = 0
        var activityPkg: String? = null
        var windowPkg: String? = null
        var pidOutput = ""
        for (raw in lines) {
            val line = raw.trim()
            when (line) {
                "___WIN_SPLIT___" -> {
                    section = 1
                    continue
                }
                "___PID_SPLIT___" -> {
                    section = 2
                    continue
                }
            }
            when (section) {
                0 -> if (activityPkg == null && line.isNotEmpty()) {
                    activityPkg = extractPackageFromShellLine(line)
                }
                1 -> if (windowPkg == null && line.isNotEmpty()) {
                    windowPkg = extractPackageFromShellLine(line)
                }
                2 -> if (line.isNotEmpty()) {
                    pidOutput += " $line"
                }
            }
        }
        val fgPkg = activityPkg ?: windowPkg
        val targetAlive = if (safeTarget == null) {
            false
        } else {
            fgPkg == safeTarget || pidOutput.trim().any { it.isDigit() }
        }
        return fgPkg to targetAlive
    }

    private fun checkGraphicsCompatibility(targetPkg: String): com.example.model.GraphicsCompatibilityReport {
        val sdk = Build.VERSION.SDK_INT
        val release = Build.VERSION.RELEASE.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()

        val validTarget = com.example.model.isFreeFireFamilyPackage(targetPkg)
        if (!validTarget) {
            return com.example.model.GraphicsCompatibilityReport(
                isChecked = true,
                shizukuReady = true,
                androidSdk = sdk,
                androidRelease = release,
                deviceManufacturer = manufacturer,
                deviceModel = model,
                supportsGameManagerDownscale = false,
                supportsGameModeSwitch = false,
                supportsSurfaceRenderHint = false,
                isFeatureCompatible = false,
                supportedModes = emptySet(),
                activeMethodSummary = "Hanya untuk Free Fire & Free Fire MAX",
                incompatibilityReason = "Fitur Graphics Engine khusus Free Fire dan Free Fire MAX."
            )
        }

        if (sdk < Build.VERSION_CODES.S) {
            return com.example.model.GraphicsCompatibilityReport(
                isChecked = true,
                shizukuReady = true,
                androidSdk = sdk,
                androidRelease = release,
                deviceManufacturer = manufacturer,
                deviceModel = model,
                supportsGameManagerDownscale = false,
                supportsGameModeSwitch = false,
                supportsSurfaceRenderHint = false,
                isFeatureCompatible = false,
                supportedModes = emptySet(),
                activeMethodSummary = "Android $release (SDK $sdk) tidak mendukung GameManager",
                incompatibilityReason = "Android 12 (API 31) atau lebih tinggi diperlukan untuk Game Mode Render Scaling."
            )
        }

        val out = runShellBatch(
            listOf(
                "service check game 2>&1",
                "echo \"___GAME_HELP___\"",
                "cmd game help 2>&1"
            )
        ).orEmpty()

        val splitIdx = out.indexOf("___GAME_HELP___")
        val serviceCheck = if (splitIdx >= 0) out.take(splitIdx).joinToString(" ") else out.joinToString(" ")
        val helpText = if (splitIdx >= 0) out.drop(splitIdx + 1).joinToString("\n") else ""

        val hasGameService = serviceCheck.contains("found", ignoreCase = true) &&
            !serviceCheck.contains("not found", ignoreCase = true)
        val hasCmdGame = helpText.isNotBlank() &&
            !helpText.contains("Unknown command", ignoreCase = true) &&
            !helpText.contains("Can't find service", ignoreCase = true)
        val supportsDownscale = hasGameService && hasCmdGame &&
            (helpText.contains("downscale", ignoreCase = true) || helpText.contains("set", ignoreCase = true))
        val supportsModeSwitch = hasGameService && hasCmdGame &&
            helpText.contains("mode", ignoreCase = true)

        val supportedModes = when {
            supportsDownscale -> setOf(
                com.example.model.GraphicsMode.ORIGINAL,
                com.example.model.GraphicsMode.LITE,
                com.example.model.GraphicsMode.RETRO,
                com.example.model.GraphicsMode.MC_GRAPHICS
            )
            supportsModeSwitch -> setOf(
                com.example.model.GraphicsMode.ORIGINAL,
                com.example.model.GraphicsMode.LITE
            )
            else -> emptySet()
        }

        val compatible = supportedModes.size > 1
        val summary = if (compatible) {
            buildString {
                append("Android GameManager API")
                if (supportsDownscale) append(" + Render Downscale")
                if (supportsModeSwitch) append(" + Game Mode")
            }
        } else {
            "GameManager intervention tidak tersedia di sistem perangkat"
        }
        val reason = if (compatible) {
            ""
        } else {
            "Perangkat kamu belum mendukung metode optimasi grafis GameManager pada Android $release."
        }

        return com.example.model.GraphicsCompatibilityReport(
            isChecked = true,
            shizukuReady = true,
            androidSdk = sdk,
            androidRelease = release,
            deviceManufacturer = manufacturer,
            deviceModel = model,
            supportsGameManagerDownscale = supportsDownscale,
            supportsGameModeSwitch = supportsModeSwitch,
            supportsSurfaceRenderHint = false,
            isFeatureCompatible = compatible,
            supportedModes = supportedModes,
            activeMethodSummary = summary,
            incompatibilityReason = reason
        )
    }

    private fun applyGraphicsEngine(
        targetPkg: String,
        mode: com.example.model.GraphicsMode,
        detail: com.example.model.TextureDetail,
        sharpPixels: Boolean
    ): com.example.model.GraphicsApplyResult {
        if (!com.example.model.isFreeFireFamilyPackage(targetPkg)) {
            return com.example.model.GraphicsApplyResult(
                ok = false,
                summary = "Package tidak didukung",
                detail = "Graphics Engine hanya tersedia untuk Free Fire & Free Fire MAX."
            )
        }
        val compat = checkGraphicsCompatibility(targetPkg)
        if (!compat.isFeatureCompatible || mode !in compat.supportedModes) {
            return com.example.model.GraphicsApplyResult(
                ok = false,
                summary = "Perangkat tidak mendukung mode ${mode.label}",
                detail = compat.incompatibilityReason.ifBlank { "Metode GameManager tidak tersedia." }
            )
        }
        if (mode == com.example.model.GraphicsMode.ORIGINAL) {
            return restoreGraphicsEngine(targetPkg)
        }

        val cfg = com.example.model.GraphicsEngineConfig(
            mode = mode,
            textureDetail = detail,
            sharpPixels = sharpPixels
        )
        val downscale = cfg.effectiveDownscale()
        val downscaleStr = String.format(java.util.Locale.US, "%.2f", downscale)
        val modeArg = mode.gameManagerMode
        val modeNumeric = when (modeArg) {
            "performance" -> "2"
            "battery" -> "3"
            else -> "1"
        }

        val cmds = mutableListOf<String>()
        if (compat.supportsGameModeSwitch) {
            cmds.add("cmd game mode $modeArg $targetPkg 2>&1")
        }
        if (compat.supportsGameManagerDownscale) {
            // Android 12/13/14+ GameManager intervention: tries --mode + --downscale, falls back cleanly if needed
            cmds.add(
                "(cmd game set --mode $modeNumeric --downscale $downscaleStr $targetPkg 2>&1 || " +
                    "cmd game set --downscale $downscaleStr $targetPkg 2>&1)"
            )
        }

        val out = runShellBatch(cmds).orEmpty()
        val joined = out.joinToString("\n").trim()
        val hasError = joined.contains("Error", ignoreCase = true) ||
            joined.contains("Exception", ignoreCase = true) ||
            joined.contains("Unknown", ignoreCase = true)

        if (hasError && compat.supportsGameManagerDownscale) {
            return com.example.model.GraphicsApplyResult(
                ok = false,
                summary = "Sistem menolak intervensi grafis",
                detail = joined.take(220)
            )
        }

        val sharpNote = if (sharpPixels) " • Mode Pixel Tajam (hint GPU aktif)" else ""
        return com.example.model.GraphicsApplyResult(
            ok = true,
            summary = "Mode ${mode.label} (${detail.label}) diterapkan • Skala ${((downscale * 100).toInt())}%$sharpNote",
            appliedDownscale = downscale,
            appliedGameMode = modeArg,
            detail = joined.ifBlank { "GameManager $modeArg • downscale=$downscaleStr" }
        )
    }

    private fun restoreGraphicsEngine(targetPkg: String): com.example.model.GraphicsApplyResult {
        if (!com.example.model.isFreeFireFamilyPackage(targetPkg)) {
            return com.example.model.GraphicsApplyResult(
                ok = false,
                summary = "Package tidak didukung",
                detail = "Hanya untuk Free Fire & Free Fire MAX."
            )
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return com.example.model.GraphicsApplyResult(
                ok = false,
                summary = "Restore tidak tersedia di Android < 12",
                detail = "Tidak ada intervensi GameManager yang aktif."
            )
        }
        val out = runShellBatch(
            listOf(
                "cmd game reset $targetPkg 2>&1",
                "cmd game mode standard $targetPkg 2>&1"
            )
        ).orEmpty()
        val joined = out.joinToString("\n").trim()
        val failed = joined.contains("Exception", ignoreCase = true) ||
            joined.contains("Can't find service", ignoreCase = true)
        return if (failed) {
            com.example.model.GraphicsApplyResult(
                ok = false,
                summary = "Gagal memulihkan setelan grafis",
                detail = joined.take(220)
            )
        } else {
            com.example.model.GraphicsApplyResult(
                ok = true,
                summary = "Grafis dipulihkan ke Original (100% bawaan)",
                appliedDownscale = 1.0f,
                appliedGameMode = "standard",
                detail = joined.ifBlank { "cmd game reset & standard mode OK" }
            )
        }
    }

    private fun ensureShellLocked(): Boolean {
        val proc = shellProcess
        if (proc != null && proc.isAlive && shellWriter != null && shellReader != null) {
            return true
        }
        cleanupShellLocked()
        return runCatching {
            val started = ProcessBuilder("sh").redirectErrorStream(true).start()
            shellProcess = started
            shellWriter = BufferedWriter(OutputStreamWriter(started.outputStream))
            shellReader = BufferedReader(InputStreamReader(started.inputStream))
            true
        }.getOrElse {
            cleanupShellLocked()
            false
        }
    }

    private fun runShellBatch(commands: List<String>): List<String>? {
        val marker = "__LVNG_DONE_${System.nanoTime()}__"
        synchronized(shellLock) {
            if (!ensureShellLocked()) return null
            return runCatching {
                val writer = shellWriter!!
                val reader = shellReader!!
                commands.forEach { cmd ->
                    writer.write(cmd)
                    writer.newLine()
                }
                writer.write("echo $marker")
                writer.newLine()
                writer.flush()

                val lines = mutableListOf<String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line == marker) break
                    lines.add(line)
                }
                lines
            }.getOrElse {
                cleanupShellLocked()
                null
            }
        }
    }

    private fun cleanupShell() {
        synchronized(shellLock) {
            cleanupShellLocked()
        }
    }

    private fun cleanupShellLocked() {
        runCatching { shellWriter?.close() }
        runCatching { shellReader?.close() }
        runCatching { shellProcess?.destroy() }
        shellWriter = null
        shellReader = null
        shellProcess = null
    }

    companion object {
        const val DESCRIPTOR = "com.example.shizuku.ILvngInputService"
        const val TRANSACTION_TAP = IBinder.FIRST_CALL_TRANSACTION + 1
        const val TRANSACTION_PING = IBinder.FIRST_CALL_TRANSACTION + 2
        const val TRANSACTION_DESTROY = IBinder.FIRST_CALL_TRANSACTION + 3
        const val TRANSACTION_START_REPEAT = IBinder.FIRST_CALL_TRANSACTION + 4
        const val TRANSACTION_STOP_REPEAT = IBinder.FIRST_CALL_TRANSACTION + 5
        const val TRANSACTION_SET_SETTING = IBinder.FIRST_CALL_TRANSACTION + 6
        const val TRANSACTION_BOOST = IBinder.FIRST_CALL_TRANSACTION + 7
        const val TRANSACTION_IS_REPEAT_ACTIVE = IBinder.FIRST_CALL_TRANSACTION + 8
        const val TRANSACTION_SET_COMPOSITOR_ACTIVE = IBinder.FIRST_CALL_TRANSACTION + 9
        const val TRANSACTION_IS_COMPOSITOR_ACTIVE = IBinder.FIRST_CALL_TRANSACTION + 10
        const val TRANSACTION_GET_COMPOSITOR_DIAGNOSTIC = IBinder.FIRST_CALL_TRANSACTION + 11
        const val TRANSACTION_SET_KEYMAP_CONFIG = IBinder.FIRST_CALL_TRANSACTION + 12
        const val TRANSACTION_GET_KEYMAP_STATUS = IBinder.FIRST_CALL_TRANSACTION + 13
        const val TRANSACTION_KEYMAP_KEY_EVENT = IBinder.FIRST_CALL_TRANSACTION + 14
        const val TRANSACTION_KEYMAP_MOUSE_EVENT = IBinder.FIRST_CALL_TRANSACTION + 15
        const val TRANSACTION_SENSI_DOWN = IBinder.FIRST_CALL_TRANSACTION + 16
        const val TRANSACTION_SENSI_MOVE = IBinder.FIRST_CALL_TRANSACTION + 17
        const val TRANSACTION_SENSI_UP = IBinder.FIRST_CALL_TRANSACTION + 18
        const val TRANSACTION_UPDATE_SENSI_CONFIG = IBinder.FIRST_CALL_TRANSACTION + 19
        const val TRANSACTION_SENSI_RECENTER = IBinder.FIRST_CALL_TRANSACTION + 20
        const val TRANSACTION_SET_MACRO_TRIGGER_POINTER = IBinder.FIRST_CALL_TRANSACTION + 21
        const val TRANSACTION_GET_FOREGROUND_STATE = IBinder.FIRST_CALL_TRANSACTION + 22
        const val TRANSACTION_CHECK_GRAPHICS_COMPAT = IBinder.FIRST_CALL_TRANSACTION + 23
        const val TRANSACTION_APPLY_GRAPHICS_ENGINE = IBinder.FIRST_CALL_TRANSACTION + 24
        const val TRANSACTION_RESTORE_GRAPHICS_ENGINE = IBinder.FIRST_CALL_TRANSACTION + 25
        const val TRANSACTION_ARM_MACRO_MONITOR_RELEASE = IBinder.FIRST_CALL_TRANSACTION + 26

        private const val DIAG_TAG = "LvngTouchInjector"
        const val COMPOSITOR_STOPPED = "STOPPED"
        const val COMPOSITOR_STARTING = "STARTING"
        const val COMPOSITOR_GRABBED = "GRABBED"
        const val COMPOSITOR_FAILED = "FAILED"

        const val MACRO_POINTER_ID = PointerStreamCoordinator.MACRO_POINTER_ID
        private const val LEGACY_VIRTUAL_NAME = "LVNG Virtual Touch"

        private const val INJECT_MODE_ASYNC = 0
        private const val INJECT_MODE_WAIT_FOR_RESULT = 1

        private fun unwrap(t: Throwable): Throwable {
            return if (t is InvocationTargetException) (t.targetException ?: t) else t
        }
    }
}
