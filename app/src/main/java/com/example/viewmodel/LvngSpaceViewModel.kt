package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccountRepository
import com.example.data.LvngPreferencesRepository
import com.example.data.StoredGameTuning
import com.example.data.StoredPreferencesState
import com.example.data.SystemTelemetryMonitor
import com.example.model.AccountRole
import com.example.model.ActivationMethod
import com.example.model.AppLanguage
import com.example.model.CrosshairStyle
import com.example.model.GAME_LAUNCH_TOKEN_COST
import com.example.model.GameProfile
import com.example.model.GameSessionPhase
import com.example.model.GraphicsApplyResult
import com.example.model.GraphicsCompatibilityReport
import com.example.model.GraphicsEngineConfig
import com.example.model.InstalledAppItem
import com.example.model.KeyboardMouseConfig
import com.example.model.KeymapProfile
import com.example.model.KeymapProfileHelper
import com.example.model.LvngSpaceUiState
import com.example.model.MacroConfig
import com.example.model.PerformanceMode
import com.example.model.PermissionStatus
import com.example.model.ResolutionScale
import com.example.model.SensitivityConfig
import com.example.model.TouchConfig
import com.example.model.TouchCurve
import com.example.model.isFreeFireFamilyPackage
import com.example.overlay.LvngOverlayService
import com.example.overlay.LvngRuntimeBus
import com.example.shizuku.LvngShizukuManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LvngSpaceViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = LvngPreferencesRepository(appContext)
    private val accountRepo = AccountRepository.getInstance(appContext)
    private val telemetryMonitor = SystemTelemetryMonitor(appContext)

    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    private val _latestFps = MutableStateFlow(60)
    private val _pingMs = MutableStateFlow<Int?>(null)
    private val _permissions = MutableStateFlow(telemetryMonitor.readPermissionStatus())
    private val _onboardingDismissed = MutableStateFlow(false)
    private val _inAppControlPreviewOpen = MutableStateFlow(false)
    private val _statusMessage = MutableStateFlow<String?>(null)

    private val _graphicsConfigState = MutableStateFlow(GraphicsEngineConfig())
    val graphicsConfigState: StateFlow<GraphicsEngineConfig> = _graphicsConfigState.asStateFlow()

    private val _graphicsCompatState = MutableStateFlow(GraphicsCompatibilityReport())
    val graphicsCompatState: StateFlow<GraphicsCompatibilityReport> = _graphicsCompatState.asStateFlow()

    private val _graphicsApplyResult = MutableStateFlow<GraphicsApplyResult?>(null)
    val graphicsApplyResult: StateFlow<GraphicsApplyResult?> = _graphicsApplyResult.asStateFlow()

    private val _isApplyingGraphics = MutableStateFlow(false)
    val isApplyingGraphics: StateFlow<Boolean> = _isApplyingGraphics.asStateFlow()

    private val _uiState = MutableStateFlow(LvngSpaceUiState())
    val uiState: StateFlow<LvngSpaceUiState> = _uiState.asStateFlow()

    init {
        LvngShizukuManager.init(appContext)
        com.example.adb.NovaAdbActivationManager.init(appContext, prefsRepo)
        viewModelScope.launch {
            prefsRepo.getOrCreateDeviceId()
        }
        viewModelScope.launch {
            LvngShizukuManager.status.collect { shizukuStatus ->
                _permissions.value = telemetryMonitor.readPermissionStatus(shizukuStatus)
            }
        }
        startTelemetryLoops()
        refreshInstalledApps()
        refreshPermissions()
        observeCombinedState()
    }

    private fun startTelemetryLoops() {
        viewModelScope.launch {
            telemetryMonitor.observeLiveFps().collect { fps ->
                _latestFps.value = fps
            }
        }
        viewModelScope.launch {
            while (true) {
                _pingMs.value = telemetryMonitor.measureTcpLatency()
                delay(5000L)
            }
        }
    }

    fun refreshPermissions() {
        _permissions.value = telemetryMonitor.readPermissionStatus()
        com.example.adb.NovaAdbActivationManager.refreshStatus()
    }

    fun startNovaAdbPairing() {
        com.example.adb.NovaAdbActivationManager.startPairingDiscovery()
    }

    fun stopNovaAdbPairing() {
        com.example.adb.NovaAdbActivationManager.stopPairingDiscovery()
    }

    fun submitNovaAdbPairingCode(code: String) {
        com.example.adb.NovaAdbActivationManager.submitPairingCode(code)
    }

    fun connectNovaAdb() {
        com.example.adb.NovaAdbActivationManager.connectAndStartService()
    }

    fun disconnectNovaAdb() {
        com.example.adb.NovaAdbActivationManager.disconnect()
    }

    fun refreshNovaAdbStatus() {
        com.example.adb.NovaAdbActivationManager.refreshStatus()
    }

    fun requestShizukuPermission(): Boolean {
        val started = LvngShizukuManager.requestPermission(appContext)
        refreshPermissions()
        return started
    }

    fun openShizukuApp(): Boolean = LvngShizukuManager.openShizukuApp(appContext)

    fun dismissOnboarding() {
        _onboardingDismissed.value = true
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _installedApps.value = telemetryMonitor.loadInstalledLauncherApps()
        }
    }

    private fun observeCombinedState() {
        viewModelScope.launch {
            combine(
                prefsRepo.preferencesFlow,
                _installedApps,
                _latestFps,
                _pingMs,
                _permissions
            ) { prefs, apps, fps, ping, perms ->
                CoreDataSnapshot(prefs, apps, fps, ping, perms)
            }.combine(
                combine(
                    _onboardingDismissed,
                    _inAppControlPreviewOpen,
                    _statusMessage,
                    LvngRuntimeBus.state,
                    com.example.adb.NovaAdbActivationManager.status
                ) { dismissed, previewOpen, msg, bus, novaAdb ->
                    UiFlagsSnapshot(dismissed, previewOpen, msg, bus, novaAdb)
                }
            ) { core, flags ->
                LvngShizukuManager.setPreferredActivationMethod(core.prefs.activationMethod)
                val appMap = core.apps.associateBy { it.packageName }
                val gameProfiles = core.prefs.addedPackages.mapNotNull { pkg ->
                    val app = appMap[pkg] ?: return@mapNotNull null
                    val perGame = core.prefs.profileFor(pkg)
                    GameProfile(
                        packageName = app.packageName,
                        appName = app.appName,
                        versionName = app.versionName,
                        isDetectedGame = app.isDetectedGame,
                        iconBitmap = app.iconBitmap,
                        performanceMode = perGame.performanceMode,
                        touchSensitivity = perGame.touchSensitivity,
                        autoDndOnLaunch = perGame.autoDndOnLaunch,
                        crosshairStyle = perGame.crosshairStyle,
                        keymapNodes = perGame.keymapNodes,
                        launchCount = perGame.launchCount
                    )
                }.sortedBy { it.appName.lowercase() }

                val telemetry = telemetryMonitor.readSnapshot(core.fps, core.ping)

                // Keep runtime bus synced with persistent non-game settings & live telemetry.
                // Per-game macro/sensitivity/keymap profiles are loaded ONLY for an active target game.
                val roleNow = core.prefs.loggedInRole
                LvngRuntimeBus.update { bus ->
                    bus.copy(
                        telemetry = telemetry,
                        addedGamePackages = core.prefs.addedPackages,
                        isOrientationLocked = telemetryMonitor.isOrientationLocked(),
                        isMonitoringInfoVisible = core.prefs.isMonitoringInfoVisible,
                        showCoordinates = core.prefs.showTouchCoordinates,
                        showTouchDots = core.prefs.showTouchDots,
                        loggedInAccountRole = roleNow,
                        sensitivityConfig = if (roleNow != AccountRole.OWNER) {
                            SensitivityConfig()
                        } else {
                            bus.sensitivityConfig
                        }
                    )
                }

                val activeAccount = core.prefs.loggedInAccountId?.let { accId ->
                    core.prefs.accounts.firstOrNull { it.id == accId }
                }

                LvngSpaceUiState(
                    language = core.prefs.language,
                    activeMode = core.prefs.activeMode,
                    touchConfig = core.prefs.touchConfig,
                    addedGames = gameProfiles,
                    selectedGamePackage = core.prefs.selectedGamePackage,
                    installedApps = core.apps,
                    telemetry = telemetry,
                    permissions = core.perms,
                    onboardingDismissed = flags.dismissed,
                    activationMethod = core.prefs.activationMethod,
                    novaAdbStatus = flags.novaAdb,
                    showTouchCoordinates = core.prefs.showTouchCoordinates,
                    showTouchDots = core.prefs.showTouchDots,
                    isOrientationLocked = telemetryMonitor.isOrientationLocked(),
                    isMonitoringInfoVisible = core.prefs.isMonitoringInfoVisible,
                    isKeymapEditMode = flags.bus.isKeymapEditMode,
                    resolutionScale = core.prefs.resolutionScale,
                    activeCrosshair = core.prefs.activeCrosshair,
                    isOverlayServiceRunning = flags.bus.isServiceActive,
                    isInAppControlPreviewOpen = flags.previewOpen,
                    statusMessage = flags.msg,
                    loggedInAccountId = core.prefs.loggedInAccountId,
                    loggedInUserId = activeAccount?.userId ?: core.prefs.loggedInUserId,
                    loggedInUsername = activeAccount?.username ?: core.prefs.loggedInUsername,
                    loggedInExpiresAtMillis = activeAccount?.expiresAtMillis ?: core.prefs.loggedInExpiresAtMillis,
                    loggedInRole = roleNow,
                    loggedInTokens = activeAccount?.tokens ?: 0,
                    localDeviceId = core.prefs.localDeviceId
                )
            }.collect { state ->
                _uiState.value = state
            }
        }
    }

    fun toggleLanguage() {
        viewModelScope.launch {
            val next = if (_uiState.value.language == AppLanguage.ID) AppLanguage.EN else AppLanguage.ID
            prefsRepo.setLanguage(next)
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            prefsRepo.setLanguage(language)
        }
    }

    fun selectPerformanceMode(mode: PerformanceMode) {
        viewModelScope.launch {
            prefsRepo.setActiveMode(mode)
            _statusMessage.value = "Mode ${mode.label} aktif (${mode.touchPollHz}Hz)"
        }
    }

    fun addGameToSpace(packageName: String) {
        viewModelScope.launch {
            prefsRepo.addGamePackage(packageName)
        }
    }

    fun removeGameFromSpace(packageName: String) {
        viewModelScope.launch {
            prefsRepo.removeGamePackage(packageName)
        }
    }

    fun saveGameProfile(
        packageName: String,
        mode: PerformanceMode,
        sensitivity: Float,
        autoDnd: Boolean,
        crosshair: CrosshairStyle
    ) {
        viewModelScope.launch {
            val existing = _uiState.value.addedGames.find { it.packageName == packageName }
            prefsRepo.updateProfileForGame(packageName) { current ->
                current.copy(
                    performanceMode = mode,
                    touchSensitivity = sensitivity,
                    touchConfig = current.touchConfig.copy(
                        sensitivityMultiplier = sensitivity,
                        samplingRateHz = mode.touchPollHz
                    ),
                    autoDndOnLaunch = autoDnd,
                    crosshairStyle = crosshair,
                    keymapNodes = existing?.keymapNodes ?: current.keymapNodes
                )
            }
            _statusMessage.value = "Profil game disimpan"
        }
    }

    fun updateTouchConfig(transform: (TouchConfig) -> TouchConfig) {
        viewModelScope.launch {
            val updated = transform(_uiState.value.touchConfig)
            prefsRepo.updateTouchConfig(updated)
        }
    }

    fun applyTouchCurve(curve: TouchCurve) {
        updateTouchConfig { current ->
            when (curve) {
                TouchCurve.LINEAR -> current.copy(touchCurve = curve, sensitivityMultiplier = 1.25f, swipeAcceleration = 0.15f, microAimSmoothing = 0.10f)
                TouchCurve.PRO_FLICK -> current.copy(touchCurve = curve, sensitivityMultiplier = 1.85f, swipeAcceleration = 0.72f, microAimSmoothing = 0.25f)
                TouchCurve.SNIPER_PRECISION -> current.copy(touchCurve = curve, sensitivityMultiplier = 1.40f, swipeAcceleration = 0.30f, microAimSmoothing = 0.65f)
                TouchCurve.MOBA_RAPID -> current.copy(touchCurve = curve, sensitivityMultiplier = 2.05f, swipeAcceleration = 0.85f, microAimSmoothing = 0.15f)
            }
        }
    }

    fun setActivationMethod(method: ActivationMethod) {
        viewModelScope.launch {
            prefsRepo.setActivationMethod(method)
            LvngShizukuManager.setPreferredActivationMethod(method)
            _statusMessage.value = method.label
        }
    }

    fun setShowTouchCoordinates(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setShowTouchCoordinates(enabled)
            LvngShizukuManager.setSystemSetting("system", "pointer_location", if (enabled) 1 else 0)
        }
    }

    fun setShowTouchDots(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setShowTouchDots(enabled)
            LvngShizukuManager.setSystemSetting("system", "show_touches", if (enabled) 1 else 0)
        }
    }

    fun setMonitoringInfoVisible(visible: Boolean) {
        viewModelScope.launch {
            prefsRepo.setMonitoringInfoVisible(visible)
        }
    }

    fun setResolutionScale(scale: ResolutionScale) {
        viewModelScope.launch {
            prefsRepo.setResolutionScale(scale)
        }
    }

    fun setCrosshairStyle(style: CrosshairStyle) {
        viewModelScope.launch {
            prefsRepo.setCrosshairStyle(style)
        }
    }

    fun saveMacroConfig(config: MacroConfig) {
        viewModelScope.launch {
            val finalConfig = config.copy(
                isMacroActive = config.triggers.isNotEmpty()
            )
            LvngRuntimeBus.update {
                it.copy(
                    macroConfig = finalConfig,
                    isKeymapEditMode = false
                )
            }
            prefsRepo.saveMacroConfig(finalConfig)
            _statusMessage.value = when {
                !finalConfig.isMacroActive -> "Macro mati (tambah tombol dulu)"
                !LvngShizukuManager.isReady(appContext) ->
                    "Macro kesimpen! Aktifin Shizuku atau Via Nova Touch dulu biar jalan"
                else -> "Macro siap dipake"
            }
        }
    }

    fun saveSensitivityConfig(config: SensitivityConfig) {
        viewModelScope.launch {
            if (_uiState.value.loggedInRole != AccountRole.OWNER) {
                LvngRuntimeBus.update {
                    it.copy(
                        sensitivityConfig = SensitivityConfig(),
                        activeSensiNodeId = null,
                        isKeymapEditMode = false
                    )
                }
                return@launch
            }
            val finalConfig = config.copy(
                isActive = config.hasAnyRule()
            )
            LvngRuntimeBus.update {
                it.copy(
                    sensitivityConfig = finalConfig,
                    isKeymapEditMode = false
                )
            }
            prefsRepo.saveSensitivityConfig(finalConfig)
            _statusMessage.value = when {
                !finalConfig.isActive -> "Sensitivity Booster nonaktif (tambah area kamera dulu)"
                !LvngShizukuManager.isReady(appContext) ->
                    "Sensitivity Booster kesimpen! Aktifin Shizuku atau Via Nova Touch dulu biar jalan"
                else -> "Sensitivity Booster aktif!"
            }
        }
    }

    fun saveKeyboardMouseConfig(config: KeyboardMouseConfig) {
        viewModelScope.launch {
            val finalConfig = config.copy(
                isActive = config.isActive && config.nodes.isNotEmpty()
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
            prefsRepo.saveKeymapProfilesState(updatedProfiles, activeId, finalConfig)
            _statusMessage.value = when {
                !finalConfig.isActive -> "Keymap kesimpen (mati)"
                !LvngShizukuManager.isReady(appContext) ->
                    "Keymap kesimpen! Aktifin Shizuku atau Via Nova Touch dulu biar jalan"
                else -> "Keymap aktif!"
            }
        }
    }

    fun switchKeymapProfile(profile: KeymapProfile) {
        viewModelScope.launch {
            val bus = LvngRuntimeBus.state.value
            val nextConfig = profile.config
            LvngRuntimeBus.update {
                it.copy(
                    keyboardMouseConfig = nextConfig,
                    activeKeymapProfileId = profile.id
                )
            }
            prefsRepo.saveKeymapProfilesState(bus.keymapProfiles, profile.id, nextConfig)
        }
    }

    fun createKeymapProfile(name: String, copyCurrent: Boolean) {
        viewModelScope.launch {
            val bus = LvngRuntimeBus.state.value
            val seedConfig = if (copyCurrent) bus.keyboardMouseConfig else KeyboardMouseConfig(
                nodes = emptyList(),
                tweaks = bus.keyboardMouseConfig.tweaks,
                isActive = false
            )
            val (updatedProfiles, created) = KeymapProfileHelper.createProfile(
                profiles = bus.keymapProfiles,
                name = name,
                seedConfig = seedConfig
            )
            LvngRuntimeBus.update {
                it.copy(
                    keymapProfiles = updatedProfiles,
                    activeKeymapProfileId = created.id,
                    keyboardMouseConfig = created.config
                )
            }
            prefsRepo.saveKeymapProfilesState(updatedProfiles, created.id, created.config)
        }
    }

    fun renameKeymapProfile(profileId: String, newName: String) {
        viewModelScope.launch {
            val bus = LvngRuntimeBus.state.value
            val updated = KeymapProfileHelper.renameProfile(bus.keymapProfiles, profileId, newName)
            LvngRuntimeBus.update { it.copy(keymapProfiles = updated) }
            prefsRepo.saveKeymapProfilesState(updated, bus.activeKeymapProfileId, bus.keyboardMouseConfig)
        }
    }

    fun deleteKeymapProfile(profileId: String) {
        viewModelScope.launch {
            val bus = LvngRuntimeBus.state.value
            val (updatedProfiles, nextId, nextConfig) = KeymapProfileHelper.deleteProfile(
                profiles = bus.keymapProfiles,
                profileId = profileId,
                currentActiveId = bus.activeKeymapProfileId
            )
            LvngRuntimeBus.update {
                it.copy(
                    keymapProfiles = updatedProfiles,
                    activeKeymapProfileId = nextId,
                    keyboardMouseConfig = nextConfig
                )
            }
            prefsRepo.saveKeymapProfilesState(updatedProfiles, nextId, nextConfig)
        }
    }

    fun toggleOrientationLock() {
        val next = !_uiState.value.isOrientationLocked
        val success = telemetryMonitor.setOrientationLocked(next)
        if (!success) {
            _statusMessage.value = "Kasih izin ubah setelan dulu buat kunci layar"
        } else {
            LvngRuntimeBus.update { it.copy(isOrientationLocked = next) }
        }
    }

    fun boostMemoryNow() {
        viewModelScope.launch {
            val activeGamePkg = LvngRuntimeBus.state.value.activeGamePackage
            val freed = telemetryMonitor.boostMemoryAndTrim(activeGamePkg)
            _statusMessage.value = if (freed > 0) "RAM dibersihin (+${freed} MB)" else "Device udah dioptimalin"
        }
    }

    fun triggerBoostPerformance() {
        LvngRuntimeBus.update { it.copy(boostTriggerNonce = it.boostTriggerNonce + 1L) }
        viewModelScope.launch {
            val activeGamePkg = LvngRuntimeBus.state.value.activeGamePackage
            telemetryMonitor.boostMemoryAndTrim(activeGamePkg)
        }
    }

    fun requestTokensFromOwner(
        amount: Int,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val accountId = _uiState.value.loggedInAccountId
            if (accountId.isNullOrBlank()) {
                _statusMessage.value = "Sesi akun tidak aktif"
                return@launch
            }
            val result = accountRepo.requestTokens(accountId, amount)
            result.fold(
                onSuccess = {
                    onSuccess()
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Gagal request token"
                }
            )
        }
    }

    fun openGraphicsEngineForGame(packageName: String) {
        _graphicsApplyResult.value = null
        viewModelScope.launch {
            val profile = prefsRepo.loadProfileForGame(packageName)
            _graphicsConfigState.value = profile.graphicsConfig
            checkGraphicsCompatibilityForGame(packageName)
        }
    }

    fun checkGraphicsCompatibilityForGame(packageName: String) {
        viewModelScope.launch {
            _graphicsCompatState.update { it.copy(isChecking = true) }
            val report = LvngShizukuManager.checkGraphicsCompatibility(appContext, packageName)
            _graphicsCompatState.value = report
        }
    }

    fun updateDraftGraphicsConfig(config: GraphicsEngineConfig) {
        _graphicsConfigState.value = config
    }

    fun applyGraphicsEngineForGame(packageName: String, config: GraphicsEngineConfig) {
        if (!isFreeFireFamilyPackage(packageName)) {
            _graphicsApplyResult.value = GraphicsApplyResult(
                ok = false,
                summary = "Hanya tersedia untuk Free Fire & Free Fire MAX"
            )
            return
        }
        viewModelScope.launch {
            _isApplyingGraphics.value = true
            val res = LvngShizukuManager.applyGraphicsEngine(appContext, packageName, config)
            val savedConfig = if (res.ok) {
                config.copy(
                    lastAppliedAtMillis = System.currentTimeMillis(),
                    lastAppliedDownscale = res.appliedDownscale,
                    lastAppliedGameMode = res.appliedGameMode
                )
            } else {
                config
            }
            if (res.ok) {
                prefsRepo.saveGraphicsConfigForGame(packageName, savedConfig)
                _graphicsConfigState.value = savedConfig
                if (LvngRuntimeBus.state.value.activeGamePackage == packageName) {
                    LvngRuntimeBus.update { it.copy(graphicsConfig = savedConfig) }
                }
            }
            _graphicsApplyResult.value = res
            _isApplyingGraphics.value = false
        }
    }

    fun restoreGraphicsEngineForGame(packageName: String) {
        if (!isFreeFireFamilyPackage(packageName)) return
        viewModelScope.launch {
            _isApplyingGraphics.value = true
            val res = LvngShizukuManager.restoreGraphicsEngine(appContext, packageName)
            val resetConfig = GraphicsEngineConfig()
            if (res.ok) {
                prefsRepo.saveGraphicsConfigForGame(packageName, resetConfig)
                _graphicsConfigState.value = resetConfig
                if (LvngRuntimeBus.state.value.activeGamePackage == packageName) {
                    LvngRuntimeBus.update { it.copy(graphicsConfig = resetConfig) }
                }
            }
            _graphicsApplyResult.value = res
            _isApplyingGraphics.value = false
        }
    }

    fun clearGraphicsApplyResult() {
        _graphicsApplyResult.value = null
    }

    fun launchGameWithOverlay(game: GameProfile, launchContext: android.content.Context? = null) {
        viewModelScope.launch {
            if (!LvngShizukuManager.isReady(appContext)) {
                refreshPermissions()
                _statusMessage.value = "SHIZUKU BELUM AKTIF"
                return@launch
            }
            if (appContext.packageManager.getLaunchIntentForPackage(game.packageName) == null) {
                _statusMessage.value = "Gagal buka ${game.appName}"
                return@launch
            }

            val accountId = _uiState.value.loggedInAccountId
            if (accountId.isNullOrBlank()) {
                _statusMessage.value = "Sesi akun tidak aktif"
                return@launch
            }
            val spendResult = accountRepo.spendTokensForGameLaunch(accountId, GAME_LAUNCH_TOKEN_COST)
            if (spendResult.isFailure) {
                _statusMessage.value = spendResult.exceptionOrNull()?.localizedMessage
                    ?: "Token tidak cukup! Butuh $GAME_LAUNCH_TOKEN_COST Token."
                return@launch
            }

            LvngShizukuManager.bindUserServiceIfNeeded()

            val perGame = prefsRepo.loadProfileForGame(game.packageName)
            val roleNow = _uiState.value.loggedInRole
            val effectiveSensi = if (roleNow == AccountRole.OWNER) {
                perGame.sensitivityConfig
            } else {
                SensitivityConfig()
            }

            LvngRuntimeBus.update {
                it.copy(
                    sessionPhase = GameSessionPhase.STARTED,
                    isTargetGameInForeground = false,
                    activeGameName = game.appName,
                    activeGamePackage = game.packageName,
                    addedGamePackages = _uiState.value.addedGames.map { g -> g.packageName }.toSet(),
                    activeMode = perGame.performanceMode,
                    touchConfig = perGame.touchConfig,
                    touchSensitivity = perGame.touchSensitivity,
                    crosshairStyle = perGame.crosshairStyle,
                    resolutionScale = perGame.resolutionScale,
                    keymapNodes = perGame.keymapNodes,
                    macroConfig = perGame.macroConfig,
                    sensitivityConfig = effectiveSensi,
                    keyboardMouseConfig = perGame.keyboardMouseConfig,
                    keymapProfiles = perGame.keymapProfiles,
                    activeKeymapProfileId = perGame.activeKeymapProfileId,
                    graphicsConfig = perGame.graphicsConfig,
                    activeTriggerId = null,
                    activeSensiNodeId = null,
                    pulsingTargetId = null
                )
            }

            if (_uiState.value.permissions.hasOverlayPermission) {
                LvngOverlayService.start(
                    context = appContext,
                    gameName = game.appName,
                    packageName = game.packageName,
                    playPopOut = true,
                    popOutDelayMs = 2_400L
                )
            } else {
                _statusMessage.value = "Aktifin izin overlay biar logo panel muncul di game"
            }

            // Launch landscape intro video immediately before opening the target game
            com.example.GameLaunchVideoActivity.launch(
                context = launchContext ?: appContext,
                packageName = game.packageName,
                gameName = game.appName
            )

            // Run device boost and persist tuning asynchronously during video playback
            launch {
                prefsRepo.setSelectedGame(game.packageName)
                prefsRepo.incrementLaunchCount(game.packageName)
                telemetryMonitor.boostMemoryAndTrim(game.packageName)
            }
        }
    }

    fun startOverlayBubbleNow() {
        _inAppControlPreviewOpen.value = false
        _statusMessage.value = "Panel Game Control & Macro otomatis aktif saat membuka game"
    }

    fun stopOverlayBubble() {
        LvngOverlayService.stop(appContext)
        _inAppControlPreviewOpen.value = false
    }

    fun logoutAccount() {
        viewModelScope.launch {
            LvngOverlayService.stop(appContext)
            _inAppControlPreviewOpen.value = false
            LvngRuntimeBus.update {
                it.copy(
                    loggedInAccountRole = AccountRole.REGULAR,
                    sensitivityConfig = SensitivityConfig(),
                    activeSensiNodeId = null
                )
            }
            prefsRepo.clearLoginSession()
        }
    }

    fun setInAppControlPreviewOpen(open: Boolean) {
        _inAppControlPreviewOpen.value = open
    }

    suspend fun exportMappings(): String = prefsRepo.exportMappingsJson()

    fun importMappings(json: String) {
        viewModelScope.launch {
            val ok = prefsRepo.importMappingsJson(json)
            _statusMessage.value = if (ok) "Mapping berhasil masuk" else "Format file salah"
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    private data class CoreDataSnapshot(
        val prefs: StoredPreferencesState,
        val apps: List<InstalledAppItem>,
        val fps: Int,
        val ping: Int?,
        val perms: PermissionStatus
    )

    private data class UiFlagsSnapshot(
        val dismissed: Boolean,
        val previewOpen: Boolean,
        val msg: String?,
        val bus: com.example.overlay.OverlayRuntimeState,
        val novaAdb: com.example.model.NovaAdbStatus
    )
}
