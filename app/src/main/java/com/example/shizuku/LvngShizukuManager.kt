package com.example.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

import android.util.Log
import com.example.model.SensiInjectResult
import com.example.model.SensitivityConfig
import com.example.model.SensitivityJsonCodec

data class CompositorDiagnostics(
    val status: String = LvngShizukuInputService.COMPOSITOR_STOPPED,
    val detail: String = "Compositor belum dimulai",
    val updatedAtMs: Long = 0L
) {
    val isGrabbed: Boolean
        get() = status == LvngShizukuInputService.COMPOSITOR_GRABBED
}

data class ShizukuLiveStatus(
    val isInstalled: Boolean = false,
    val isRunning: Boolean = false,
    val isPermissionGranted: Boolean = false,
    val isUserServiceBound: Boolean = false
) {
    val isReady: Boolean
        get() = isRunning && isPermissionGranted
}

data class KeymapLiveStatus(
    val isActive: Boolean = false,
    val isAimLocked: Boolean = false,
    val inputSummary: String = "Keymap nonaktif",
    val lastCapturedKeyCode: Int = 0,
    val lastCapturedSeq: Long = 0L,
    val hasEvdevKeyboard: Boolean = false,
    val hasEvdevMouse: Boolean = false
)

/**
 * Manages live Shizuku binder detection, runtime permission prompts ("Allow LVNG SPACE"),
 * and privileged UserService binding for Macro auto-tap, in-game touch visibility, and device boost.
 */
object LvngShizukuManager {

    private const val DIAG_TAG = "LvngTouchCompositor"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_PERMISSION_REQ_CODE = 10421
    private const val BIND_TIMEOUT_MS = 8_000L
    private const val BIND_COOLDOWN_MS = 2_500L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bindLock = ReentrantLock()
    private val bindCondition = bindLock.newCondition()

    private val _status = MutableStateFlow(ShizukuLiveStatus())
    val status: StateFlow<ShizukuLiveStatus> = _status.asStateFlow()

    private val _compositorDiagnostics = MutableStateFlow(CompositorDiagnostics())
    val compositorDiagnostics: StateFlow<CompositorDiagnostics> = _compositorDiagnostics.asStateFlow()

    private val _keymapStatus = MutableStateFlow(KeymapLiveStatus())
    val keymapStatus: StateFlow<KeymapLiveStatus> = _keymapStatus.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var remoteInputBinder: IBinder? = null

    @Volatile
    private var adbInputBinder: IBinder? = null

    @Volatile
    private var adbBinderDeathRecipient: IBinder.DeathRecipient? = null

    @Volatile
    private var preferredActivationMethod: com.example.model.ActivationMethod = com.example.model.ActivationMethod.NONE

    private val _adbServiceAlive = MutableStateFlow(false)
    val adbServiceAlive: StateFlow<Boolean> = _adbServiceAlive.asStateFlow()

    @Volatile
    var isCompositorActive: Boolean = false
        private set

    @Volatile
    private var isBindingInProgress = false

    @Volatile
    private var lastBindAttemptElapsedMs = 0L

    @Volatile
    private var listenersRegistered = false

    @Volatile
    private var lastKnownInputMonitorReady: Boolean = false

    fun isInputMonitorReady(): Boolean = lastKnownInputMonitorReady

    private val repeatSeqCounter = AtomicLong(0L)
    private val minValidRepeatSeq = AtomicLong(0L)
    private val repeatStopExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LvngCompositorSync").apply { isDaemon = true }
    }
    private val macroStopExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LvngMacroStop").apply { isDaemon = true }
    }
    private val keymapKeyExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LvngKeyBridge").apply { isDaemon = true }
    }
    private val sensiExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LvngSensiTouch").apply { isDaemon = true }
    }
    private val sensiCoalesceLock = Any()
    private var pendingSensiX: Float = 0f
    private var pendingSensiY: Float = 0f
    private var sensiMoveQueued: Boolean = false
    @Volatile
    private var sensiStreamOpen: Boolean = false
    private val mouseCoalesceLock = Any()
    private var pendingMouseDx: Float = 0f
    private var pendingMouseDy: Float = 0f
    private var pendingMouseActionMasked: Int = android.view.MotionEvent.ACTION_MOVE
    private var pendingMouseButtonState: Int = 0
    private var pendingMouseCaptureActive: Boolean = false
    private var mouseFlushQueued: Boolean = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        mainHandler.post {
            runCatching {
                val snap = refreshStatus()
                if (snap.isReady) {
                    bindUserServiceIfNeeded()
                }
            }
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        bindLock.withLock {
            remoteInputBinder = null
            isCompositorActive = false
            isBindingInProgress = false
            lastKnownInputMonitorReady = false
            bindCondition.signalAll()
        }
        updateCompositorDiagnostic(
            status = LvngShizukuInputService.COMPOSITOR_STOPPED,
            detail = "Shizuku binder terputus"
        )
        _keymapStatus.value = KeymapLiveStatus()
        mainHandler.post {
            runCatching { refreshStatus() }
        }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQ_CODE) {
                mainHandler.post {
                    runCatching {
                        val snapshot = refreshStatus()
                        if (grantResult == PackageManager.PERMISSION_GRANTED && snapshot.isReady) {
                            bindUserServiceIfNeeded()
                        }
                    }
                }
            }
        }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            bindLock.withLock {
                remoteInputBinder = service
                isBindingInProgress = false
                bindCondition.signalAll()
            }
            val alive = runCatching { service?.isBinderAlive == true }.getOrDefault(false)
            _status.value = _status.value.copy(isUserServiceBound = alive)
            if (alive && service != null) {
                warmupTouchBackendAsync(service)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindLock.withLock {
                remoteInputBinder = null
                isCompositorActive = false
                isBindingInProgress = false
                lastKnownInputMonitorReady = false
                bindCondition.signalAll()
            }
            updateCompositorDiagnostic(
                status = LvngShizukuInputService.COMPOSITOR_STOPPED,
                detail = "UserService terputus"
            )
            _keymapStatus.value = KeymapLiveStatus()
            _status.value = _status.value.copy(isUserServiceBound = false)
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        bindLock.withLock {
            if (!listenersRegistered) {
                listenersRegistered = true
                runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceivedListener, mainHandler) }
                runCatching { Shizuku.addBinderDeadListener(binderDeadListener, mainHandler) }
                runCatching { Shizuku.addRequestPermissionResultListener(permissionResultListener, mainHandler) }
            }
        }
        val snapshot = refreshStatus(ctx)
        if (snapshot.isReady) {
            bindUserServiceIfNeeded()
        }
    }

    /**
     * Pure status inspection — never triggers bindUserService() recursively so it cannot
     * overflow the stack when permission becomes granted or during startup/lifecycle callbacks.
     */
    fun refreshStatus(context: Context? = appContext): ShizukuLiveStatus {
        val ctx = context?.applicationContext ?: appContext
        if (ctx != null) appContext = ctx

        val installed = ctx?.let { isPackageInstalled(it, SHIZUKU_PACKAGE) } ?: false
        val running = runCatching {
            Shizuku.pingBinder() && !Shizuku.isPreV11()
        }.getOrDefault(false)

        val granted = if (running) {
            runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            false
        }

        val bound: Boolean
        bindLock.withLock {
            if (!running || !granted) {
                remoteInputBinder = null
                isBindingInProgress = false
                bindCondition.signalAll()
            }
            bound = runCatching { remoteInputBinder?.isBinderAlive == true }.getOrDefault(false)
            if (!bound && remoteInputBinder != null) {
                remoteInputBinder = null
            }
        }

        val snapshot = ShizukuLiveStatus(
            isInstalled = installed,
            isRunning = running,
            isPermissionGranted = granted,
            isUserServiceBound = bound
        )
        _status.value = snapshot
        return snapshot
    }

    fun requestPermission(context: Context): Boolean {
        val current = refreshStatus(context)
        if (!current.isRunning) return false
        if (current.isPermissionGranted) {
            bindUserServiceIfNeeded()
            return true
        }
        return runCatching {
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQ_CODE)
            true
        }.getOrDefault(false)
    }

    fun openShizukuApp(context: Context): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun setPreferredActivationMethod(method: com.example.model.ActivationMethod) {
        preferredActivationMethod = method
    }

    fun isAdbServiceAlive(): Boolean {
        return bindLock.withLock {
            val alive = runCatching { adbInputBinder?.isBinderAlive == true }.getOrDefault(false)
            if (!alive && adbInputBinder != null) {
                clearAdbBinderLocked()
            }
            alive
        }
    }

    fun setAdbInputBinder(binder: IBinder?) {
        if (binder == null) {
            clearAdbInputBinder()
            return
        }
        val alive = runCatching { binder.isBinderAlive && binder.pingBinder() }.getOrDefault(false)
        if (!alive) {
            clearAdbInputBinder()
            return
        }
        bindLock.withLock {
            clearAdbBinderLocked()
            val deathRecipient = IBinder.DeathRecipient {
                bindLock.withLock {
                    if (adbInputBinder === binder) {
                        clearAdbBinderLocked()
                    }
                    bindCondition.signalAll()
                }
                if (getAliveBinderImmediate() == null) {
                    isCompositorActive = false
                    lastKnownInputMonitorReady = false
                    updateCompositorDiagnostic(
                        status = LvngShizukuInputService.COMPOSITOR_STOPPED,
                        detail = "Layanan Nova Touch terputus"
                    )
                    _keymapStatus.value = KeymapLiveStatus()
                }
            }
            runCatching { binder.linkToDeath(deathRecipient, 0) }
            adbInputBinder = binder
            adbBinderDeathRecipient = deathRecipient
            _adbServiceAlive.value = true
            bindCondition.signalAll()
        }
        warmupTouchBackendAsync(binder)
    }

    fun clearAdbInputBinder() {
        bindLock.withLock {
            clearAdbBinderLocked()
            bindCondition.signalAll()
        }
        if (getAliveBinderImmediate() == null) {
            isCompositorActive = false
            lastKnownInputMonitorReady = false
            updateCompositorDiagnostic(
                status = LvngShizukuInputService.COMPOSITOR_STOPPED,
                detail = "Layanan Nova Touch dihentikan"
            )
            _keymapStatus.value = KeymapLiveStatus()
        }
    }

    private fun clearAdbBinderLocked() {
        val prev = adbInputBinder
        val rec = adbBinderDeathRecipient
        if (prev != null && rec != null) {
            runCatching { prev.unlinkToDeath(rec, 0) }
        }
        adbInputBinder = null
        adbBinderDeathRecipient = null
        _adbServiceAlive.value = false
    }

    fun isReady(context: Context? = appContext): Boolean =
        isAdbServiceAlive() || refreshStatus(context).isReady

    fun bindUserServiceIfNeeded() {
        val ctx = appContext ?: return
        val statusSnapshot = refreshStatus(ctx)
        if (!statusSnapshot.isReady) return

        val now = SystemClock.elapsedRealtime()
        bindLock.withLock {
            if (remoteInputBinder?.isBinderAlive == true) return
            if (isBindingInProgress && (now - lastBindAttemptElapsedMs) < BIND_TIMEOUT_MS) return
            if (!isBindingInProgress && lastBindAttemptElapsedMs != 0L && (now - lastBindAttemptElapsedMs) < BIND_COOLDOWN_MS) return
            isBindingInProgress = true
            lastBindAttemptElapsedMs = now
        }

        val bindBlock = Runnable {
            val currentReady = runCatching {
                Shizuku.pingBinder() && !Shizuku.isPreV11() &&
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (!currentReady) {
                bindLock.withLock {
                    isBindingInProgress = false
                    bindCondition.signalAll()
                }
                return@Runnable
            }
            val args = Shizuku.UserServiceArgs(
                ComponentName(ctx.packageName, LvngShizukuInputService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("lvng_input")
                .debuggable(false)
                .version(14)

            runCatching {
                Shizuku.bindUserService(args, userServiceConnection)
            }.onFailure {
                bindLock.withLock {
                    isBindingInProgress = false
                    bindCondition.signalAll()
                }
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            bindBlock.run()
        } else {
            mainHandler.post(bindBlock)
        }
    }

    private fun getAliveBinderImmediate(): IBinder? {
        return bindLock.withLock {
            val shizukuAlive = remoteInputBinder?.takeIf { runCatching { it.isBinderAlive }.getOrDefault(false) }
            val adbAlive = adbInputBinder?.takeIf { runCatching { it.isBinderAlive }.getOrDefault(false) }
            if (adbAlive == null && adbInputBinder != null) {
                clearAdbBinderLocked()
            }
            when (preferredActivationMethod) {
                com.example.model.ActivationMethod.WIRELESS_ADB -> adbAlive ?: shizukuAlive
                com.example.model.ActivationMethod.SHIZUKU -> shizukuAlive ?: adbAlive
                com.example.model.ActivationMethod.NONE -> shizukuAlive ?: adbAlive
            }
        }
    }

    private fun buildNotReadyReason(status: ShizukuLiveStatus): String {
        if (isAdbServiceAlive()) return "Layanan Nova Touch siap"
        return when {
            preferredActivationMethod == com.example.model.ActivationMethod.WIRELESS_ADB ->
                "Layanan Nova Touch (ADB) belum terhubung"
            !status.isInstalled -> "Shizuku belum terpasang & Via Nova Touch belum aktif"
            !status.isRunning -> "Aktifkan Shizuku atau hubungkan Via Nova Touch dulu"
            !status.isPermissionGranted -> "Izin Shizuku untuk Nova Touch belum diberikan"
            else -> "UserService gagal terhubung (coba aktifkan ulang Shizuku / Nova Touch)"
        }
    }

    private fun getOrWaitForBinder(timeoutMs: Long = 3_500L): IBinder? {
        getAliveBinderImmediate()?.let { return it }

        val snap = refreshStatus()
        if (!snap.isReady) {
            return null
        }

        bindUserServiceIfNeeded()

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return getAliveBinderImmediate()
        }

        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(100L))
        bindLock.withLock {
            while (true) {
                val alive = adbInputBinder?.takeIf { runCatching { it.isBinderAlive }.getOrDefault(false) }
                    ?: remoteInputBinder?.takeIf { runCatching { it.isBinderAlive }.getOrDefault(false) }
                if (alive != null) return alive

                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs <= 0L) return null

                runCatching {
                    bindCondition.await(remainingNs.coerceAtMost(TimeUnit.MILLISECONDS.toNanos(300L)), TimeUnit.NANOSECONDS)
                }
                if (!isBindingInProgress && remoteInputBinder == null && adbInputBinder == null) {
                    val checkAgain = refreshStatus()
                    if (!checkAgain.isReady) return null
                }
            }
        }
    }

    private fun updateCompositorDiagnostic(status: String, detail: String) {
        val safeStatus = when (status) {
            LvngShizukuInputService.COMPOSITOR_STARTING,
            LvngShizukuInputService.COMPOSITOR_GRABBED,
            LvngShizukuInputService.COMPOSITOR_FAILED,
            LvngShizukuInputService.COMPOSITOR_STOPPED -> status
            else -> LvngShizukuInputService.COMPOSITOR_STOPPED
        }
        isCompositorActive = (safeStatus == LvngShizukuInputService.COMPOSITOR_GRABBED)
        val prev = _compositorDiagnostics.value
        if (prev.status != safeStatus || prev.detail != detail) {
            if (safeStatus == LvngShizukuInputService.COMPOSITOR_FAILED) {
                Log.e(DIAG_TAG, "[Manager] status=$safeStatus | $detail")
            } else {
                Log.i(DIAG_TAG, "[Manager] status=$safeStatus | $detail")
            }
        }
        _compositorDiagnostics.value = CompositorDiagnostics(
            status = safeStatus,
            detail = detail,
            updatedAtMs = SystemClock.elapsedRealtime()
        )
    }

    private fun readDiagnosticTail(reply: Parcel, fallbackGrabbed: Boolean) {
        if (reply.dataAvail() <= 0) {
            updateCompositorDiagnostic(
                status = if (fallbackGrabbed) {
                    LvngShizukuInputService.COMPOSITOR_GRABBED
                } else {
                    LvngShizukuInputService.COMPOSITOR_STOPPED
                },
                detail = if (fallbackGrabbed) "Grab aktif" else "Status compositor belum tersedia"
            )
            return
        }
        val status = reply.readString().orEmpty().ifBlank {
            if (fallbackGrabbed) LvngShizukuInputService.COMPOSITOR_GRABBED else LvngShizukuInputService.COMPOSITOR_STOPPED
        }
        val detail = if (reply.dataAvail() > 0) reply.readString().orEmpty() else ""
        val normalizedStatus = if (status == LvngShizukuInputService.COMPOSITOR_GRABBED && !fallbackGrabbed) {
            LvngShizukuInputService.COMPOSITOR_FAILED
        } else {
            status
        }
        updateCompositorDiagnostic(normalizedStatus, detail)
    }

    private fun warmupTouchBackendAsync(binder: IBinder) {
        Thread({
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                binder.transact(LvngShizukuInputService.TRANSACTION_PING, data, reply, 0)
                reply.readException()
                val res = reply.readInt()
                val diagStatus = if (reply.dataAvail() > 0) reply.readString().orEmpty() else ""
                val diagDetail = if (reply.dataAvail() > 0) reply.readString().orEmpty() else ""
                if (reply.dataAvail() >= 4) {
                    lastKnownInputMonitorReady = reply.readInt() == 1
                }
                if (res == 2 || diagStatus == LvngShizukuInputService.COMPOSITOR_GRABBED ||
                    diagStatus == LvngShizukuInputService.COMPOSITOR_FAILED
                ) {
                    val normalizedStatus = if (diagStatus == LvngShizukuInputService.COMPOSITOR_GRABBED && res != 2) {
                        LvngShizukuInputService.COMPOSITOR_FAILED
                    } else {
                        diagStatus.ifBlank { LvngShizukuInputService.COMPOSITOR_GRABBED }
                    }
                    updateCompositorDiagnostic(normalizedStatus, diagDetail)
                }
            } catch (_: Throwable) {
                // Non-fatal; warmup will run lazily on first tap if needed
            } finally {
                data.recycle()
                reply.recycle()
            }
        }, "LvngShizukuWarmup").apply {
            isDaemon = true
            start()
        }
    }

    fun setCompositorActiveAsync(enabled: Boolean, rotation: Int = 0) {
        if (enabled) {
            val cur = _compositorDiagnostics.value
            if (cur.status != LvngShizukuInputService.COMPOSITOR_GRABBED) {
                updateCompositorDiagnostic(
                    status = LvngShizukuInputService.COMPOSITOR_STARTING,
                    detail = "Menyiapkan Multi-Touch InputInjector..."
                )
            }
        }
        repeatStopExecutor.execute {
            val binder = if (enabled) {
                getOrWaitForBinder(timeoutMs = 4_000L)
            } else {
                getAliveBinderImmediate()
            }
            if (binder == null) {
                if (!enabled) {
                    updateCompositorDiagnostic(
                        status = LvngShizukuInputService.COMPOSITOR_STOPPED,
                        detail = "Compositor dihentikan"
                    )
                } else {
                    val snap = refreshStatus()
                    updateCompositorDiagnostic(
                        status = LvngShizukuInputService.COMPOSITOR_FAILED,
                        detail = buildNotReadyReason(snap)
                    )
                }
                return@execute
            }
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeInt(if (enabled) 1 else 0)
                data.writeInt(rotation)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_SET_COMPOSITOR_ACTIVE,
                    data,
                    reply,
                    0
                )
                if (transacted) {
                    reply.readException()
                    val grabbedNow = reply.readInt() == 1
                    readDiagnosticTail(reply, fallbackGrabbed = grabbedNow)
                    if (reply.dataAvail() >= 4) {
                        lastKnownInputMonitorReady = reply.readInt() == 1
                    }
                } else {
                    updateCompositorDiagnostic(
                        status = LvngShizukuInputService.COMPOSITOR_FAILED,
                        detail = "Binder transact SET_COMPOSITOR_ACTIVE gagal"
                    )
                }
            } catch (t: Throwable) {
                updateCompositorDiagnostic(
                    status = if (enabled) LvngShizukuInputService.COMPOSITOR_FAILED else LvngShizukuInputService.COMPOSITOR_STOPPED,
                    detail = "SET_COMPOSITOR_ACTIVE error: ${t.javaClass.simpleName}: ${t.message}"
                )
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    fun refreshCompositorStateAsync() {
        repeatStopExecutor.execute {
            val binder = getAliveBinderImmediate() ?: run {
                updateCompositorDiagnostic(
                    status = LvngShizukuInputService.COMPOSITOR_STOPPED,
                    detail = "UserService belum terhubung"
                )
                return@execute
            }
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_GET_COMPOSITOR_DIAGNOSTIC,
                    data,
                    reply,
                    0
                )
                if (transacted) {
                    reply.readException()
                    val grabbedNow = reply.readInt() == 1
                    readDiagnosticTail(reply, fallbackGrabbed = grabbedNow)
                    if (reply.dataAvail() >= 4) {
                        lastKnownInputMonitorReady = reply.readInt() == 1
                    }
                }
            } catch (_: Throwable) {
                // ignore
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    private fun handleBinderFailure() {
        bindLock.withLock {
            remoteInputBinder = null
            isBindingInProgress = false
            bindCondition.signalAll()
        }
        bindUserServiceIfNeeded()
    }

    fun setMacroTriggerPointerId(pointerId: Int, ignored: Boolean): Boolean {
        val binder = getAliveBinderImmediate() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
            data.writeInt(pointerId)
            data.writeInt(if (ignored) 1 else 0)
            val transacted = binder.transact(
                LvngShizukuInputService.TRANSACTION_SET_MACRO_TRIGGER_POINTER,
                data,
                reply,
                0
            )
            if (!transacted) return false
            reply.readException()
            if (reply.dataAvail() >= 4) {
                lastKnownInputMonitorReady = reply.readInt() == 1
            }
            true
        } catch (_: Throwable) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun armMacroMonitorRelease(pointerId: Int): Boolean {
        if (pointerId < 0) return false
        val binder = getAliveBinderImmediate() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
            data.writeInt(pointerId)
            val transacted = binder.transact(
                LvngShizukuInputService.TRANSACTION_ARM_MACRO_MONITOR_RELEASE,
                data,
                reply,
                0
            )
            if (!transacted) return false
            reply.readException()
            if (reply.dataAvail() >= 4) reply.readInt() == 1 else false
        } catch (_: Throwable) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    suspend fun dispatchClickAt(
        xPx: Float,
        yPx: Float,
        durationMs: Long,
        screenWidth: Int = 0,
        screenHeight: Int = 0,
        rotation: Int = 0
    ): Boolean {
        return withContext(Dispatchers.IO) {
            val binder = getOrWaitForBinder(timeoutMs = 3_500L)
            if (binder == null) {
                updateCompositorDiagnostic(
                    status = LvngShizukuInputService.COMPOSITOR_FAILED,
                    detail = buildNotReadyReason(refreshStatus())
                )
                return@withContext false
            }

            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeFloat(xPx)
                data.writeFloat(yPx)
                data.writeLong(durationMs)
                data.writeInt(screenWidth)
                data.writeInt(screenHeight)
                data.writeInt(rotation)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_TAP,
                    data,
                    reply,
                    0
                )
                if (!transacted) return@withContext false
                reply.readException()
                val ok = reply.readInt() == 1
                if (reply.dataAvail() >= 4) {
                    val grabbedNow = reply.readInt() == 1
                    readDiagnosticTail(reply, fallbackGrabbed = grabbedNow)
                }
                ok
            } catch (t: Throwable) {
                updateCompositorDiagnostic(
                    status = LvngShizukuInputService.COMPOSITOR_FAILED,
                    detail = "Binder dispatchClickAt gagal: ${t.javaClass.simpleName}: ${t.message}"
                )
                handleBinderFailure()
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    data class StartRepeatOutcome(
        val started: Boolean,
        val releasedEarly: Boolean = false
    )

    fun startRepeatTap(
        xPx: Float,
        yPx: Float,
        intervalMs: Long,
        durationMs: Long,
        screenWidth: Int = 0,
        screenHeight: Int = 0,
        rotation: Int = 0,
        randomRadiusPx: Float = 0f,
        triggerPointerId: Int = -1
    ): Boolean = startRepeatTapWithOutcome(
        xPx = xPx,
        yPx = yPx,
        intervalMs = intervalMs,
        durationMs = durationMs,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        rotation = rotation,
        randomRadiusPx = randomRadiusPx,
        triggerPointerId = triggerPointerId
    ).started

    fun startRepeatTapWithOutcome(
        xPx: Float,
        yPx: Float,
        intervalMs: Long,
        durationMs: Long,
        screenWidth: Int = 0,
        screenHeight: Int = 0,
        rotation: Int = 0,
        randomRadiusPx: Float = 0f,
        triggerPointerId: Int = -1,
        triggerWatchArmed: Boolean = true,
        stopOnMonitorRelease: Boolean = false
    ): StartRepeatOutcome {
        val seqId = repeatSeqCounter.incrementAndGet()
        if (seqId <= minValidRepeatSeq.get()) return StartRepeatOutcome(started = false, releasedEarly = true)

        val binder = getOrWaitForBinder(timeoutMs = 3_500L)
        if (binder == null) {
            updateCompositorDiagnostic(
                status = LvngShizukuInputService.COMPOSITOR_FAILED,
                detail = buildNotReadyReason(refreshStatus())
            )
            return StartRepeatOutcome(started = false)
        }
        if (seqId <= minValidRepeatSeq.get()) return StartRepeatOutcome(started = false, releasedEarly = true)

        val safeIntervalMs = com.example.model.MacroTapTiming.clampIntervalMs(intervalMs)
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
            data.writeFloat(xPx)
            data.writeFloat(yPx)
            data.writeLong(safeIntervalMs)
            data.writeLong(durationMs)
            data.writeInt(screenWidth)
            data.writeInt(screenHeight)
            data.writeInt(rotation)
            data.writeLong(seqId)
            data.writeFloat(randomRadiusPx.coerceAtLeast(0f))
            data.writeInt(safeIntervalMs.toInt())
            data.writeInt(triggerPointerId)
            data.writeInt(if (triggerWatchArmed) 1 else 0)
            data.writeInt(if (stopOnMonitorRelease) 1 else 0)
            val transacted = binder.transact(
                LvngShizukuInputService.TRANSACTION_START_REPEAT,
                data,
                reply,
                0
            )
            if (!transacted) return StartRepeatOutcome(started = false)
            reply.readException()
            val started = reply.readInt() == 1
            if (reply.dataAvail() >= 4) {
                val grabbedNow = reply.readInt() == 1
                readDiagnosticTail(reply, fallbackGrabbed = grabbedNow)
            }
            if (reply.dataAvail() >= 4) {
                lastKnownInputMonitorReady = reply.readInt() == 1
            }
            val releasedEarly = if (reply.dataAvail() >= 4) reply.readInt() == 1 else false
            if (started && seqId <= minValidRepeatSeq.get()) {
                dispatchOrderedStop(binder, minValidRepeatSeq.get())
                return StartRepeatOutcome(started = false, releasedEarly = true)
            }
            StartRepeatOutcome(started = started, releasedEarly = releasedEarly)
        } catch (t: Throwable) {
            updateCompositorDiagnostic(
                status = LvngShizukuInputService.COMPOSITOR_FAILED,
                detail = "Binder startRepeatTap gagal: ${t.javaClass.simpleName}: ${t.message}"
            )
            handleBinderFailure()
            StartRepeatOutcome(started = false)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun stopRepeatTap() {
        val stopSeq = repeatSeqCounter.incrementAndGet()
        while (true) {
            val prev = minValidRepeatSeq.get()
            if (stopSeq <= prev || minValidRepeatSeq.compareAndSet(prev, stopSeq)) break
        }

        val binder = getAliveBinderImmediate() ?: return

        dispatchOrderedStop(binder, stopSeq)
    }

    private fun dispatchOrderedStop(binder: IBinder, stopSeq: Long) {
        macroStopExecutor.execute {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeLong(stopSeq)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_STOP_REPEAT,
                    data,
                    reply,
                    0
                )
                if (transacted) {
                    reply.readException()
                }
            } catch (_: Throwable) {
                handleBinderFailure()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun isRepeatTapActive(): Boolean {
        return withContext(Dispatchers.IO) {
            val binder = getAliveBinderImmediate() ?: return@withContext false

            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_IS_REPEAT_ACTIVE,
                    data,
                    reply,
                    0
                )
                if (!transacted) return@withContext false
                reply.readException()
                val active = reply.readInt() == 1
                if (reply.dataAvail() >= 4) {
                    val grabbedNow = reply.readInt() == 1
                    readDiagnosticTail(reply, fallbackGrabbed = grabbedNow)
                }
                if (reply.dataAvail() >= 4) {
                    lastKnownInputMonitorReady = reply.readInt() == 1
                }
                active
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun setSystemSetting(namespace: String, key: String, value: Int): Boolean {
        return withContext(Dispatchers.IO) {
            val binder = getOrWaitForBinder(timeoutMs = 2_000L) ?: return@withContext false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(namespace)
                data.writeString(key)
                data.writeInt(value)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_SET_SETTING,
                    data,
                    reply,
                    0
                )
                if (!transacted) return@withContext false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                handleBinderFailure()
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun performBoost(
        activeGamePackage: String?,
        callerPackage: String,
        candidatePackages: List<String>
    ): Int {
        return withContext(Dispatchers.IO) {
            val binder = getOrWaitForBinder(timeoutMs = 2_000L) ?: return@withContext 0
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(activeGamePackage.orEmpty())
                data.writeString(callerPackage)
                data.writeStringArray(candidatePackages.toTypedArray())
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_BOOST,
                    data,
                    reply,
                    0
                )
                if (!transacted) return@withContext 0
                reply.readException()
                reply.readInt()
            } catch (_: Throwable) {
                handleBinderFailure()
                0
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    fun setKeymapConfigAsync(
        config: com.example.model.KeyboardMouseConfig,
        screenWidth: Int,
        screenHeight: Int,
        rotation: Int,
        captureOnly: Boolean = false
    ) {
        val wantRun = config.isActive || captureOnly
        repeatStopExecutor.execute {
            val binder = if (wantRun) {
                getOrWaitForBinder(timeoutMs = 3_500L)
            } else {
                getAliveBinderImmediate()
            }
            if (binder == null) {
                _keymapStatus.value = _keymapStatus.value.copy(
                    isActive = false,
                    isAimLocked = false,
                    inputSummary = if (wantRun) buildNotReadyReason(refreshStatus()) else "Keymap nonaktif"
                )
                return@execute
            }

            val encoded = com.example.model.KeyboardMouseJsonCodec.encodeToString(config)
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(encoded)
                data.writeInt(screenWidth)
                data.writeInt(screenHeight)
                data.writeInt(rotation)
                data.writeInt(if (captureOnly) 1 else 0)
                data.writeString(appContext?.packageName.orEmpty())
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_SET_KEYMAP_CONFIG,
                    data,
                    reply,
                    0
                )
                if (transacted) {
                    reply.readException()
                    val activeNow = reply.readInt() == 1
                    val aimLocked = reply.readInt() == 1
                    val summary = reply.readString().orEmpty()
                    val hasKb = if (reply.dataAvail() >= 4) reply.readInt() == 1 else false
                    val hasMouse = if (reply.dataAvail() >= 4) reply.readInt() == 1 else false
                    _keymapStatus.value = _keymapStatus.value.copy(
                        isActive = activeNow,
                        isAimLocked = aimLocked,
                        inputSummary = summary,
                        hasEvdevKeyboard = hasKb,
                        hasEvdevMouse = hasMouse
                    )
                }
            } catch (t: Throwable) {
                _keymapStatus.value = _keymapStatus.value.copy(
                    isActive = false,
                    inputSummary = "Keymap error: ${t.message}"
                )
                handleBinderFailure()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    fun dispatchKeymapKeyEventAsync(androidKeyCode: Int, isDown: Boolean) {
        val binder = getAliveBinderImmediate() ?: return
        keymapKeyExecutor.execute {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeInt(androidKeyCode)
                data.writeInt(if (isDown) 1 else 0)
                binder.transact(
                    LvngShizukuInputService.TRANSACTION_KEYMAP_KEY_EVENT,
                    data,
                    reply,
                    0
                )
                reply.readException()
            } catch (_: Throwable) {
                // Non-fatal; keymap stream will resync automatically
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    fun dispatchKeymapMouseEventAsync(
        dx: Float,
        dy: Float,
        vScroll: Float,
        actionMasked: Int,
        actionButton: Int,
        buttonState: Int,
        isPointerCaptureActive: Boolean
    ) {
        val binder = getAliveBinderImmediate() ?: return
        val isPureMove = actionMasked == android.view.MotionEvent.ACTION_MOVE ||
            actionMasked == android.view.MotionEvent.ACTION_HOVER_MOVE
        if (isPureMove && actionButton == 0 && vScroll == 0f) {
            val shouldEnqueue = synchronized(mouseCoalesceLock) {
                pendingMouseDx += dx
                pendingMouseDy += dy
                pendingMouseActionMasked = actionMasked
                pendingMouseButtonState = buttonState
                pendingMouseCaptureActive = isPointerCaptureActive
                if (!mouseFlushQueued) {
                    mouseFlushQueued = true
                    true
                } else {
                    false
                }
            }
            if (shouldEnqueue) {
                keymapKeyExecutor.execute {
                    flushPendingMouseMoves(binder)
                }
            }
            return
        }

        keymapKeyExecutor.execute {
            flushPendingMouseMoves(binder)
            sendMouseBinderPacket(
                binder = binder,
                dx = dx,
                dy = dy,
                vScroll = vScroll,
                actionMasked = actionMasked,
                actionButton = actionButton,
                buttonState = buttonState,
                isPointerCaptureActive = isPointerCaptureActive
            )
        }
    }

    private fun flushPendingMouseMoves(binder: IBinder) {
        val snapDx: Float
        val snapDy: Float
        val snapAction: Int
        val snapBtnState: Int
        val snapCap: Boolean
        synchronized(mouseCoalesceLock) {
            mouseFlushQueued = false
            snapDx = pendingMouseDx
            snapDy = pendingMouseDy
            snapAction = pendingMouseActionMasked
            snapBtnState = pendingMouseButtonState
            snapCap = pendingMouseCaptureActive
            pendingMouseDx = 0f
            pendingMouseDy = 0f
        }
        sendMouseBinderPacket(
            binder = binder,
            dx = snapDx,
            dy = snapDy,
            vScroll = 0f,
            actionMasked = snapAction,
            actionButton = 0,
            buttonState = snapBtnState,
            isPointerCaptureActive = snapCap
        )
    }

    private fun sendMouseBinderPacket(
        binder: IBinder,
        dx: Float,
        dy: Float,
        vScroll: Float,
        actionMasked: Int,
        actionButton: Int,
        buttonState: Int,
        isPointerCaptureActive: Boolean
    ) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
            data.writeFloat(dx)
            data.writeFloat(dy)
            data.writeFloat(vScroll)
            data.writeInt(actionMasked)
            data.writeInt(actionButton)
            data.writeInt(buttonState)
            data.writeInt(if (isPointerCaptureActive) 1 else 0)
            binder.transact(
                LvngShizukuInputService.TRANSACTION_KEYMAP_MOUSE_EVENT,
                data,
                null,
                IBinder.FLAG_ONEWAY
            )
        } catch (_: Throwable) {
            // Non-fatal; InputMonitor passive fallback remains active
        } finally {
            data.recycle()
        }
    }

    suspend fun pollKeymapStatus(): KeymapLiveStatus? {
        return withContext(Dispatchers.IO) {
            val binder = getAliveBinderImmediate() ?: return@withContext null
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                val transacted = binder.transact(
                    LvngShizukuInputService.TRANSACTION_GET_KEYMAP_STATUS,
                    data,
                    reply,
                    0
                )
                if (!transacted) return@withContext null
                reply.readException()
                val aimLocked = reply.readInt() == 1
                val summary = reply.readString().orEmpty()
                val lastKey = if (reply.dataAvail() >= 4) reply.readInt() else 0
                val lastSeq = if (reply.dataAvail() >= 8) reply.readLong() else 0L
                val hasKb = if (reply.dataAvail() >= 4) reply.readInt() == 1 else false
                val hasMouse = if (reply.dataAvail() >= 4) reply.readInt() == 1 else false
                val updated = KeymapLiveStatus(
                    isActive = _keymapStatus.value.isActive,
                    isAimLocked = aimLocked,
                    inputSummary = summary,
                    lastCapturedKeyCode = lastKey,
                    lastCapturedSeq = lastSeq,
                    hasEvdevKeyboard = hasKb,
                    hasEvdevMouse = hasMouse
                )
                _keymapStatus.value = updated
                updated
            } catch (_: Throwable) {
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun startSensiSession(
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
        val result = CompletableDeferred<SensiInjectResult>()
        synchronized(sensiCoalesceLock) {
            sensiMoveQueued = false
        }
        sensiExecutor.execute {
            val binder = getOrWaitForBinder(timeoutMs = 1_500L)
            if (binder == null) {
                sensiStreamOpen = false
                val snap = refreshStatus()
                val reason = buildNotReadyReason(snap)
                result.complete(
                    SensiInjectResult(
                        ok = false,
                        statusDetail = "UserService tidak terhubung",
                        errorDetail = reason
                    )
                )
                return@execute
            }
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            var injectResult = SensiInjectResult(ok = false, statusDetail = "Gagal memulai sesi", errorDetail = "Unknown")
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeFloat(startX)
                data.writeFloat(startY)
                data.writeFloat(curX)
                data.writeFloat(curY)
                data.writeFloat(sensX)
                data.writeFloat(sensY)
                data.writeInt(if (accelEnabled) 1 else 0)
                data.writeInt(physPointerId)
                data.writeInt(screenW)
                data.writeInt(screenH)
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_SENSI_DOWN,
                    data,
                    reply,
                    0
                )
                if (ok) {
                    reply.readException()
                    val started = reply.readInt() == 1
                    val statusMsg = if (reply.dataAvail() > 0) reply.readString().orEmpty() else ""
                    val errMsg = if (reply.dataAvail() > 0) reply.readString().orEmpty().takeIf { it.isNotBlank() } else null
                    injectResult = SensiInjectResult(
                        ok = started,
                        statusDetail = statusMsg.ifBlank { if (started) "OK" else "Ditolak" },
                        errorDetail = errMsg
                    )
                } else {
                    injectResult = SensiInjectResult(
                        ok = false,
                        statusDetail = "Transact SENSI_DOWN gagal",
                        errorDetail = "Binder transact=false"
                    )
                }
            } catch (t: Throwable) {
                injectResult = SensiInjectResult(
                    ok = false,
                    statusDetail = "Binder exception",
                    errorDetail = "${t.javaClass.simpleName}: ${t.message}"
                )
                handleBinderFailure()
            } finally {
                sensiStreamOpen = injectResult.ok
                data.recycle()
                reply.recycle()
            }
            result.complete(injectResult)
        }
        return result.await()
    }

    fun dispatchSensiMoveAsync(
        xPx: Float,
        yPx: Float,
        onFailure: ((String) -> Unit)? = null
    ) {
        if (!sensiStreamOpen) return
        val shouldSchedule: Boolean
        synchronized(sensiCoalesceLock) {
            pendingSensiX = xPx
            pendingSensiY = yPx
            shouldSchedule = !sensiMoveQueued
            if (shouldSchedule) {
                sensiMoveQueued = true
            }
        }
        if (shouldSchedule) {
            sensiExecutor.execute {
                val targetX: Float
                val targetY: Float
                synchronized(sensiCoalesceLock) {
                    sensiMoveQueued = false
                    targetX = pendingSensiX
                    targetY = pendingSensiY
                }
                if (!sensiStreamOpen) return@execute
                val binder = getAliveBinderImmediate()
                if (binder == null) {
                    sensiStreamOpen = false
                    onFailure?.invoke("Shizuku binder terputus saat bergerak")
                    return@execute
                }
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                    data.writeFloat(targetX)
                    data.writeFloat(targetY)
                    val transacted = binder.transact(
                        LvngShizukuInputService.TRANSACTION_SENSI_MOVE,
                        data,
                        reply,
                        0
                    )
                    if (transacted) {
                        reply.readException()
                        val moved = reply.readInt() == 1
                        if (!moved) {
                            val err = if (reply.dataAvail() > 0) reply.readString().orEmpty() else ""
                            if (err.isNotBlank()) {
                                onFailure?.invoke(err)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    sensiStreamOpen = false
                    onFailure?.invoke("Move error: ${t.javaClass.simpleName}: ${t.message}")
                    handleBinderFailure()
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
        }
    }

    fun dispatchSensiRecenterAsync(
        anchorX: Float,
        anchorY: Float,
        nextX: Float,
        nextY: Float,
        screenW: Int,
        screenH: Int,
        onResult: ((SensiInjectResult) -> Unit)? = null
    ) {
        if (!sensiStreamOpen) return
        synchronized(sensiCoalesceLock) {
            sensiMoveQueued = false
        }
        sensiExecutor.execute {
            if (!sensiStreamOpen) return@execute
            val binder = getAliveBinderImmediate()
            if (binder == null) {
                sensiStreamOpen = false
                onResult?.invoke(SensiInjectResult(false, "Binder terputus", "Shizuku terputus"))
                return@execute
            }
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            var res = SensiInjectResult(false, "Recenter gagal", "Unknown")
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeFloat(anchorX)
                data.writeFloat(anchorY)
                data.writeFloat(nextX)
                data.writeFloat(nextY)
                data.writeInt(screenW)
                data.writeInt(screenH)
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_SENSI_RECENTER,
                    data,
                    reply,
                    0
                )
                if (ok) {
                    reply.readException()
                    val recOk = reply.readInt() == 1
                    val statusMsg = if (reply.dataAvail() > 0) reply.readString().orEmpty() else ""
                    val errMsg = if (reply.dataAvail() > 0) reply.readString().orEmpty().takeIf { it.isNotBlank() } else null
                    res = SensiInjectResult(recOk, statusMsg, errMsg)
                }
            } catch (t: Throwable) {
                handleBinderFailure()
                res = SensiInjectResult(false, "Recenter error", "${t.javaClass.simpleName}: ${t.message}")
            } finally {
                sensiStreamOpen = res.ok
                data.recycle()
                reply.recycle()
            }
            onResult?.invoke(res)
        }
    }

    suspend fun stopSensiSession(): Boolean {
        val result = CompletableDeferred<Boolean>()
        sensiExecutor.execute {
            val ok = stopSensiSessionSync()
            result.complete(ok)
        }
        return result.await()
    }

    fun dispatchSensiUpAsync() {
        sensiStreamOpen = false
        synchronized(sensiCoalesceLock) {
            sensiMoveQueued = false
        }
        sensiExecutor.execute {
            stopSensiSessionSync()
        }
    }

    private fun stopSensiSessionSync(): Boolean {
        synchronized(sensiCoalesceLock) {
            sensiMoveQueued = false
        }
        val binder = getAliveBinderImmediate()
        if (binder == null) {
            sensiStreamOpen = false
            return false
        }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
            val ok = binder.transact(
                LvngShizukuInputService.TRANSACTION_SENSI_UP,
                data,
                reply,
                0
            )
            if (ok) {
                reply.readException()
                reply.readInt() == 1
            } else {
                false
            }
        } catch (_: Throwable) {
            handleBinderFailure()
            false
        } finally {
            sensiStreamOpen = false
            data.recycle()
            reply.recycle()
        }
    }

    fun updateSensitivityConfigAsync(
        config: SensitivityConfig,
        screenW: Int,
        screenH: Int,
        nodeHitRadiusPx: Float
    ) {
        val json = SensitivityJsonCodec.encodeToString(config)
        sensiExecutor.execute {
            val binder = if (config.isActive && config.hasAnyRule()) {
                getOrWaitForBinder(timeoutMs = 2_000L)
            } else {
                getAliveBinderImmediate()
            } ?: return@execute
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(json)
                data.writeInt(screenW)
                data.writeInt(screenH)
                data.writeFloat(nodeHitRadiusPx)
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_UPDATE_SENSI_CONFIG,
                    data,
                    reply,
                    0
                )
                if (ok) {
                    reply.readException()
                }
            } catch (_: Throwable) {
                handleBinderFailure()
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun queryForegroundState(targetPackage: String?): Pair<String?, Boolean>? {
        return withContext(Dispatchers.IO) {
            val binder = getAliveBinderImmediate() ?: getOrWaitForBinder(timeoutMs = 1_200L) ?: return@withContext null
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(targetPackage.orEmpty())
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_GET_FOREGROUND_STATE,
                    data,
                    reply,
                    0
                )
                if (!ok) return@withContext null
                reply.readException()
                val fg = reply.readString()?.takeIf { it.isNotBlank() }
                val alive = reply.readInt() == 1
                fg to alive
            } catch (_: Throwable) {
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun checkGraphicsCompatibility(
        context: Context,
        targetPackage: String
    ): com.example.model.GraphicsCompatibilityReport {
        return withContext(Dispatchers.IO) {
            val snap = refreshStatus(context)
            val backendReady = isReady(context)
            val sdk = Build.VERSION.SDK_INT
            val release = Build.VERSION.RELEASE.orEmpty()
            val manufacturer = Build.MANUFACTURER.orEmpty()
            val model = Build.MODEL.orEmpty()

            if (!backendReady) {
                return@withContext com.example.model.GraphicsCompatibilityReport(
                    isChecked = true,
                    shizukuReady = false,
                    androidSdk = sdk,
                    androidRelease = release,
                    deviceManufacturer = manufacturer,
                    deviceModel = model,
                    supportsGameManagerDownscale = false,
                    supportsGameModeSwitch = false,
                    supportsSurfaceRenderHint = false,
                    isFeatureCompatible = false,
                    supportedModes = emptySet(),
                    activeMethodSummary = buildNotReadyReason(snap),
                    incompatibilityReason = "Aktifkan Shizuku atau Via Nova Touch terlebih dahulu agar engine grafis dapat berjalan."
                )
            }

            val binder = getOrWaitForBinder(timeoutMs = 3_000L) ?: return@withContext com.example.model.GraphicsCompatibilityReport(
                isChecked = true,
                shizukuReady = true,
                androidSdk = sdk,
                androidRelease = release,
                deviceManufacturer = manufacturer,
                deviceModel = model,
                isFeatureCompatible = false,
                activeMethodSummary = "Shizuku service belum terhubung",
                incompatibilityReason = "Layanan Shizuku belum siap merespons pemeriksaan sistem."
            )

            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(targetPackage)
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_CHECK_GRAPHICS_COMPAT,
                    data,
                    reply,
                    0
                )
                if (!ok) {
                    return@withContext com.example.model.GraphicsCompatibilityReport(
                        isChecked = true,
                        shizukuReady = true,
                        androidSdk = sdk,
                        androidRelease = release,
                        deviceManufacturer = manufacturer,
                        deviceModel = model,
                        isFeatureCompatible = false,
                        activeMethodSummary = "Pemeriksaan sistem gagal",
                        incompatibilityReason = "Tidak bisa memeriksa GameManager pada perangkat ini."
                    )
                }
                reply.readException()
                val repSdk = reply.readInt()
                val repRelease = reply.readString().orEmpty()
                val repManuf = reply.readString().orEmpty()
                val repModel = reply.readString().orEmpty()
                val supportsDownscale = reply.readInt() == 1
                val supportsMode = reply.readInt() == 1
                val supportsHint = reply.readInt() == 1
                val compatible = reply.readInt() == 1
                val modeIds = reply.createStringArray() ?: emptyArray()
                val methodSummary = reply.readString().orEmpty()
                val reason = reply.readString().orEmpty()
                com.example.model.GraphicsCompatibilityReport(
                    isChecked = true,
                    shizukuReady = true,
                    androidSdk = repSdk,
                    androidRelease = repRelease,
                    deviceManufacturer = repManuf,
                    deviceModel = repModel,
                    supportsGameManagerDownscale = supportsDownscale,
                    supportsGameModeSwitch = supportsMode,
                    supportsSurfaceRenderHint = supportsHint,
                    isFeatureCompatible = compatible,
                    supportedModes = modeIds.map { com.example.model.GraphicsMode.fromId(it) }.toSet(),
                    activeMethodSummary = methodSummary,
                    incompatibilityReason = reason
                )
            } catch (t: Throwable) {
                com.example.model.GraphicsCompatibilityReport(
                    isChecked = true,
                    shizukuReady = true,
                    androidSdk = sdk,
                    androidRelease = release,
                    deviceManufacturer = manufacturer,
                    deviceModel = model,
                    isFeatureCompatible = false,
                    activeMethodSummary = "Error pemeriksaan: ${t.javaClass.simpleName}",
                    incompatibilityReason = "Perangkat belum mendukung metode optimasi grafis yang diperlukan."
                )
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun applyGraphicsEngine(
        context: Context,
        targetPackage: String,
        config: com.example.model.GraphicsEngineConfig
    ): com.example.model.GraphicsApplyResult {
        return withContext(Dispatchers.IO) {
            val snap = refreshStatus(context)
            if (!isReady(context)) {
                return@withContext com.example.model.GraphicsApplyResult(
                    ok = false,
                    summary = buildNotReadyReason(snap),
                    detail = "Aktifkan Shizuku atau Via Nova Touch terlebih dahulu."
                )
            }
            val binder = getOrWaitForBinder(timeoutMs = 3_500L)
                ?: return@withContext com.example.model.GraphicsApplyResult(
                    ok = false,
                    summary = "Layanan Nova Touch / Shizuku belum terhubung",
                    detail = "Coba ulangi setelah aktivasi terhubung."
                )
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(targetPackage)
                data.writeString(config.mode.id)
                data.writeString(config.textureDetail.id)
                data.writeInt(if (config.sharpPixels) 1 else 0)
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_APPLY_GRAPHICS_ENGINE,
                    data,
                    reply,
                    0
                )
                if (!ok) {
                    return@withContext com.example.model.GraphicsApplyResult(
                        ok = false,
                        summary = "Gagal mengirim perintah grafis",
                        detail = "Binder transact=false"
                    )
                }
                reply.readException()
                val resOk = reply.readInt() == 1
                val summary = reply.readString().orEmpty()
                val downscale = reply.readFloat()
                val gameMode = reply.readString().orEmpty()
                val detail = reply.readString().orEmpty()
                com.example.model.GraphicsApplyResult(
                    ok = resOk,
                    summary = summary,
                    appliedDownscale = downscale,
                    appliedGameMode = gameMode,
                    detail = detail
                )
            } catch (t: Throwable) {
                com.example.model.GraphicsApplyResult(
                    ok = false,
                    summary = "Gagal menerapkan grafis: ${t.javaClass.simpleName}",
                    detail = t.message.orEmpty()
                )
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    suspend fun restoreGraphicsEngine(
        context: Context,
        targetPackage: String
    ): com.example.model.GraphicsApplyResult {
        return withContext(Dispatchers.IO) {
            val snap = refreshStatus(context)
            if (!isReady(context)) {
                return@withContext com.example.model.GraphicsApplyResult(
                    ok = false,
                    summary = buildNotReadyReason(snap),
                    detail = "Aktifkan Shizuku atau Via Nova Touch terlebih dahulu."
                )
            }
            val binder = getOrWaitForBinder(timeoutMs = 3_500L)
                ?: return@withContext com.example.model.GraphicsApplyResult(
                    ok = false,
                    summary = "Layanan Nova Touch / Shizuku belum terhubung"
                )
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(LvngShizukuInputService.DESCRIPTOR)
                data.writeString(targetPackage)
                val ok = binder.transact(
                    LvngShizukuInputService.TRANSACTION_RESTORE_GRAPHICS_ENGINE,
                    data,
                    reply,
                    0
                )
                if (!ok) {
                    return@withContext com.example.model.GraphicsApplyResult(
                        ok = false,
                        summary = "Gagal memulihkan grafis"
                    )
                }
                reply.readException()
                val resOk = reply.readInt() == 1
                val summary = reply.readString().orEmpty()
                val downscale = reply.readFloat()
                val gameMode = reply.readString().orEmpty()
                val detail = reply.readString().orEmpty()
                com.example.model.GraphicsApplyResult(
                    ok = resOk,
                    summary = summary,
                    appliedDownscale = downscale,
                    appliedGameMode = gameMode,
                    detail = detail
                )
            } catch (t: Throwable) {
                com.example.model.GraphicsApplyResult(
                    ok = false,
                    summary = "Restore error: ${t.javaClass.simpleName}",
                    detail = t.message.orEmpty()
                )
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }
}
