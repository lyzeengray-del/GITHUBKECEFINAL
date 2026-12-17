package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.AccountRepository
import com.example.data.LvngPreferencesRepository
import com.example.data.StoredPreferencesState
import com.example.model.AppLanguage
import com.example.model.GameProfile
import com.example.model.PermissionStep
import com.example.overlay.LvngOverlayService
import com.example.overlay.LvngRuntimeBus
import com.example.shizuku.LvngShizukuManager
import com.example.ui.components.CleanGameTuningSheet
import com.example.ui.components.ExtraTouchSettingsSheet
import com.example.ui.components.GameLaunchSlideSheet
import com.example.ui.components.GraphicsEngineScreen
import com.example.ui.components.LvngBottomPillBar
import com.example.ui.components.LvngHomeHeader
import com.example.ui.components.LvngMainTab
import com.example.ui.components.LvngStartupSplashOverlay
import com.example.ui.components.ShizukuNotReadyDialog
import com.example.ui.components.observePassiveTouches
import com.example.ui.screens.ActivationScreen
import com.example.ui.screens.AddGameScreen
import com.example.ui.screens.HomeGamesScreen
import com.example.ui.screens.KeyMappingManagerScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.OwnerPanelScreen
import com.example.ui.screens.PermissionOnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TouchScreen
import com.example.ui.theme.LvngCarbon
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngObsidian
import com.example.ui.theme.LvngSpaceTheme
import com.example.ui.theme.LvngTextPrimary
import com.example.ui.theme.LvngTextSecondary
import com.example.ui.theme.LvngVoid
import com.example.viewmodel.LvngAuthViewModel
import com.example.viewmodel.LvngSpaceViewModel

private enum class SubRoute {
    NONE,
    ADD_GAME,
    ACTIVATION,
    KEY_MAPPING_MANAGER,
    GRAPHICS_ENGINE
}

class MainActivity : ComponentActivity() {
    private val openPairingInputSignalState = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.example.input.LvngInputDeviceMonitor.init(applicationContext)
        handlePairingNotificationIntent(intent)
        setContent {
            LvngSpaceTheme {
                LvngAppNavigation(openPairingInputSignal = openPairingInputSignalState.value)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePairingNotificationIntent(intent)
    }

    private fun handlePairingNotificationIntent(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(com.example.adb.AdbPairingService.EXTRA_OPEN_PAIRING_INPUT, false) == true) {
            openPairingInputSignalState.value = openPairingInputSignalState.value + 1
            intent.removeExtra(com.example.adb.AdbPairingService.EXTRA_OPEN_PAIRING_INPUT)
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        val bus = LvngRuntimeBus.state.value
        val kmStatus = LvngShizukuManager.keymapStatus.value
        val keymapActiveOrEdit = bus.isKeymapEditMode || bus.keyboardMouseConfig.isActive || kmStatus.isActive
        if (bus.isTargetGameInForeground &&
            code != android.view.KeyEvent.KEYCODE_UNKNOWN &&
            code != android.view.KeyEvent.KEYCODE_BACK &&
            (event.action == android.view.KeyEvent.ACTION_DOWN || event.action == android.view.KeyEvent.ACTION_UP) &&
            event.repeatCount == 0 &&
            keymapActiveOrEdit
        ) {
            LvngShizukuManager.dispatchKeymapKeyEventAsync(
                code,
                event.action == android.view.KeyEvent.ACTION_DOWN
            )
            if (!bus.isKeymapEditMode && bus.keyboardMouseConfig.isActive) {
                val toggleCode = bus.keyboardMouseConfig.tweaks.cursorToggleKeyCode
                if (code == toggleCode || (toggleCode == android.view.KeyEvent.KEYCODE_F1 && code == android.view.KeyEvent.KEYCODE_HELP)) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
fun LvngAppNavigation(openPairingInputSignal: Int = 0) {
    val context = LocalContext.current
    val appContext = context.applicationContext

    val prefsRepo = remember(appContext) { LvngPreferencesRepository(appContext) }
    val storedPrefs by prefsRepo.preferencesFlow.collectAsStateWithLifecycle(initialValue = StoredPreferencesState())

    val authViewModel: LvngAuthViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                LvngAuthViewModel(
                    accountRepository = AccountRepository.getInstance(app),
                    prefsRepository = LvngPreferencesRepository(app)
                )
            }
        }
    )

    val formState by authViewModel.formState.collectAsStateWithLifecycle()
    val ownerAccountsState by authViewModel.ownerAccountsState.collectAsStateWithLifecycle()
    val tokenRequestsState by authViewModel.tokenRequestsState.collectAsStateWithLifecycle()

    val sessionAccountId = storedPrefs.loggedInAccountId

    // Verify any previously saved session against stored accounts (detect deleted/expired/re-bound accounts)
    LaunchedEffect(sessionAccountId) {
        if (!sessionAccountId.isNullOrBlank()) {
            authViewModel.verifySavedSession(sessionAccountId) {
                LvngOverlayService.stop(appContext)
            }
        }
    }

    var showStartupSplash by remember { mutableStateOf(true) }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            // Owner Management Panel after entering code 100214
            formState.isOwnerPanelOpen -> {
                OwnerPanelScreen(
                    formState = formState,
                    accountsState = ownerAccountsState,
                    tokenRequests = tokenRequestsState,
                    onCreateAccount = { user, pass, duration, customDays, role, onCreated ->
                        authViewModel.createAccount(user, pass, duration, customDays, role, onCreated)
                    },
                    onDeleteAccount = { accountId, username ->
                        authViewModel.deleteAccount(accountId, username)
                    },
                    onAcceptTokenRequest = { requestId ->
                        authViewModel.acceptTokenRequest(requestId)
                    },
                    onDenyTokenRequest = { requestId ->
                        authViewModel.denyTokenRequest(requestId)
                    },
                    onAddTokensById = { targetUserId, amountRaw, onAdded ->
                        authViewModel.addTokensById(targetUserId, amountRaw, onAdded)
                    },
                    onResetTokensById = { targetUserId, onReset ->
                        authViewModel.resetTokensById(targetUserId, onReset)
                    },
                    onBack = { authViewModel.closeOwnerPanel() }
                )
            }

            // Gate entire app behind username/password Login until Account session is valid
            sessionAccountId.isNullOrBlank() -> {
                LoginScreen(
                    formState = formState,
                    onLoginSubmit = { user, pass ->
                        authViewModel.loginWithUsernamePassword(user, pass) {}
                    },
                    onVerifyOwnerCode = { code ->
                        authViewModel.verifyOwnerCode(code = code) {}
                    },
                    onClearError = {
                        authViewModel.clearLoginError()
                        authViewModel.clearOwnerErrors()
                    }
                )
            }

            // Authenticated Main Nova Touch App keyed by accountId
            else -> {
                key(sessionAccountId) {
                    val lvngViewModel: LvngSpaceViewModel = viewModel(
                        key = sessionAccountId
                    )
                    LvngSpaceRoot(
                        viewModel = lvngViewModel,
                        sessionKey = sessionAccountId,
                        openPairingInputSignal = openPairingInputSignal,
                        ownerAuthLoading = formState.ownerAuthLoading,
                        ownerAuthError = formState.ownerAuthError,
                        onVerifyOwnerPin = { pin ->
                            authViewModel.verifyOwnerCode(code = pin) {}
                        },
                        onClearOwnerError = { authViewModel.clearOwnerErrors() },
                        onAccountLogout = { authViewModel.clearLoginError() }
                    )
                }
            }
        }

        LvngStartupSplashOverlay(
            visible = showStartupSplash,
            onFinished = { showStartupSplash = false }
        )
    }
}

@Composable
fun LvngSpaceRoot(
    viewModel: LvngSpaceViewModel,
    sessionKey: String,
    openPairingInputSignal: Int = 0,
    ownerAuthLoading: Boolean = false,
    ownerAuthError: String? = null,
    onVerifyOwnerPin: (String) -> Unit = {},
    onClearOwnerError: () -> Unit = {},
    onAccountLogout: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val graphicsConfigState by viewModel.graphicsConfigState.collectAsStateWithLifecycle()
    val graphicsCompatState by viewModel.graphicsCompatState.collectAsStateWithLifecycle()
    val graphicsApplyResult by viewModel.graphicsApplyResult.collectAsStateWithLifecycle()
    val isApplyingGraphics by viewModel.isApplyingGraphics.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    var currentTab by remember { mutableStateOf(LvngMainTab.GAMES) }
    var activeSubRoute by remember { mutableStateOf(SubRoute.NONE) }
    var showExtraSettingsSheet by remember { mutableStateOf(false) }
    var tuningGame by remember { mutableStateOf<GameProfile?>(null) }
    var pendingLaunchGame by remember { mutableStateOf<GameProfile?>(null) }
    var pendingGraphicsGame by remember { mutableStateOf<GameProfile?>(null) }
    var showShizukuGateDialog by remember { mutableStateOf(false) }
    var forceShowPermissions by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(openPairingInputSignal) {
        if (openPairingInputSignal > 0) {
            activeSubRoute = SubRoute.ACTIVATION
            viewModel.refreshNovaAdbStatus()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
                viewModel.refreshNovaAdbStatus()
                viewModel.refreshInstalledApps()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (!msg.isNullOrBlank()) {
            if (msg == "SHIZUKU BELUM AKTIF") {
                showShizukuGateDialog = true
            } else {
                snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            }
            viewModel.clearStatusMessage()
        }
    }

    val nextPermissionStep = uiState.permissions.nextRequiredStep
    val showPermissionScreen = (forceShowPermissions || !uiState.onboardingDismissed) &&
        nextPermissionStep != PermissionStep.COMPLETE

    if (showPermissionScreen) {
        PermissionOnboardingScreen(
            step = nextPermissionStep,
            language = uiState.language,
            onRefreshPermissions = { viewModel.refreshPermissions() },
            onSkip = {
                forceShowPermissions = false
                viewModel.dismissOnboarding()
            }
        )
        return
    }

    if (activeSubRoute != SubRoute.NONE) {
        BackHandler { activeSubRoute = SubRoute.NONE }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LvngVoid)
            .observePassiveTouches(enabled = uiState.showTouchCoordinates || uiState.showTouchDots)
    ) {
        when (activeSubRoute) {
            SubRoute.ADD_GAME -> {
                AddGameScreen(
                    installedApps = uiState.installedApps,
                    addedPackages = uiState.addedGames.map { it.packageName }.toSet(),
                    language = uiState.language,
                    onAddGame = viewModel::addGameToSpace,
                    onRemoveGame = viewModel::removeGameFromSpace,
                    onBack = { activeSubRoute = SubRoute.NONE }
                )
            }

            SubRoute.ACTIVATION -> {
                ActivationScreen(
                    currentMethod = uiState.activationMethod,
                    isShizukuInstalled = uiState.permissions.isShizukuInstalled,
                    isShizukuRunning = uiState.permissions.isShizukuRunning,
                    isShizukuPermitted = uiState.permissions.isShizukuPermissionGranted,
                    novaAdbStatus = uiState.novaAdbStatus,
                    openPairingInputSignal = openPairingInputSignal,
                    language = uiState.language,
                    onRequestShizukuPermission = { viewModel.requestShizukuPermission() },
                    onSelectActivation = viewModel::setActivationMethod,
                    onStartNovaPairing = viewModel::startNovaAdbPairing,
                    onStopNovaPairing = viewModel::stopNovaAdbPairing,
                    onSubmitNovaPairingCode = viewModel::submitNovaAdbPairingCode,
                    onConnectNovaAdb = viewModel::connectNovaAdb,
                    onDisconnectNovaAdb = viewModel::disconnectNovaAdb,
                    onRefreshNovaStatus = viewModel::refreshNovaAdbStatus,
                    onBack = { activeSubRoute = SubRoute.NONE }
                )
            }

            SubRoute.KEY_MAPPING_MANAGER -> {
                KeyMappingManagerScreen(
                    addedGames = uiState.addedGames,
                    language = uiState.language,
                    onExportJson = viewModel::exportMappings,
                    onImportJson = viewModel::importMappings,
                    onBack = { activeSubRoute = SubRoute.NONE }
                )
            }

            SubRoute.GRAPHICS_ENGINE -> {
                val targetGame = pendingGraphicsGame
                if (targetGame == null) {
                    activeSubRoute = SubRoute.NONE
                } else {
                    GraphicsEngineScreen(
                        game = targetGame,
                        config = graphicsConfigState,
                        compat = graphicsCompatState,
                        applyResult = graphicsApplyResult,
                        isApplying = isApplyingGraphics,
                        onConfigChange = viewModel::updateDraftGraphicsConfig,
                        onApply = { cfg -> viewModel.applyGraphicsEngineForGame(targetGame.packageName, cfg) },
                        onRestoreOriginal = { viewModel.restoreGraphicsEngineForGame(targetGame.packageName) },
                        onRecheckCompatibility = { viewModel.checkGraphicsCompatibilityForGame(targetGame.packageName) },
                        onOpenShizukuActivation = { activeSubRoute = SubRoute.ACTIVATION },
                        onBack = { activeSubRoute = SubRoute.NONE }
                    )
                }
            }

            SubRoute.NONE -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 640.dp

                    Scaffold(
                        containerColor = LvngVoid,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        snackbarHost = {
                            SnackbarHost(hostState = snackbarHostState) { data ->
                                Snackbar(
                                    snackbarData = data,
                                    containerColor = LvngCarbon,
                                    contentColor = LvngTextPrimary
                                )
                            }
                        },
                        topBar = {
                            LvngHomeHeader(
                                language = uiState.language,
                                onToggleLanguage = viewModel::toggleLanguage
                            )
                        },
                        bottomBar = {
                            if (!useRail) {
                                LvngBottomPillBar(
                                    currentTab = currentTab,
                                    language = uiState.language,
                                    onSelectTab = { currentTab = it }
                                )
                            }
                        }
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (useRail) {
                                NavigationRail(
                                    containerColor = LvngObsidian,
                                    contentColor = LvngTextPrimary,
                                    modifier = Modifier.fillMaxHeight()
                                ) {
                                    LvngMainTab.entries.forEach { tab ->
                                        val selected = tab == currentTab
                                        val railIconScale by animateFloatAsState(
                                            targetValue = if (selected) 1.1f else 1.0f,
                                            animationSpec = spring(
                                                dampingRatio = 0.65f,
                                                stiffness = Spring.StiffnessMedium
                                            ),
                                            label = "rail_icon_scale_${tab.route}"
                                        )
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { currentTab = tab },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.labelId,
                                                    modifier = Modifier.graphicsLayer {
                                                        scaleX = railIconScale
                                                        scaleY = railIconScale
                                                    }
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = if (uiState.language == AppLanguage.ID) tab.labelId else tab.labelEn,
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            },
                                            colors = NavigationRailItemDefaults.colors(
                                                selectedIconColor = LvngCrimson,
                                                selectedTextColor = LvngCrimson,
                                                indicatorColor = LvngCrimson.copy(alpha = 0.16f),
                                                unselectedIconColor = LvngTextSecondary,
                                                unselectedTextColor = LvngTextSecondary
                                            )
                                        )
                                    }
                                }
                            }

                            Box(
                                contentAlignment = Alignment.TopCenter,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 760.dp)
                                        .fillMaxHeight()
                                ) {
                                    AnimatedContent(
                                        targetState = currentTab,
                                        transitionSpec = {
                                            val forward = targetState.ordinal >= initialState.ordinal
                                            val enter = fadeIn(
                                                animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing)
                                            ) + slideInHorizontally(
                                                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                                            ) { fullWidth ->
                                                val offset = (fullWidth * 0.08f).toInt()
                                                if (forward) offset else -offset
                                            } + scaleIn(
                                                initialScale = 0.985f,
                                                animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing)
                                            )
                                            val exit = fadeOut(
                                                animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)
                                            ) + slideOutHorizontally(
                                                animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing)
                                            ) { fullWidth ->
                                                val offset = (fullWidth * 0.06f).toInt()
                                                if (forward) -offset else offset
                                            } + scaleOut(
                                                targetScale = 0.985f,
                                                animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)
                                            )
                                            enter togetherWith exit
                                        },
                                        label = "main_tab_transition"
                                    ) { targetTab ->
                                        when (targetTab) {
                                            LvngMainTab.GAMES -> {
                                                HomeGamesScreen(
                                                    uiState = uiState,
                                                    onOpenAddGame = {
                                                        viewModel.refreshInstalledApps()
                                                        activeSubRoute = SubRoute.ADD_GAME
                                                    },
                                                    onLaunchGame = { game ->
                                                        pendingLaunchGame = game
                                                    },
                                                    onOpenGameTuning = { tuningGame = it },
                                                    onRequestTokens = viewModel::requestTokensFromOwner
                                                )
                                            }

                                            LvngMainTab.TOUCH -> {
                                                TouchScreen(
                                                    uiState = uiState,
                                                    onOpenActivation = { activeSubRoute = SubRoute.ACTIVATION },
                                                    onOpenExtraSettings = { showExtraSettingsSheet = true },
                                                    onUpdateTouchConfig = viewModel::updateTouchConfig,
                                                    onApplyCurve = viewModel::applyTouchCurve
                                                )
                                            }

                                            LvngMainTab.SETTINGS -> {
                                                SettingsScreen(
                                                    uiState = uiState,
                                                    onOpenActivation = { activeSubRoute = SubRoute.ACTIVATION },
                                                    onOpenKeyMappingManager = { activeSubRoute = SubRoute.KEY_MAPPING_MANAGER },
                                                    onOpenExtraSettings = { showExtraSettingsSheet = true },
                                                    onToggleLanguage = viewModel::toggleLanguage,
                                                    onOpenPermissions = {
                                                        forceShowPermissions = true
                                                    },
                                                    onRequestShizuku = {
                                                        val st = LvngShizukuManager.refreshStatus(context)
                                                        if (st.isRunning && !st.isPermissionGranted) {
                                                            viewModel.requestShizukuPermission()
                                                        } else {
                                                            activeSubRoute = SubRoute.ACTIVATION
                                                        }
                                                    },
                                                    onOpenControlPreview = {
                                                        viewModel.startOverlayBubbleNow()
                                                    },
                                                    onBoostRam = viewModel::boostMemoryNow,
                                                    onLogout = {
                                                        onAccountLogout()
                                                        viewModel.logoutAccount()
                                                    },
                                                    ownerAuthLoading = ownerAuthLoading,
                                                    ownerAuthError = ownerAuthError,
                                                    onVerifyOwnerPin = onVerifyOwnerPin,
                                                    onClearOwnerError = onClearOwnerError
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showExtraSettingsSheet) {
            ExtraTouchSettingsSheet(
                showCoordinates = uiState.showTouchCoordinates,
                showTouchDots = uiState.showTouchDots,
                language = uiState.language,
                onToggleCoordinates = viewModel::setShowTouchCoordinates,
                onToggleTouchDots = viewModel::setShowTouchDots,
                onDismiss = { showExtraSettingsSheet = false }
            )
        }

        tuningGame?.let { target ->
            CleanGameTuningSheet(
                game = target,
                onSave = { mode, sens, autoDnd, crosshair ->
                    viewModel.saveGameProfile(target.packageName, mode, sens, autoDnd, crosshair)
                },
                onRemove = { viewModel.removeGameFromSpace(target.packageName) },
                onDismiss = { tuningGame = null }
            )
        }

        // Half-screen bottom slide-to-open sheet when user taps Main on a selected game
        GameLaunchSlideSheet(
            game = pendingLaunchGame,
            userTokens = uiState.loggedInTokens,
            language = uiState.language,
            onDismiss = { pendingLaunchGame = null },
            onOpenGraphicsEngine = { selectedGame ->
                pendingLaunchGame = null
                pendingGraphicsGame = selectedGame
                viewModel.openGraphicsEngineForGame(selectedGame.packageName)
                activeSubRoute = SubRoute.GRAPHICS_ENGINE
            },
            onSlideLaunchConfirmed = { selectedGame ->
                val isBackendReady = LvngShizukuManager.isReady(context)
                viewModel.refreshPermissions()
                if (!isBackendReady) {
                    pendingLaunchGame = null
                    showShizukuGateDialog = true
                } else {
                    pendingLaunchGame = null
                    viewModel.launchGameWithOverlay(selectedGame, context)
                }
            }
        )

        if (showShizukuGateDialog) {
            ShizukuNotReadyDialog(
                isInstalled = uiState.permissions.isShizukuInstalled,
                isRunning = uiState.permissions.isShizukuRunning,
                isPermissionGranted = uiState.permissions.isShizukuPermissionGranted,
                onRequestPermission = {
                    viewModel.requestShizukuPermission()
                },
                onOpenShizuku = {
                    val opened = viewModel.openShizukuApp()
                    if (!opened) {
                        activeSubRoute = SubRoute.ACTIVATION
                        showShizukuGateDialog = false
                    }
                },
                onOpenActivationPage = {
                    activeSubRoute = SubRoute.ACTIVATION
                    showShizukuGateDialog = false
                },
                onRecheck = {
                    viewModel.refreshPermissions()
                    viewModel.refreshNovaAdbStatus()
                    if (LvngShizukuManager.isReady(context)) {
                        showShizukuGateDialog = false
                    }
                },
                onDismiss = { showShizukuGateDialog = false }
            )
        }
    }
}
