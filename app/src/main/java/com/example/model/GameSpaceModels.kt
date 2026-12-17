package com.example.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.example.ui.theme.LvngAmber
import com.example.ui.theme.LvngCrimson
import com.example.ui.theme.LvngCyan
import com.example.ui.theme.LvngEmerald
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class AppLanguage(val code: String, val displayName: String) {
    ID("ID", "Indonesia"),
    EN("EN", "English");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.find { it.code == code } ?: ID
    }
}

enum class PermissionStep {
    OVERLAY,
    WRITE_SETTINGS,
    NOTIFICATIONS,
    COMPLETE
}

enum class ActivationMethod(val id: String, val label: String) {
    NONE("NONE", "Belum Aktivasi"),
    SHIZUKU("SHIZUKU", "Shizuku Aktif"),
    WIRELESS_ADB("WIRELESS_ADB", "Via Nova Touch Aktif");

    companion object {
        fun fromId(id: String?): ActivationMethod =
            entries.find { it.id == id } ?: NONE
    }
}

enum class NovaAdbPhase {
    IDLE,
    SEARCHING_PAIRING,
    PAIRING_FOUND,
    PAIRING_IN_PROGRESS,
    PAIRING_FAILED,
    PAIRING_SUCCEEDED_CONNECTING,
    CONNECTED_STARTING_SERVICE,
    ACTIVE,
    ERROR
}

data class NovaAdbStatus(
    val isWirelessDebuggingEnabled: Boolean = false,
    val isPairingSearching: Boolean = false,
    val isPairingServiceFound: Boolean = false,
    val pairingHost: String? = null,
    val pairingPort: Int = 0,
    val isPairingSucceeded: Boolean = false,
    val isAdbConnected: Boolean = false,
    val adbConnectHost: String? = null,
    val adbConnectPort: Int = 0,
    val isServiceActive: Boolean = false,
    val phase: NovaAdbPhase = NovaAdbPhase.IDLE,
    val statusDetail: String = "",
    val lastError: String? = null
) {
    val isReady: Boolean
        get() = isAdbConnected && isServiceActive
}

enum class PerformanceMode(
    val id: String,
    val label: String,
    val subtitle: String,
    val touchPollHz: Int,
    val targetFpsLabel: String,
    val accentColor: Color
) {
    ECO("ECO", "ECO", "Hemat Baterai", 120, "60 FPS", LvngEmerald),
    BALANCED("BALANCED", "SEIMBANG", "Harian Stabil", 240, "90 FPS", LvngCyan),
    TURBO("TURBO", "TURBO", "Performa Tinggi", 360, "120 FPS", LvngAmber),
    OVERDRIVE("OVERDRIVE", "NOVA -X", "Overdrive Maksimal", 480, "MAX HZ", LvngCrimson);

    companion object {
        fun fromId(id: String?): PerformanceMode =
            entries.find { it.id == id } ?: OVERDRIVE
    }
}

enum class TouchCurve(
    val id: String,
    val title: String,
    val description: String
) {
    LINEAR("LINEAR", "Linear 1:1", "Input sentuhan mentah tanpa akselerasi"),
    PRO_FLICK("PRO_FLICK", "Pro Flick", "Respon cepat untuk FPS & aim"),
    SNIPER_PRECISION("SNIPER_PRECISION", "Presisi Mikro", "Redam getaran saat bidik jarak jauh"),
    MOBA_RAPID("MOBA_RAPID", "MOBA Rapid", "Arah skill instan & responsif");

    companion object {
        fun fromId(id: String?): TouchCurve =
            entries.find { it.id == id } ?: PRO_FLICK
    }
}

enum class CrosshairStyle(
    val id: String,
    val label: String
) {
    OFF("OFF", "Mati"),
    TACTICAL_CROSS("TACTICAL_CROSS", "Cross"),
    PRECISION_DOT("PRECISION_DOT", "Dot"),
    CRIMSON_RING("CRIMSON_RING", "Ring");

    companion object {
        fun fromId(id: String?): CrosshairStyle =
            entries.find { it.id == id } ?: OFF
    }
}

enum class ResolutionScale(val id: String, val label: String, val percent: Int) {
    NATIVE("NATIVE", "100% Native", 100),
    BALANCED("BALANCED", "85% Balanced", 85),
    PERFORMANCE("PERFORMANCE", "70% Turbo", 70);

    companion object {
        fun fromId(id: String?): ResolutionScale =
            entries.find { it.id == id } ?: NATIVE
    }
}

enum class MacroTapMode(val id: String, val label: String) {
    TAP("TAP", "Tap"),
    REPEAT_TAP("REPEAT_TAP", "Repeat"),
    DOUBLE_TAP("DOUBLE_TAP", "2x Tap"),
    RELEASE_TAP("RELEASE_TAP", "Lepas");

    companion object {
        fun fromId(id: String?): MacroTapMode =
            entries.find { it.id == id } ?: REPEAT_TAP
    }
}

object MacroTapTiming {
    const val MIN_INTERVAL_MS = 50
    const val MAX_INTERVAL_MS = 100
    const val DEFAULT_INTERVAL_MS = 70
    const val MIN_DURATION_MS = 50
    const val MAX_DURATION_MS = 1000
    const val MIN_TAP_PULSE_MS = 16L
    const val MAX_TAP_PULSE_MS = 48L
    const val MIN_REST_GAP_MS = 20L
    const val DEFAULT_SPREAD_DP = 18f

    data class MacroTapPoint(
        val xPx: Float,
        val yPx: Float
    )

    fun clampIntervalMs(raw: Int): Int = raw.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
    fun clampIntervalMs(raw: Long): Long = raw.coerceIn(MIN_INTERVAL_MS.toLong(), MAX_INTERVAL_MS.toLong())
    fun clampDurationMs(raw: Int): Int = raw.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
    fun clampDurationMs(raw: Long): Long = raw.coerceIn(MIN_DURATION_MS.toLong(), MAX_DURATION_MS.toLong())

    fun cycleNanosFromIntervalMs(intervalMs: Int): Long =
        clampIntervalMs(intervalMs).toLong() * 1_000_000L

    /**
     * Computes safe touch-down hold pulse inside a 50..100ms cycle so each tap leaves
     * at least MIN_REST_GAP_MS (20ms) open between touches and matches the selected interval.
     */
    fun computeDiscreteTapHoldMs(intervalMs: Long, durationMs: Long): Long {
        val safeInterval = clampIntervalMs(intervalMs)
        val safeDuration = clampDurationMs(durationMs)
        val maxSafeHold = ((safeInterval * 42L) / 100L).coerceAtLeast(MIN_TAP_PULSE_MS)
        return minOf(safeDuration, maxSafeHold).coerceIn(MIN_TAP_PULSE_MS, MAX_TAP_PULSE_MS)
    }

    fun computeHoldNanosForIntervalMs(intervalMs: Int, durationMs: Long): Long =
        computeDiscreteTapHoldMs(intervalMs.toLong(), durationMs) * 1_000_000L

    fun computeCycleRestGapMs(intervalMs: Long, elapsedTapMs: Long): Long {
        val safeInterval = clampIntervalMs(intervalMs)
        return (safeInterval - elapsedTapMs.coerceAtLeast(0L)).coerceAtLeast(MIN_REST_GAP_MS)
    }

    fun computeRestGapNanosForIntervalMs(intervalMs: Int, elapsedTapNs: Long): Long {
        val cycleNs = cycleNanosFromIntervalMs(intervalMs)
        val minOpenGapNs = MIN_REST_GAP_MS * 1_000_000L
        return (cycleNs - elapsedTapNs.coerceAtLeast(0L)).coerceAtLeast(minOpenGapNs)
    }

    fun computeBurstBetweenTapGapMs(intervalMs: Int): Long {
        val safeInterval = clampIntervalMs(intervalMs).toLong()
        return (safeInterval - computeDiscreteTapHoldMs(safeInterval, safeInterval)).coerceAtLeast(MIN_REST_GAP_MS)
    }

    /**
     * Generates the 3 automatic tap coordinates belonging to a single Trigger Macro:
     * 1. Center (initial trigger position)
     * 2. Slightly left of the first point
     * 3. Slightly upper-left of the first point
     */
    fun buildThreeTapPoints(
        centerXPx: Float,
        centerYPx: Float,
        spreadPx: Float,
        screenW: Int,
        screenH: Int
    ): List<MacroTapPoint> {
        val safeW = screenW.coerceAtLeast(1).toFloat()
        val safeH = screenH.coerceAtLeast(1).toFloat()
        val minX = if (screenW >= 6) 2f else 1f
        val minY = if (screenH >= 6) 2f else 1f
        val maxX = if (screenW >= 6) (screenW - 2).toFloat() else safeW
        val maxY = if (screenH >= 6) (screenH - 2).toFloat() else safeH
        val safeSpread = spreadPx.coerceIn(0f, 96f)
        val cX = centerXPx.coerceIn(minX, maxX)
        val cY = centerYPx.coerceIn(minY, maxY)
        return listOf(
            MacroTapPoint(xPx = cX, yPx = cY),
            MacroTapPoint(
                xPx = (cX - safeSpread).coerceIn(minX, maxX),
                yPx = cY
            ),
            MacroTapPoint(
                xPx = (cX - safeSpread * 0.72f).coerceIn(minX, maxX),
                yPx = (cY - safeSpread * 0.78f).coerceIn(minY, maxY)
            )
        )
    }
}

data class MacroTriggerNode(
    val id: String,
    val name: String,
    val xFraction: Float,
    val yFraction: Float,
    val tapMode: MacroTapMode = MacroTapMode.REPEAT_TAP,
    val intervalMs: Int = MacroTapTiming.DEFAULT_INTERVAL_MS,
    val durationMs: Int = 70
) {
    fun effectiveIntervalMs(): Int = MacroTapTiming.clampIntervalMs(intervalMs)
}

data class MacroConfig(
    val triggers: List<MacroTriggerNode> = emptyList(),
    val isMacroActive: Boolean = false
)

enum class KeymapActionType(val id: String, val label: String) {
    KEY_TAP("KEY_TAP", "Sentuh"),
    WASD_JOYSTICK("WASD_JOYSTICK", "Joystick"),
    MOUSE_AIM("MOUSE_AIM", "FPS Look"),
    AIM_PAN("AIM_PAN", "AimPan");

    companion object {
        fun fromId(id: String?): KeymapActionType =
            entries.firstOrNull { it.id == id } ?: KEY_TAP
    }
}

enum class KeyTriggerBehavior(val id: String, val label: String) {
    HOLD("HOLD", "Tahan"),
    TAP_ONCE("TAP_ONCE", "Sekali"),
    TOGGLE("TOGGLE", "Toggle");

    companion object {
        fun fromId(id: String?): KeyTriggerBehavior =
            entries.firstOrNull { it.id == id } ?: HOLD
    }
}

data class KeyboardMouseNode(
    val id: String,
    val name: String,
    val type: KeymapActionType = KeymapActionType.KEY_TAP,
    val keyCode: Int = android.view.KeyEvent.KEYCODE_SPACE,
    val xFraction: Float,
    val yFraction: Float,
    val radiusFraction: Float = 0.09f,
    val triggerBehavior: KeyTriggerBehavior = KeyTriggerBehavior.HOLD,
    val holdTapDurationMs: Int = 45,
    val wasdUpKeyCode: Int = android.view.KeyEvent.KEYCODE_W,
    val wasdLeftKeyCode: Int = android.view.KeyEvent.KEYCODE_A,
    val wasdDownKeyCode: Int = android.view.KeyEvent.KEYCODE_S,
    val wasdRightKeyCode: Int = android.view.KeyEvent.KEYCODE_D
)

data class MouseTweaksConfig(
    val sensitivityX: Float = 1.60f,
    val sensitivityY: Float = 1.40f,
    val acceleration: Float = 0.0f,
    val smoothing: Float = 0.18f,
    val deadzonePx: Float = 0.0f,
    val invertY: Boolean = false,
    val aimResetRadiusFraction: Float = 0.42f,
    val cursorToggleKeyCode: Int = android.view.KeyEvent.KEYCODE_F1,
    val autoLockAimOnEnable: Boolean = true,
    val showKeyHintsOverlay: Boolean = true,
    val overlayOpacity: Float = 0.85f,
    val aimPanInternalTweak: Int = AIM_PAN_INTERNAL_TWEAK
) {
    companion object {
        const val AIM_PAN_INTERNAL_TWEAK = 16450
    }
}

data class KeyboardMouseConfig(
    val nodes: List<KeyboardMouseNode> = defaultKeyboardMouseNodes(),
    val tweaks: MouseTweaksConfig = MouseTweaksConfig(),
    val isActive: Boolean = false
)

data class KeymapProfile(
    val id: String,
    val name: String,
    val config: KeyboardMouseConfig,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    companion object {
        const val DEFAULT_PROFILE_ID = "profile_default"
        const val DEFAULT_PROFILE_NAME = "Profil 1"

        fun defaultProfile(seedConfig: KeyboardMouseConfig = KeyboardMouseConfig()): KeymapProfile =
            KeymapProfile(
                id = DEFAULT_PROFILE_ID,
                name = DEFAULT_PROFILE_NAME,
                config = seedConfig
            )
    }
}

fun defaultKeyboardMouseNodes(): List<KeyboardMouseNode> = emptyList()

data class KeymapNode(
    val id: String,
    val label: String,
    val xFraction: Float,
    val yFraction: Float
)

data class TouchConfig(
    val engineEnabled: Boolean = true,
    val samplingRateHz: Int = 480,
    val sensitivityMultiplier: Float = 1.65f,
    val swipeAcceleration: Float = 0.58f,
    val microAimSmoothing: Float = 0.25f,
    val edgeDeadzoneDp: Float = 8f,
    val touchCurve: TouchCurve = TouchCurve.PRO_FLICK
)

data class GameProfile(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isDetectedGame: Boolean,
    val iconBitmap: ImageBitmap? = null,
    val performanceMode: PerformanceMode = PerformanceMode.OVERDRIVE,
    val touchSensitivity: Float = 1.75f,
    val autoDndOnLaunch: Boolean = true,
    val crosshairStyle: CrosshairStyle = CrosshairStyle.OFF,
    val keymapNodes: List<KeymapNode> = defaultKeymapNodes(),
    val launchCount: Int = 0
)

fun defaultKeymapNodes(): List<KeymapNode> = listOf(
    KeymapNode("aim", "AIM", 0.72f, 0.44f),
    KeymapNode("fire", "FIRE", 0.84f, 0.66f),
    KeymapNode("jump", "JMP", 0.88f, 0.45f),
    KeymapNode("crouch", "CRH", 0.78f, 0.80f)
)

data class InstalledAppItem(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isDetectedGame: Boolean,
    val iconBitmap: ImageBitmap?
)

data class SystemTelemetry(
    val fps: Int = 60,
    val displayRefreshRateHz: Int = 60,
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 1L,
    val ramUsagePercent: Int = 0,
    val cpuUsagePercent: Int = 28,
    val batteryPercent: Int = 100,
    val batteryTempCelsius: Float = 32.0f,
    val cpuCores: Int = 8,
    val deviceModel: String = "Android Device",
    val networkType: String = "Wi-Fi",
    val pingMs: Int? = null
)

data class PermissionStatus(
    val hasOverlayPermission: Boolean = false,
    val hasWriteSettingsPermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val hasDndPolicyAccess: Boolean = false,
    val isShizukuInstalled: Boolean = false,
    val isShizukuRunning: Boolean = false,
    val isShizukuPermissionGranted: Boolean = false
) {
    val isShizukuReady: Boolean
        get() = isShizukuRunning && isShizukuPermissionGranted

    val nextRequiredStep: PermissionStep
        get() = when {
            !hasOverlayPermission -> PermissionStep.OVERLAY
            !hasWriteSettingsPermission -> PermissionStep.WRITE_SETTINGS
            !hasNotificationPermission -> PermissionStep.NOTIFICATIONS
            else -> PermissionStep.COMPLETE
        }
}

enum class AccountDurationOption(
    val id: String,
    val labelId: String,
    val labelEn: String,
    val days: Long
) {
    LIFETIME("LIFETIME", "Lifetime", "Lifetime", -1L),
    DAYS_1("DAYS_1", "1 Hari", "1 Day", 1L),
    DAYS_7("DAYS_7", "7 Hari", "7 Days", 7L),
    DAYS_30("DAYS_30", "30 Hari", "30 Days", 30L),
    CUSTOM("CUSTOM", "Custom", "Custom", 0L);

    companion object {
        fun fromId(id: String?): AccountDurationOption =
            entries.firstOrNull { it.id == id } ?: LIFETIME
    }
}

enum class AccountRole(
    val id: String,
    val labelId: String,
    val labelEn: String
) {
    REGULAR("REGULAR", "Reguler", "Regular"),
    OWNER("OWNER", "Owner", "Owner");

    companion object {
        fun fromId(id: String?): AccountRole =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: REGULAR
    }
}

enum class SensitivityRegion(
    val id: String,
    val label: String
) {
    LEFT("LEFT", "Kiri"),
    ALL("ALL", "Semua"),
    RIGHT("RIGHT", "Kanan");

    companion object {
        fun fromId(id: String?): SensitivityRegion =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: RIGHT
    }
}

data class SensitivityNode(
    val id: String,
    val name: String,
    val xFraction: Float,
    val yFraction: Float,
    val sensitivityX: Float = SensitivityMath.DEFAULT_SENSITIVITY,
    val sensitivityY: Float = SensitivityMath.DEFAULT_SENSITIVITY,
    val accelerationEnabled: Boolean = false,
    val radiusDp: Int = SensitivityMath.DEFAULT_NODE_RADIUS_DP
) {
    fun hasPositiveBoost(): Boolean =
        SensitivityMath.clampSensitivity(sensitivityX) > 1.001f ||
            SensitivityMath.clampSensitivity(sensitivityY) > 1.001f ||
            accelerationEnabled
}

data class SensitivityConfig(
    val nodes: List<SensitivityNode> = emptyList(),
    val globalEnabled: Boolean = false,
    val globalRegion: SensitivityRegion = SensitivityRegion.RIGHT,
    val globalSensitivityX: Float = SensitivityMath.DEFAULT_SENSITIVITY,
    val globalSensitivityY: Float = SensitivityMath.DEFAULT_SENSITIVITY,
    val globalAccelerationEnabled: Boolean = false,
    val diagnosticsVisible: Boolean = false,
    val isActive: Boolean = false
) {
    // Only explicit, user-positioned Camera Area nodes may intercept camera swipes;
    // full/half-screen Global catchers are disabled so HUD & joystick remain 100% safe.
    fun hasAnyRule(): Boolean = nodes.isNotEmpty()

    fun effectiveActive(role: AccountRole): Boolean =
        role == AccountRole.OWNER && isActive && hasAnyRule()
}

data class TransformedSensitivityDelta(
    val deltaX: Float,
    val deltaY: Float,
    val residualX: Float,
    val residualY: Float
)

data class SensitivityRule(
    val sensitivityX: Float,
    val sensitivityY: Float,
    val accelerationEnabled: Boolean,
    val nodeId: String = "",
    val nodeName: String = ""
) {
    fun hasPositiveBoost(): Boolean =
        SensitivityMath.clampSensitivity(sensitivityX) > 1.001f ||
            SensitivityMath.clampSensitivity(sensitivityY) > 1.001f ||
            accelerationEnabled
}

enum class SensiSessionPhase(val label: String) {
    IDLE("IDLE"),
    PASSTHROUGH_1X("1.0x ASLI"),
    STARTING("STARTING"),
    ACTIVE("AKTIF"),
    ENDED("SELESAI"),
    ERROR("ERROR/TIDAK KOMPATIBEL")
}

data class SensiInjectResult(
    val ok: Boolean,
    val statusDetail: String = "",
    val errorDetail: String? = null
)

data class SensitivityDiagnostics(
    val activeNodeName: String = "-",
    val activeSensX: Float = SensitivityMath.DEFAULT_SENSITIVITY,
    val activeSensY: Float = SensitivityMath.DEFAULT_SENSITIVITY,
    val accelEnabled: Boolean = false,
    val startX: Float = 0f,
    val startY: Float = 0f,
    val endX: Float = 0f,
    val endY: Float = 0f,
    val physDeltaX: Float = 0f,
    val physDeltaY: Float = 0f,
    val transformedDeltaX: Float = 0f,
    val transformedDeltaY: Float = 0f,
    val injectOk: Boolean? = null,
    val injectStatus: String = "SIAP",
    val sessionState: SensiSessionPhase = SensiSessionPhase.IDLE,
    val errorDetail: String? = null,
    val moveCount: Int = 0,
    val recenterCount: Int = 0,
    val updatedAtMs: Long = 0L
)

object SensitivityMath {
    const val MIN_SENSITIVITY = 1.00f
    const val MAX_SENSITIVITY = 3.00f
    const val DEFAULT_SENSITIVITY = 1.00f
    const val STEP_SENSITIVITY = 0.10f
    const val MIN_NODE_RADIUS_DP = 45
    const val DEFAULT_NODE_RADIUS_DP = 55
    const val MAX_NODE_RADIUS_DP = 80

    fun clampSensitivity(raw: Float): Float {
        if (!raw.isFinite()) return DEFAULT_SENSITIVITY
        val clamped = raw.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        return ((clamped * 10f).roundToInt() / 10f).coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
    }

    fun stepSensitivity(current: Float, delta: Float): Float =
        clampSensitivity(clampSensitivity(current) + delta)

    fun clampRadiusDp(raw: Int): Int =
        raw.coerceIn(MIN_NODE_RADIUS_DP, MAX_NODE_RADIUS_DP)

    fun regionContainsFraction(region: SensitivityRegion, xFraction: Float): Boolean {
        val x = xFraction.coerceIn(0f, 1f)
        return when (region) {
            SensitivityRegion.LEFT -> x <= 0.50f
            SensitivityRegion.ALL -> true
            SensitivityRegion.RIGHT -> x >= 0.50f
        }
    }

    fun resolveRuleForPoint(
        config: SensitivityConfig,
        xPx: Float,
        yPx: Float,
        screenW: Int,
        screenH: Int,
        defaultNodeHitRadiusPx: Float,
        density: Float = 1f
    ): SensitivityRule? {
        if (!config.isActive || config.nodes.isEmpty() || screenW <= 0 || screenH <= 0) return null
        val w = screenW.toFloat()
        val h = screenH.toFloat()
        val matchedNode = config.nodes
            .map { node ->
                val cx = node.xFraction * w
                val cy = node.yFraction * h
                val hitRadius = if (density > 0f) {
                    (clampRadiusDp(node.radiusDp) * density).coerceAtLeast(1f)
                } else {
                    defaultNodeHitRadiusPx.coerceAtLeast(1f)
                }
                Triple(node, hypot((xPx - cx).toDouble(), (yPx - cy).toDouble()).toFloat(), hitRadius)
            }
            .filter { it.second <= it.third }
            .minByOrNull { it.second }
            ?.first
            ?: return null

        return SensitivityRule(
            sensitivityX = clampSensitivity(matchedNode.sensitivityX),
            sensitivityY = clampSensitivity(matchedNode.sensitivityY),
            accelerationEnabled = matchedNode.accelerationEnabled,
            nodeId = matchedNode.id,
            nodeName = matchedNode.name
        )
    }

    fun computeAccelerationMultiplier(
        rawDx: Float,
        rawDy: Float,
        dtMs: Long,
        accelerationEnabled: Boolean
    ): Float {
        if (!accelerationEnabled) return 1.0f
        val safeDt = dtMs.coerceIn(1L, 64L).toFloat()
        val speedPxPerMs = hypot(rawDx.toDouble(), rawDy.toDouble()).toFloat() / safeDt
        val boost = ((speedPxPerMs - 0.35f).coerceIn(0f, 3.40f)) * 0.25f
        return 1.0f + boost
    }

    fun transformDelta(
        rawDx: Float,
        rawDy: Float,
        dtMs: Long,
        sensitivityX: Float,
        sensitivityY: Float,
        accelerationEnabled: Boolean,
        residualX: Float = 0f,
        residualY: Float = 0f
    ): TransformedSensitivityDelta {
        val sx = clampSensitivity(sensitivityX)
        val sy = clampSensitivity(sensitivityY)
        val accel = computeAccelerationMultiplier(rawDx, rawDy, dtMs, accelerationEnabled)
        val totalX = (rawDx * sx * accel) + residualX
        val totalY = (rawDy * sy * accel) + residualY
        // Preserve tiny sub-pixel remainder for slow micro-tracking without drift
        val stepX = if (kotlin.math.abs(totalX) >= 0.01f) totalX else 0f
        val stepY = if (kotlin.math.abs(totalY) >= 0.01f) totalY else 0f
        val nextRemX = if (stepX == 0f) totalX else 0f
        val nextRemY = if (stepY == 0f) totalY else 0f
        return TransformedSensitivityDelta(
            deltaX = stepX,
            deltaY = stepY,
            residualX = nextRemX,
            residualY = nextRemY
        )
    }

    fun clampScreenCoord(value: Float, maxSize: Int): Float {
        val maxBound = (maxSize - 1).coerceAtLeast(1).toFloat()
        return value.coerceIn(1f, maxBound)
    }
}

object SensitivityJsonCodec {
    fun encodeToString(config: SensitivityConfig): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"active\":").append(config.isActive).append(',')
        sb.append("\"globalEnabled\":false,")
        sb.append("\"globalRegion\":").append(quoteJson(config.globalRegion.id)).append(',')
        sb.append("\"globalSensX\":").append(SensitivityMath.clampSensitivity(config.globalSensitivityX)).append(',')
        sb.append("\"globalSensY\":").append(SensitivityMath.clampSensitivity(config.globalSensitivityY)).append(',')
        sb.append("\"globalAccel\":").append(config.globalAccelerationEnabled).append(',')
        sb.append("\"diagnostics\":").append(config.diagnosticsVisible).append(',')
        sb.append("\"nodes\":[")
        config.nodes.forEachIndexed { idx, n ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(quoteJson(n.id)).append(',')
            sb.append("\"name\":").append(quoteJson(n.name)).append(',')
            sb.append("\"x\":").append(n.xFraction).append(',')
            sb.append("\"y\":").append(n.yFraction).append(',')
            sb.append("\"sensX\":").append(SensitivityMath.clampSensitivity(n.sensitivityX)).append(',')
            sb.append("\"sensY\":").append(SensitivityMath.clampSensitivity(n.sensitivityY)).append(',')
            sb.append("\"accel\":").append(n.accelerationEnabled).append(',')
            sb.append("\"radiusDp\":").append(SensitivityMath.clampRadiusDp(n.radiusDp))
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    fun decode(rawJson: String?): SensitivityConfig {
        if (rawJson.isNullOrBlank()) return SensitivityConfig()
        return runCatching {
            val root = SimpleJsonReader(rawJson).parseValue() as? Map<*, *> ?: return SensitivityConfig()
            val rawNodes = root["nodes"] as? List<*> ?: emptyList<Any?>()
            val nodes = rawNodes.mapIndexedNotNull { idx, item ->
                val o = item as? Map<*, *> ?: return@mapIndexedNotNull null
                SensitivityNode(
                    id = (o["id"] as? String)?.takeIf { it.isNotBlank() } ?: "sensi_${idx + 1}",
                    name = (o["name"] as? String)?.takeIf { it.isNotBlank() } ?: "Sensi${idx + 1}",
                    xFraction = ((o["x"] as? Number)?.toFloat() ?: 0.72f).coerceIn(0.05f, 0.95f),
                    yFraction = ((o["y"] as? Number)?.toFloat() ?: 0.45f).coerceIn(0.06f, 0.94f),
                    sensitivityX = SensitivityMath.clampSensitivity(
                        (o["sensX"] as? Number)?.toFloat() ?: SensitivityMath.DEFAULT_SENSITIVITY
                    ),
                    sensitivityY = SensitivityMath.clampSensitivity(
                        (o["sensY"] as? Number)?.toFloat() ?: SensitivityMath.DEFAULT_SENSITIVITY
                    ),
                    accelerationEnabled = (o["accel"] as? Boolean) ?: false,
                    radiusDp = SensitivityMath.clampRadiusDp(
                        (o["radiusDp"] as? Number)?.toInt() ?: SensitivityMath.DEFAULT_NODE_RADIUS_DP
                    )
                )
            }
            SensitivityConfig(
                nodes = nodes,
                globalEnabled = false,
                globalRegion = SensitivityRegion.fromId(root["globalRegion"] as? String),
                globalSensitivityX = SensitivityMath.clampSensitivity(
                    (root["globalSensX"] as? Number)?.toFloat() ?: SensitivityMath.DEFAULT_SENSITIVITY
                ),
                globalSensitivityY = SensitivityMath.clampSensitivity(
                    (root["globalSensY"] as? Number)?.toFloat() ?: SensitivityMath.DEFAULT_SENSITIVITY
                ),
                globalAccelerationEnabled = (root["globalAccel"] as? Boolean) ?: false,
                diagnosticsVisible = (root["diagnostics"] as? Boolean) ?: false,
                isActive = ((root["active"] as? Boolean) ?: false) && nodes.isNotEmpty()
            )
        }.getOrElse { SensitivityConfig() }
    }

    private fun quoteJson(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private class SimpleJsonReader(private val input: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= input.length) return null
            return when (input[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < input.length && input[pos] == '}') {
                pos++
                return map
            }
            while (pos < input.length) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (pos < input.length && input[pos] == ':') pos++
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (pos < input.length && input[pos] == ',') {
                    pos++
                } else {
                    if (pos < input.length && input[pos] == '}') pos++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (pos < input.length && input[pos] == ']') {
                pos++
                return list
            }
            while (pos < input.length) {
                list.add(parseValue())
                skipWhitespace()
                if (pos < input.length && input[pos] == ',') {
                    pos++
                } else {
                    if (pos < input.length && input[pos] == ']') pos++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= input.length) break
                        when (val esc = input[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 <= input.length) {
                                    sb.append(input.substring(pos, pos + 4).toInt(16).toChar())
                                    pos += 4
                                }
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun parseBoolean(): Boolean {
            return if (input.startsWith("true", pos)) {
                pos += 4
                true
            } else {
                pos += 5
                false
            }
        }

        private fun parseNull(): Any? {
            pos += 4
            return null
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < input.length && (input[pos].isDigit() || input[pos] in "+-.eE")) {
                pos++
            }
            return input.substring(start, pos).toDouble()
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }
    }
}

const val GAME_LAUNCH_TOKEN_COST = 5

data class LicenseAccount(
    val id: String = "",
    val userId: String = "",
    val username: String = "",
    val passwordHash: String = "",
    val durationType: String = AccountDurationOption.LIFETIME.id,
    val durationDays: Long = -1L,
    val expiresAtMillis: Long = -1L,
    val boundDeviceId: String = "",
    val boundDeviceName: String = "",
    val role: String = AccountRole.REGULAR.id,
    val tokens: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val accountRole: AccountRole
        get() = AccountRole.fromId(role)

    val isLifetimeAccount: Boolean
        get() = durationType == AccountDurationOption.LIFETIME.id || expiresAtMillis == -1L

    val hasDeviceLock: Boolean
        get() = boundDeviceId.isNotBlank()

    fun isExpiredNow(nowMillis: Long = System.currentTimeMillis()): Boolean =
        !isLifetimeAccount && expiresAtMillis > 0L && nowMillis >= expiresAtMillis
}

data class TokenRequestItem(
    val id: String,
    val accountId: String,
    val userId: String,
    val username: String,
    val requestedTokens: Int,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class LvngSpaceUiState(
    val language: AppLanguage = AppLanguage.ID,
    val activeMode: PerformanceMode = PerformanceMode.OVERDRIVE,
    val touchConfig: TouchConfig = TouchConfig(),
    val addedGames: List<GameProfile> = emptyList(),
    val selectedGamePackage: String? = null,
    val installedApps: List<InstalledAppItem> = emptyList(),
    val telemetry: SystemTelemetry = SystemTelemetry(),
    val permissions: PermissionStatus = PermissionStatus(),
    val onboardingDismissed: Boolean = false,
    val activationMethod: ActivationMethod = ActivationMethod.NONE,
    val novaAdbStatus: NovaAdbStatus = NovaAdbStatus(),
    val showTouchCoordinates: Boolean = false,
    val showTouchDots: Boolean = false,
    val isOrientationLocked: Boolean = false,
    val isMonitoringInfoVisible: Boolean = false,
    val isKeymapEditMode: Boolean = false,
    val resolutionScale: ResolutionScale = ResolutionScale.NATIVE,
    val activeCrosshair: CrosshairStyle = CrosshairStyle.OFF,
    val isOverlayServiceRunning: Boolean = false,
    val isInAppControlPreviewOpen: Boolean = false,
    val statusMessage: String? = null,
    val loggedInAccountId: String? = null,
    val loggedInUserId: String = "",
    val loggedInUsername: String? = null,
    val loggedInExpiresAtMillis: Long = 0L,
    val loggedInRole: AccountRole = AccountRole.REGULAR,
    val loggedInTokens: Int = 0,
    val localDeviceId: String = ""
)

val FREE_FIRE_PACKAGES: Set<String> = setOf("com.dts.freefireth", "com.dts.freefiremax")

fun isFreeFireFamilyPackage(packageName: String?): Boolean =
    !packageName.isNullOrBlank() && packageName in FREE_FIRE_PACKAGES

enum class GameSessionPhase(val id: String, val label: String) {
    IDLE("IDLE", "Idle"),
    STARTED("STARTED", "Game Started"),
    FOREGROUND("FOREGROUND", "Game Foreground"),
    PAUSED_BACKGROUND("PAUSED_BACKGROUND", "Game Background"),
    RESUMED("RESUMED", "Game Resumed"),
    CLOSED("CLOSED", "Game Closed");

    val isForegroundActive: Boolean
        get() = this == FOREGROUND || this == RESUMED
}

data class ForegroundTransitionResult(
    val nextPhase: GameSessionPhase,
    val resolvedTargetPackage: String?,
    val shouldShowOverlayChrome: Boolean,
    val shouldEnableGameControls: Boolean,
    val shouldStopInputs: Boolean,
    val shouldStopService: Boolean
)

object ForegroundSessionEvaluator {
    fun isEligibleTargetForeground(
        foregroundPackage: String?,
        ownAppPackage: String,
        sessionTargetPackage: String?,
        addedGamePackages: Set<String>
    ): Boolean {
        val fg = foregroundPackage?.trim()?.takeIf { it.isNotBlank() } ?: return false
        if (fg == ownAppPackage) return false
        return fg == sessionTargetPackage || fg in addedGamePackages
    }

    fun evaluateTransition(
        currentPhase: GameSessionPhase,
        currentTargetPackage: String?,
        foregroundPackage: String?,
        ownAppPackage: String,
        addedGamePackages: Set<String>,
        isTargetProcessAlive: Boolean,
        hadBeenForeground: Boolean,
        isLaunchVideoPlaying: Boolean
    ): ForegroundTransitionResult {
        if (isLaunchVideoPlaying) {
            return ForegroundTransitionResult(
                nextPhase = GameSessionPhase.STARTED,
                resolvedTargetPackage = currentTargetPackage,
                shouldShowOverlayChrome = false,
                shouldEnableGameControls = false,
                shouldStopInputs = true,
                shouldStopService = false
            )
        }

        val fg = foregroundPackage?.trim()?.takeIf { it.isNotBlank() }
        val inEligibleGame = isEligibleTargetForeground(
            foregroundPackage = fg,
            ownAppPackage = ownAppPackage,
            sessionTargetPackage = currentTargetPackage,
            addedGamePackages = addedGamePackages
        )

        if (inEligibleGame && fg != null) {
            val nextPhase = if (hadBeenForeground && (currentPhase == GameSessionPhase.PAUSED_BACKGROUND || currentPhase == GameSessionPhase.CLOSED)) {
                GameSessionPhase.RESUMED
            } else {
                GameSessionPhase.FOREGROUND
            }
            return ForegroundTransitionResult(
                nextPhase = nextPhase,
                resolvedTargetPackage = fg,
                shouldShowOverlayChrome = true,
                shouldEnableGameControls = true,
                shouldStopInputs = false,
                shouldStopService = false
            )
        }

        // Not in an eligible target game (inside Nova Touch, Launcher, or another app)
        if (!isTargetProcessAlive && hadBeenForeground) {
            return ForegroundTransitionResult(
                nextPhase = GameSessionPhase.CLOSED,
                resolvedTargetPackage = null,
                shouldShowOverlayChrome = false,
                shouldEnableGameControls = false,
                shouldStopInputs = true,
                shouldStopService = true
            )
        }

        val nextPhase = if (hadBeenForeground || currentPhase != GameSessionPhase.STARTED) {
            GameSessionPhase.PAUSED_BACKGROUND
        } else {
            GameSessionPhase.STARTED
        }
        return ForegroundTransitionResult(
            nextPhase = nextPhase,
            resolvedTargetPackage = currentTargetPackage,
            shouldShowOverlayChrome = false,
            shouldEnableGameControls = false,
            shouldStopInputs = true,
            shouldStopService = false
        )
    }
}

enum class GraphicsMode(
    val id: String,
    val label: String,
    val subtitle: String,
    val gameManagerMode: String,
    val downscaleRatio: Float
) {
    ORIGINAL(
        id = "ORIGINAL",
        label = "ORIGINAL",
        subtitle = "Grafis bawaan game tanpa penyesuaian skala render.",
        gameManagerMode = "standard",
        downscaleRatio = 1.0f
    ),
    LITE(
        id = "LITE",
        label = "LITE",
        subtitle = "Menurunkan resolusi render game (80%) & prioritas kinerja stabil.",
        gameManagerMode = "performance",
        downscaleRatio = 0.80f
    ),
    RETRO(
        id = "RETRO",
        label = "RETRO",
        subtitle = "Render skala ringan (65%) dengan detail sederhana hemat GPU.",
        gameManagerMode = "performance",
        downscaleRatio = 0.65f
    ),
    MC_GRAPHICS(
        id = "MC_GRAPHICS",
        label = "MC GRAPHICS",
        subtitle = "Render skala ultra ringan (50%) bergaya kotak/blok minimalis.",
        gameManagerMode = "battery",
        downscaleRatio = 0.50f
    );

    companion object {
        fun fromId(id: String?): GraphicsMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ORIGINAL
    }
}

enum class TextureDetail(
    val id: String,
    val label: String,
    val pixelBlockSize: Int,
    val description: String
) {
    ASLI("ASLI", "Asli", 1, "Detail permukaan bawaan"),
    RINGAN("RINGAN", "Ringan", 3, "Halus hemat shader"),
    RETRO("RETRO", "Retro", 6, "Gaya retro ringkas"),
    KOTAK("KOTAK", "Kotak", 10, "Blok tegas bergaya voxel"),
    EKSTREM("EKSTREM", "Ekstrem", 16, "Blok minimalis ekstra ringan");

    companion object {
        fun fromId(id: String?): TextureDetail =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ASLI
    }
}

data class GraphicsEngineConfig(
    val mode: GraphicsMode = GraphicsMode.ORIGINAL,
    val textureDetail: TextureDetail = TextureDetail.ASLI,
    val sharpPixels: Boolean = false,
    val lastAppliedAtMillis: Long = 0L,
    val lastAppliedDownscale: Float = 1.0f,
    val lastAppliedGameMode: String = "standard"
) {
    fun effectiveDownscale(): Float {
        if (mode == GraphicsMode.ORIGINAL) return 1.0f
        val detailAdj = when (textureDetail) {
            TextureDetail.ASLI -> 0.0f
            TextureDetail.RINGAN -> -0.05f
            TextureDetail.RETRO -> -0.10f
            TextureDetail.KOTAK -> -0.15f
            TextureDetail.EKSTREM -> -0.20f
        }
        return (mode.downscaleRatio + detailAdj).coerceIn(0.35f, 1.0f)
    }
}

data class GraphicsCompatibilityReport(
    val isChecked: Boolean = false,
    val isChecking: Boolean = false,
    val shizukuReady: Boolean = false,
    val androidSdk: Int = 0,
    val androidRelease: String = "",
    val deviceManufacturer: String = "",
    val deviceModel: String = "",
    val supportsGameManagerDownscale: Boolean = false,
    val supportsGameModeSwitch: Boolean = false,
    val supportsSurfaceRenderHint: Boolean = false,
    val isFeatureCompatible: Boolean = false,
    val supportedModes: Set<GraphicsMode> = emptySet(),
    val activeMethodSummary: String = "",
    val incompatibilityReason: String = ""
)

data class GraphicsApplyResult(
    val ok: Boolean,
    val summary: String,
    val appliedDownscale: Float = 1.0f,
    val appliedGameMode: String = "standard",
    val detail: String = ""
)

data class PerGameProfile(
    val packageName: String = "",
    val performanceMode: PerformanceMode = PerformanceMode.OVERDRIVE,
    val touchConfig: TouchConfig = TouchConfig(),
    val touchSensitivity: Float = 1.75f,
    val autoDndOnLaunch: Boolean = true,
    val crosshairStyle: CrosshairStyle = CrosshairStyle.OFF,
    val resolutionScale: ResolutionScale = ResolutionScale.NATIVE,
    val keymapNodes: List<KeymapNode> = defaultKeymapNodes(),
    val macroConfig: MacroConfig = MacroConfig(),
    val sensitivityConfig: SensitivityConfig = SensitivityConfig(),
    val keyboardMouseConfig: KeyboardMouseConfig = KeyboardMouseConfig(),
    val keymapProfiles: List<KeymapProfile> = listOf(KeymapProfile.defaultProfile()),
    val activeKeymapProfileId: String = KeymapProfile.DEFAULT_PROFILE_ID,
    val graphicsConfig: GraphicsEngineConfig = GraphicsEngineConfig(),
    val launchCount: Int = 0
)

