package com.example.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.R
import com.example.data.LvngPreferencesRepository
import com.example.data.SystemTelemetryMonitor
import com.example.model.AccountRole
import com.example.model.CrosshairStyle
import com.example.model.ForegroundSessionEvaluator
import com.example.model.GameSessionPhase
import com.example.model.KeyboardMouseConfig
import com.example.model.KeymapProfileHelper
import com.example.model.MacroConfig
import com.example.model.MacroTapMode
import com.example.model.MacroTriggerNode
import com.example.model.PerGameProfile
import com.example.model.ResolutionScale
import com.example.model.SensiSessionPhase
import com.example.model.SensitivityConfig
import com.example.model.SensitivityDiagnostics
import com.example.model.SensitivityMath
import com.example.ui.components.KeyboardMouseKeymapEditor
import com.example.ui.components.KeyboardMouseRuntimeHintsOverlay
import com.example.ui.components.LvngBoostPerformanceBanner
import com.example.ui.components.LvngCrosshairReticle
import com.example.ui.components.LvngEdgeDockTab
import com.example.ui.components.LvngFloatingLogoBubble
import com.example.ui.components.LvngGameControlPanel
import com.example.ui.components.LvngMonitoringPill
import com.example.ui.components.LvngSensitivityDiagnosticsOverlay
import com.example.ui.components.LvngTouchTelemetryHudOverlay
import com.example.ui.components.MacroKeymapEditorOverlay
import com.example.ui.components.MacroRuntimeTriggerCircle
import com.example.ui.components.MappingModeDialog
import com.example.ui.components.SensitivityEditorOverlay
import com.example.ui.components.observePassiveTouches
import com.example.ui.theme.LvngSpaceTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class LvngOverlayService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    companion object {
        private const val DIAG_TAG = "LvngTouchInjector"
        private const val CHANNEL_ID = "lvng_overlay_service_channel"
        private const val NOTIF_ID = 4299
        const val EXTRA_GAME_NAME = "extra_game_name"
        const val EXTRA_GAME_PKG = "extra_game_pkg"
        const val EXTRA_PLAY_POPOUT = "extra_play_popout"
        const val EXTRA_POPOUT_DELAY_MS = "extra_popout_delay_ms"

        internal fun computeOppositeCornerShrinkBounds(
            tapX: Int,
            tapY: Int,
            screenW: Int,
            screenH: Int
        ): Pair<Int, Int> {
            val safeW = screenW.coerceAtLeast(1)
            val safeH = screenH.coerceAtLeast(1)
            val cornerX = if (tapX < safeW / 2) safeW - 1 else 0
            val cornerY = if (tapY < safeH / 2) safeH - 1 else 0
            return cornerX to cornerY
        }

        internal fun computeSafeMacroShrinkBounds(
            tapX: Int,
            tapY: Int,
            screenW: Int,
            screenH: Int
        ): Pair<Int, Int> {
            val safeW = screenW.coerceAtLeast(1)
            val safeH = screenH.coerceAtLeast(1)
            val cornerX = if (tapX < safeW / 2) safeW - 1 else 0
            // Always park macro trigger in bottom corner away from status bar / notification shade (y=0)
            val cornerY = safeH - 1
            return cornerX to cornerY
        }

        internal fun shouldKeepTriggerTouchableWhenShrunk(monitorReady: Boolean = false): Boolean = true

        fun start(
            context: Context,
            gameName: String? = null,
            packageName: String? = null,
            playPopOut: Boolean = false,
            popOutDelayMs: Long = 0L
        ) {
            val cleanPkg = packageName?.trim()
            if (cleanPkg.isNullOrBlank() || cleanPkg == context.packageName) {
                return
            }
            val intent = Intent(context, LvngOverlayService::class.java).apply {
                putExtra(EXTRA_GAME_NAME, gameName)
                putExtra(EXTRA_GAME_PKG, cleanPkg)
                putExtra(EXTRA_PLAY_POPOUT, playPopOut)
                putExtra(EXTRA_POPOUT_DELAY_MS, popOutDelayMs)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LvngOverlayService::class.java))
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private lateinit var telemetryMonitor: SystemTelemetryMonitor
    private lateinit var prefsRepo: LvngPreferencesRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var telemetryJob: Job? = null
    private var foregroundMonitorJob: Job? = null
    private var macroLoopJob: Job? = null
    private var macroLoopToken: Long = 0L
    private var popOutDelayJob: Job? = null

    private var hadTargetForegroundInSession = false
    private var loadedProfilePackage: String? = null
    private var pendingPopOutOnForeground = false

    private var bubbleView: ComposeView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var isDockedToEdge by mutableStateOf(true)
    private var isDockedRightEdge by mutableStateOf(true)

    private var panelView: ComposeView? = null
    private var isPanelVisibleAnimated by mutableStateOf(false)
    private var isClosingPanel = false
    private var mappingDialogView: ComposeView? = null
    private var keymapEditorView: ComposeView? = null
    private var preEditKeyboardMouseConfig: KeyboardMouseConfig? = null
    private var macroEditorView: ComposeView? = null
    private var sensitivityEditorView: ComposeView? = null
    private var preEditSensitivityConfig: SensitivityConfig? = null
    private var auxOverlayView: ComposeView? = null
    private var pointerCaptureView: View? = null
    private var rearmPointerCaptureJob: Job? = null
    private var monitoringView: ComposeView? = null
    private var monitoringParams: WindowManager.LayoutParams? = null
    private var monitoringPosXFraction = 0.04f
    private var monitoringPosYFraction = 0.06f
    private var popOutView: ComposeView? = null
    private val runtimeTriggerViews = mutableListOf<View>()
    private val runtimeSensitivityViews = mutableListOf<View>()
    private var sensiSessionJob: Job? = null
    private var lastToastDiagKey: String? = null
    private var lastToastShownAtMs: Long = 0L

    private fun showCompositorStatusToast(status: String, detail: String, force: Boolean = false) {
        val now = android.os.SystemClock.elapsedRealtime()
        val key = "$status|$detail"
        if (!force && key == lastToastDiagKey && (now - lastToastShownAtMs) < 2_500L) return
        if (force && (now - lastToastShownAtMs) < 1_200L && key == lastToastDiagKey) return
        lastToastDiagKey = key
        lastToastShownAtMs = now
        val text = when (status) {
            com.example.shizuku.LvngShizukuInputService.COMPOSITOR_GRABBED ->
                "InputInjector AKTIF ($detail)"
            com.example.shizuku.LvngShizukuInputService.COMPOSITOR_FAILED ->
                "InputInjector GAGAL: $detail"
            com.example.shizuku.LvngShizukuInputService.COMPOSITOR_STARTING ->
                "InputInjector: STARTING ($detail)"
            else ->
                "InputInjector: STOPPED ($detail)"
        }
        Toast.makeText(this@LvngOverlayService, text, Toast.LENGTH_LONG).show()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        telemetryMonitor = SystemTelemetryMonitor(applicationContext)
        prefsRepo = LvngPreferencesRepository(applicationContext)
        com.example.shizuku.LvngShizukuManager.init(applicationContext)
        com.example.input.LvngInputDeviceMonitor.init(applicationContext)

        startForegroundNotification()
        LvngRuntimeBus.update { it.copy(isServiceActive = true) }

        if (Settings.canDrawOverlays(this)) {
            attachBubbleWindow()
            bubbleView?.visibility = View.GONE
            attachAuxOverlayWindow()
            auxOverlayView?.visibility = View.GONE
        }
        serviceScope.launch {
            LvngRuntimeBus.state
                .map { it.isMonitoringInfoVisible to it.isTargetGameInForeground }
                .distinctUntilChanged()
                .collect { (visible, inGame) ->
                    if (visible && inGame && Settings.canDrawOverlays(this@LvngOverlayService)) {
                        attachMonitoringWindow()
                    } else {
                        detachMonitoringWindow()
                    }
                }
        }
        serviceScope.launch {
            LvngRuntimeBus.state
                .map { it.isTransferringKeymapFile }
                .distinctUntilChanged()
                .collect { transferring ->
                    keymapEditorView?.visibility = if (transferring) View.GONE else View.VISIBLE
                }
        }
        serviceScope.launch {
            LvngRuntimeBus.state
                .map { state ->
                    Triple(
                        state.sensitivityConfig,
                        state.macroConfig,
                        state.isKeymapEditMode
                    ) to (state.loggedInAccountRole to state.isTargetGameInForeground)
                }
                .distinctUntilChanged()
                .collect {
                    if (Settings.canDrawOverlays(this@LvngOverlayService)) {
                        syncRuntimeTouchCatchers()
                    }
                }
        }
        serviceScope.launch {
            LvngRuntimeBus.state
                .map { state ->
                    state.isTargetGameInForeground && (
                        state.crosshairStyle != CrosshairStyle.OFF ||
                            (state.macroConfig.isMacroActive && !state.isKeymapEditMode && state.macroConfig.triggers.isNotEmpty()) ||
                            (state.sensitivityConfig.diagnosticsVisible && !state.isKeymapEditMode && state.loggedInAccountRole == AccountRole.OWNER) ||
                            (!state.isKeymapEditMode && state.keyboardMouseConfig.isActive) ||
                            state.showCoordinates ||
                            state.showTouchDots ||
                            state.boostTriggerNonce > 0
                        )
                }
                .distinctUntilChanged()
                .collect { showAux ->
                    auxOverlayView?.visibility = if (showAux) View.VISIBLE else View.GONE
                }
        }
        serviceScope.launch {
            val savedPrefs = runCatching { prefsRepo.preferencesFlow.first() }.getOrNull()
            if (savedPrefs != null) {
                LvngRuntimeBus.update { current ->
                    current.copy(
                        loggedInAccountRole = savedPrefs.loggedInRole,
                        showCoordinates = savedPrefs.showTouchCoordinates,
                        showTouchDots = savedPrefs.showTouchDots,
                        addedGamePackages = savedPrefs.addedPackages
                    )
                }
                val initialPkg = LvngRuntimeBus.state.value.activeGamePackage
                if (!initialPkg.isNullOrBlank() && initialPkg != applicationContext.packageName) {
                    loadPerGameProfileIntoBus(initialPkg)
                }
            }
        }
        serviceScope.launch {
            com.example.shizuku.LvngShizukuManager.status.collect { shizuku ->
                if (shizuku.isUserServiceBound) {
                    val current = LvngRuntimeBus.state.value
                    com.example.shizuku.LvngShizukuManager.setSystemSetting(
                        "system",
                        "show_touches",
                        if (current.showTouchDots) 1 else 0
                    )
                    com.example.shizuku.LvngShizukuManager.setSystemSetting(
                        "system",
                        "pointer_location",
                        if (current.showCoordinates) 1 else 0
                    )
                    com.example.shizuku.LvngShizukuManager.setCompositorActiveAsync(
                        current.isTargetGameInForeground && isAnyTouchInjectionFeatureActive(),
                        getDisplayRotation()
                    )
                    syncKeymapEngine(current.keyboardMouseConfig, captureOnly = keymapEditorView != null)
                    if (Settings.canDrawOverlays(this@LvngOverlayService) &&
                        current.activeTriggerId == null &&
                        macroLoopJob?.isActive != true
                    ) {
                        syncRuntimeTouchCatchers()
                    }
                }
            }
        }
        serviceScope.launch {
            com.example.shizuku.LvngShizukuManager.keymapStatus.collect { live ->
                val hwSnap = com.example.input.LvngInputDeviceMonitor.refresh(applicationContext)
                val summary = if (live.inputSummary.isNotBlank() && live.inputSummary != "Keymap nonaktif") {
                    live.inputSummary
                } else if (hwSnap.hasKeyboard || hwSnap.hasMouse) {
                    hwSnap.summaryLabel()
                } else {
                    live.inputSummary
                }
                LvngRuntimeBus.update {
                    it.copy(
                        isAimCursorLocked = live.isAimLocked,
                        connectedInputSummary = summary
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val iconType = if (live.isAimLocked && itShouldHideCursor()) {
                        android.view.PointerIcon.TYPE_NULL
                    } else {
                        android.view.PointerIcon.TYPE_DEFAULT
                    }
                    val icon = android.view.PointerIcon.getSystemIcon(this@LvngOverlayService, iconType)
                    auxOverlayView?.pointerIcon = icon
                    bubbleView?.pointerIcon = icon
                }
                syncPointerCaptureWindow()
            }
        }
        serviceScope.launch {
            while (isActive) {
                delay(900L)
                com.example.input.LvngInputDeviceMonitor.refresh(applicationContext)
                if (LvngRuntimeBus.state.value.isTargetGameInForeground &&
                    LvngRuntimeBus.state.value.keyboardMouseConfig.isActive
                ) {
                    com.example.shizuku.LvngShizukuManager.pollKeymapStatus()
                }
            }
        }
        serviceScope.launch {
            var prevStatus: String? = null
            com.example.shizuku.LvngShizukuManager.compositorDiagnostics.collect { diag ->
                android.util.Log.i("LvngTouchInjector", "[Overlay] status=${diag.status} | ${diag.detail}")
                val busNow = LvngRuntimeBus.state.value
                val macroEnabled = busNow.isTargetGameInForeground && busNow.macroConfig.let {
                    it.isMacroActive && it.triggers.isNotEmpty()
                }
                if (macroEnabled && diag.status == com.example.shizuku.LvngShizukuInputService.COMPOSITOR_FAILED &&
                    prevStatus != diag.status
                ) {
                    showCompositorStatusToast(diag.status, diag.detail)
                }
                prevStatus = diag.status
            }
        }
        startLiveTelemetryLoop()
        startForegroundMonitorLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val gameName = intent?.getStringExtra(EXTRA_GAME_NAME)
        val gamePkg = intent?.getStringExtra(EXTRA_GAME_PKG)?.trim()
        val playPopOut = intent?.getBooleanExtra(EXTRA_PLAY_POPOUT, false) == true

        if (gamePkg.isNullOrBlank() || gamePkg == applicationContext.packageName) {
            applyForegroundVisibility(showChrome = false, stopInputs = true)
            stopSelf()
            return START_NOT_STICKY
        }

        hadTargetForegroundInSession = false
        pendingPopOutOnForeground = playPopOut
        loadedProfilePackage = null

        LvngRuntimeBus.update {
            it.copy(
                activeGameName = gameName?.takeIf { n -> n.isNotBlank() } ?: it.activeGameName,
                activeGamePackage = gamePkg,
                sessionPhase = GameSessionPhase.STARTED,
                isTargetGameInForeground = false,
                activeTriggerId = null,
                activeSensiNodeId = null,
                pulsingTargetId = null
            )
        }

        popOutDelayJob?.cancel()
        applyForegroundVisibility(showChrome = false, stopInputs = true)
        serviceScope.launch {
            loadPerGameProfileIntoBus(gamePkg)
        }
        return START_STICKY
    }

    private suspend fun loadPerGameProfileIntoBus(packageName: String) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank() || cleanPkg == applicationContext.packageName) return
        val prefs = runCatching { prefsRepo.preferencesFlow.first() }.getOrNull() ?: return
        val profile = prefs.profileFor(cleanPkg)
        val role = prefs.loggedInRole
        val effectiveSensi = if (role == AccountRole.OWNER) {
            profile.sensitivityConfig
        } else {
            SensitivityConfig()
        }
        val appLabel = runCatching {
            val ai = packageManager.getApplicationInfo(cleanPkg, 0)
            packageManager.getApplicationLabel(ai)?.toString()
        }.getOrNull()

        loadedProfilePackage = cleanPkg
        LvngRuntimeBus.update { current ->
            current.copy(
                activeGameName = appLabel?.takeIf { it.isNotBlank() } ?: current.activeGameName,
                activeGamePackage = cleanPkg,
                addedGamePackages = prefs.addedPackages,
                loggedInAccountRole = role,
                activeMode = profile.performanceMode,
                touchConfig = profile.touchConfig,
                touchSensitivity = profile.touchSensitivity,
                crosshairStyle = profile.crosshairStyle,
                resolutionScale = profile.resolutionScale,
                keymapNodes = profile.keymapNodes,
                macroConfig = profile.macroConfig,
                sensitivityConfig = effectiveSensi,
                keyboardMouseConfig = profile.keyboardMouseConfig,
                keymapProfiles = profile.keymapProfiles,
                activeKeymapProfileId = profile.activeKeymapProfileId,
                graphicsConfig = profile.graphicsConfig,
                activeTriggerId = null,
                activeSensiNodeId = null,
                pulsingTargetId = null
            )
        }
        if (LvngRuntimeBus.state.value.isTargetGameInForeground && Settings.canDrawOverlays(this)) {
            syncRuntimeTouchCatchers()
            syncKeymapEngine(LvngRuntimeBus.state.value.keyboardMouseConfig, captureOnly = keymapEditorView != null)
        }
    }

    private fun queryUsageStatsForegroundPackage(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return null
        return runCatching {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager ?: return null
            val now = System.currentTimeMillis()
            val events = usm.queryEvents(now - 5_000L, now)
            val event = android.app.usage.UsageEvents.Event()
            var latestPkg: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                @Suppress("DEPRECATION")
                val isResumed = event.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED ||
                    event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND
                if (isResumed && !event.packageName.isNullOrBlank()) {
                    latestPkg = event.packageName
                }
            }
            latestPkg
        }.getOrNull()
    }

    private fun startForegroundMonitorLoop() {
        foregroundMonitorJob?.cancel()
        foregroundMonitorJob = serviceScope.launch {
            while (isActive) {
                val busSnapshot = LvngRuntimeBus.state.value
                val targetPkg = busSnapshot.activeGamePackage
                val shizukuFg = com.example.shizuku.LvngShizukuManager.queryForegroundState(targetPkg)
                val fgPkg = shizukuFg?.first ?: queryUsageStatsForegroundPackage()
                val targetAlive = shizukuFg?.second ?: true

                if (fgPkg != null || !targetAlive) {
                    val eval = ForegroundSessionEvaluator.evaluateTransition(
                        currentPhase = busSnapshot.sessionPhase,
                        currentTargetPackage = targetPkg,
                        foregroundPackage = fgPkg,
                        ownAppPackage = applicationContext.packageName,
                        addedGamePackages = busSnapshot.addedGamePackages,
                        isTargetProcessAlive = targetAlive,
                        hadBeenForeground = hadTargetForegroundInSession,
                        isLaunchVideoPlaying = busSnapshot.isLaunchVideoPlaying
                    )

                    val prevFg = busSnapshot.isTargetGameInForeground
                    val prevPhase = busSnapshot.sessionPhase
                    val resolvedPkg = eval.resolvedTargetPackage

                    if (eval.shouldEnableGameControls &&
                        !resolvedPkg.isNullOrBlank() &&
                        resolvedPkg != loadedProfilePackage
                    ) {
                        loadPerGameProfileIntoBus(resolvedPkg)
                    }

                    if (eval.shouldEnableGameControls) {
                        hadTargetForegroundInSession = true
                    }

                    LvngRuntimeBus.update {
                        it.copy(
                            sessionPhase = eval.nextPhase,
                            isTargetGameInForeground = eval.shouldEnableGameControls,
                            activeGamePackage = resolvedPkg ?: it.activeGamePackage
                        )
                    }

                    if (eval.shouldStopService) {
                        applyForegroundVisibility(showChrome = false, stopInputs = true)
                        stopSelf()
                        break
                    }

                    if (prevFg != eval.shouldEnableGameControls || prevPhase != eval.nextPhase) {
                        applyForegroundVisibility(
                            showChrome = eval.shouldShowOverlayChrome,
                            stopInputs = eval.shouldStopInputs
                        )
                    }
                }
                delay(350L)
            }
        }
    }

    private fun closeControlPanelImmediate() {
        popOutDelayJob?.cancel()
        safeRemoveView(popOutView)
        popOutView = null
        safeRemoveView(panelView)
        panelView = null
        isPanelVisibleAnimated = false
        isClosingPanel = false
        safeRemoveView(mappingDialogView)
        mappingDialogView = null
        safeRemoveView(keymapEditorView)
        keymapEditorView = null
        safeRemoveView(macroEditorView)
        macroEditorView = null
        safeRemoveView(sensitivityEditorView)
        sensitivityEditorView = null
        LvngRuntimeBus.update {
            it.copy(
                isControlPanelExpanded = false,
                isKeymapEditMode = false
            )
        }
    }

    private fun applyForegroundVisibility(showChrome: Boolean, stopInputs: Boolean) {
        if (!showChrome || stopInputs) {
            closeControlPanelImmediate()
            bubbleView?.visibility = View.GONE
            auxOverlayView?.visibility = View.GONE
            detachMonitoringWindow()
            detachPointerCaptureWindow()
            clearRuntimeMacroTriggers(releaseCompositor = true)
            clearRuntimeSensitivityCatchers(releaseCompositor = true)
            com.example.shizuku.LvngShizukuManager.setKeymapConfigAsync(
                config = KeyboardMouseConfig(isActive = false),
                screenWidth = 0,
                screenHeight = 0,
                rotation = 0,
                captureOnly = false
            )
            LvngRuntimeBus.update {
                it.copy(
                    activeTriggerId = null,
                    activeSensiNodeId = null,
                    pulsingTargetId = null,
                    activeTouchPointers = emptyList()
                )
            }
            return
        }

        if (!Settings.canDrawOverlays(this)) return

        val state = LvngRuntimeBus.state.value
        val hasAuxVisual = state.crosshairStyle != CrosshairStyle.OFF ||
            (state.macroConfig.isMacroActive && !state.isKeymapEditMode && state.macroConfig.triggers.isNotEmpty()) ||
            (state.sensitivityConfig.diagnosticsVisible && !state.isKeymapEditMode && state.loggedInAccountRole == AccountRole.OWNER) ||
            (!state.isKeymapEditMode && state.keyboardMouseConfig.isActive) ||
            state.showCoordinates ||
            state.showTouchDots ||
            state.boostTriggerNonce > 0
        auxOverlayView?.visibility = if (hasAuxVisual) View.VISIBLE else View.GONE

        if (state.isMonitoringInfoVisible) {
            attachMonitoringWindow()
        }

        if (pendingPopOutOnForeground) {
            pendingPopOutOnForeground = false
            playPopOutBubbleToLeftEdge()
        } else if (panelView == null &&
            mappingDialogView == null &&
            keymapEditorView == null &&
            macroEditorView == null &&
            sensitivityEditorView == null
        ) {
            bubbleView?.visibility = View.VISIBLE
        }

        syncRuntimeTouchCatchers()
        syncKeymapEngine(state.keyboardMouseConfig, captureOnly = keymapEditorView != null)
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_service_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.overlay_service_title))
            .setContentText(getString(R.string.overlay_service_desc))
            .setOngoing(true)
            .setContentIntent(pi)
            .build()

        startForeground(NOTIF_ID, notif)
    }

    private fun startLiveTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            launch {
                telemetryMonitor.observeLiveFps().collect { fps ->
                    val snap = telemetryMonitor.readSnapshot(fps, LvngRuntimeBus.state.value.telemetry.pingMs)
                    LvngRuntimeBus.update { it.copy(telemetry = snap) }
                }
            }
            while (true) {
                delay(1800L)
                val currentFps = LvngRuntimeBus.state.value.telemetry.fps
                val snap = telemetryMonitor.readSnapshot(currentFps, LvngRuntimeBus.state.value.telemetry.pingMs)
                LvngRuntimeBus.update { it.copy(telemetry = snap) }
            }
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val realMetrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(realMetrics)
            realMetrics.widthPixels.coerceAtLeast(1) to realMetrics.heightPixels.coerceAtLeast(1)
        }
    }

    private fun getDisplayRotation(): Int {
        return runCatching {
            val dm = getSystemService(android.hardware.display.DisplayManager::class.java)
            dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation
                ?: @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation
        }.getOrDefault(android.view.Surface.ROTATION_0)
    }

    private fun WindowManager.LayoutParams.applyEdgeToEdgeCutout(): WindowManager.LayoutParams {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return this
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val density = resources.displayMetrics.density
        val (realW, realH) = getRealScreenSize()

        bubbleView?.let { view ->
            bubbleParams?.let { bp ->
                val bubbleSizePx = (42 * density).roundToInt()
                val dockWidthPx = (14 * density).roundToInt()

                bp.x = when {
                    isDockedToEdge && isDockedRightEdge -> (realW - dockWidthPx).coerceAtLeast(0)
                    isDockedToEdge -> 0
                    else -> bp.x.coerceIn(0, (realW - bubbleSizePx).coerceAtLeast(0))
                }
                bp.y = bp.y.coerceIn(0, (realH - bubbleSizePx).coerceAtLeast(0))
                if (view.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(view, bp) }
                }
            }
        }

        monitoringView?.let { mView ->
            monitoringParams?.let { mp ->
                val viewW = mView.width.takeIf { it > 0 } ?: (240 * density).roundToInt()
                val viewH = mView.height.takeIf { it > 0 } ?: (36 * density).roundToInt()
                val maxX = (realW - viewW).coerceAtLeast(0)
                val maxY = (realH - viewH).coerceAtLeast(0)
                mp.x = (monitoringPosXFraction * realW).roundToInt().coerceIn(0, maxX)
                mp.y = (monitoringPosYFraction * realH).roundToInt().coerceIn(0, maxY)
                if (mView.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(mView, mp) }
                }
            }
        }

        val currentConfig = LvngRuntimeBus.state.value.macroConfig
        if (isAnyTouchInjectionFeatureActive()) {
            com.example.shizuku.LvngShizukuManager.setCompositorActiveAsync(true, getDisplayRotation())
        }
        syncKeymapEngine(
            LvngRuntimeBus.state.value.keyboardMouseConfig,
            captureOnly = keymapEditorView != null
        )
        if (LvngRuntimeBus.state.value.activeSensiNodeId == null &&
            Settings.canDrawOverlays(this) &&
            !LvngRuntimeBus.state.value.isKeymapEditMode
        ) {
            syncRuntimeTouchCatchers()
        } else if (currentConfig.isMacroActive &&
            runtimeTriggerViews.size == currentConfig.triggers.size &&
            LvngRuntimeBus.state.value.activeTriggerId == null
        ) {
            val triggerSizePx = (86 * density).roundToInt()
            runtimeTriggerViews.forEachIndexed { idx, tView ->
                val trigger = currentConfig.triggers.getOrNull(idx) ?: return@forEachIndexed
                val lp = tView.layoutParams as? WindowManager.LayoutParams ?: return@forEachIndexed
                lp.width = triggerSizePx
                lp.height = triggerSizePx
                lp.x = (trigger.xFraction * realW).roundToInt() - (triggerSizePx / 2)
                lp.y = (trigger.yFraction * realH).roundToInt() - (triggerSizePx / 2)
                if (tView.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(tView, lp) }
                }
            }
        }
    }

    private fun prepareComposeView(content: @Composable () -> Unit): ComposeView {
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@LvngOverlayService)
            setViewTreeViewModelStoreOwner(this@LvngOverlayService)
            setViewTreeSavedStateRegistryOwner(this@LvngOverlayService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                LvngSpaceTheme {
                    content()
                }
            }
        }
    }

    private fun safeRemoveView(view: View?) {
        if (view != null && view.isAttachedToWindow) {
            runCatching { windowManager.removeView(view) }
        }
    }

    private fun attachBubbleWindow() {
        if (bubbleView != null) return
        val density = resources.displayMetrics.density
        val (screenWidth, screenHeight) = getRealScreenSize()
        val dockWidthPx = (14 * density).roundToInt()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth - dockWidthPx).coerceAtLeast(0)
            y = (screenHeight * 0.36f).roundToInt()
            applyEdgeToEdgeCutout()
        }
        bubbleParams = params

        val view = prepareComposeView {
            if (isDockedToEdge) {
                LvngEdgeDockTab(isRightEdge = isDockedRightEdge)
            } else {
                LvngFloatingLogoBubble()
            }
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        view.setOnTouchListener { _, event ->
            val (realW, realH) = getRealScreenSize()
            val bubbleSizePx = (42 * density).roundToInt()
            val currentDockWidthPx = (14 * density).roundToInt()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    val pt = TouchPointerPoint(0L, event.rawX, event.rawY)
                    LvngRuntimeBus.update {
                        it.copy(
                            activeTouchPointers = listOf(pt),
                            lastTouchPoint = pt,
                            touchTrailPoints = listOf(pt.xPx to pt.yPx)
                        )
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    if (abs(dx) > 8 || abs(dy) > 8) {
                        isDragging = true
                        isDockedToEdge = false
                    }
                    params.x = (initialX + dx).coerceIn(0, (realW - bubbleSizePx).coerceAtLeast(0))
                    params.y = (initialY + dy).coerceIn(0, (realH - bubbleSizePx).coerceAtLeast(0))
                    if (view.isAttachedToWindow) {
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    val prev = LvngRuntimeBus.state.value.lastTouchPoint
                    val pt = TouchPointerPoint(
                        0L,
                        event.rawX,
                        event.rawY,
                        dx = prev?.let { event.rawX - it.xPx } ?: 0f,
                        dy = prev?.let { event.rawY - it.yPx } ?: 0f
                    )
                    LvngRuntimeBus.update {
                        it.copy(
                            activeTouchPointers = listOf(pt),
                            lastTouchPoint = pt,
                            touchTrailPoints = (it.touchTrailPoints + (pt.xPx to pt.yPx)).takeLast(28)
                        )
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    LvngRuntimeBus.update {
                        it.copy(activeTouchPointers = emptyList(), touchTrailPoints = emptyList())
                    }
                    if (!isDragging) {
                        openControlPanel()
                    } else {
                        val edgeThresholdPx = (44 * density).roundToInt()
                        when {
                            params.x <= edgeThresholdPx -> {
                                isDockedToEdge = true
                                isDockedRightEdge = false
                                params.x = 0
                            }
                            params.x >= realW - bubbleSizePx - edgeThresholdPx -> {
                                isDockedToEdge = true
                                isDockedRightEdge = true
                                params.x = (realW - currentDockWidthPx).coerceAtLeast(0)
                            }
                            else -> {
                                isDockedToEdge = false
                            }
                        }
                        if (view.isAttachedToWindow) {
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                    }
                    true
                }

                else -> false
            }
        }

        bubbleView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun attachAuxOverlayWindow() {
        if (auxOverlayView != null) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).applyEdgeToEdgeCutout().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val im = getSystemService(android.hardware.input.InputManager::class.java)
                val maxOpacity = im?.maximumObscuringOpacityForTouch ?: 0.8f
                alpha = minOf(0.65f, maxOpacity * 0.80f)
            }
        }

        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val widthPx = constraints.maxWidth.toFloat()
                val heightPx = constraints.maxHeight.toFloat()

                if (state.crosshairStyle != CrosshairStyle.OFF) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        LvngCrosshairReticle(style = state.crosshairStyle)
                    }
                }

                // Render Macro circles in non-touchable aux overlay so touch-catchers can
                // shrink out of the way while held and taps go straight to the game screen.
                if (state.macroConfig.isMacroActive && !state.isKeymapEditMode) {
                    val composeDensity = androidx.compose.ui.platform.LocalDensity.current
                    val triggerRadiusPx = with(composeDensity) { 43.dp.toPx() }.roundToInt()
                    state.macroConfig.triggers.forEach { trigger ->
                        val tx = (trigger.xFraction * widthPx).roundToInt()
                        val ty = (trigger.yFraction * heightPx).roundToInt()
                        MacroRuntimeTriggerCircle(
                            triggerName = trigger.name,
                            isPressed = state.activeTriggerId == trigger.id || state.pulsingTargetId == trigger.id,
                            modifier = Modifier.offset { IntOffset(tx - triggerRadiusPx, ty - triggerRadiusPx) }
                        )
                    }
                }

                // Sensitivity Camera Areas stay invisible during gameplay; optional diagnostics card shows on toggle.
                if (state.sensitivityConfig.diagnosticsVisible &&
                    !state.isKeymapEditMode &&
                    state.loggedInAccountRole == AccountRole.OWNER
                ) {
                    LvngSensitivityDiagnosticsOverlay(state = state)
                }

                if (!state.isKeymapEditMode && state.keyboardMouseConfig.isActive) {
                    KeyboardMouseRuntimeHintsOverlay(
                        config = state.keyboardMouseConfig,
                        isAimCursorLocked = state.isAimCursorLocked
                    )
                }

                // Live Coordinate HUD + Touch Dots overlay
                LvngTouchTelemetryHudOverlay(state = state)

                // Boost Performance pill banner at bottom center
                LvngBoostPerformanceBanner(
                    triggerNonce = state.boostTriggerNonce,
                    freedMb = state.lastBoostFreedMb,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 24.dp)
                )
            }
        }

        auxOverlayView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun attachMonitoringWindow() {
        if (monitoringView != null) return
        val density = resources.displayMetrics.density
        val (realW, realH) = getRealScreenSize()
        val estWidthPx = (240 * density).roundToInt()
        val estHeightPx = (36 * density).roundToInt()
        val maxX = (realW - estWidthPx).coerceAtLeast(0)
        val maxY = (realH - estHeightPx).coerceAtLeast(0)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (monitoringPosXFraction * realW).roundToInt().coerceIn(0, maxX)
            y = (monitoringPosYFraction * realH).roundToInt().coerceIn(0, maxY)
            applyEdgeToEdgeCutout()
        }
        monitoringParams = params

        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            LvngMonitoringPill(state = state)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { v, event ->
            val (curW, curH) = getRealScreenSize()
            val viewW = v.width.takeIf { it > 0 } ?: estWidthPx
            val viewH = v.height.takeIf { it > 0 } ?: estHeightPx
            val boundMaxX = (curW - viewW).coerceAtLeast(0)
            val boundMaxY = (curH - viewH).coerceAtLeast(0)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    params.x = (initialX + dx).coerceIn(0, boundMaxX)
                    params.y = (initialY + dy).coerceIn(0, boundMaxY)
                    monitoringPosXFraction = if (curW > 0) params.x.toFloat() / curW.toFloat() else 0.04f
                    monitoringPosYFraction = if (curH > 0) params.y.toFloat() / curH.toFloat() else 0.06f
                    if (v.isAttachedToWindow) {
                        runCatching { windowManager.updateViewLayout(v, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }

        monitoringView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun detachMonitoringWindow() {
        safeRemoveView(monitoringView)
        monitoringView = null
        monitoringParams = null
    }

    private fun playPopOutBubbleToLeftEdge() {
        safeRemoveView(popOutView)
        popOutView = null
        bubbleView?.visibility = View.GONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).applyEdgeToEdgeCutout()

        lateinit var animView: ComposeView
        animView = prepareComposeView {
            com.example.ui.components.LvngBubblePopOutOverlay(
                visible = true,
                onAnimationComplete = {
                    val density = resources.displayMetrics.density
                    val (_, realH) = getRealScreenSize()
                    bubbleParams?.let { bp ->
                        bp.x = (4 * density).roundToInt()
                        bp.y = (realH * 0.36f).roundToInt()
                        isDockedToEdge = false
                        isDockedRightEdge = false
                        if (bubbleView?.isAttachedToWindow == true) {
                            runCatching { windowManager.updateViewLayout(bubbleView, bp) }
                        }
                    }
                    val targetBubble = bubbleView
                    targetBubble?.visibility = View.VISIBLE
                    if (targetBubble != null && targetBubble.isAttachedToWindow) {
                        targetBubble.post {
                            safeRemoveView(animView)
                            if (popOutView === animView) popOutView = null
                            syncPointerCaptureWindow()
                        }
                    } else {
                        safeRemoveView(animView)
                        if (popOutView === animView) popOutView = null
                        syncPointerCaptureWindow()
                    }
                }
            )
        }

        popOutView = animView
        runCatching { windowManager.addView(animView, params) }
    }

    private fun openControlPanel() {
        if (panelView != null) return
        isClosingPanel = false
        bubbleView?.visibility = View.GONE
        detachPointerCaptureWindow()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyEdgeToEdgeCutout()
        }

        isPanelVisibleAnimated = false
        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            LaunchedEffect(Unit) {
                isPanelVisibleAnimated = true
            }
            AnimatedVisibility(
                visible = isPanelVisibleAnimated,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(200))
            ) {
                Box(
                    contentAlignment = Alignment.TopCenter,
                    modifier = Modifier
                        .fillMaxSize()
                        .observePassiveTouches(enabled = state.showCoordinates || state.showTouchDots)
                        .background(Color.Black.copy(alpha = 0.25f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { closeControlPanelAnimated() }
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .animateEnterExit(
                                enter = slideInVertically(
                                    initialOffsetY = { -it },
                                    animationSpec = tween(durationMillis = 300)
                                ),
                                exit = slideOutVertically(
                                    targetOffsetY = { -it },
                                    animationSpec = tween(durationMillis = 220)
                                )
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        LvngGameControlPanel(
                            state = state,
                            onMinimize = { closeControlPanelAnimated() },
                            onClose = { closeControlPanelAnimated() },
                            onOpenMacroEditor = {
                                closeControlPanelAnimated {
                                    openMappingModeDialog()
                                }
                            },
                            onToggleMonitoringInfo = {
                                val next = !LvngRuntimeBus.state.value.isMonitoringInfoVisible
                                LvngRuntimeBus.update { it.copy(isMonitoringInfoVisible = next) }
                                serviceScope.launch { prefsRepo.setMonitoringInfoVisible(next) }
                            },
                            onCycleCrosshair = {
                                val entries = CrosshairStyle.entries
                                val current = LvngRuntimeBus.state.value.crosshairStyle
                                val next = entries[(entries.indexOf(current) + 1) % entries.size]
                                val activePkg = LvngRuntimeBus.state.value.activeGamePackage
                                LvngRuntimeBus.update { it.copy(crosshairStyle = next) }
                                serviceScope.launch {
                                    if (!activePkg.isNullOrBlank()) {
                                        prefsRepo.setCrosshairStyleForGame(activePkg, next)
                                    } else {
                                        prefsRepo.setCrosshairStyle(next)
                                    }
                                }
                            },
                            onSelectPerformanceMode = { mode ->
                                val activePkg = LvngRuntimeBus.state.value.activeGamePackage
                                LvngRuntimeBus.update { it.copy(activeMode = mode) }
                                serviceScope.launch {
                                    if (!activePkg.isNullOrBlank()) {
                                        prefsRepo.setPerformanceModeForGame(activePkg, mode)
                                    } else {
                                        prefsRepo.setActiveMode(mode)
                                    }
                                }
                            },
                            onBoostRam = {
                                serviceScope.launch {
                                    val freed = telemetryMonitor.boostMemoryAndTrim(LvngRuntimeBus.state.value.activeGamePackage)
                                    val msg = if (freed > 0L) "RAM dibersihin (+${freed} MB)" else "Device udah dioptimalin"
                                    Toast.makeText(this@LvngOverlayService, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onBoostPerformance = {
                                LvngRuntimeBus.update { it.copy(boostTriggerNonce = it.boostTriggerNonce + 1L) }
                                serviceScope.launch {
                                    telemetryMonitor.boostMemoryAndTrim(LvngRuntimeBus.state.value.activeGamePackage)
                                }
                            },
                            onSelectResolutionScale = { scale ->
                                val activePkg = LvngRuntimeBus.state.value.activeGamePackage
                                LvngRuntimeBus.update { it.copy(resolutionScale = scale) }
                                serviceScope.launch {
                                    if (!activePkg.isNullOrBlank()) {
                                        prefsRepo.setResolutionScaleForGame(activePkg, scale)
                                    } else {
                                        prefsRepo.setResolutionScale(scale)
                                    }
                                }
                            },
                            onToggleOrientationLock = {
                                val next = !LvngRuntimeBus.state.value.isOrientationLocked
                                if (telemetryMonitor.setOrientationLocked(next)) {
                                    LvngRuntimeBus.update { it.copy(isOrientationLocked = next) }
                                } else {
                                    LvngRuntimeBus.update { it.copy(isOrientationLocked = next) }
                                }
                            },
                            onToggleCoordinates = {
                                val next = !LvngRuntimeBus.state.value.showCoordinates
                                LvngRuntimeBus.update { it.copy(showCoordinates = next) }
                                serviceScope.launch {
                                    prefsRepo.setShowTouchCoordinates(next)
                                    com.example.shizuku.LvngShizukuManager.setSystemSetting(
                                        "system",
                                        "pointer_location",
                                        if (next) 1 else 0
                                    )
                                }
                            },
                            onToggleTouchDots = {
                                val next = !LvngRuntimeBus.state.value.showTouchDots
                                LvngRuntimeBus.update { it.copy(showTouchDots = next) }
                                serviceScope.launch {
                                    prefsRepo.setShowTouchDots(next)
                                    com.example.shizuku.LvngShizukuManager.setSystemSetting(
                                        "system",
                                        "show_touches",
                                        if (next) 1 else 0
                                    )
                                }
                            },
                            onReturnToApp = {
                                closeControlPanelAnimated {
                                    val intent = Intent(this@LvngOverlayService, MainActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    }
                                    startActivity(intent)
                                }
                            },
                            onShutdownOverlay = {
                                stopSelf()
                            }
                        )
                    }
                }
            }
        }

        panelView = view
        LvngRuntimeBus.update { it.copy(isControlPanelExpanded = true) }
        runCatching { windowManager.addView(view, params) }
    }

    private fun closeControlPanelAnimated(afterClose: (() -> Unit)? = null) {
        if (isClosingPanel) return
        isClosingPanel = true
        serviceScope.launch {
            isPanelVisibleAnimated = false
            delay(230L)
            safeRemoveView(panelView)
            panelView = null
            isClosingPanel = false
            bubbleView?.visibility = if (LvngRuntimeBus.state.value.isTargetGameInForeground) View.VISIBLE else View.GONE
            LvngRuntimeBus.update { it.copy(isControlPanelExpanded = false) }
            afterClose?.invoke()
            syncPointerCaptureWindow()
        }
    }

    private fun openMappingModeDialog() {
        if (mappingDialogView != null) return
        bubbleView?.visibility = View.GONE
        detachPointerCaptureWindow()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).applyEdgeToEdgeCutout()

        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            val isOwner = state.loggedInAccountRole == AccountRole.OWNER
            MappingModeDialog(
                isKeymapActive = state.keyboardMouseConfig.isActive,
                isMacroActive = state.macroConfig.isMacroActive,
                isOwnerRole = isOwner,
                isSensitivityActive = state.sensitivityConfig.effectiveActive(state.loggedInAccountRole),
                onSelectKeymap = {
                    closeMappingModeDialog(restoreBubble = false)
                    openKeyboardMouseEditor()
                },
                onSelectMacro = {
                    closeMappingModeDialog(restoreBubble = false)
                    openMacroEditor()
                },
                onSelectSensitivity = {
                    if (isOwner) {
                        closeMappingModeDialog(restoreBubble = false)
                        openSensitivityEditor()
                    }
                },
                onDismiss = {
                    closeMappingModeDialog(restoreBubble = true)
                }
            )
        }

        mappingDialogView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun closeMappingModeDialog(restoreBubble: Boolean) {
        safeRemoveView(mappingDialogView)
        mappingDialogView = null
        if (restoreBubble && LvngRuntimeBus.state.value.isTargetGameInForeground) {
            bubbleView?.visibility = View.VISIBLE
        }
        syncPointerCaptureWindow()
    }

    private fun syncKeymapEngine(config: KeyboardMouseConfig, captureOnly: Boolean = false) {
        if (!LvngRuntimeBus.state.value.isTargetGameInForeground) {
            com.example.shizuku.LvngShizukuManager.setKeymapConfigAsync(
                config = KeyboardMouseConfig(isActive = false),
                screenWidth = 0,
                screenHeight = 0,
                rotation = 0,
                captureOnly = false
            )
            detachPointerCaptureWindow()
            return
        }
        val (realW, realH) = getRealScreenSize()
        com.example.shizuku.LvngShizukuManager.setKeymapConfigAsync(
            config = config,
            screenWidth = realW,
            screenHeight = realH,
            rotation = getDisplayRotation(),
            captureOnly = captureOnly
        )
        syncPointerCaptureWindow()
    }

    private fun openKeyboardMouseEditor() {
        if (keymapEditorView != null) return
        bubbleView?.visibility = View.GONE
        detachPointerCaptureWindow()
        val currentKm = LvngRuntimeBus.state.value.keyboardMouseConfig
        preEditKeyboardMouseConfig = currentKm
        LvngRuntimeBus.update { it.copy(isKeymapEditMode = true) }
        syncKeymapEngine(currentKm, captureOnly = true)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).applyEdgeToEdgeCutout()

        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            KeyboardMouseKeymapEditor(
                config = state.keyboardMouseConfig,
                profiles = state.keymapProfiles,
                activeProfileId = state.activeKeymapProfileId,
                onUpdateConfig = { updated ->
                    LvngRuntimeBus.update { it.copy(keyboardMouseConfig = updated) }
                },
                onSwitchProfile = { chosen ->
                    preEditKeyboardMouseConfig = chosen.config
                    val busNow = LvngRuntimeBus.state.value
                    val profilesNow = busNow.keymapProfiles
                    LvngRuntimeBus.update {
                        it.copy(
                            keyboardMouseConfig = chosen.config,
                            activeKeymapProfileId = chosen.id
                        )
                    }
                    syncKeymapEngine(chosen.config, captureOnly = true)
                    val activePkg = busNow.activeGamePackage
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveKeymapProfilesStateForGame(activePkg, profilesNow, chosen.id, chosen.config)
                        } else {
                            prefsRepo.saveKeymapProfilesState(profilesNow, chosen.id, chosen.config)
                        }
                    }
                },
                onCreateProfile = { name, copyCurrent ->
                    val bus = LvngRuntimeBus.state.value
                    val seed = if (copyCurrent) bus.keyboardMouseConfig else KeyboardMouseConfig(
                        nodes = emptyList(),
                        tweaks = bus.keyboardMouseConfig.tweaks,
                        isActive = false
                    )
                    val (updatedProfiles, created) = KeymapProfileHelper.createProfile(
                        profiles = bus.keymapProfiles,
                        name = name,
                        seedConfig = seed
                    )
                    preEditKeyboardMouseConfig = created.config
                    LvngRuntimeBus.update {
                        it.copy(
                            keymapProfiles = updatedProfiles,
                            activeKeymapProfileId = created.id,
                            keyboardMouseConfig = created.config
                        )
                    }
                    syncKeymapEngine(created.config, captureOnly = true)
                    val activePkg = bus.activeGamePackage
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveKeymapProfilesStateForGame(activePkg, updatedProfiles, created.id, created.config)
                        } else {
                            prefsRepo.saveKeymapProfilesState(updatedProfiles, created.id, created.config)
                        }
                    }
                },
                onRenameProfile = { profileId, newName ->
                    val bus = LvngRuntimeBus.state.value
                    val updated = KeymapProfileHelper.renameProfile(bus.keymapProfiles, profileId, newName)
                    LvngRuntimeBus.update { it.copy(keymapProfiles = updated) }
                    val activePkg = bus.activeGamePackage
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveKeymapProfilesStateForGame(activePkg, updated, bus.activeKeymapProfileId, bus.keyboardMouseConfig)
                        } else {
                            prefsRepo.saveKeymapProfilesState(updated, bus.activeKeymapProfileId, bus.keyboardMouseConfig)
                        }
                    }
                },
                onDeleteProfile = { profileId ->
                    val bus = LvngRuntimeBus.state.value
                    val (updatedProfiles, nextId, nextConfig) = KeymapProfileHelper.deleteProfile(
                        profiles = bus.keymapProfiles,
                        profileId = profileId,
                        currentActiveId = bus.activeKeymapProfileId
                    )
                    preEditKeyboardMouseConfig = nextConfig
                    LvngRuntimeBus.update {
                        it.copy(
                            keymapProfiles = updatedProfiles,
                            activeKeymapProfileId = nextId,
                            keyboardMouseConfig = nextConfig
                        )
                    }
                    syncKeymapEngine(nextConfig, captureOnly = true)
                    val activePkg = bus.activeGamePackage
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveKeymapProfilesStateForGame(activePkg, updatedProfiles, nextId, nextConfig)
                        } else {
                            prefsRepo.saveKeymapProfilesState(updatedProfiles, nextId, nextConfig)
                        }
                    }
                },
                onSave = { saved ->
                    val finalConfig = saved.copy(
                        isActive = saved.isActive && saved.nodes.isNotEmpty()
                    )
                    val bus = LvngRuntimeBus.state.value
                    val (updatedProfiles, activeId) = KeymapProfileHelper.upsertConfig(
                        profiles = bus.keymapProfiles,
                        activeProfileId = bus.activeKeymapProfileId,
                        config = finalConfig
                    )
                    LvngRuntimeBus.update {
                        it.copy(
                            keyboardMouseConfig = finalConfig,
                            keymapProfiles = updatedProfiles,
                            activeKeymapProfileId = activeId,
                            isKeymapEditMode = false
                        )
                    }
                    val activePkg = bus.activeGamePackage
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveKeymapProfilesStateForGame(activePkg, updatedProfiles, activeId, finalConfig)
                        } else {
                            prefsRepo.saveKeymapProfilesState(updatedProfiles, activeId, finalConfig)
                        }
                    }
                    closeKeyboardMouseEditor()
                    syncKeymapEngine(finalConfig, captureOnly = false)
                    if (finalConfig.isActive && !com.example.shizuku.LvngShizukuManager.isReady(this@LvngOverlayService)) {
                        Toast.makeText(
                            this@LvngOverlayService,
                            "Keymap kesimpen! Aktifin Shizuku dulu biar jalan",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onCancel = {
                    val rollback = preEditKeyboardMouseConfig ?: LvngRuntimeBus.state.value.keyboardMouseConfig
                    LvngRuntimeBus.update {
                        it.copy(
                            keyboardMouseConfig = rollback,
                            isKeymapEditMode = false
                        )
                    }
                    closeKeyboardMouseEditor()
                    syncKeymapEngine(rollback, captureOnly = false)
                }
            )
        }

        view.isFocusable = true
        view.isFocusableInTouchMode = true
        keymapEditorView = view
        runCatching {
            windowManager.addView(view, params)
            view.requestFocus()
        }
    }

    private fun itShouldHideCursor(): Boolean {
        val cfg = LvngRuntimeBus.state.value.keyboardMouseConfig
        return cfg.isActive && cfg.nodes.any {
            it.type == com.example.model.KeymapActionType.MOUSE_AIM ||
                it.type == com.example.model.KeymapActionType.AIM_PAN
        }
    }

    private fun shouldEnablePointerCapture(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!Settings.canDrawOverlays(this)) return false
        if (panelView != null || mappingDialogView != null || keymapEditorView != null || macroEditorView != null || sensitivityEditorView != null) {
            return false
        }
        val state = LvngRuntimeBus.state.value
        if (!state.isTargetGameInForeground) return false
        if (state.isKeymapEditMode || state.isControlPanelExpanded) return false
        val km = state.keyboardMouseConfig
        if (!km.isActive || !state.isAimCursorLocked) return false
        return km.nodes.any {
            it.type == com.example.model.KeymapActionType.MOUSE_AIM ||
                it.type == com.example.model.KeymapActionType.AIM_PAN
        }
    }

    private fun syncPointerCaptureWindow() {
        if (shouldEnablePointerCapture()) {
            attachPointerCaptureWindow()
        } else {
            detachPointerCaptureWindow()
        }
    }

    private fun schedulePointerCaptureRearm(delayMs: Long = 220L) {
        rearmPointerCaptureJob?.cancel()
        if (!shouldEnablePointerCapture()) return
        rearmPointerCaptureJob = serviceScope.launch {
            delay(delayMs)
            val view = pointerCaptureView
            if (!shouldEnablePointerCapture()) return@launch
            if (view == null || !view.isAttachedToWindow) {
                attachPointerCaptureWindow()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && (!view.hasWindowFocus() || !view.hasPointerCapture())) {
                if (view.hasWindowFocus()) {
                    runCatching { view.requestPointerCapture() }
                } else {
                    // Re-attach overlay host cleanly so WindowManager grants top window focus for PointerCapture
                    detachPointerCaptureWindow()
                    delay(30L)
                    if (shouldEnablePointerCapture()) {
                        attachPointerCaptureWindow()
                    }
                }
            }
        }
    }

    private fun attachPointerCaptureWindow() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val existing = pointerCaptureView
        if (existing != null) {
            if (existing.isAttachedToWindow && existing.hasWindowFocus()) {
                if (!existing.hasPointerCapture()) {
                    runCatching { existing.requestPointerCapture() }
                }
                return
            }
            detachPointerCaptureWindow()
        }

        val params = WindowManager.LayoutParams(
            1,
            1,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            applyEdgeToEdgeCutout()
        }

        val captureHost = object : View(this) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (hasWindowFocus && shouldEnablePointerCapture()) {
                    rearmPointerCaptureJob?.cancel()
                    post {
                        if (isAttachedToWindow && hasWindowFocus() && shouldEnablePointerCapture()) {
                            runCatching { requestPointerCapture() }
                        }
                    }
                } else if (!hasWindowFocus && shouldEnablePointerCapture()) {
                    schedulePointerCaptureRearm(240L)
                }
            }

            override fun onPointerCaptureChange(hasCapture: Boolean) {
                super.onPointerCaptureChange(hasCapture)
                com.example.shizuku.LvngShizukuManager.dispatchKeymapMouseEventAsync(
                    dx = 0f,
                    dy = 0f,
                    vScroll = 0f,
                    actionMasked = MotionEvent.ACTION_MOVE,
                    actionButton = 0,
                    buttonState = 0,
                    isPointerCaptureActive = hasCapture
                )
                if (!hasCapture && shouldEnablePointerCapture()) {
                    schedulePointerCaptureRearm(240L)
                }
            }

            override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                val code = event.keyCode
                if (code == android.view.KeyEvent.KEYCODE_BACK ||
                    code == android.view.KeyEvent.KEYCODE_HOME ||
                    code == android.view.KeyEvent.KEYCODE_APP_SWITCH ||
                    code == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
                    code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
                    code == android.view.KeyEvent.KEYCODE_VOLUME_MUTE ||
                    code == android.view.KeyEvent.KEYCODE_POWER
                ) {
                    return super.dispatchKeyEvent(event)
                }
                if (event.action == android.view.KeyEvent.ACTION_DOWN || event.action == android.view.KeyEvent.ACTION_UP) {
                    val isDown = event.action == android.view.KeyEvent.ACTION_DOWN
                    if (!isDown || event.repeatCount == 0) {
                        val cfg = LvngRuntimeBus.state.value.keyboardMouseConfig
                        val toggleCode = cfg.tweaks.cursorToggleKeyCode
                        val isToggle = code == toggleCode ||
                            (toggleCode == android.view.KeyEvent.KEYCODE_F1 && code == android.view.KeyEvent.KEYCODE_HELP)
                        if (!com.example.input.LvngKeyboardBridgeService.isServiceConnected || isToggle) {
                            com.example.shizuku.LvngShizukuManager.dispatchKeymapKeyEventAsync(code, isDown)
                            if (isToggle && isDown) {
                                serviceScope.launch {
                                    delay(30L)
                                    com.example.shizuku.LvngShizukuManager.pollKeymapStatus()
                                }
                            }
                        }
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                pointerIcon = android.view.PointerIcon.getSystemIcon(
                    this@LvngOverlayService,
                    android.view.PointerIcon.TYPE_NULL
                )
            }
            setOnCapturedPointerListener { _, event ->
                val isMove = event.actionMasked == MotionEvent.ACTION_MOVE ||
                    event.actionMasked == MotionEvent.ACTION_HOVER_MOVE ||
                    event.actionMasked == MotionEvent.ACTION_DOWN ||
                    event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS
                var dx = 0f
                var dy = 0f
                if (isMove) {
                    val isRelativeSource =
                        (event.source and android.view.InputDevice.SOURCE_MOUSE_RELATIVE) ==
                            android.view.InputDevice.SOURCE_MOUSE_RELATIVE
                    val histSize = event.historySize
                    for (h in 0 until histSize) {
                        val hRelX = event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X, h)
                        val hRelY = event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y, h)
                        if (hRelX != 0f || hRelY != 0f) {
                            dx += hRelX
                            dy += hRelY
                        } else if (isRelativeSource) {
                            dx += event.getHistoricalX(h)
                            dy += event.getHistoricalY(h)
                        }
                    }
                    val relX = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                    val relY = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
                    if (relX != 0f || relY != 0f) {
                        dx += relX
                        dy += relY
                    } else if (isRelativeSource) {
                        dx += event.x
                        dy += event.y
                    }
                }
                val vScroll = if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
                    event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                } else {
                    0f
                }
                com.example.shizuku.LvngShizukuManager.dispatchKeymapMouseEventAsync(
                    dx = dx,
                    dy = dy,
                    vScroll = vScroll,
                    actionMasked = event.actionMasked,
                    actionButton = event.actionButton,
                    buttonState = event.buttonState,
                    isPointerCaptureActive = true
                )
                true
            }
        }

        pointerCaptureView = captureHost
        runCatching {
            windowManager.addView(captureHost, params)
            captureHost.requestFocus()
            captureHost.post {
                if (captureHost.isAttachedToWindow && captureHost.hasWindowFocus() && shouldEnablePointerCapture()) {
                    runCatching { captureHost.requestPointerCapture() }
                }
            }
        }
    }

    private fun detachPointerCaptureWindow() {
        rearmPointerCaptureJob?.cancel()
        rearmPointerCaptureJob = null
        val view = pointerCaptureView ?: return
        pointerCaptureView = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && view.hasPointerCapture()) {
            runCatching { view.releasePointerCapture() }
        }
        safeRemoveView(view)
        com.example.shizuku.LvngShizukuManager.dispatchKeymapMouseEventAsync(
            dx = 0f,
            dy = 0f,
            vScroll = 0f,
            actionMasked = MotionEvent.ACTION_MOVE,
            actionButton = 0,
            buttonState = 0,
            isPointerCaptureActive = false
        )
    }

    private fun closeKeyboardMouseEditor() {
        preEditKeyboardMouseConfig = null
        safeRemoveView(keymapEditorView)
        keymapEditorView = null
        bubbleView?.visibility = if (LvngRuntimeBus.state.value.isTargetGameInForeground) View.VISIBLE else View.GONE
        syncPointerCaptureWindow()
    }

    private fun openMacroEditor() {
        if (macroEditorView != null) return
        clearRuntimeMacroTriggers()
        clearRuntimeSensitivityCatchers()
        detachPointerCaptureWindow()
        bubbleView?.visibility = View.GONE
        LvngRuntimeBus.update { it.copy(isKeymapEditMode = true) }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).applyEdgeToEdgeCutout()

        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            MacroKeymapEditorOverlay(
                macroConfig = state.macroConfig,
                onUpdateConfig = { updated ->
                    LvngRuntimeBus.update { it.copy(macroConfig = updated) }
                },
                onSave = { saved ->
                    val finalConfig = saved.copy(
                        isMacroActive = saved.triggers.isNotEmpty()
                    )
                    val activePkg = LvngRuntimeBus.state.value.activeGamePackage
                    LvngRuntimeBus.update {
                        it.copy(
                            macroConfig = finalConfig,
                            isKeymapEditMode = false
                        )
                    }
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveMacroConfigForGame(activePkg, finalConfig)
                        } else {
                            prefsRepo.saveMacroConfig(finalConfig)
                        }
                    }
                    closeMacroEditor()
                    syncRuntimeTouchCatchers()
                    if (finalConfig.isMacroActive && !com.example.shizuku.LvngShizukuManager.isReady(this@LvngOverlayService)) {
                        Toast.makeText(
                            this@LvngOverlayService,
                            "Macro kesimpen! Aktifin Shizuku dulu biar jalan",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onCancel = {
                    LvngRuntimeBus.update { it.copy(isKeymapEditMode = false) }
                    closeMacroEditor()
                    syncRuntimeTouchCatchers()
                }
            )
        }

        macroEditorView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun closeMacroEditor() {
        safeRemoveView(macroEditorView)
        macroEditorView = null
        bubbleView?.visibility = if (LvngRuntimeBus.state.value.isTargetGameInForeground) View.VISIBLE else View.GONE
        syncPointerCaptureWindow()
    }

    private fun openSensitivityEditor() {
        if (sensitivityEditorView != null) return
        if (LvngRuntimeBus.state.value.loggedInAccountRole != AccountRole.OWNER) return
        clearRuntimeMacroTriggers()
        clearRuntimeSensitivityCatchers()
        detachPointerCaptureWindow()
        bubbleView?.visibility = View.GONE
        preEditSensitivityConfig = LvngRuntimeBus.state.value.sensitivityConfig
        LvngRuntimeBus.update { it.copy(isKeymapEditMode = true) }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).applyEdgeToEdgeCutout()

        val view = prepareComposeView {
            val state by LvngRuntimeBus.state.collectAsState()
            SensitivityEditorOverlay(
                sensitivityConfig = state.sensitivityConfig,
                onUpdateConfig = { updated ->
                    LvngRuntimeBus.update { it.copy(sensitivityConfig = updated) }
                },
                onSave = { saved ->
                    val finalConfig = saved.copy(
                        globalEnabled = false,
                        isActive = saved.hasAnyRule()
                    )
                    val activePkg = LvngRuntimeBus.state.value.activeGamePackage
                    preEditSensitivityConfig = null
                    LvngRuntimeBus.update {
                        it.copy(
                            sensitivityConfig = finalConfig,
                            isKeymapEditMode = false
                        )
                    }
                    serviceScope.launch {
                        if (!activePkg.isNullOrBlank()) {
                            prefsRepo.saveSensitivityConfigForGame(activePkg, finalConfig)
                        } else {
                            prefsRepo.saveSensitivityConfig(finalConfig)
                        }
                    }
                    closeSensitivityEditor()
                    syncRuntimeTouchCatchers()
                    if (finalConfig.isActive && !com.example.shizuku.LvngShizukuManager.isReady(this@LvngOverlayService)) {
                        Toast.makeText(
                            this@LvngOverlayService,
                            "Sensitivity Booster kesimpen! Aktifin Shizuku dulu biar jalan",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onCancel = {
                    val rollback = preEditSensitivityConfig ?: LvngRuntimeBus.state.value.sensitivityConfig
                    preEditSensitivityConfig = null
                    LvngRuntimeBus.update {
                        it.copy(
                            sensitivityConfig = rollback,
                            isKeymapEditMode = false
                        )
                    }
                    closeSensitivityEditor()
                    syncRuntimeTouchCatchers()
                }
            )
        }

        sensitivityEditorView = view
        runCatching { windowManager.addView(view, params) }
    }

    private fun closeSensitivityEditor() {
        safeRemoveView(sensitivityEditorView)
        sensitivityEditorView = null
        bubbleView?.visibility = if (LvngRuntimeBus.state.value.isTargetGameInForeground) View.VISIBLE else View.GONE
        syncPointerCaptureWindow()
    }

    private fun isAnyTouchInjectionFeatureActive(): Boolean {
        val state = LvngRuntimeBus.state.value
        if (!state.isTargetGameInForeground) return false
        val macroOn = state.macroConfig.isMacroActive && state.macroConfig.triggers.isNotEmpty()
        val sensiOn = state.sensitivityConfig.effectiveActive(state.loggedInAccountRole)
        return macroOn || sensiOn
    }

    private fun syncRuntimeTouchCatchers() {
        val state = LvngRuntimeBus.state.value
        clearRuntimeMacroTriggers(releaseCompositor = false)
        clearRuntimeSensitivityCatchers(releaseCompositor = false)

        if (!Settings.canDrawOverlays(this) || !state.isTargetGameInForeground) {
            com.example.shizuku.LvngShizukuManager.setCompositorActiveAsync(false, 0)
            return
        }

        val macroActive = state.macroConfig.isMacroActive && state.macroConfig.triggers.isNotEmpty()
        val sensiActive = state.sensitivityConfig.effectiveActive(state.loggedInAccountRole)

        com.example.shizuku.LvngShizukuManager.setCompositorActiveAsync(
            macroActive || sensiActive,
            getDisplayRotation()
        )

        // Attach Global Sensi catcher FIRST (lowest), then Sensi circle nodes, then Macro triggers ON TOP,
        // and finally keep Bubble & Monitoring pill above all catchers so nothing blocks UI controls.
        if (sensiActive && !state.isKeymapEditMode) {
            attachRuntimeSensitivityCatchers(state.sensitivityConfig)
        }
        if (macroActive && !state.isKeymapEditMode) {
            attachRuntimeMacroCatchers(state.macroConfig)
        }
        if (runtimeSensitivityViews.isNotEmpty() || runtimeTriggerViews.isNotEmpty()) {
            bringTopChromeAboveCatchers()
        }
    }

    private fun bringTopChromeAboveCatchers() {
        val mView = monitoringView
        val mParams = monitoringParams
        if (mView != null && mParams != null && mView.isAttachedToWindow) {
            safeRemoveView(mView)
            runCatching { windowManager.addView(mView, mParams) }
        }
        val bView = bubbleView
        val bParams = bubbleParams
        if (bView != null && bParams != null && bView.isAttachedToWindow) {
            safeRemoveView(bView)
            runCatching { windowManager.addView(bView, bParams) }
        }
    }

    private fun clearRuntimeSensitivityCatchers(releaseCompositor: Boolean = true) {
        sensiSessionJob?.cancel()
        sensiSessionJob = null
        com.example.shizuku.LvngShizukuManager.updateSensitivityConfigAsync(
            config = SensitivityConfig(),
            screenW = 0,
            screenH = 0,
            nodeHitRadiusPx = 0f
        )
        com.example.shizuku.LvngShizukuManager.dispatchSensiUpAsync()
        LvngRuntimeBus.update { it.copy(activeSensiNodeId = null) }
        runtimeSensitivityViews.forEach { safeRemoveView(it) }
        runtimeSensitivityViews.clear()
        if (releaseCompositor && !isAnyTouchInjectionFeatureActive()) {
            com.example.shizuku.LvngShizukuManager.setCompositorActiveAsync(false, 0)
        }
    }

    private fun clearRuntimeMacroTriggers(releaseCompositor: Boolean = true) {
        macroLoopToken++
        macroLoopJob?.cancel()
        macroLoopJob = null
        com.example.shizuku.LvngShizukuManager.stopRepeatTap()
        com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(-1, false)
        LvngRuntimeBus.update {
            if (it.activeTriggerId != null || it.pulsingTargetId != null || it.activeTouchPointers.isNotEmpty()) {
                it.copy(activeTriggerId = null, pulsingTargetId = null, activeTouchPointers = emptyList())
            } else it
        }
        if (releaseCompositor && !isAnyTouchInjectionFeatureActive()) {
            com.example.shizuku.LvngShizukuManager.setCompositorActiveAsync(false, 0)
        }
        runtimeTriggerViews.forEach { safeRemoveView(it) }
        runtimeTriggerViews.clear()
    }

    private fun tripSensitivityFailSafe(
        reason: String,
        nodeName: String,
        sensX: Float,
        sensY: Float,
        accelEnabled: Boolean
    ) {
        sensiSessionJob?.cancel()
        sensiSessionJob = null
        com.example.shizuku.LvngShizukuManager.dispatchSensiUpAsync()
        // Fail-safe Circuit Breaker: immediately make all Sensitivity catchers non-touchable
        // so NO area of the game screen can ever remain blocked if injection fails.
        runtimeSensitivityViews.forEach { v ->
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lp.alpha = 0.0f
            }
            if (v.isAttachedToWindow) {
                runCatching { windowManager.updateViewLayout(v, lp) }
            }
        }
        LvngRuntimeBus.update {
            it.copy(
                activeSensiNodeId = null,
                sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                    activeNodeName = nodeName,
                    activeSensX = sensX,
                    activeSensY = sensY,
                    accelEnabled = accelEnabled,
                    injectOk = false,
                    injectStatus = "Fail-safe nonaktif",
                    sessionState = SensiSessionPhase.ERROR,
                    errorDetail = reason,
                    updatedAtMs = android.os.SystemClock.uptimeMillis()
                )
            )
        }
        Toast.makeText(
            this,
            "Sensitivity Booster error/tidak kompatibel: $reason",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun attachRuntimeSensitivityCatchers(config: SensitivityConfig) {
        if (LvngRuntimeBus.state.value.loggedInAccountRole != AccountRole.OWNER) return
        if (!config.isActive || config.nodes.isEmpty()) {
            LvngRuntimeBus.update {
                it.copy(
                    sensitivityDiagnostics = SensitivityDiagnostics(
                        sessionState = SensiSessionPhase.IDLE,
                        injectStatus = "Nonaktif"
                    )
                )
            }
            return
        }

        if (!com.example.shizuku.LvngShizukuManager.isReady(this)) {
            val firstNode = config.nodes.first()
            LvngRuntimeBus.update {
                it.copy(
                    sensitivityDiagnostics = SensitivityDiagnostics(
                        activeNodeName = firstNode.name,
                        activeSensX = SensitivityMath.clampSensitivity(firstNode.sensitivityX),
                        activeSensY = SensitivityMath.clampSensitivity(firstNode.sensitivityY),
                        accelEnabled = firstNode.accelerationEnabled,
                        injectOk = false,
                        injectStatus = "Shizuku belum aktif",
                        sessionState = SensiSessionPhase.ERROR,
                        errorDetail = "Aktifkan Shizuku dan izinkan akses di Nova Touch",
                        updatedAtMs = android.os.SystemClock.uptimeMillis()
                    )
                )
            }
            return
        }

        // Nodes set to 1.0x without acceleration require ZERO interception (100% native pass-through).
        val boostNodes = config.nodes.filter { it.hasPositiveBoost() }
        if (boostNodes.isEmpty()) {
            val firstNode = config.nodes.first()
            LvngRuntimeBus.update {
                it.copy(
                    sensitivityDiagnostics = SensitivityDiagnostics(
                        activeNodeName = firstNode.name,
                        activeSensX = 1.0f,
                        activeSensY = 1.0f,
                        accelEnabled = false,
                        injectOk = null,
                        injectStatus = "1.0x Asli (Pass-through)",
                        sessionState = SensiSessionPhase.PASSTHROUGH_1X,
                        errorDetail = null,
                        updatedAtMs = android.os.SystemClock.uptimeMillis()
                    )
                )
            }
            return
        }

        val (realW, realH) = getRealScreenSize()
        val density = resources.displayMetrics.density
        com.example.shizuku.LvngShizukuManager.updateSensitivityConfigAsync(
            config = config.copy(globalEnabled = false),
            screenW = realW,
            screenH = realH,
            nodeHitRadiusPx = (SensitivityMath.DEFAULT_NODE_RADIUS_DP * density)
        )

        val defaultAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val im = getSystemService(android.hardware.input.InputManager::class.java)
            val maxOpacity = im?.maximumObscuringOpacityForTouch ?: 0.8f
            minOf(0.78f, maxOpacity)
        } else {
            1.0f
        }

        val previewNode = boostNodes.first()
        LvngRuntimeBus.update {
            it.copy(
                sensitivityDiagnostics = SensitivityDiagnostics(
                    activeNodeName = previewNode.name,
                    activeSensX = SensitivityMath.clampSensitivity(previewNode.sensitivityX),
                    activeSensY = SensitivityMath.clampSensitivity(previewNode.sensitivityY),
                    accelEnabled = previewNode.accelerationEnabled,
                    injectOk = null,
                    injectStatus = "Siap (${boostNodes.size} area kamera)",
                    sessionState = SensiSessionPhase.IDLE,
                    errorDetail = null,
                    updatedAtMs = android.os.SystemClock.uptimeMillis()
                )
            )
        }

        val failSafeTripped = java.util.concurrent.atomic.AtomicBoolean(false)

        boostNodes.forEach { node ->
            val radiusDp = SensitivityMath.clampRadiusDp(node.radiusDp)
            val sizePx = (radiusDp * 2 * density).roundToInt().coerceAtLeast(24)
            val centerX = (node.xFraction * realW).roundToInt()
            val centerY = (node.yFraction * realH).roundToInt()

            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = centerX - (sizePx / 2)
                y = centerY - (sizePx / 2)
                applyEdgeToEdgeCutout()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    alpha = defaultAlpha
                }
            }

            val catcherView = View(this).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }

            val isShrinkCommitted = java.util.concurrent.atomic.AtomicBoolean(false)
            catcherView.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                if ((right - left) <= 2 && (bottom - top) <= 2) {
                    isShrinkCommitted.set(true)
                }
            }

            fun shrinkCatcherOutOfWay() {
                val (curW, curH) = getRealScreenSize()
                val cx = (node.xFraction * curW).roundToInt()
                val cy = (node.yFraction * curH).roundToInt()
                val (cornerX, cornerY) = computeOppositeCornerShrinkBounds(cx, cy, curW, curH)
                isShrinkCommitted.set(false)
                params.width = 1
                params.height = 1
                params.x = cornerX
                params.y = cornerY
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.alpha = 0.0f
                }
                if (catcherView.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(catcherView, params) }
                    catcherView.postOnAnimation {
                        if (params.width <= 2 && params.height <= 2) {
                            isShrinkCommitted.set(true)
                        }
                    }
                }
            }

            fun restoreCatcherBounds() {
                if (failSafeTripped.get()) return
                val (curW, curH) = getRealScreenSize()
                isShrinkCommitted.set(false)
                params.width = sizePx
                params.height = sizePx
                params.x = (node.xFraction * curW).roundToInt() - (sizePx / 2)
                params.y = (node.yFraction * curH).roundToInt() - (sizePx / 2)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.alpha = defaultAlpha
                }
                if (catcherView.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(catcherView, params) }
                }
            }

            var activePointerId = MotionEvent.INVALID_POINTER_ID
            var gestureScreenW = realW
            var gestureScreenH = realH
            var startX = 0f
            var startY = 0f
            var anchorX = 0f
            var anchorY = 0f
            var lastRawX = 0f
            var lastRawY = 0f
            var lastEventTimeMs = 0L
            var virtX = 0f
            var virtY = 0f
            var remX = 0f
            var remY = 0f
            var pendingDx = 0f
            var pendingDy = 0f
            var pendingDtMs = 0L
            var totalPhysDx = 0f
            var totalPhysDy = 0f
            var totalBoostDx = 0f
            var totalBoostDy = 0f
            var maxPhysDist = 0f
            var moveCount = 0
            var recenterCount = 0
            var sessionActive = false
            var lastDiagUiUpdateMs = 0L

            fun readRawX(ev: MotionEvent, pIdx: Int): Float =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ev.getRawX(pIdx) else ev.rawX

            fun readRawY(ev: MotionEvent, pIdx: Int): Float =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ev.getRawY(pIdx) else ev.rawY

            catcherView.setOnTouchListener { _, event ->
                if (failSafeTripped.get()) return@setOnTouchListener false

                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val pid = event.getPointerId(0)
                    if (com.example.shizuku.PointerStreamCoordinator.isVirtualPointerId(pid)) {
                        return@setOnTouchListener false
                    }
                }
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    val pid = event.getPointerId(event.actionIndex)
                    if (com.example.shizuku.PointerStreamCoordinator.isVirtualPointerId(pid)) {
                        return@setOnTouchListener false
                    }
                }

                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            return@setOnTouchListener true
                        }
                        val (curW, curH) = getRealScreenSize()
                        gestureScreenW = curW
                        gestureScreenH = curH
                        activePointerId = event.getPointerId(0)
                        startX = SensitivityMath.clampScreenCoord(readRawX(event, 0), curW)
                        startY = SensitivityMath.clampScreenCoord(readRawY(event, 0), curH)
                        val edgeSafeX = curW.coerceAtLeast(80).toFloat()
                        val edgeSafeY = curH.coerceAtLeast(80).toFloat()
                        anchorX = startX.coerceIn(36f, edgeSafeX - 36f)
                        anchorY = startY.coerceIn(36f, edgeSafeY - 36f)
                        lastRawX = startX
                        lastRawY = startY
                        lastEventTimeMs = event.eventTime
                        virtX = anchorX
                        virtY = anchorY
                        remX = 0f
                        remY = 0f
                        pendingDx = 0f
                        pendingDy = 0f
                        pendingDtMs = 0L
                        totalPhysDx = 0f
                        totalPhysDy = 0f
                        totalBoostDx = 0f
                        totalBoostDy = 0f
                        maxPhysDist = 0f
                        moveCount = 0
                        recenterCount = 0
                        sessionActive = false
                        lastDiagUiUpdateMs = android.os.SystemClock.uptimeMillis()

                        shrinkCatcherOutOfWay()

                        LvngRuntimeBus.update {
                            it.copy(
                                activeSensiNodeId = node.id,
                                sensitivityDiagnostics = SensitivityDiagnostics(
                                    activeNodeName = node.name,
                                    activeSensX = SensitivityMath.clampSensitivity(node.sensitivityX),
                                    activeSensY = SensitivityMath.clampSensitivity(node.sensitivityY),
                                    accelEnabled = node.accelerationEnabled,
                                    startX = startX,
                                    startY = startY,
                                    endX = virtX,
                                    endY = virtY,
                                    physDeltaX = 0f,
                                    physDeltaY = 0f,
                                    transformedDeltaX = 0f,
                                    transformedDeltaY = 0f,
                                    injectOk = null,
                                    injectStatus = "Shrink catcher...",
                                    sessionState = SensiSessionPhase.STARTING,
                                    errorDetail = null,
                                    moveCount = 0,
                                    recenterCount = 0,
                                    updatedAtMs = lastDiagUiUpdateMs
                                )
                            )
                        }

                        val capturedPtrId = activePointerId
                        sensiSessionJob?.cancel()
                        sensiSessionJob = serviceScope.launch {
                            delay(16L)
                            var waitedMs = 16L
                            while (isActive && !isShrinkCommitted.get() && waitedMs < 44L) {
                                delay(4L)
                                waitedMs += 4L
                            }
                            if (!isActive || activePointerId != capturedPtrId || failSafeTripped.get()) {
                                return@launch
                            }

                            val initStep = SensitivityMath.transformDelta(
                                rawDx = pendingDx,
                                rawDy = pendingDy,
                                dtMs = pendingDtMs.coerceAtLeast(16L),
                                sensitivityX = node.sensitivityX,
                                sensitivityY = node.sensitivityY,
                                accelerationEnabled = node.accelerationEnabled,
                                residualX = remX,
                                residualY = remY
                            )
                            remX = initStep.residualX
                            remY = initStep.residualY
                            pendingDx = 0f
                            pendingDy = 0f
                            pendingDtMs = 0L

                            val initTargetX = SensitivityMath.clampScreenCoord(anchorX + initStep.deltaX, gestureScreenW)
                            val initTargetY = SensitivityMath.clampScreenCoord(anchorY + initStep.deltaY, gestureScreenH)

                            val res = com.example.shizuku.LvngShizukuManager.startSensiSession(
                                startX = anchorX,
                                startY = anchorY,
                                curX = initTargetX,
                                curY = initTargetY,
                                sensX = SensitivityMath.clampSensitivity(node.sensitivityX),
                                sensY = SensitivityMath.clampSensitivity(node.sensitivityY),
                                accelEnabled = node.accelerationEnabled,
                                physPointerId = capturedPtrId,
                                screenW = gestureScreenW,
                                screenH = gestureScreenH
                            )

                            if (!isActive || activePointerId != capturedPtrId) {
                                if (res.ok) {
                                    com.example.shizuku.LvngShizukuManager.dispatchSensiUpAsync()
                                }
                                return@launch
                            }

                            if (!res.ok) {
                                if (failSafeTripped.compareAndSet(false, true)) {
                                    tripSensitivityFailSafe(
                                        reason = res.errorDetail ?: res.statusDetail,
                                        nodeName = node.name,
                                        sensX = SensitivityMath.clampSensitivity(node.sensitivityX),
                                        sensY = SensitivityMath.clampSensitivity(node.sensitivityY),
                                        accelEnabled = node.accelerationEnabled
                                    )
                                }
                                return@launch
                            }

                            sessionActive = true
                            virtX = initTargetX
                            virtY = initTargetY
                            totalBoostDx += initStep.deltaX
                            totalBoostDy += initStep.deltaY
                            LvngRuntimeBus.update {
                                it.copy(
                                    sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                        endX = virtX,
                                        endY = virtY,
                                        physDeltaX = totalPhysDx,
                                        physDeltaY = totalPhysDy,
                                        transformedDeltaX = totalBoostDx,
                                        transformedDeltaY = totalBoostDy,
                                        injectOk = true,
                                        injectStatus = res.statusDetail,
                                        sessionState = SensiSessionPhase.ACTIVE,
                                        errorDetail = null,
                                        updatedAtMs = android.os.SystemClock.uptimeMillis()
                                    )
                                )
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_POINTER_DOWN -> true

                    MotionEvent.ACTION_MOVE -> {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) return@setOnTouchListener true
                        val pIdx = event.findPointerIndex(activePointerId)
                        if (pIdx < 0) return@setOnTouchListener true

                        val rawX = readRawX(event, pIdx)
                        val rawY = readRawY(event, pIdx)
                        val nowMs = event.eventTime
                        val rawDx = rawX - lastRawX
                        val rawDy = rawY - lastRawY
                        val dtMs = (nowMs - lastEventTimeMs).coerceIn(1L, 64L)
                        lastRawX = rawX
                        lastRawY = rawY
                        lastEventTimeMs = nowMs

                        totalPhysDx += rawDx
                        totalPhysDy += rawDy
                        val dist = kotlin.math.hypot((rawX - startX).toDouble(), (rawY - startY).toDouble()).toFloat()
                        if (dist > maxPhysDist) maxPhysDist = dist

                        if (!sessionActive) {
                            pendingDx += rawDx
                            pendingDy += rawDy
                            pendingDtMs += dtMs
                            return@setOnTouchListener true
                        }

                        val step = SensitivityMath.transformDelta(
                            rawDx = rawDx,
                            rawDy = rawDy,
                            dtMs = dtMs,
                            sensitivityX = node.sensitivityX,
                            sensitivityY = node.sensitivityY,
                            accelerationEnabled = node.accelerationEnabled,
                            residualX = remX,
                            residualY = remY
                        )
                        remX = step.residualX
                        remY = step.residualY
                        totalBoostDx += step.deltaX
                        totalBoostDy += step.deltaY
                        moveCount++

                        val rawNextX = virtX + step.deltaX
                        val rawNextY = virtY + step.deltaY
                        val edgeMargin = 18f
                        val hitEdge = rawNextX <= edgeMargin ||
                            rawNextX >= (gestureScreenW - edgeMargin) ||
                            rawNextY <= edgeMargin ||
                            rawNextY >= (gestureScreenH - edgeMargin)

                        if (hitEdge) {
                            val recNextX = SensitivityMath.clampScreenCoord(anchorX + step.deltaX, gestureScreenW)
                            val recNextY = SensitivityMath.clampScreenCoord(anchorY + step.deltaY, gestureScreenH)
                            virtX = recNextX
                            virtY = recNextY
                            recenterCount++
                            com.example.shizuku.LvngShizukuManager.dispatchSensiRecenterAsync(
                                anchorX = anchorX,
                                anchorY = anchorY,
                                nextX = recNextX,
                                nextY = recNextY,
                                screenW = gestureScreenW,
                                screenH = gestureScreenH
                            ) { recRes ->
                                if (!recRes.ok && failSafeTripped.compareAndSet(false, true)) {
                                    catcherView.post {
                                        tripSensitivityFailSafe(
                                            reason = recRes.errorDetail ?: recRes.statusDetail,
                                            nodeName = node.name,
                                            sensX = SensitivityMath.clampSensitivity(node.sensitivityX),
                                            sensY = SensitivityMath.clampSensitivity(node.sensitivityY),
                                            accelEnabled = node.accelerationEnabled
                                        )
                                    }
                                }
                            }
                        } else {
                            virtX = SensitivityMath.clampScreenCoord(rawNextX, gestureScreenW)
                            virtY = SensitivityMath.clampScreenCoord(rawNextY, gestureScreenH)
                            com.example.shizuku.LvngShizukuManager.dispatchSensiMoveAsync(virtX, virtY) { errMsg ->
                                if (failSafeTripped.compareAndSet(false, true)) {
                                    catcherView.post {
                                        tripSensitivityFailSafe(
                                            reason = errMsg,
                                            nodeName = node.name,
                                            sensX = SensitivityMath.clampSensitivity(node.sensitivityX),
                                            sensY = SensitivityMath.clampSensitivity(node.sensitivityY),
                                            accelEnabled = node.accelerationEnabled
                                        )
                                    }
                                }
                            }
                        }

                        val nowUptime = android.os.SystemClock.uptimeMillis()
                        if (nowUptime - lastDiagUiUpdateMs >= 16L) {
                            lastDiagUiUpdateMs = nowUptime
                            LvngRuntimeBus.update {
                                it.copy(
                                    sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                        endX = virtX,
                                        endY = virtY,
                                        physDeltaX = totalPhysDx,
                                        physDeltaY = totalPhysDy,
                                        transformedDeltaX = totalBoostDx,
                                        transformedDeltaY = totalBoostDy,
                                        injectOk = true,
                                        sessionState = SensiSessionPhase.ACTIVE,
                                        moveCount = moveCount,
                                        recenterCount = recenterCount,
                                        updatedAtMs = nowUptime
                                    )
                                )
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_POINTER_UP -> {
                        val liftedId = event.getPointerId(event.actionIndex)
                        if (liftedId == activePointerId) {
                            sensiSessionJob?.cancel()
                            sensiSessionJob = null
                            val wasActive = sessionActive
                            val wasQuickTap = !wasActive && maxPhysDist < 18f
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            sessionActive = false
                            if (wasActive) {
                                com.example.shizuku.LvngShizukuManager.dispatchSensiUpAsync()
                                restoreCatcherBounds()
                                LvngRuntimeBus.update {
                                    it.copy(
                                        activeSensiNodeId = null,
                                        sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                            endX = virtX,
                                            endY = virtY,
                                            physDeltaX = totalPhysDx,
                                            physDeltaY = totalPhysDy,
                                            transformedDeltaX = totalBoostDx,
                                            transformedDeltaY = totalBoostDy,
                                            sessionState = SensiSessionPhase.ENDED,
                                            moveCount = moveCount,
                                            recenterCount = recenterCount,
                                            updatedAtMs = android.os.SystemClock.uptimeMillis()
                                        )
                                    )
                                }
                            } else if (wasQuickTap) {
                                val tapX = startX
                                val tapY = startY
                                val w = gestureScreenW
                                val h = gestureScreenH
                                val rot = getDisplayRotation()
                                serviceScope.launch {
                                    try {
                                        com.example.shizuku.LvngShizukuManager.dispatchClickAt(tapX, tapY, 35L, w, h, rot)
                                    } finally {
                                        restoreCatcherBounds()
                                    }
                                }
                                LvngRuntimeBus.update {
                                    it.copy(
                                        activeSensiNodeId = null,
                                        sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                            injectStatus = "Tap cepat diteruskan",
                                            sessionState = SensiSessionPhase.ENDED,
                                            updatedAtMs = android.os.SystemClock.uptimeMillis()
                                        )
                                    )
                                }
                            } else {
                                restoreCatcherBounds()
                                LvngRuntimeBus.update {
                                    it.copy(
                                        activeSensiNodeId = null,
                                        sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                            sessionState = SensiSessionPhase.IDLE,
                                            updatedAtMs = android.os.SystemClock.uptimeMillis()
                                        )
                                    )
                                }
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            sensiSessionJob?.cancel()
                            sensiSessionJob = null
                            val wasActive = sessionActive
                            val wasQuickTap = !wasActive &&
                                event.actionMasked != MotionEvent.ACTION_CANCEL &&
                                maxPhysDist < 18f
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            sessionActive = false
                            if (wasActive) {
                                com.example.shizuku.LvngShizukuManager.dispatchSensiUpAsync()
                                restoreCatcherBounds()
                                LvngRuntimeBus.update {
                                    it.copy(
                                        activeSensiNodeId = null,
                                        sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                            endX = virtX,
                                            endY = virtY,
                                            physDeltaX = totalPhysDx,
                                            physDeltaY = totalPhysDy,
                                            transformedDeltaX = totalBoostDx,
                                            transformedDeltaY = totalBoostDy,
                                            sessionState = SensiSessionPhase.ENDED,
                                            moveCount = moveCount,
                                            recenterCount = recenterCount,
                                            updatedAtMs = android.os.SystemClock.uptimeMillis()
                                        )
                                    )
                                }
                            } else if (wasQuickTap) {
                                val tapX = startX
                                val tapY = startY
                                val w = gestureScreenW
                                val h = gestureScreenH
                                val rot = getDisplayRotation()
                                serviceScope.launch {
                                    try {
                                        com.example.shizuku.LvngShizukuManager.dispatchClickAt(tapX, tapY, 35L, w, h, rot)
                                    } finally {
                                        restoreCatcherBounds()
                                    }
                                }
                                LvngRuntimeBus.update {
                                    it.copy(
                                        activeSensiNodeId = null,
                                        sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                            injectStatus = "Tap cepat diteruskan",
                                            sessionState = SensiSessionPhase.ENDED,
                                            updatedAtMs = android.os.SystemClock.uptimeMillis()
                                        )
                                    )
                                }
                            } else {
                                restoreCatcherBounds()
                                LvngRuntimeBus.update {
                                    it.copy(
                                        activeSensiNodeId = null,
                                        sensitivityDiagnostics = it.sensitivityDiagnostics.copy(
                                            sessionState = SensiSessionPhase.IDLE,
                                            updatedAtMs = android.os.SystemClock.uptimeMillis()
                                        )
                                    )
                                }
                            }
                        }
                        true
                    }

                    else -> false
                }
            }

            runtimeSensitivityViews.add(catcherView)
            runCatching { windowManager.addView(catcherView, params) }
        }
    }

    private fun attachRuntimeMacroCatchers(config: MacroConfig) {
        val (realW, realH) = getRealScreenSize()
        val density = resources.displayMetrics.density
        val sizePx = (86 * density).roundToInt()

        val defaultTriggerAlpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val im = getSystemService(android.hardware.input.InputManager::class.java)
            val maxOpacity = im?.maximumObscuringOpacityForTouch ?: 0.8f
            // Visual circle lives in auxOverlayView; keep catcher nearly 0 opacity so Android 12+
            // combined window obscuring opacity never drops injected touches.
            minOf(0.05f, maxOpacity)
        } else {
            1.0f
        }

        config.triggers.forEach { trigger ->
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (trigger.xFraction * realW).roundToInt() - (sizePx / 2)
                y = (trigger.yFraction * realH).roundToInt() - (sizePx / 2)
                applyEdgeToEdgeCutout()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    alpha = defaultTriggerAlpha
                }
            }

            val triggerView = View(this).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }

            val isShrinkCommitted = java.util.concurrent.atomic.AtomicBoolean(false)
            val holdController = MacroTriggerHoldController { trigger.tapMode }

            fun shrinkCatcherOutOfWay() {
                val (curW, curH) = getRealScreenSize()
                val tapX = (trigger.xFraction * curW).roundToInt()
                val tapY = (trigger.yFraction * curH).roundToInt()
                val (cornerX, cornerY) = computeSafeMacroShrinkBounds(tapX, tapY, curW, curH)
                isShrinkCommitted.set(false)
                params.width = 1
                params.height = 1
                params.x = cornerX
                params.y = cornerY
                // Keep triggerView touchable while shrunk to a 1x1 corner outside all 3 tap targets
                // so WindowManager continues delivering ACTION_MOVE and ACTION_UP reliably without
                // injecting synthetic ACTION_CANCEL.
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.alpha = defaultTriggerAlpha
                }
                if (triggerView.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(triggerView, params) }
                    triggerView.postOnAnimation {
                        if (params.width <= 2 && params.height <= 2) {
                            isShrinkCommitted.set(true)
                        }
                    }
                } else {
                    isShrinkCommitted.set(true)
                }
            }

            fun restoreCatcherBounds() {
                val (curW, curH) = getRealScreenSize()
                isShrinkCommitted.set(false)
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                params.width = sizePx
                params.height = sizePx
                params.x = (trigger.xFraction * curW).roundToInt() - (sizePx / 2)
                params.y = (trigger.yFraction * curH).roundToInt() - (sizePx / 2)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.alpha = defaultTriggerAlpha
                }
                if (triggerView.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(triggerView, params) }
                }
            }

            var lastMoveHudMs = 0L
            triggerView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit

                override fun onViewDetachedFromWindow(v: View) {
                    val (wasPressedOrShrunk, detachedPid) = holdController.onDetached()
                    if (wasPressedOrShrunk) {
                        if (LvngRuntimeBus.state.value.activeTriggerId == trigger.id) {
                            stopMacroSpamForTrigger(trigger = trigger, canceled = true)
                        }
                        com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(detachedPid, false)
                    }
                }
            })
            triggerView.setOnTouchListener { v, event ->
                if (!LvngRuntimeBus.state.value.isTargetGameInForeground) {
                    return@setOnTouchListener false
                }
                // Ignore synthetic virtual pointer IDs (15..31) — and log loudly if triggerView ever intercepted one.
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val pid = event.getPointerId(0)
                    if (com.example.shizuku.PointerStreamCoordinator.isVirtualPointerId(pid)) {
                        android.util.Log.e(
                            DIAG_TAG,
                            "[OverlayTargetERROR] triggerView intercepted virtual ACTION_DOWN ptr=$pid " +
                                "raw=(${event.rawX},${event.rawY}) local=(${event.x},${event.y}) " +
                                "view=${v.width}x${v.height} params=(${params.x},${params.y},${params.width}x${params.height},a=${params.alpha}) " +
                                "shrunk=${holdController.isShrunk} committed=${isShrinkCommitted.get()}"
                        )
                        return@setOnTouchListener false
                    }
                }
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    val pid = event.getPointerId(event.actionIndex)
                    if (com.example.shizuku.PointerStreamCoordinator.isVirtualPointerId(pid)) {
                        android.util.Log.e(
                            DIAG_TAG,
                            "[OverlayTargetERROR] triggerView intercepted virtual ACTION_POINTER_DOWN ptr=$pid " +
                                "raw=(${event.rawX},${event.rawY}) local=(${event.x},${event.y}) " +
                                "view=${v.width}x${v.height} params=(${params.x},${params.y},${params.width}x${params.height},a=${params.alpha}) " +
                                "shrunk=${holdController.isShrunk} committed=${isShrinkCommitted.get()}"
                        )
                        return@setOnTouchListener false
                    }
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!com.example.shizuku.LvngShizukuManager.isReady(this@LvngOverlayService)) {
                            com.example.shizuku.LvngShizukuManager.bindUserServiceIfNeeded()
                            Toast.makeText(
                                this@LvngOverlayService,
                                "Aktifkan Shizuku atau Via Nova Touch terlebih dahulu untuk menjalankan Macro",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@setOnTouchListener true
                        }
                        val prevPid = holdController.activePointerId
                        val capturedPtrId = event.getPointerId(0)
                        val down = holdController.onActionDown(capturedPtrId)
                        if (down.replacedStaleHold) {
                            stopMacroSpamForTrigger(trigger = trigger, canceled = true)
                            if (prevPid != MotionEvent.INVALID_POINTER_ID && prevPid != capturedPtrId) {
                                com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(prevPid, false)
                            }
                        }
                        val myGen = down.generation
                        // Exclude trigger finger from the game's physical stream so physical touch
                        // on triggerView never conflicts with injected 3-point taps.
                        val watchArmed = com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(capturedPtrId, true)
                        if (!watchArmed) {
                            com.example.shizuku.LvngShizukuManager.bindUserServiceIfNeeded()
                        }
                        if (down.shouldShrinkImmediately) {
                            shrinkCatcherOutOfWay()
                        }
                        startMacroSpamForTrigger(
                            trigger = trigger,
                            triggerPointerId = capturedPtrId,
                            triggerWatchArmed = watchArmed,
                            delayFirstTapMs = down.initialDelayMs,
                            isCatcherShrunk = if (!down.shouldShrinkImmediately) null else {
                                { isShrinkCommitted.get() }
                            },
                            isCanceledWithoutMonitor = {
                                holdController.heldUnderMonitorCancel &&
                                    !com.example.shizuku.LvngShizukuManager.isInputMonitorReady()
                            },
                            onMonitorReadyDuringHold = null,
                            onRepeatLoopEnded = {
                                val (matched, wasShrunkEnded) = holdController.onRepeatLoopEnded(myGen)
                                if (matched) {
                                    if (wasShrunkEnded) {
                                        restoreCatcherBounds()
                                    }
                                    com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(capturedPtrId, false)
                                    if (LvngRuntimeBus.state.value.activeTouchPointers.isNotEmpty()) {
                                        LvngRuntimeBus.update { it.copy(activeTouchPointers = emptyList()) }
                                    }
                                }
                            }
                        )
                        val cur = LvngRuntimeBus.state.value
                        if (cur.showCoordinates || cur.showTouchDots) {
                            val pt = TouchPointerPoint(0L, event.rawX, event.rawY)
                            LvngRuntimeBus.update {
                                it.copy(
                                    activeTouchPointers = listOf(pt),
                                    lastTouchPoint = pt
                                )
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastMoveHudMs >= 24L) {
                            val cur = LvngRuntimeBus.state.value
                            if (cur.showCoordinates || cur.showTouchDots) {
                                val curPid = holdController.activePointerId
                                val pIdx = if (curPid != MotionEvent.INVALID_POINTER_ID) {
                                    event.findPointerIndex(curPid)
                                } else {
                                    0
                                }
                                if (pIdx >= 0) {
                                    lastMoveHudMs = now
                                    val pt = TouchPointerPoint(0L, event.rawX, event.rawY)
                                    LvngRuntimeBus.update {
                                        it.copy(
                                            activeTouchPointers = listOf(pt),
                                            lastTouchPoint = pt
                                        )
                                    }
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        val liftedId = event.getPointerId(event.actionIndex)
                        val rel = holdController.onPointerUp(liftedId, macroLoopJob?.isActive == true)
                        if (rel is MacroTriggerHoldController.UpOutcome.ReleaseHold) {
                            if (rel.shouldDispatchReleaseBurst && !holdController.isShrunk) {
                                shrinkCatcherOutOfWay()
                            }
                            val releasedGen = rel.generation
                            stopMacroSpamForTrigger(
                                trigger = trigger,
                                delayBeforeReleaseDispatchMs = if (rel.shouldDispatchReleaseBurst) 24L else 0L,
                                isCatcherShrunk = if (rel.shouldDispatchReleaseBurst) {
                                    { isShrinkCommitted.get() }
                                } else null,
                                onPostDispatch = if (rel.wasShrunk) {
                                    {
                                        if (releasedGen == holdController.generation && !holdController.isHolding) {
                                            restoreCatcherBounds()
                                        }
                                    }
                                } else null
                            )
                            com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(rel.pointerId, false)
                            if (LvngRuntimeBus.state.value.activeTouchPointers.isNotEmpty()) {
                                LvngRuntimeBus.update {
                                    it.copy(activeTouchPointers = emptyList())
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val rel = holdController.onActionUp(macroLoopJob?.isActive == true)
                        if (rel is MacroTriggerHoldController.UpOutcome.ReleaseHold) {
                            if (rel.shouldDispatchReleaseBurst) {
                                shrinkCatcherOutOfWay()
                            }
                            val releasedGen = rel.generation
                            stopMacroSpamForTrigger(
                                trigger = trigger,
                                delayBeforeReleaseDispatchMs = if (rel.shouldDispatchReleaseBurst) 24L else 0L,
                                isCatcherShrunk = if (rel.shouldDispatchReleaseBurst) {
                                    { isShrinkCommitted.get() }
                                } else null,
                                onPostDispatch = if (rel.wasShrunk) {
                                    {
                                        if (releasedGen == holdController.generation && !holdController.isHolding) {
                                            restoreCatcherBounds()
                                        }
                                    }
                                } else null
                            )
                            com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(rel.pointerId, false)
                            if (LvngRuntimeBus.state.value.activeTouchPointers.isNotEmpty()) {
                                LvngRuntimeBus.update {
                                    it.copy(activeTouchPointers = emptyList())
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        val monitorReady = com.example.shizuku.LvngShizukuManager.isInputMonitorReady()
                        val cancelOutcome = holdController.onActionCancel(
                            monitorReady = monitorReady,
                            isRepeatRunning = macroLoopJob?.isActive == true,
                            isFiniteBurstRunning = macroLoopJob?.isActive == true
                        )
                        when (cancelOutcome) {
                            MacroTriggerHoldController.CancelOutcome.Ignored -> Unit
                            is MacroTriggerHoldController.CancelOutcome.HandOffToMonitor -> {
                                com.example.shizuku.LvngShizukuManager.armMacroMonitorRelease(cancelOutcome.pointerId)
                            }
                            is MacroTriggerHoldController.CancelOutcome.KeepFiniteBurst -> {
                                val relGen = cancelOutcome.generation
                                stopMacroSpamForTrigger(
                                    trigger = trigger,
                                    canceled = false,
                                    onPostDispatch = {
                                        if (relGen == holdController.generation && !holdController.isHolding) {
                                            restoreCatcherBounds()
                                        }
                                    }
                                )
                                com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(cancelOutcome.pointerId, false)
                                if (LvngRuntimeBus.state.value.activeTouchPointers.isNotEmpty()) {
                                    LvngRuntimeBus.update { it.copy(activeTouchPointers = emptyList()) }
                                }
                            }
                            is MacroTriggerHoldController.CancelOutcome.AbortHold -> {
                                if (trigger.tapMode == MacroTapMode.REPEAT_TAP && !monitorReady) {
                                    android.util.Log.w(DIAG_TAG, "[MacroCancel] REPEAT_TAP canceled (ACTION_CANCEL without InputMonitor)")
                                }
                                val relGen = cancelOutcome.generation
                                stopMacroSpamForTrigger(
                                    trigger = trigger,
                                    canceled = true,
                                    onPostDispatch = if (cancelOutcome.wasShrunk) {
                                        {
                                            if (relGen == holdController.generation && !holdController.isHolding) {
                                                restoreCatcherBounds()
                                            }
                                        }
                                    } else null
                                )
                                com.example.shizuku.LvngShizukuManager.setMacroTriggerPointerId(cancelOutcome.pointerId, false)
                                if (LvngRuntimeBus.state.value.activeTouchPointers.isNotEmpty()) {
                                    LvngRuntimeBus.update { it.copy(activeTouchPointers = emptyList()) }
                                }
                            }
                        }
                        true
                    }
                    else -> false
                }
            }

            runtimeTriggerViews.add(triggerView)
            runCatching { windowManager.addView(triggerView, params) }
        }
    }

    private fun logOverlayRoutingDiagnostics(
        trigger: MacroTriggerNode,
        tapX: Float,
        tapY: Float,
        screenW: Int,
        screenH: Int,
        rotation: Int
    ) {
        val ix = tapX.roundToInt()
        val iy = tapY.roundToInt()

        fun describeWindow(name: String, view: View?): String {
            if (view == null || !view.isAttachedToWindow || view.visibility != View.VISIBLE) {
                return "$name=off"
            }
            val lp = view.layoutParams as? WindowManager.LayoutParams
                ?: return "$name=attached(noLp)"
            val touchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            val split = (lp.flags and WindowManager.LayoutParams.FLAG_SPLIT_TOUCH) != 0
            val w = if (lp.width == WindowManager.LayoutParams.MATCH_PARENT) screenW else if (view.width > 0) view.width else lp.width
            val h = if (lp.height == WindowManager.LayoutParams.MATCH_PARENT) screenH else if (view.height > 0) view.height else lp.height
            val hitsTarget = touchable && w > 0 && h > 0 && ix in lp.x until (lp.x + w) && iy in lp.y until (lp.y + h)
            return "$name(touch=$touchable,split=$split,a=${lp.alpha},rect=[${lp.x},${lp.y},${w}x${h}],hitTarget=$hitsTarget)"
        }

        val triggerDescs = runtimeTriggerViews.mapIndexed { idx, tv ->
            describeWindow("trig#$idx", tv)
        }.joinToString(",")
        val states = listOf(
            describeWindow("auxViz", auxOverlayView),
            describeWindow("bubble", bubbleView),
            describeWindow("monitor", monitoringView),
            describeWindow("ptrCap", pointerCaptureView),
            describeWindow("panel", panelView),
            describeWindow("mapDlg", mappingDialogView),
            describeWindow("kmEdit", keymapEditorView),
            describeWindow("macEdit", macroEditorView)
        ).joinToString(" ")
        val anyTouchableHitsTarget = runtimeTriggerViews.any { tv ->
            val lp = tv.layoutParams as? WindowManager.LayoutParams ?: return@any false
            val touchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            val w = if (tv.width > 0) tv.width else lp.width
            val h = if (tv.height > 0) tv.height else lp.height
            touchable && w > 0 && h > 0 && ix in lp.x until (lp.x + w) && iy in lp.y until (lp.y + h)
        }
        android.util.Log.i(
            DIAG_TAG,
            "[MacroCoordinate] id=${trigger.id} mode=${trigger.tapMode} " +
                "frac=(${trigger.xFraction},${trigger.yFraction}) px=(${"%.1f".format(tapX)},${"%.1f".format(tapY)}) " +
                "screen=${screenW}x${screenH} rot=$rotation triggerOverlap=$anyTouchableHitsTarget"
        )
        android.util.Log.i(
            DIAG_TAG,
            "[OverlayRoute] macro=${trigger.id}(${trigger.tapMode}) target=(${"%.1f".format(tapX)},${"%.1f".format(tapY)}) " +
                "screen=${screenW}x${screenH} rot=$rotation $states triggers=[$triggerDescs] " +
                "(note: WindowManager cannot inspect target game app receipt directly)"
        )
    }

    private fun startMacroSpamForTrigger(
        trigger: MacroTriggerNode,
        triggerPointerId: Int = -1,
        triggerWatchArmed: Boolean = true,
        delayFirstTapMs: Long = 0L,
        isCatcherShrunk: (() -> Boolean)? = null,
        isCanceledWithoutMonitor: (() -> Boolean)? = null,
        onMonitorReadyDuringHold: (() -> Unit)? = null,
        onRepeatLoopEnded: (() -> Unit)? = null
    ) {
        if (!LvngRuntimeBus.state.value.isTargetGameInForeground) {
            onRepeatLoopEnded?.invoke()
            return
        }
        val myLoopToken = ++macroLoopToken
        macroLoopJob?.cancel()
        com.example.shizuku.LvngShizukuManager.stopRepeatTap()
        LvngRuntimeBus.update { it.copy(activeTriggerId = trigger.id) }

        val spreadPx = com.example.model.MacroTapTiming.DEFAULT_SPREAD_DP * resources.displayMetrics.density
        val intervalMs = trigger.effectiveIntervalMs()
        val burstPulseMs = com.example.model.MacroTapTiming.computeDiscreteTapHoldMs(
            intervalMs = intervalMs.toLong(),
            durationMs = trigger.durationMs.toLong()
        )
        val betweenGapMs = com.example.model.MacroTapTiming.computeBurstBetweenTapGapMs(intervalMs)

        macroLoopJob = serviceScope.launch {
            try {
                if (delayFirstTapMs > 0L) {
                    delay(delayFirstTapMs)
                }
                if (isCatcherShrunk != null) {
                    var extraWaitMs = 0L
                    while (isActive && !isCatcherShrunk() && extraWaitMs < 18L) {
                        delay(6L)
                        extraWaitMs += 6L
                    }
                }
                if (myLoopToken != macroLoopToken) return@launch
                val (realW, realH) = getRealScreenSize()
                val rotation = getDisplayRotation()
                val tapX = trigger.xFraction * realW
                val tapY = trigger.yFraction * realH
                logOverlayRoutingDiagnostics(trigger, tapX, tapY, realW, realH, rotation)
                when (trigger.tapMode) {
                    MacroTapMode.TAP -> {
                        fireThreePointBurst(
                            macroId = trigger.id,
                            centerX = tapX,
                            centerY = tapY,
                            spreadPx = spreadPx,
                            holdMs = burstPulseMs,
                            screenW = realW,
                            screenH = realH,
                            rotation = rotation,
                            betweenTapGapMs = betweenGapMs
                        )
                    }
                    MacroTapMode.DOUBLE_TAP -> {
                        val firedFirst = fireThreePointBurst(
                            macroId = trigger.id,
                            centerX = tapX,
                            centerY = tapY,
                            spreadPx = spreadPx,
                            holdMs = burstPulseMs,
                            screenW = realW,
                            screenH = realH,
                            rotation = rotation,
                            betweenTapGapMs = betweenGapMs
                        )
                        if (firedFirst && myLoopToken == macroLoopToken) {
                            delay(intervalMs.toLong())
                            if (myLoopToken == macroLoopToken) {
                                fireThreePointBurst(
                                    macroId = trigger.id,
                                    centerX = tapX,
                                    centerY = tapY,
                                    spreadPx = spreadPx,
                                    holdMs = burstPulseMs,
                                    screenW = realW,
                                    screenH = realH,
                                    rotation = rotation,
                                    betweenTapGapMs = betweenGapMs
                                )
                            }
                        }
                    }
                    MacroTapMode.REPEAT_TAP -> {
                        if (isCanceledWithoutMonitor?.invoke() == true) {
                            if (myLoopToken == macroLoopToken) {
                                LvngRuntimeBus.update {
                                    if (it.activeTriggerId == trigger.id) {
                                        it.copy(activeTriggerId = null, pulsingTargetId = null)
                                    } else it
                                }
                            }
                            return@launch
                        }
                        val durationMs = com.example.model.MacroTapTiming.clampDurationMs(trigger.durationMs.toLong())
                        val repeatOutcome = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            com.example.shizuku.LvngShizukuManager.startRepeatTapWithOutcome(
                                xPx = tapX,
                                yPx = tapY,
                                intervalMs = intervalMs.toLong(),
                                durationMs = durationMs,
                                screenWidth = realW,
                                screenHeight = realH,
                                rotation = rotation,
                                // 3-point pattern (center, left, upper-left) inside the 86dp trigger circle
                                randomRadiusPx = spreadPx,
                                triggerPointerId = triggerPointerId,
                                triggerWatchArmed = triggerWatchArmed,
                                stopOnMonitorRelease = false
                            )
                        }
                        if (myLoopToken != macroLoopToken || !isActive || LvngRuntimeBus.state.value.activeTriggerId != trigger.id) {
                            if (repeatOutcome.started && myLoopToken == macroLoopToken) {
                                com.example.shizuku.LvngShizukuManager.stopRepeatTap()
                            }
                            return@launch
                        }
                        if (repeatOutcome.started) {
                            onMonitorReadyDuringHold?.invoke()
                            if (isCanceledWithoutMonitor?.invoke() == true) {
                                com.example.shizuku.LvngShizukuManager.stopRepeatTap()
                                LvngRuntimeBus.update {
                                    if (it.activeTriggerId == trigger.id) {
                                        it.copy(activeTriggerId = null, pulsingTargetId = null)
                                    } else it
                                }
                                return@launch
                            }
                            com.example.shizuku.LvngShizukuManager.refreshCompositorStateAsync()
                            var pulseTick = 0
                            while (isActive && myLoopToken == macroLoopToken) {
                                if (pulseTick % 4 == 0) {
                                    LvngRuntimeBus.update {
                                        it.copy(
                                            pulsingTargetId = trigger.id,
                                            macroTapCount = it.macroTapCount + 1
                                        )
                                    }
                                } else if (pulseTick % 4 == 2) {
                                    LvngRuntimeBus.update {
                                        if (it.pulsingTargetId == trigger.id) {
                                            it.copy(pulsingTargetId = null)
                                        } else it
                                    }
                                }
                                pulseTick++
                                delay(16L)
                                if (myLoopToken != macroLoopToken) break
                                if (isCanceledWithoutMonitor?.invoke() == true) {
                                    com.example.shizuku.LvngShizukuManager.stopRepeatTap()
                                    LvngRuntimeBus.update {
                                        if (it.activeTriggerId == trigger.id) {
                                            it.copy(activeTriggerId = null, pulsingTargetId = null)
                                        } else it
                                    }
                                    break
                                }
                                val stillActive = kotlinx.coroutines.withContext(Dispatchers.IO) {
                                    com.example.shizuku.LvngShizukuManager.isRepeatTapActive()
                                }
                                if (myLoopToken != macroLoopToken) break
                                if (!stillActive) {
                                    val diagNow = com.example.shizuku.LvngShizukuManager.compositorDiagnostics.value
                                    if (diagNow.status == com.example.shizuku.LvngShizukuInputService.COMPOSITOR_FAILED) {
                                        showCompositorStatusToast(diagNow.status, diagNow.detail, force = true)
                                    }
                                    LvngRuntimeBus.update {
                                        if (it.activeTriggerId == trigger.id) {
                                            it.copy(activeTriggerId = null, pulsingTargetId = null)
                                        } else it
                                    }
                                    break
                                }
                            }
                        } else {
                            if (!repeatOutcome.releasedEarly) {
                                val diag = com.example.shizuku.LvngShizukuManager.compositorDiagnostics.value
                                showCompositorStatusToast(diag.status, diag.detail, force = true)
                            }
                            LvngRuntimeBus.update {
                                if (it.activeTriggerId == trigger.id) {
                                    it.copy(activeTriggerId = null, pulsingTargetId = null)
                                } else {
                                    it
                                }
                            }
                        }
                    }
                    MacroTapMode.RELEASE_TAP -> {
                        // Dispatched on ACTION_UP
                    }
                }
            } finally {
                if (trigger.tapMode == MacroTapMode.REPEAT_TAP && myLoopToken == macroLoopToken) {
                    LvngRuntimeBus.update {
                        if (it.activeTriggerId == trigger.id) {
                            it.copy(activeTriggerId = null, pulsingTargetId = null)
                        } else it
                    }
                    onRepeatLoopEnded?.invoke()
                }
            }
        }
    }

    private fun stopMacroSpamForTrigger(
        trigger: MacroTriggerNode,
        canceled: Boolean = false,
        delayBeforeReleaseDispatchMs: Long = 0L,
        isCatcherShrunk: (() -> Boolean)? = null,
        onPostDispatch: (() -> Unit)? = null
    ) {
        val wasActive = LvngRuntimeBus.state.value.activeTriggerId == trigger.id
        macroLoopToken++
        com.example.shizuku.LvngShizukuManager.stopRepeatTap()

        when {
            trigger.tapMode == MacroTapMode.REPEAT_TAP -> {
                macroLoopJob?.cancel()
                macroLoopJob = null
                LvngRuntimeBus.update { it.copy(activeTriggerId = null, pulsingTargetId = null) }
                onPostDispatch?.invoke()
            }
            wasActive && trigger.tapMode == MacroTapMode.RELEASE_TAP && !canceled -> {
                macroLoopJob?.cancel()
                macroLoopJob = null
                LvngRuntimeBus.update { it.copy(activeTriggerId = null, pulsingTargetId = null) }
                val (realW, realH) = getRealScreenSize()
                val rotation = getDisplayRotation()
                val spreadPx = com.example.model.MacroTapTiming.DEFAULT_SPREAD_DP * resources.displayMetrics.density
                val intervalMs = trigger.effectiveIntervalMs()
                val pulseMs = com.example.model.MacroTapTiming.computeDiscreteTapHoldMs(
                    intervalMs = intervalMs.toLong(),
                    durationMs = trigger.durationMs.toLong()
                )
                val betweenGapMs = com.example.model.MacroTapTiming.computeBurstBetweenTapGapMs(intervalMs)
                serviceScope.launch {
                    try {
                        if (delayBeforeReleaseDispatchMs > 0L) {
                            delay(delayBeforeReleaseDispatchMs)
                        }
                        if (isCatcherShrunk != null) {
                            var extraWaitMs = 0L
                            while (isActive && !isCatcherShrunk() && extraWaitMs < 60L) {
                                delay(6L)
                                extraWaitMs += 6L
                            }
                        }
                        fireThreePointBurst(
                            macroId = trigger.id,
                            centerX = trigger.xFraction * realW,
                            centerY = trigger.yFraction * realH,
                            spreadPx = spreadPx,
                            holdMs = pulseMs,
                            screenW = realW,
                            screenH = realH,
                            rotation = rotation,
                            betweenTapGapMs = betweenGapMs
                        )
                    } finally {
                        onPostDispatch?.invoke()
                    }
                }
            }
            macroLoopJob?.isActive == true &&
                (trigger.tapMode == MacroTapMode.TAP || trigger.tapMode == MacroTapMode.DOUBLE_TAP) -> {
                // Keep finite 3-point burst running even if finger lifts early, then restore catcher
                val pendingBurst = macroLoopJob
                macroLoopJob = null
                serviceScope.launch {
                    try {
                        pendingBurst?.join()
                    } finally {
                        LvngRuntimeBus.update {
                            if (it.activeTriggerId == trigger.id) {
                                it.copy(activeTriggerId = null, pulsingTargetId = null)
                            } else it
                        }
                        onPostDispatch?.invoke()
                    }
                }
            }
            else -> {
                macroLoopJob?.cancel()
                macroLoopJob = null
                LvngRuntimeBus.update { it.copy(activeTriggerId = null, pulsingTargetId = null) }
                onPostDispatch?.invoke()
            }
        }
    }

    private suspend fun fireThreePointBurst(
        macroId: String,
        centerX: Float,
        centerY: Float,
        spreadPx: Float,
        holdMs: Long,
        screenW: Int,
        screenH: Int,
        rotation: Int,
        betweenTapGapMs: Long = com.example.model.MacroTapTiming.MIN_REST_GAP_MS
    ): Boolean {
        val points = com.example.model.MacroTapTiming.buildThreeTapPoints(
            centerXPx = centerX,
            centerYPx = centerY,
            spreadPx = spreadPx,
            screenW = screenW,
            screenH = screenH
        )
        points.forEachIndexed { idx, pt ->
            val ok = fireSingleTargetClick(
                macroId = macroId,
                xPx = pt.xPx,
                yPx = pt.yPx,
                durationMs = holdMs,
                screenW = screenW,
                screenH = screenH,
                rotation = rotation
            )
            if (!ok) return false
            if (idx < points.lastIndex) {
                delay(betweenTapGapMs)
            }
        }
        return true
    }

    private suspend fun fireSingleTargetClick(
        macroId: String,
        xPx: Float,
        yPx: Float,
        durationMs: Long,
        screenW: Int = 0,
        screenH: Int = 0,
        rotation: Int = 0
    ): Boolean {
        val dispatched = com.example.shizuku.LvngShizukuManager.dispatchClickAt(
            xPx,
            yPx,
            durationMs,
            screenW,
            screenH,
            rotation
        )
        if (!dispatched) {
            val diag = com.example.shizuku.LvngShizukuManager.compositorDiagnostics.value
            showCompositorStatusToast(diag.status, diag.detail, force = true)
            return false
        }
        LvngRuntimeBus.update {
            it.copy(
                pulsingTargetId = macroId,
                macroTapCount = it.macroTapCount + 1,
                lastTouchPoint = TouchPointerPoint(id = -1L, xPx = xPx, yPx = yPx)
            )
        }
        serviceScope.launch {
            delay(55L)
            LvngRuntimeBus.update {
                if (it.pulsingTargetId == macroId) it.copy(pulsingTargetId = null) else it
            }
        }
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        foregroundMonitorJob?.cancel()
        telemetryJob?.cancel()
        macroLoopJob?.cancel()
        sensiSessionJob?.cancel()
        popOutDelayJob?.cancel()
        com.example.shizuku.LvngShizukuManager.stopRepeatTap()
        com.example.shizuku.LvngShizukuManager.dispatchSensiUpAsync()
        com.example.shizuku.LvngShizukuManager.setKeymapConfigAsync(
            config = KeyboardMouseConfig(isActive = false),
            screenWidth = 0,
            screenHeight = 0,
            rotation = 0,
            captureOnly = false
        )
        CoroutineScope(Dispatchers.IO).launch {
            com.example.shizuku.LvngShizukuManager.setSystemSetting("system", "show_touches", 0)
            com.example.shizuku.LvngShizukuManager.setSystemSetting("system", "pointer_location", 0)
        }
        serviceScope.cancel()
        clearRuntimeMacroTriggers()
        clearRuntimeSensitivityCatchers()
        detachPointerCaptureWindow()
        detachMonitoringWindow()
        safeRemoveView(mappingDialogView)
        safeRemoveView(keymapEditorView)
        safeRemoveView(macroEditorView)
        safeRemoveView(sensitivityEditorView)
        safeRemoveView(panelView)
        safeRemoveView(bubbleView)
        safeRemoveView(auxOverlayView)
        safeRemoveView(popOutView)
        mappingDialogView = null
        keymapEditorView = null
        macroEditorView = null
        sensitivityEditorView = null
        preEditSensitivityConfig = null
        panelView = null
        bubbleView = null
        auxOverlayView = null
        popOutView = null
        LvngRuntimeBus.update {
            it.copy(
                isServiceActive = false,
                sessionPhase = GameSessionPhase.IDLE,
                isTargetGameInForeground = false,
                isControlPanelExpanded = false,
                activeTriggerId = null,
                activeSensiNodeId = null,
                pulsingTargetId = null
            )
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
