package com.example.data

import android.content.Context
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import com.example.model.AccountRole
import com.example.model.ActivationMethod
import com.example.model.AppLanguage
import com.example.model.CrosshairStyle
import com.example.model.GraphicsEngineConfig
import com.example.model.GraphicsMode
import com.example.model.KeymapNode
import com.example.model.KeymapProfile
import com.example.model.KeymapProfileHelper
import com.example.model.KeyboardMouseConfig
import com.example.model.KeyboardMouseJsonCodec
import com.example.model.LicenseAccount
import com.example.model.MacroConfig
import com.example.model.MacroTapMode
import com.example.model.MacroTapTiming
import com.example.model.MacroTriggerNode
import com.example.model.PerGameProfile
import com.example.model.PerformanceMode
import com.example.model.ResolutionScale
import com.example.model.SensitivityConfig
import com.example.model.SensitivityJsonCodec
import com.example.model.TextureDetail
import com.example.model.TokenRequestItem
import com.example.model.TouchConfig
import com.example.model.TouchCurve
import com.example.model.defaultKeymapNodes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.lvngDataStore: DataStore<Preferences> by preferencesDataStore(name = "lvng_space_prefs")

data class StoredGameTuning(
    val performanceMode: PerformanceMode = PerformanceMode.OVERDRIVE,
    val touchSensitivity: Float = 1.75f,
    val autoDndOnLaunch: Boolean = true,
    val crosshairStyle: CrosshairStyle = CrosshairStyle.OFF,
    val keymapNodes: List<KeymapNode> = defaultKeymapNodes(),
    val launchCount: Int = 0
)

data class StoredPreferencesState(
    val language: AppLanguage = AppLanguage.ID,
    val activeMode: PerformanceMode = PerformanceMode.OVERDRIVE,
    val touchConfig: TouchConfig = TouchConfig(),
    val addedPackages: Set<String> = emptySet(),
    val gameTunings: Map<String, StoredGameTuning> = emptyMap(),
    val gameProfiles: Map<String, PerGameProfile> = emptyMap(),
    val selectedGamePackage: String? = null,
    val activationMethod: ActivationMethod = ActivationMethod.NONE,
    val novaAdbPaired: Boolean = false,
    val showTouchCoordinates: Boolean = false,
    val showTouchDots: Boolean = false,
    val isMonitoringInfoVisible: Boolean = false,
    val resolutionScale: ResolutionScale = ResolutionScale.NATIVE,
    val activeCrosshair: CrosshairStyle = CrosshairStyle.OFF,
    val macroConfig: MacroConfig = MacroConfig(),
    val sensitivityConfig: SensitivityConfig = SensitivityConfig(),
    val keyboardMouseConfig: KeyboardMouseConfig = KeyboardMouseConfig(),
    val keymapProfiles: List<KeymapProfile> = listOf(KeymapProfile.defaultProfile()),
    val activeKeymapProfileId: String = KeymapProfile.DEFAULT_PROFILE_ID,
    val localDeviceId: String = "",
    val loggedInAccountId: String? = null,
    val loggedInUserId: String = "",
    val loggedInUsername: String? = null,
    val loggedInExpiresAtMillis: Long = 0L,
    val loggedInRole: AccountRole = AccountRole.REGULAR,
    val accounts: List<LicenseAccount> = emptyList(),
    val tokenRequests: List<TokenRequestItem> = emptyList()
) {
    fun profileFor(packageName: String?): PerGameProfile {
        val pkg = packageName?.trim()?.takeIf { it.isNotBlank() } ?: return PerGameProfile()
        return gameProfiles[pkg] ?: gameTunings[pkg]?.let { tuning ->
            PerGameProfile(
                packageName = pkg,
                performanceMode = tuning.performanceMode,
                touchSensitivity = tuning.touchSensitivity,
                autoDndOnLaunch = tuning.autoDndOnLaunch,
                crosshairStyle = tuning.crosshairStyle,
                keymapNodes = tuning.keymapNodes,
                launchCount = tuning.launchCount
            )
        } ?: PerGameProfile(packageName = pkg)
    }
}

object PerGameProfileStorageCodec {
    private fun quote(value: String): String = KeyboardMouseJsonCodec.escapeJson(value)

    private fun Map<*, *>.str(key: String, default: String): String =
        (this[key] as? String) ?: default

    private fun Map<*, *>.num(key: String): Number? = this[key] as? Number

    private fun Map<*, *>.bool(key: String, default: Boolean): Boolean =
        (this[key] as? Boolean) ?: default

    fun serializeMacroConfigJson(config: MacroConfig): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"active\":").append(config.isMacroActive && config.triggers.isNotEmpty()).append(',')
        sb.append("\"triggers\":[")
        config.triggers.forEachIndexed { idx, t ->
            if (idx > 0) sb.append(',')
            val interval = t.effectiveIntervalMs()
            sb.append('{')
            sb.append("\"id\":").append(quote(t.id)).append(',')
            sb.append("\"name\":").append(quote(t.name)).append(',')
            sb.append("\"x\":").append(t.xFraction.toDouble()).append(',')
            sb.append("\"y\":").append(t.yFraction.toDouble()).append(',')
            sb.append("\"mode\":").append(quote(t.tapMode.id)).append(',')
            sb.append("\"intervalMs\":").append(interval).append(',')
            sb.append("\"durationMs\":").append(MacroTapTiming.clampDurationMs(t.durationMs))
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    fun parseMacroConfig(jsonStr: String?): MacroConfig {
        val map = KeyboardMouseJsonCodec.parseJsonObjectOrNull(jsonStr) ?: return MacroConfig()
        return parseMacroConfigMap(map)
    }

    fun parseMacroConfigMap(jsonObj: Map<*, *>?): MacroConfig {
        if (jsonObj == null) return MacroConfig()
        return runCatching {
            val legacyTargetsArr = jsonObj["targets"] as? List<*>
            val triggersArr = jsonObj["triggers"] as? List<*>
            val triggers = if (triggersArr != null) {
                triggersArr.mapIndexedNotNull { i, item ->
                    val o = item as? Map<*, *> ?: return@mapIndexedNotNull null
                    val legacyTarget = (legacyTargetsArr?.getOrNull(i) ?: legacyTargetsArr?.firstOrNull()) as? Map<*, *>
                    val modeStr = o.str("mode", "").ifBlank {
                        legacyTarget?.str("mode", MacroTapMode.REPEAT_TAP.id) ?: MacroTapMode.REPEAT_TAP.id
                    }
                    val intervalMs = when {
                        o.containsKey("intervalMs") -> MacroTapTiming.clampIntervalMs(
                            o.num("intervalMs")?.toInt() ?: MacroTapTiming.DEFAULT_INTERVAL_MS
                        )
                        o.containsKey("tapSpeedInternal") -> {
                            val spd = (o.num("tapSpeedInternal")?.toInt() ?: 160).coerceIn(1, 235)
                            val frac = (235 - spd) / 234f
                            MacroTapTiming.clampIntervalMs(
                                (MacroTapTiming.MIN_INTERVAL_MS + frac * (MacroTapTiming.MAX_INTERVAL_MS - MacroTapTiming.MIN_INTERVAL_MS)).toInt()
                            )
                        }
                        legacyTarget != null -> MacroTapTiming.clampIntervalMs(
                            legacyTarget.num("intervalMs")?.toInt() ?: MacroTapTiming.DEFAULT_INTERVAL_MS
                        )
                        else -> MacroTapTiming.DEFAULT_INTERVAL_MS
                    }
                    val duration = if (o.containsKey("durationMs")) {
                        o.num("durationMs")?.toInt() ?: 70
                    } else {
                        legacyTarget?.num("durationMs")?.toInt() ?: 70
                    }
                    val rawName = o.str("name", "Macro ${i + 1}")
                    val migratedName = if (rawName.startsWith("Trigger", ignoreCase = true)) {
                        rawName.replaceFirst("Trigger", "Macro", ignoreCase = true)
                    } else rawName
                    MacroTriggerNode(
                        id = o.str("id", "macro_${i + 1}"),
                        name = migratedName,
                        xFraction = (o.num("x")?.toFloat() ?: 0.78f).coerceIn(0.05f, 0.95f),
                        yFraction = (o.num("y")?.toFloat() ?: 0.62f).coerceIn(0.08f, 0.92f),
                        tapMode = MacroTapMode.fromId(modeStr),
                        intervalMs = intervalMs,
                        durationMs = MacroTapTiming.clampDurationMs(duration)
                    )
                }
            } else emptyList()

            MacroConfig(
                triggers = triggers,
                isMacroActive = jsonObj.bool("active", false) && triggers.isNotEmpty()
            )
        }.getOrElse { MacroConfig() }
    }

    fun serializePerGameProfileJson(profile: PerGameProfile): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"packageName\":").append(quote(profile.packageName)).append(',')
        sb.append("\"mode\":").append(quote(profile.performanceMode.id)).append(',')
        sb.append("\"touch\":{")
        sb.append("\"engineEnabled\":").append(profile.touchConfig.engineEnabled).append(',')
        sb.append("\"samplingRateHz\":").append(profile.touchConfig.samplingRateHz).append(',')
        sb.append("\"sensitivityMultiplier\":").append(profile.touchConfig.sensitivityMultiplier.toDouble()).append(',')
        sb.append("\"swipeAcceleration\":").append(profile.touchConfig.swipeAcceleration.toDouble()).append(',')
        sb.append("\"microAimSmoothing\":").append(profile.touchConfig.microAimSmoothing.toDouble()).append(',')
        sb.append("\"edgeDeadzoneDp\":").append(profile.touchConfig.edgeDeadzoneDp.toDouble()).append(',')
        sb.append("\"touchCurve\":").append(quote(profile.touchConfig.touchCurve.id))
        sb.append("},")
        sb.append("\"sens\":").append(profile.touchSensitivity.toDouble()).append(',')
        sb.append("\"dnd\":").append(profile.autoDndOnLaunch).append(',')
        sb.append("\"crosshair\":").append(quote(profile.crosshairStyle.id)).append(',')
        sb.append("\"resScale\":").append(quote(profile.resolutionScale.id)).append(',')
        sb.append("\"keymap\":[")
        profile.keymapNodes.forEachIndexed { idx, node ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            sb.append("\"id\":").append(quote(node.id)).append(',')
            sb.append("\"label\":").append(quote(node.label)).append(',')
            sb.append("\"x\":").append(node.xFraction.toDouble()).append(',')
            sb.append("\"y\":").append(node.yFraction.toDouble())
            sb.append('}')
        }
        sb.append("],")
        sb.append("\"macro\":").append(serializeMacroConfigJson(profile.macroConfig)).append(',')
        sb.append("\"sensiJson\":").append(quote(SensitivityJsonCodec.encodeToString(profile.sensitivityConfig))).append(',')
        sb.append("\"kmJson\":").append(quote(KeyboardMouseJsonCodec.encodeToString(profile.keyboardMouseConfig))).append(',')
        sb.append("\"kmProfilesJson\":").append(quote(KeyboardMouseJsonCodec.encodeProfilesToString(profile.keymapProfiles))).append(',')
        sb.append("\"activeKmProfileId\":").append(quote(profile.activeKeymapProfileId)).append(',')
        sb.append("\"graphics\":{")
        sb.append("\"mode\":").append(quote(profile.graphicsConfig.mode.id)).append(',')
        sb.append("\"textureDetail\":").append(quote(profile.graphicsConfig.textureDetail.id)).append(',')
        sb.append("\"sharpPixels\":").append(profile.graphicsConfig.sharpPixels).append(',')
        sb.append("\"lastAppliedAtMillis\":").append(profile.graphicsConfig.lastAppliedAtMillis).append(',')
        sb.append("\"lastAppliedDownscale\":").append(profile.graphicsConfig.lastAppliedDownscale.toDouble()).append(',')
        sb.append("\"lastAppliedGameMode\":").append(quote(profile.graphicsConfig.lastAppliedGameMode))
        sb.append("},")
        sb.append("\"launches\":").append(profile.launchCount)
        sb.append('}')
        return sb.toString()
    }

    fun parsePerGameProfile(pkg: String, obj: Map<*, *>): PerGameProfile {
        val nodesArr = obj["keymap"] as? List<*>
        val nodes = if (nodesArr != null && nodesArr.isNotEmpty()) {
            nodesArr.mapIndexedNotNull { idx, item ->
                val n = item as? Map<*, *> ?: return@mapIndexedNotNull null
                KeymapNode(
                    id = n.str("id", "btn_$idx"),
                    label = n.str("label", "BTN"),
                    xFraction = (n.num("x")?.toFloat() ?: 0.5f).coerceIn(0.05f, 0.95f),
                    yFraction = (n.num("y")?.toFloat() ?: 0.5f).coerceIn(0.05f, 0.95f)
                )
            }
        } else defaultKeymapNodes()

        val touchObj = obj["touch"] as? Map<*, *>
        val touchConfig = if (touchObj != null) {
            TouchConfig(
                engineEnabled = touchObj.bool("engineEnabled", true),
                samplingRateHz = touchObj.num("samplingRateHz")?.toInt() ?: 480,
                sensitivityMultiplier = touchObj.num("sensitivityMultiplier")?.toFloat() ?: 1.65f,
                swipeAcceleration = touchObj.num("swipeAcceleration")?.toFloat() ?: 0.58f,
                microAimSmoothing = touchObj.num("microAimSmoothing")?.toFloat() ?: 0.25f,
                edgeDeadzoneDp = touchObj.num("edgeDeadzoneDp")?.toFloat() ?: 8.0f,
                touchCurve = TouchCurve.fromId(touchObj.str("touchCurve", TouchCurve.PRO_FLICK.id))
            )
        } else TouchConfig()

        val legacyKm = KeyboardMouseJsonCodec.decode(obj.str("kmJson", ""))
        val kmProfilesRaw = obj.str("kmProfilesJson", "")
        val parsedProfiles = KeyboardMouseJsonCodec.decodeProfilesFromString(kmProfilesRaw)
        val (profiles, activeProfileId) = KeymapProfileHelper.ensureInitialized(
            profiles = parsedProfiles,
            activeProfileId = obj.str("activeKmProfileId", KeymapProfile.DEFAULT_PROFILE_ID),
            fallbackConfig = legacyKm
        )
        val effectiveKm = if (kmProfilesRaw.isBlank()) {
            legacyKm
        } else {
            profiles.firstOrNull { it.id == activeProfileId }?.config ?: legacyKm
        }

        val gfxObj = obj["graphics"] as? Map<*, *>
        val graphicsConfig = if (gfxObj != null) {
            GraphicsEngineConfig(
                mode = GraphicsMode.fromId(gfxObj.str("mode", GraphicsMode.ORIGINAL.id)),
                textureDetail = TextureDetail.fromId(gfxObj.str("textureDetail", TextureDetail.ASLI.id)),
                sharpPixels = gfxObj.bool("sharpPixels", false),
                lastAppliedAtMillis = gfxObj.num("lastAppliedAtMillis")?.toLong() ?: 0L,
                lastAppliedDownscale = (gfxObj.num("lastAppliedDownscale")?.toFloat() ?: 1.0f).coerceIn(0.35f, 1.0f),
                lastAppliedGameMode = gfxObj.str("lastAppliedGameMode", "standard")
            )
        } else GraphicsEngineConfig()

        return PerGameProfile(
            packageName = pkg,
            performanceMode = PerformanceMode.fromId(obj.str("mode", PerformanceMode.OVERDRIVE.id)),
            touchConfig = touchConfig,
            touchSensitivity = obj.num("sens")?.toFloat() ?: 1.75f,
            autoDndOnLaunch = obj.bool("dnd", true),
            crosshairStyle = CrosshairStyle.fromId(obj.str("crosshair", CrosshairStyle.OFF.id)),
            resolutionScale = ResolutionScale.fromId(obj.str("resScale", ResolutionScale.NATIVE.id)),
            keymapNodes = nodes,
            macroConfig = parseMacroConfigMap(obj["macro"] as? Map<*, *>),
            sensitivityConfig = SensitivityJsonCodec.decode(obj.str("sensiJson", "")),
            keyboardMouseConfig = effectiveKm,
            keymapProfiles = profiles,
            activeKeymapProfileId = activeProfileId,
            graphicsConfig = graphicsConfig,
            launchCount = obj.num("launches")?.toInt() ?: 0
        )
    }

    fun encodeProfileMap(map: Map<String, PerGameProfile>): String {
        val sb = StringBuilder()
        sb.append('{')
        var first = true
        map.forEach { (pkg, profile) ->
            if (pkg.isNotBlank()) {
                if (!first) sb.append(',')
                first = false
                sb.append(quote(pkg)).append(':').append(serializePerGameProfileJson(profile.copy(packageName = pkg)))
            }
        }
        sb.append('}')
        return sb.toString()
    }

    fun decodeProfileMap(rawJson: String?): Map<String, PerGameProfile> {
        val root = KeyboardMouseJsonCodec.parseJsonObjectOrNull(rawJson) ?: return emptyMap()
        val result = linkedMapOf<String, PerGameProfile>()
        root.forEach { (pkg, rawVal) ->
            val obj = rawVal as? Map<*, *> ?: return@forEach
            if (pkg.isNotBlank()) {
                result[pkg] = parsePerGameProfile(pkg, obj)
            }
        }
        return result
    }
}

class LvngPreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("app_language")
        val ACTIVE_MODE = stringPreferencesKey("active_mode")
        val TOUCH_ENGINE_ENABLED = booleanPreferencesKey("touch_engine_enabled")
        val TOUCH_SAMPLING_HZ = intPreferencesKey("touch_sampling_hz")
        val TOUCH_SENSITIVITY = floatPreferencesKey("touch_sensitivity")
        val SWIPE_ACCELERATION = floatPreferencesKey("swipe_acceleration")
        val MICRO_AIM_SMOOTHING = floatPreferencesKey("micro_aim_smoothing")
        val EDGE_DEADZONE_DP = floatPreferencesKey("edge_deadzone_dp")
        val TOUCH_CURVE = stringPreferencesKey("touch_curve")
        val ADDED_PACKAGES = stringSetPreferencesKey("added_packages")
        val GAME_TUNINGS_JSON = stringPreferencesKey("game_tunings_json")
        val GAME_PROFILES_JSON = stringPreferencesKey("game_profiles_json")
        val SELECTED_GAME_PKG = stringPreferencesKey("selected_game_pkg")
        val ACTIVATION_METHOD = stringPreferencesKey("activation_method")
        val NOVA_ADB_PAIRED = booleanPreferencesKey("nova_adb_paired")
        val SHOW_TOUCH_COORDS = booleanPreferencesKey("show_touch_coords")
        val SHOW_TOUCH_DOTS = booleanPreferencesKey("show_touch_dots")
        val MONITORING_INFO_VISIBLE = booleanPreferencesKey("monitoring_info_visible")
        val RESOLUTION_SCALE = stringPreferencesKey("resolution_scale")
        val ACTIVE_CROSSHAIR = stringPreferencesKey("active_crosshair")
        val MACRO_CONFIG_JSON = stringPreferencesKey("macro_config_json")
        val SENSITIVITY_CONFIG_JSON = stringPreferencesKey("sensitivity_config_json")
        val KEYBOARD_MOUSE_CONFIG_JSON = stringPreferencesKey("keyboard_mouse_config_json")
        val KEYMAP_PROFILES_JSON = stringPreferencesKey("keymap_profiles_json")
        val ACTIVE_KEYMAP_PROFILE_ID = stringPreferencesKey("active_keymap_profile_id")
        val DEVICE_UNIQUE_ID = stringPreferencesKey("device_unique_id")
        val LOGGED_IN_ACCOUNT_ID = stringPreferencesKey("logged_in_account_id")
        val LOGGED_IN_USER_ID = stringPreferencesKey("logged_in_user_id")
        val LOGGED_IN_USERNAME = stringPreferencesKey("logged_in_username")
        val LOGGED_IN_EXPIRES_AT = longPreferencesKey("logged_in_expires_at")
        val LOGGED_IN_ROLE = stringPreferencesKey("logged_in_role")
        val LOCAL_ACCOUNTS_JSON = stringPreferencesKey("local_accounts_json")
        val TOKEN_REQUESTS_JSON = stringPreferencesKey("token_requests_json")
    }

    val preferencesFlow: Flow<StoredPreferencesState> = context.lvngDataStore.data.map { prefs ->
        val tuningsJson = prefs[Keys.GAME_TUNINGS_JSON] ?: "{}"
        val parsedTunings = parseGameTunings(tuningsJson)
        val parsedGameProfiles = PerGameProfileStorageCodec.decodeProfileMap(prefs[Keys.GAME_PROFILES_JSON])
        val macroJson = prefs[Keys.MACRO_CONFIG_JSON]
        val legacyKm = KeyboardMouseJsonCodec.decode(prefs[Keys.KEYBOARD_MOUSE_CONFIG_JSON])
        val parsedProfiles = KeyboardMouseJsonCodec.decodeProfilesFromString(prefs[Keys.KEYMAP_PROFILES_JSON])
        val (profiles, activeProfileId) = KeymapProfileHelper.ensureInitialized(
            profiles = parsedProfiles,
            activeProfileId = prefs[Keys.ACTIVE_KEYMAP_PROFILE_ID],
            fallbackConfig = legacyKm
        )
        val effectiveKm = if (prefs[Keys.KEYMAP_PROFILES_JSON].isNullOrBlank()) {
            legacyKm
        } else {
            profiles.firstOrNull { it.id == activeProfileId }?.config ?: legacyKm
        }
        StoredPreferencesState(
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            activeMode = PerformanceMode.fromId(prefs[Keys.ACTIVE_MODE]),
            touchConfig = TouchConfig(
                engineEnabled = prefs[Keys.TOUCH_ENGINE_ENABLED] ?: true,
                samplingRateHz = prefs[Keys.TOUCH_SAMPLING_HZ] ?: 480,
                sensitivityMultiplier = prefs[Keys.TOUCH_SENSITIVITY] ?: 1.65f,
                swipeAcceleration = prefs[Keys.SWIPE_ACCELERATION] ?: 0.58f,
                microAimSmoothing = prefs[Keys.MICRO_AIM_SMOOTHING] ?: 0.25f,
                edgeDeadzoneDp = prefs[Keys.EDGE_DEADZONE_DP] ?: 8f,
                touchCurve = TouchCurve.fromId(prefs[Keys.TOUCH_CURVE])
            ),
            addedPackages = prefs[Keys.ADDED_PACKAGES] ?: emptySet(),
            gameTunings = parsedTunings,
            gameProfiles = parsedGameProfiles,
            selectedGamePackage = prefs[Keys.SELECTED_GAME_PKG],
            activationMethod = ActivationMethod.fromId(prefs[Keys.ACTIVATION_METHOD]),
            novaAdbPaired = prefs[Keys.NOVA_ADB_PAIRED] ?: false,
            showTouchCoordinates = prefs[Keys.SHOW_TOUCH_COORDS] ?: false,
            showTouchDots = prefs[Keys.SHOW_TOUCH_DOTS] ?: false,
            isMonitoringInfoVisible = prefs[Keys.MONITORING_INFO_VISIBLE] ?: false,
            resolutionScale = ResolutionScale.fromId(prefs[Keys.RESOLUTION_SCALE]),
            activeCrosshair = CrosshairStyle.fromId(prefs[Keys.ACTIVE_CROSSHAIR]),
            macroConfig = parseMacroConfig(macroJson),
            sensitivityConfig = SensitivityJsonCodec.decode(prefs[Keys.SENSITIVITY_CONFIG_JSON]),
            keyboardMouseConfig = effectiveKm,
            keymapProfiles = profiles,
            activeKeymapProfileId = activeProfileId,
            localDeviceId = prefs[Keys.DEVICE_UNIQUE_ID] ?: "",
            loggedInAccountId = prefs[Keys.LOGGED_IN_ACCOUNT_ID]?.takeIf { it.isNotBlank() },
            loggedInUserId = prefs[Keys.LOGGED_IN_USER_ID] ?: "",
            loggedInUsername = prefs[Keys.LOGGED_IN_USERNAME]?.takeIf { it.isNotBlank() },
            loggedInExpiresAtMillis = prefs[Keys.LOGGED_IN_EXPIRES_AT] ?: 0L,
            loggedInRole = AccountRole.fromId(prefs[Keys.LOGGED_IN_ROLE]),
            accounts = parseAccounts(prefs[Keys.LOCAL_ACCOUNTS_JSON]),
            tokenRequests = parseTokenRequests(prefs[Keys.TOKEN_REQUESTS_JSON])
        )
    }

    suspend fun getDeviceIdentity(): DeviceIdentity {
        val currentCached = context.lvngDataStore.data.first()[Keys.DEVICE_UNIQUE_ID]
        val legacyCached = currentCached?.takeIf { DeviceIdentityMatcher.isLegacyRandomFormat(it) }
        val rawAndroidId = DeviceIdentityMatcher.readAndroidId(context)
        val cleanAndroidId = DeviceIdentityMatcher.sanitizeAndroidId(rawAndroidId)
        val widevineHex = if (cleanAndroidId == null) {
            DeviceIdentityMatcher.readWidevineIdHex()
        } else {
            null
        }
        val legacyPrefix = DeviceIdentityMatcher.androidIdLegacyPrefix(rawAndroidId)

        var primary = DeviceIdentityMatcher.computeDeterministicDeviceId(
            androidIdRaw = rawAndroidId,
            widevineIdHex = widevineHex,
            fallbackPersistentId = currentCached
        )

        if (primary.length < 6) {
            primary = "lvngf_${UUID.randomUUID().toString().replace("-", "").take(32)}"
            context.lvngDataStore.edit { it[Keys.DEVICE_UNIQUE_ID] = primary }
        } else if (legacyCached == null && currentCached != primary) {
            context.lvngDataStore.edit { it[Keys.DEVICE_UNIQUE_ID] = primary }
        }

        return DeviceIdentity(
            primaryDeviceId = primary,
            legacyCachedDeviceId = legacyCached,
            legacyAndroidIdPrefix = legacyPrefix
        )
    }

    suspend fun getOrCreateDeviceId(): String = getDeviceIdentity().primaryDeviceId

    suspend fun saveLoginSession(
        accountId: String,
        userId: String,
        username: String,
        expiresAtMillis: Long,
        role: AccountRole = AccountRole.REGULAR
    ) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.LOGGED_IN_ACCOUNT_ID] = accountId
            prefs[Keys.LOGGED_IN_USER_ID] = userId
            prefs[Keys.LOGGED_IN_USERNAME] = username
            prefs[Keys.LOGGED_IN_EXPIRES_AT] = expiresAtMillis
            prefs[Keys.LOGGED_IN_ROLE] = role.id
        }
    }

    suspend fun clearLoginSession() {
        context.lvngDataStore.edit { prefs ->
            prefs.remove(Keys.LOGGED_IN_ACCOUNT_ID)
            prefs.remove(Keys.LOGGED_IN_USER_ID)
            prefs.remove(Keys.LOGGED_IN_USERNAME)
            prefs.remove(Keys.LOGGED_IN_EXPIRES_AT)
            prefs.remove(Keys.LOGGED_IN_ROLE)
        }
    }

    suspend fun readAccountsSnapshot(): List<LicenseAccount> {
        val raw = context.lvngDataStore.data.first()[Keys.LOCAL_ACCOUNTS_JSON]
        return parseAccounts(raw)
    }

    suspend fun saveAccounts(accounts: List<LicenseAccount>) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.LOCAL_ACCOUNTS_JSON] = serializeAccounts(accounts)
        }
    }

    suspend fun readTokenRequestsSnapshot(): List<TokenRequestItem> {
        val raw = context.lvngDataStore.data.first()[Keys.TOKEN_REQUESTS_JSON]
        return parseTokenRequests(raw)
    }

    suspend fun saveTokenRequests(requests: List<TokenRequestItem>) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.TOKEN_REQUESTS_JSON] = serializeTokenRequests(requests)
        }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.lvngDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setActiveMode(mode: PerformanceMode) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_MODE] = mode.id
            prefs[Keys.TOUCH_SAMPLING_HZ] = mode.touchPollHz
        }
    }

    suspend fun updateTouchConfig(config: TouchConfig) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.TOUCH_ENGINE_ENABLED] = config.engineEnabled
            prefs[Keys.TOUCH_SAMPLING_HZ] = config.samplingRateHz
            prefs[Keys.TOUCH_SENSITIVITY] = config.sensitivityMultiplier
            prefs[Keys.SWIPE_ACCELERATION] = config.swipeAcceleration
            prefs[Keys.MICRO_AIM_SMOOTHING] = config.microAimSmoothing
            prefs[Keys.EDGE_DEADZONE_DP] = config.edgeDeadzoneDp
            prefs[Keys.TOUCH_CURVE] = config.touchCurve.id
        }
    }

    suspend fun addGamePackage(packageName: String) {
        context.lvngDataStore.edit { prefs ->
            val current = prefs[Keys.ADDED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            current.add(packageName)
            prefs[Keys.ADDED_PACKAGES] = current
            prefs[Keys.SELECTED_GAME_PKG] = packageName
        }
    }

    suspend fun removeGamePackage(packageName: String) {
        context.lvngDataStore.edit { prefs ->
            val current = prefs[Keys.ADDED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            current.remove(packageName)
            prefs[Keys.ADDED_PACKAGES] = current
            if (prefs[Keys.SELECTED_GAME_PKG] == packageName) {
                prefs[Keys.SELECTED_GAME_PKG] = current.firstOrNull() ?: ""
            }
        }
    }

    suspend fun setSelectedGame(packageName: String) {
        context.lvngDataStore.edit { it[Keys.SELECTED_GAME_PKG] = packageName }
    }

    suspend fun saveGameTuning(packageName: String, tuning: StoredGameTuning) {
        context.lvngDataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[Keys.GAME_TUNINGS_JSON] ?: "{}") }
                .getOrElse { JSONObject() }
            root.put(packageName, serializeTuning(tuning))
            prefs[Keys.GAME_TUNINGS_JSON] = root.toString()
        }
    }

    suspend fun incrementLaunchCount(packageName: String) {
        context.lvngDataStore.edit { prefs ->
            val root = runCatching { JSONObject(prefs[Keys.GAME_TUNINGS_JSON] ?: "{}") }
                .getOrElse { JSONObject() }
            val existing = root.optJSONObject(packageName) ?: JSONObject()
            val launches = existing.optInt("launches", 0) + 1
            existing.put("launches", launches)
            root.put(packageName, existing)
            prefs[Keys.GAME_TUNINGS_JSON] = root.toString()
        }
    }

    suspend fun setActivationMethod(method: ActivationMethod) {
        context.lvngDataStore.edit { it[Keys.ACTIVATION_METHOD] = method.id }
    }

    suspend fun setNovaAdbPaired(paired: Boolean) {
        context.lvngDataStore.edit { it[Keys.NOVA_ADB_PAIRED] = paired }
    }

    suspend fun setShowTouchCoordinates(enabled: Boolean) {
        context.lvngDataStore.edit { it[Keys.SHOW_TOUCH_COORDS] = enabled }
    }

    suspend fun setShowTouchDots(enabled: Boolean) {
        context.lvngDataStore.edit { it[Keys.SHOW_TOUCH_DOTS] = enabled }
    }

    suspend fun setMonitoringInfoVisible(visible: Boolean) {
        context.lvngDataStore.edit { it[Keys.MONITORING_INFO_VISIBLE] = visible }
    }

    suspend fun setResolutionScale(scale: ResolutionScale) {
        context.lvngDataStore.edit { it[Keys.RESOLUTION_SCALE] = scale.id }
    }

    suspend fun setCrosshairStyle(style: CrosshairStyle) {
        context.lvngDataStore.edit { it[Keys.ACTIVE_CROSSHAIR] = style.id }
    }

    suspend fun loadProfileForGame(packageName: String): PerGameProfile {
        val state = preferencesFlow.first()
        return state.profileFor(packageName)
    }

    suspend fun updateProfileForGame(
        packageName: String,
        transform: (PerGameProfile) -> PerGameProfile
    ) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) return
        context.lvngDataStore.edit { prefs ->
            val currentMap = PerGameProfileStorageCodec.decodeProfileMap(prefs[Keys.GAME_PROFILES_JSON]).toMutableMap()
            val tunings = parseGameTunings(prefs[Keys.GAME_TUNINGS_JSON] ?: "{}")
            val seed = currentMap[cleanPkg] ?: tunings[cleanPkg]?.let { t ->
                PerGameProfile(
                    packageName = cleanPkg,
                    performanceMode = t.performanceMode,
                    touchSensitivity = t.touchSensitivity,
                    autoDndOnLaunch = t.autoDndOnLaunch,
                    crosshairStyle = t.crosshairStyle,
                    keymapNodes = t.keymapNodes,
                    launchCount = t.launchCount
                )
            } ?: PerGameProfile(packageName = cleanPkg)
            val updated = transform(seed).copy(packageName = cleanPkg)
            currentMap[cleanPkg] = updated
            prefs[Keys.GAME_PROFILES_JSON] = PerGameProfileStorageCodec.encodeProfileMap(currentMap)

            val tuningsRoot = runCatching { JSONObject(prefs[Keys.GAME_TUNINGS_JSON] ?: "{}") }.getOrElse { JSONObject() }
            tuningsRoot.put(
                cleanPkg,
                serializeTuning(
                    StoredGameTuning(
                        performanceMode = updated.performanceMode,
                        touchSensitivity = updated.touchSensitivity,
                        autoDndOnLaunch = updated.autoDndOnLaunch,
                        crosshairStyle = updated.crosshairStyle,
                        keymapNodes = updated.keymapNodes,
                        launchCount = updated.launchCount
                    )
                )
            )
            prefs[Keys.GAME_TUNINGS_JSON] = tuningsRoot.toString()
        }
    }

    suspend fun saveMacroConfigForGame(packageName: String, config: MacroConfig) {
        updateProfileForGame(packageName) { it.copy(macroConfig = config) }
    }

    suspend fun saveSensitivityConfigForGame(packageName: String, config: SensitivityConfig) {
        updateProfileForGame(packageName) { it.copy(sensitivityConfig = config) }
    }

    suspend fun saveKeymapProfilesStateForGame(
        packageName: String,
        profiles: List<KeymapProfile>,
        activeProfileId: String,
        activeConfig: KeyboardMouseConfig
    ) {
        val (ensured, resolvedId) = KeymapProfileHelper.ensureInitialized(profiles, activeProfileId, activeConfig)
        updateProfileForGame(packageName) {
            it.copy(
                keymapProfiles = ensured,
                activeKeymapProfileId = resolvedId,
                keyboardMouseConfig = activeConfig
            )
        }
    }

    suspend fun saveGraphicsConfigForGame(packageName: String, config: GraphicsEngineConfig) {
        updateProfileForGame(packageName) { it.copy(graphicsConfig = config) }
    }

    suspend fun setPerformanceModeForGame(packageName: String, mode: PerformanceMode) {
        updateProfileForGame(packageName) {
            it.copy(
                performanceMode = mode,
                touchConfig = it.touchConfig.copy(samplingRateHz = mode.touchPollHz)
            )
        }
    }

    suspend fun setCrosshairStyleForGame(packageName: String, style: CrosshairStyle) {
        updateProfileForGame(packageName) { it.copy(crosshairStyle = style) }
    }

    suspend fun setResolutionScaleForGame(packageName: String, scale: ResolutionScale) {
        updateProfileForGame(packageName) { it.copy(resolutionScale = scale) }
    }

    suspend fun setTouchConfigForGame(packageName: String, config: TouchConfig) {
        updateProfileForGame(packageName) {
            it.copy(
                touchConfig = config,
                touchSensitivity = config.sensitivityMultiplier
            )
        }
    }

    suspend fun saveMacroConfig(config: MacroConfig) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.MACRO_CONFIG_JSON] = PerGameProfileStorageCodec.serializeMacroConfigJson(config)
        }
    }

    suspend fun saveSensitivityConfig(config: SensitivityConfig) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.SENSITIVITY_CONFIG_JSON] = SensitivityJsonCodec.encodeToString(config)
        }
    }

    suspend fun saveKeyboardMouseConfig(config: KeyboardMouseConfig) {
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.KEYBOARD_MOUSE_CONFIG_JSON] = KeyboardMouseJsonCodec.encodeToString(config)
            val existingProfiles = KeyboardMouseJsonCodec.decodeProfilesFromString(prefs[Keys.KEYMAP_PROFILES_JSON])
            val (updatedProfiles, activeId) = KeymapProfileHelper.upsertConfig(
                profiles = existingProfiles,
                activeProfileId = prefs[Keys.ACTIVE_KEYMAP_PROFILE_ID] ?: KeymapProfile.DEFAULT_PROFILE_ID,
                config = config
            )
            prefs[Keys.KEYMAP_PROFILES_JSON] = KeyboardMouseJsonCodec.encodeProfilesToString(updatedProfiles)
            prefs[Keys.ACTIVE_KEYMAP_PROFILE_ID] = activeId
        }
    }

    suspend fun saveKeymapProfilesState(
        profiles: List<KeymapProfile>,
        activeProfileId: String,
        activeConfig: KeyboardMouseConfig
    ) {
        context.lvngDataStore.edit { prefs ->
            val (ensured, resolvedId) = KeymapProfileHelper.ensureInitialized(profiles, activeProfileId, activeConfig)
            prefs[Keys.KEYMAP_PROFILES_JSON] = KeyboardMouseJsonCodec.encodeProfilesToString(ensured)
            prefs[Keys.ACTIVE_KEYMAP_PROFILE_ID] = resolvedId
            prefs[Keys.KEYBOARD_MOUSE_CONFIG_JSON] = KeyboardMouseJsonCodec.encodeToString(activeConfig)
        }
    }

    suspend fun exportMappingsJson(): String {
        val prefs = context.lvngDataStore.data.first()
        return prefs[Keys.GAME_TUNINGS_JSON] ?: "{}"
    }

    suspend fun importMappingsJson(rawJson: String): Boolean {
        val parsed = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        context.lvngDataStore.edit { prefs ->
            prefs[Keys.GAME_TUNINGS_JSON] = parsed.toString()
        }
        return true
    }

    private fun parseMacroConfig(jsonStr: String?): MacroConfig =
        PerGameProfileStorageCodec.parseMacroConfig(jsonStr)

    private fun serializeTuning(tuning: StoredGameTuning): JSONObject {
        val nodesArray = JSONArray()
        tuning.keymapNodes.forEach { node ->
            nodesArray.put(
                JSONObject().apply {
                    put("id", node.id)
                    put("label", node.label)
                    put("x", node.xFraction.toDouble())
                    put("y", node.yFraction.toDouble())
                }
            )
        }
        return JSONObject().apply {
            put("mode", tuning.performanceMode.id)
            put("sens", tuning.touchSensitivity.toDouble())
            put("dnd", tuning.autoDndOnLaunch)
            put("crosshair", tuning.crosshairStyle.id)
            put("launches", tuning.launchCount)
            put("keymap", nodesArray)
        }
    }

    private fun parseGameTunings(jsonStr: String): Map<String, StoredGameTuning> {
        val result = mutableMapOf<String, StoredGameTuning>()
        runCatching {
            val root = JSONObject(jsonStr)
            val keys = root.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val obj = root.optJSONObject(pkg) ?: continue
                val nodesArr = obj.optJSONArray("keymap")
                val nodes = if (nodesArr != null && nodesArr.length() > 0) {
                    (0 until nodesArr.length()).mapNotNull { idx ->
                        val n = nodesArr.optJSONObject(idx) ?: return@mapNotNull null
                        KeymapNode(
                            id = n.optString("id", "btn_$idx"),
                            label = n.optString("label", "BTN"),
                            xFraction = n.optDouble("x", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                            yFraction = n.optDouble("y", 0.5).toFloat().coerceIn(0.05f, 0.95f)
                        )
                    }
                } else defaultKeymapNodes()

                result[pkg] = StoredGameTuning(
                    performanceMode = PerformanceMode.fromId(obj.optString("mode", PerformanceMode.OVERDRIVE.id)),
                    touchSensitivity = obj.optDouble("sens", 1.75).toFloat(),
                    autoDndOnLaunch = obj.optBoolean("dnd", true),
                    crosshairStyle = CrosshairStyle.fromId(obj.optString("crosshair", CrosshairStyle.OFF.id)),
                    keymapNodes = nodes,
                    launchCount = obj.optInt("launches", 0)
                )
            }
        }
        return result
    }

    private fun serializeAccounts(accounts: List<LicenseAccount>): String {
        val arr = JSONArray()
        accounts.forEach { acc ->
            arr.put(
                JSONObject().apply {
                    put("id", acc.id)
                    put("userId", acc.userId)
                    put("username", acc.username)
                    put("passwordHash", acc.passwordHash)
                    put("durationType", acc.durationType)
                    put("durationDays", acc.durationDays)
                    put("expiresAtMillis", acc.expiresAtMillis)
                    put("boundDeviceId", acc.boundDeviceId)
                    put("boundDeviceName", acc.boundDeviceName)
                    put("role", acc.role)
                    put("tokens", acc.tokens)
                    put("createdAtMillis", acc.createdAtMillis)
                    put("updatedAtMillis", acc.updatedAtMillis)
                }
            )
        }
        return arr.toString()
    }

    private fun parseAccounts(raw: String?): List<LicenseAccount> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = o.optString("id", "").trim()
                if (id.isBlank()) return@mapNotNull null
                LicenseAccount(
                    id = id,
                    userId = o.optString("userId", ""),
                    username = o.optString("username", id),
                    passwordHash = o.optString("passwordHash", ""),
                    durationType = o.optString("durationType", com.example.model.AccountDurationOption.LIFETIME.id),
                    durationDays = o.optLong("durationDays", -1L),
                    expiresAtMillis = o.optLong("expiresAtMillis", -1L),
                    boundDeviceId = o.optString("boundDeviceId", ""),
                    boundDeviceName = o.optString("boundDeviceName", ""),
                    role = o.optString("role", AccountRole.REGULAR.id),
                    tokens = o.optInt("tokens", 0).coerceAtLeast(0),
                    createdAtMillis = o.optLong("createdAtMillis", 0L),
                    updatedAtMillis = o.optLong("updatedAtMillis", 0L)
                )
            }
        }.getOrElse { emptyList() }
    }

    private fun serializeTokenRequests(requests: List<TokenRequestItem>): String {
        val arr = JSONArray()
        requests.forEach { req ->
            arr.put(
                JSONObject().apply {
                    put("id", req.id)
                    put("accountId", req.accountId)
                    put("userId", req.userId)
                    put("username", req.username)
                    put("requestedTokens", req.requestedTokens)
                    put("createdAtMillis", req.createdAtMillis)
                }
            )
        }
        return arr.toString()
    }

    private fun parseTokenRequests(raw: String?): List<TokenRequestItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val o = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = o.optString("id", "").trim()
                if (id.isBlank()) return@mapNotNull null
                TokenRequestItem(
                    id = id,
                    accountId = o.optString("accountId", ""),
                    userId = o.optString("userId", ""),
                    username = o.optString("username", ""),
                    requestedTokens = o.optInt("requestedTokens", 0).coerceAtLeast(1),
                    createdAtMillis = o.optLong("createdAtMillis", 0L)
                )
            }
        }.getOrElse { emptyList() }
    }
}
