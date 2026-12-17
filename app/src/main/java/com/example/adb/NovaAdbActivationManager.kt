package com.example.adb

import android.content.Context
import android.util.Log
import com.example.data.LvngPreferencesRepository
import com.example.model.ActivationMethod
import com.example.model.NovaAdbPhase
import com.example.model.NovaAdbStatus
import com.example.shizuku.LvngShizukuManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

/**
 * Coordinates standalone Wireless Debugging ("Via Nova Touch") pairing & privileged shell startup
 * directly inside Nova Touch without requiring Shizuku or a PC:
 * 1. Discovery (`_adb-tls-pairing._tcp.`) + foreground notification (`Mencari layanan pairing`)
 * 2. Found notification + direct action (`Masukkan kode pairing`)
 * 3. Real TLS 1.3 + EKM (`adb-label`) + BoringSSL SPAKE2 + AES-128-GCM + PeerInfo handshake
 * 4. Post-pairing `_adb-tls-connect._tcp.` mutual-TLS ADB connection -> `LvngAdbBootstrap` in `uid 2000`
 */
object NovaAdbActivationManager {

    private const val TAG = "NovaAdbActivation"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()

    private val _status = MutableStateFlow(NovaAdbStatus())
    val status: StateFlow<NovaAdbStatus> = _status.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var prefsRepo: LvngPreferencesRepository? = null

    @Volatile
    private var keyManager: AdbKeyManager? = null

    @Volatile
    private var adbClient: AdbClient? = null

    @Volatile
    private var mdnsDiscovery: AdbMdnsDiscovery? = null

    @Volatile
    private var initialized = false

    private var pairingMonitorJob: Job? = null
    private var persistentShellJob: Job? = null

    @Synchronized
    fun init(context: Context, preferencesRepository: LvngPreferencesRepository? = null) {
        val ctx = context.applicationContext
        if (preferencesRepository != null) {
            prefsRepo = preferencesRepository
        }
        if (initialized) return
        initialized = true
        appContext = ctx
        val km = AdbKeyManager(ctx)
        keyManager = km
        adbClient = AdbClient(km)
        mdnsDiscovery = AdbMdnsDiscovery(ctx)

        scope.launch {
            val pairedSaved = runCatching {
                prefsRepo?.preferencesFlow?.first()?.novaAdbPaired ?: false
            }.getOrDefault(false)
            val wirelessOn = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
            val binderAlive = wirelessOn && LvngShizukuManager.isAdbServiceAlive()
            val adbAlive = wirelessOn && (adbClient?.isConnected() == true)
            _status.update {
                it.copy(
                    isWirelessDebuggingEnabled = wirelessOn,
                    isPairingSucceeded = pairedSaved,
                    isAdbConnected = adbAlive,
                    isServiceActive = binderAlive
                )
            }
        }

        scope.launch {
            LvngShizukuManager.adbServiceAlive.collect { alive ->
                val ctxNow = appContext ?: return@collect
                val wirelessOn = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctxNow)
                val adbAlive = wirelessOn && (adbClient?.isConnected() == true)
                _status.update { current ->
                    val activeNow = alive && wirelessOn
                    current.copy(
                        isWirelessDebuggingEnabled = wirelessOn,
                        isAdbConnected = adbAlive,
                        isServiceActive = activeNow,
                        phase = when {
                            activeNow -> NovaAdbPhase.ACTIVE
                            current.phase == NovaAdbPhase.ACTIVE -> NovaAdbPhase.IDLE
                            else -> current.phase
                        }
                    )
                }
            }
        }
    }

    fun startPairingDiscovery() {
        val ctx = appContext ?: return
        val discovery = mdnsDiscovery ?: return

        pairingMonitorJob?.cancel()
        val wirelessOn = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
        _status.update {
            it.copy(
                isWirelessDebuggingEnabled = wirelessOn,
                isPairingSearching = true,
                isPairingServiceFound = false,
                pairingHost = null,
                pairingPort = 0,
                phase = NovaAdbPhase.SEARCHING_PAIRING,
                lastError = null,
                statusDetail = if (wirelessOn) {
                    "Mencari layanan pairing Wireless Debugging..."
                } else {
                    "Buka Opsi Developer > aktifkan Wireless Debugging > ketuk Pasangkan dengan kode pairing"
                }
            )
        }

        AdbPairingService.startPairingSearching(ctx)

        val started = discovery.startPairingDiscovery(object : AdbMdnsDiscovery.PairingDiscoveryCallback {
            override fun onServiceFound(endpoint: AdbMdnsDiscovery.DiscoveredEndpoint) {
                Log.i(TAG, "Pairing service found: ${endpoint.host}:${endpoint.port}")
                _status.update {
                    it.copy(
                        isWirelessDebuggingEnabled = true,
                        isPairingServiceFound = true,
                        pairingHost = endpoint.host,
                        pairingPort = endpoint.port,
                        phase = NovaAdbPhase.PAIRING_FOUND,
                        lastError = null,
                        statusDetail = "Layanan pairing ditemukan (${endpoint.host}:${endpoint.port})"
                    )
                }
                AdbPairingService.notifyPairingFound(ctx, endpoint.host, endpoint.port)
            }

            override fun onServiceLost(serviceName: String) {
                val snap = _status.value
                if (snap.phase != NovaAdbPhase.PAIRING_IN_PROGRESS &&
                    snap.isPairingSearching &&
                    snap.isPairingServiceFound
                ) {
                    val wirelessNow = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
                    _status.update {
                        it.copy(
                            isWirelessDebuggingEnabled = wirelessNow,
                            isPairingServiceFound = false,
                            pairingHost = null,
                            pairingPort = 0,
                            phase = NovaAdbPhase.SEARCHING_PAIRING,
                            statusDetail = "Mencari layanan pairing..."
                        )
                    }
                    AdbPairingService.startPairingSearching(ctx)
                }
            }

            override fun onError(errorCode: Int, message: String) {
                _status.update {
                    it.copy(
                        isPairingSearching = false,
                        phase = NovaAdbPhase.ERROR,
                        lastError = message,
                        statusDetail = message
                    )
                }
                AdbPairingService.stop(ctx)
            }
        })

        if (!started) return

        // Poll Wireless Debugging toggle every 1.2s while searching so UI status updates live
        pairingMonitorJob = scope.launch {
            while (_status.value.isPairingSearching) {
                val wirelessNow = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
                if (_status.value.isWirelessDebuggingEnabled != wirelessNow) {
                    _status.update { it.copy(isWirelessDebuggingEnabled = wirelessNow) }
                }
                delay(1_200L)
            }
        }
    }

    fun stopPairingDiscovery() {
        pairingMonitorJob?.cancel()
        pairingMonitorJob = null
        mdnsDiscovery?.stopPairingDiscovery()
        _status.update { current ->
            val keepServiceNotif = current.isAdbConnected && current.isServiceActive
            if (!keepServiceNotif) {
                appContext?.let { AdbPairingService.stop(it) }
            }
            current.copy(
                isPairingSearching = false,
                isPairingServiceFound = false,
                pairingHost = null,
                pairingPort = 0,
                phase = if (current.isServiceActive) NovaAdbPhase.ACTIVE else NovaAdbPhase.IDLE
            )
        }
    }

    fun submitPairingCode(rawCode: String) {
        val ctx = appContext ?: return
        val km = keyManager ?: return
        val code = rawCode.trim()

        if (code.length != 6 || !code.all { it.isDigit() }) {
            _status.update {
                it.copy(
                    phase = NovaAdbPhase.PAIRING_FAILED,
                    lastError = "Kode pairing harus 6 digit angka."
                )
            }
            return
        }

        val snap = _status.value
        val host = snap.pairingHost
        val port = snap.pairingPort
        if (host.isNullOrBlank() || port <= 0) {
            _status.update {
                it.copy(
                    phase = NovaAdbPhase.PAIRING_FAILED,
                    lastError = "Layanan pairing belum ditemukan. Buka Opsi Developer > Wireless Debugging > Pasangkan perangkat dengan kode pairing."
                )
            }
            return
        }

        scope.launch {
            _status.update {
                it.copy(
                    phase = NovaAdbPhase.PAIRING_IN_PROGRESS,
                    lastError = null,
                    statusDetail = "Menjalankan pairing TLS & SPAKE2 ke $host:$port..."
                )
            }

            val outcome: AdbPairingProtocol.PairingResult = try {
                km.openTlsConnection(host, port, connectTimeoutMs = 8_000, soTimeoutMs = 12_000).use { sock ->
                    val ekm = AdbKeyManager.exportPairingKeyingMaterial(sock)
                    val identity = km.getOrCreateIdentity()
                    AdbPairingProtocol.performPairingExchange(
                        input = sock.inputStream,
                        output = sock.outputStream,
                        pairingCode = code,
                        keyingMaterial = ekm,
                        adbPublicKeyPayload = identity.adbPublicKeyPayload
                    )
                }
            } catch (e: SocketTimeoutException) {
                AdbPairingProtocol.PairingResult.ProtocolError("Timeout menghubungi layanan pairing ($host:$port).")
            } catch (e: ConnectException) {
                AdbPairingProtocol.PairingResult.ProtocolError("Port pairing ditutup. Buka ulang 'Pasangkan dengan kode pairing' di Opsi Developer.")
            } catch (t: Throwable) {
                Log.w(TAG, "Pairing TLS/exchange failed", t)
                AdbPairingProtocol.PairingResult.ProtocolError(
                    t.localizedMessage ?: "Gagal pairing ke $host:$port"
                )
            }

            when (outcome) {
                is AdbPairingProtocol.PairingResult.Success -> {
                    pairingMonitorJob?.cancel()
                    mdnsDiscovery?.stopPairingDiscovery()
                    runCatching { prefsRepo?.setNovaAdbPaired(true) }
                    _status.update {
                        it.copy(
                            isWirelessDebuggingEnabled = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx),
                            isPairingSearching = false,
                            isPairingServiceFound = false,
                            pairingHost = null,
                            pairingPort = 0,
                            isPairingSucceeded = true,
                            phase = NovaAdbPhase.PAIRING_SUCCEEDED_CONNECTING,
                            lastError = null,
                            statusDetail = "Pairing berhasil! Menghubungkan ke ADB..."
                        )
                    }
                    AdbPairingService.notifyPairingSuccess(ctx)
                    connectAndStartServiceInternal()
                }
                is AdbPairingProtocol.PairingResult.InvalidCode -> {
                    _status.update {
                        it.copy(
                            phase = NovaAdbPhase.PAIRING_FAILED,
                            lastError = outcome.detail,
                            statusDetail = outcome.detail
                        )
                    }
                }
                is AdbPairingProtocol.PairingResult.ProtocolError -> {
                    _status.update {
                        it.copy(
                            isPairingServiceFound = false,
                            pairingHost = null,
                            pairingPort = 0,
                            phase = NovaAdbPhase.PAIRING_FAILED,
                            lastError = outcome.detail,
                            statusDetail = outcome.detail
                        )
                    }
                    if (_status.value.isPairingSearching) {
                        AdbPairingService.startPairingSearching(ctx)
                    }
                }
            }
        }
    }

    fun connectAndStartService() {
        scope.launch {
            connectAndStartServiceInternal()
        }
    }

    private suspend fun connectAndStartServiceInternal() {
        connectMutex.withLock {
            val ctx = appContext ?: return
            val client = adbClient ?: return
            val discovery = mdnsDiscovery ?: return

            val wirelessOn = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
            if (!wirelessOn) {
                client.close()
                LvngShizukuManager.clearAdbInputBinder()
                _status.update {
                    it.copy(
                        isWirelessDebuggingEnabled = false,
                        isAdbConnected = false,
                        adbConnectHost = null,
                        adbConnectPort = 0,
                        isServiceActive = false,
                        phase = NovaAdbPhase.ERROR,
                        lastError = "Wireless Debugging tidak aktif. Aktifkan di Opsi Developer terlebih dahulu.",
                        statusDetail = "Wireless Debugging tidak aktif"
                    )
                }
                return
            }

            // Already connected & binder alive? Verify ping and ensure preference is synced
            if (client.isConnected() && LvngShizukuManager.isAdbServiceAlive()) {
                _status.update {
                    it.copy(
                        isWirelessDebuggingEnabled = true,
                        isAdbConnected = true,
                        isServiceActive = true,
                        phase = NovaAdbPhase.ACTIVE,
                        lastError = null,
                        statusDetail = "Layanan Nova Touch aktif"
                    )
                }
                return
            }

            _status.update {
                it.copy(
                    isWirelessDebuggingEnabled = true,
                    phase = NovaAdbPhase.PAIRING_SUCCEEDED_CONNECTING,
                    lastError = null,
                    statusDetail = "Mencari port koneksi Wireless Debugging (_adb-tls-connect._tcp)..."
                )
            }

            // Always discover _adb-tls-connect._tcp. separately; NEVER reuse pairing port
            val connectEndpoint = discovery.discoverConnectEndpoint(timeoutMs = 7_500L)
            if (connectEndpoint == null) {
                _status.update {
                    it.copy(
                        isAdbConnected = false,
                        adbConnectHost = null,
                        adbConnectPort = 0,
                        isServiceActive = false,
                        phase = NovaAdbPhase.ERROR,
                        lastError = "Layanan koneksi ADB tidak ditemukan. Pastikan Wireless Debugging aktif.",
                        statusDetail = "Port koneksi ADB tidak ditemukan"
                    )
                }
                return
            }

            val connectBanner = try {
                client.connect(connectEndpoint.host, connectEndpoint.port)
            } catch (sec: SecurityException) {
                runCatching { prefsRepo?.setNovaAdbPaired(false) }
                client.close()
                LvngShizukuManager.clearAdbInputBinder()
                _status.update {
                    it.copy(
                        isPairingSucceeded = false,
                        isAdbConnected = false,
                        adbConnectHost = null,
                        adbConnectPort = 0,
                        isServiceActive = false,
                        phase = NovaAdbPhase.ERROR,
                        lastError = sec.message ?: "Perangkat belum ter-pairing dengan kunci ADB Nova Touch.",
                        statusDetail = "Perlu pairing ulang"
                    )
                }
                return
            } catch (t: Throwable) {
                Log.w(TAG, "ADB TLS connect failed", t)
                client.close()
                _status.update {
                    it.copy(
                        isAdbConnected = false,
                        adbConnectHost = null,
                        adbConnectPort = 0,
                        isServiceActive = false,
                        phase = NovaAdbPhase.ERROR,
                        lastError = "Gagal terhubung ke ADB (${connectEndpoint.host}:${connectEndpoint.port}): ${t.message}",
                        statusDetail = "Koneksi ADB terputus"
                    )
                }
                return
            }

            Log.i(TAG, "ADB CNXN established to ${connectEndpoint.host}:${connectEndpoint.port} banner=$connectBanner")
            runCatching { prefsRepo?.setNovaAdbPaired(true) }
            _status.update {
                it.copy(
                    isWirelessDebuggingEnabled = true,
                    isPairingSucceeded = true,
                    isAdbConnected = true,
                    adbConnectHost = connectEndpoint.host,
                    adbConnectPort = connectEndpoint.port,
                    phase = NovaAdbPhase.CONNECTED_STARTING_SERVICE,
                    lastError = null,
                    statusDetail = "ADB terhubung (${connectEndpoint.host}:${connectEndpoint.port}), menjalankan layanan Nova Touch..."
                )
            }

            if (LvngShizukuManager.isAdbServiceAlive()) {
                finalizeActiveService(ctx, connectEndpoint)
                return
            }

            persistentShellJob?.cancel()
            LvngAdbBinderProvider.clearPendingLaunch()
            val (nonce, binderDeferred) = LvngAdbBinderProvider.prepareLaunchNonce()
            val apkPath = ctx.applicationInfo.sourceDir
            val authority = LvngAdbBinderProvider.authorityFor(ctx.packageName)
            val shellCmd = "CLASSPATH='$apkPath' app_process /system/bin com.example.adb.LvngAdbBootstrap '$nonce' '${ctx.packageName}' '$authority' 2>&1"

            persistentShellJob = scope.launch {
                try {
                    client.openPersistentShell(shellCmd) { line ->
                        Log.d(TAG, "[shell] $line")
                        if (line.startsWith("LVNG_ADB_ERR:")) {
                            val errDetail = line.removePrefix("LVNG_ADB_ERR:").trim()
                            binderDeferred.completeExceptionally(
                                IllegalStateException("Bootstrap shell gagal: $errDetail")
                            )
                        }
                    }
                } catch (_: CancellationException) {
                    // Explicit disconnect
                } catch (io: IOException) {
                    Log.w(TAG, "Persistent ADB shell disconnected: ${io.message}")
                } catch (t: Throwable) {
                    Log.w(TAG, "Persistent ADB shell terminated", t)
                } finally {
                    LvngAdbBinderProvider.clearPendingLaunch()
                    client.close()
                    LvngShizukuManager.clearAdbInputBinder()
                    val wirelessStillOn = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
                    _status.update {
                        it.copy(
                            isWirelessDebuggingEnabled = wirelessStillOn,
                            isAdbConnected = false,
                            adbConnectHost = null,
                            adbConnectPort = 0,
                            isServiceActive = false,
                            phase = if (it.phase == NovaAdbPhase.ACTIVE || it.phase == NovaAdbPhase.CONNECTED_STARTING_SERVICE) {
                                NovaAdbPhase.IDLE
                            } else {
                                it.phase
                            },
                            statusDetail = "Koneksi ADB terputus"
                        )
                    }
                }
            }

            val binderResult = runCatching {
                withTimeoutOrNull(8_500L) {
                    binderDeferred.await()
                }
            }

            val receivedBinder = binderResult.getOrNull()
            if (receivedBinder != null && LvngShizukuManager.isAdbServiceAlive()) {
                finalizeActiveService(ctx, connectEndpoint)
            } else {
                val reason = binderResult.exceptionOrNull()?.message
                    ?: "Layanan Nova Touch tidak merespons dari shell ADB"
                persistentShellJob?.cancel()
                persistentShellJob = null
                client.close()
                LvngShizukuManager.clearAdbInputBinder()
                _status.update {
                    it.copy(
                        isAdbConnected = false,
                        isServiceActive = false,
                        phase = NovaAdbPhase.ERROR,
                        lastError = reason,
                        statusDetail = reason
                    )
                }
            }
        }
    }

    private suspend fun finalizeActiveService(
        ctx: Context,
        connectEndpoint: AdbMdnsDiscovery.DiscoveredEndpoint
    ) {
        LvngShizukuManager.setPreferredActivationMethod(ActivationMethod.WIRELESS_ADB)
        runCatching { prefsRepo?.setActivationMethod(ActivationMethod.WIRELESS_ADB) }
        AdbPairingService.notifyPairingSuccess(ctx)
        _status.update {
            it.copy(
                isWirelessDebuggingEnabled = true,
                isPairingSucceeded = true,
                isAdbConnected = true,
                adbConnectHost = connectEndpoint.host,
                adbConnectPort = connectEndpoint.port,
                isServiceActive = true,
                phase = NovaAdbPhase.ACTIVE,
                lastError = null,
                statusDetail = "Nova Touch aktif via Wireless Debugging (${connectEndpoint.host}:${connectEndpoint.port})"
            )
        }
    }

    fun refreshStatus() {
        val ctx = appContext ?: return
        val client = adbClient ?: return

        val wirelessOn = AdbMdnsDiscovery.isWirelessDebuggingEnabled(ctx)
        if (!wirelessOn) {
            if (client.isConnected() || LvngShizukuManager.isAdbServiceAlive()) {
                persistentShellJob?.cancel()
                persistentShellJob = null
                client.close()
                LvngShizukuManager.clearAdbInputBinder()
            }
            _status.update {
                it.copy(
                    isWirelessDebuggingEnabled = false,
                    isAdbConnected = false,
                    adbConnectHost = null,
                    adbConnectPort = 0,
                    isServiceActive = false,
                    phase = if (it.isPairingSearching) it.phase else NovaAdbPhase.IDLE
                )
            }
            return
        }

        val adbAlive = client.isConnected()
        val binderAlive = LvngShizukuManager.isAdbServiceAlive()
        _status.update {
            it.copy(
                isWirelessDebuggingEnabled = true,
                isAdbConnected = adbAlive,
                adbConnectHost = if (adbAlive) it.adbConnectHost else null,
                adbConnectPort = if (adbAlive) it.adbConnectPort else 0,
                isServiceActive = binderAlive,
                phase = when {
                    adbAlive && binderAlive -> NovaAdbPhase.ACTIVE
                    it.isPairingSearching && it.isPairingServiceFound -> NovaAdbPhase.PAIRING_FOUND
                    it.isPairingSearching -> NovaAdbPhase.SEARCHING_PAIRING
                    else -> NovaAdbPhase.IDLE
                }
            )
        }
    }

    fun disconnect() {
        val ctx = appContext
        pairingMonitorJob?.cancel()
        pairingMonitorJob = null
        mdnsDiscovery?.stopPairingDiscovery()
        persistentShellJob?.cancel()
        persistentShellJob = null
        LvngAdbBinderProvider.clearPendingLaunch()
        adbClient?.close()
        LvngShizukuManager.clearAdbInputBinder()
        if (ctx != null) {
            AdbPairingService.stop(ctx)
        }
        val wirelessOn = ctx?.let { AdbMdnsDiscovery.isWirelessDebuggingEnabled(it) } ?: false
        _status.update {
            it.copy(
                isWirelessDebuggingEnabled = wirelessOn,
                isPairingSearching = false,
                isPairingServiceFound = false,
                pairingHost = null,
                pairingPort = 0,
                isAdbConnected = false,
                adbConnectHost = null,
                adbConnectPort = 0,
                isServiceActive = false,
                phase = NovaAdbPhase.IDLE,
                lastError = null,
                statusDetail = "Koneksi Nova Touch diputus"
            )
        }
    }
}
