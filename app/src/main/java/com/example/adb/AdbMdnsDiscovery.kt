package com.example.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors

/**
 * Real Android [NsdManager] discovery for Android 11–16 Wireless Debugging services:
 * - `_adb-tls-pairing._tcp.` (pairing endpoint, ephemeral dynamic port)
 * - `_adb-tls-connect._tcp.` (connect endpoint, separate dynamic port)
 */
class AdbMdnsDiscovery(private val context: Context) {

    data class DiscoveredEndpoint(
        val serviceName: String,
        val serviceType: String,
        val host: String,
        val port: Int
    )

    interface PairingDiscoveryCallback {
        fun onServiceFound(endpoint: DiscoveredEndpoint)
        fun onServiceLost(serviceName: String)
        fun onError(errorCode: Int, message: String)
    }

    companion object {
        private const val TAG = "AdbMdnsDiscovery"
        const val PAIRING_SERVICE_TYPE = "_adb-tls-pairing._tcp."
        const val CONNECT_SERVICE_TYPE = "_adb-tls-connect._tcp."

        fun isWirelessDebuggingEnabled(context: Context): Boolean {
            return runCatching {
                Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
            }.getOrDefault(false)
        }

        internal fun pickBestAddress(addresses: List<InetAddress>): InetAddress? {
            if (addresses.isEmpty()) return null
            val localMatches = addresses.filter { addr ->
                addr.isLoopbackAddress || isLocalDeviceAddress(addr)
            }
            val pool = localMatches.ifEmpty { addresses }
            return pool.firstOrNull { it is Inet4Address } ?: pool.firstOrNull()
        }

        private fun isLocalDeviceAddress(address: InetAddress): Boolean {
            return runCatching {
                NetworkInterface.getByInetAddress(address) != null
            }.getOrDefault(true)
        }
    }

    private val nsdManager: NsdManager? by lazy {
        runCatching { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull()
    }

    private val resolveExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NovaNsdResolve").apply { isDaemon = true }
    }

    private val lock = Any()
    private var activePairingListener: NsdManager.DiscoveryListener? = null
    private var activeInfoCallbacks: MutableList<Any> = mutableListOf()
    private val pendingResolveQueue = ArrayDeque<Pair<NsdServiceInfo, (DiscoveredEndpoint) -> Unit>>()
    private var isResolvingClassic = false

    fun startPairingDiscovery(callback: PairingDiscoveryCallback): Boolean {
        stopPairingDiscovery()
        val nsd = nsdManager ?: run {
            callback.onError(-1, "Layanan NsdManager tidak tersedia di perangkat ini")
            return false
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.d(TAG, "Pairing mDNS discovery started: $serviceType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "Pairing service discovered: ${serviceInfo.serviceName}")
                resolveEndpoint(serviceInfo) { endpoint ->
                    callback.onServiceFound(endpoint)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "Pairing service lost: ${serviceInfo.serviceName}")
                callback.onServiceLost(serviceInfo.serviceName.orEmpty())
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "Pairing mDNS discovery stopped: $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "onStartDiscoveryFailed code=$errorCode")
                callback.onError(errorCode, "Gagal mencari layanan pairing mDNS (kode $errorCode)")
                runCatching { nsd.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "onStopDiscoveryFailed code=$errorCode")
            }
        }

        synchronized(lock) {
            activePairingListener = listener
        }
        return runCatching {
            nsd.discoverServices(PAIRING_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            true
        }.getOrElse { t ->
            synchronized(lock) { activePairingListener = null }
            callback.onError(-1, "Gagal memulai pencarian mDNS: ${t.message}")
            false
        }
    }

    fun stopPairingDiscovery() {
        val nsd = nsdManager ?: return
        val listener: NsdManager.DiscoveryListener?
        val callbacksCopy: List<Any>
        synchronized(lock) {
            listener = activePairingListener
            activePairingListener = null
            callbacksCopy = activeInfoCallbacks.toList()
            activeInfoCallbacks.clear()
            pendingResolveQueue.clear()
            isResolvingClassic = false
        }
        if (listener != null) {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            callbacksCopy.forEach { cb ->
                runCatching {
                    @Suppress("UNCHECKED_CAST")
                    nsd.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
                }
            }
        }
    }

    suspend fun discoverConnectEndpoint(timeoutMs: Long = 7_500L): DiscoveredEndpoint? {
        val nsd = nsdManager ?: return null
        val result = CompletableDeferred<DiscoveredEndpoint?>()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveEndpoint(serviceInfo) { endpoint ->
                    if (!result.isCompleted) {
                        result.complete(endpoint)
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (!result.isCompleted) result.complete(null)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        val started = runCatching {
            nsd.discoverServices(CONNECT_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            true
        }.getOrDefault(false)

        if (!started) return null

        return try {
            withTimeoutOrNull(timeoutMs) {
                result.await()
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    private fun resolveEndpoint(
        serviceInfo: NsdServiceInfo,
        onResolved: (DiscoveredEndpoint) -> Unit
    ) {
        val nsd = nsdManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    Log.w(TAG, "ServiceInfoCallback reg failed: $errorCode")
                }

                override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                    val addresses = updatedInfo.hostAddresses
                    val best = pickBestAddress(addresses) ?: return
                    val host = best.hostAddress ?: return
                    val port = updatedInfo.port
                    if (port > 0) {
                        runCatching { nsd.unregisterServiceInfoCallback(this) }
                        synchronized(lock) { activeInfoCallbacks.remove(this) }
                        onResolved(
                            DiscoveredEndpoint(
                                serviceName = updatedInfo.serviceName.orEmpty(),
                                serviceType = updatedInfo.serviceType.orEmpty(),
                                host = host,
                                port = port
                            )
                        )
                    }
                }

                override fun onServiceLost() {}

                override fun onServiceInfoCallbackUnregistered() {}
            }
            synchronized(lock) { activeInfoCallbacks.add(cb) }
            runCatching {
                nsd.registerServiceInfoCallback(serviceInfo, resolveExecutor, cb)
            }.onFailure {
                synchronized(lock) { activeInfoCallbacks.remove(cb) }
            }
            return
        }

        synchronized(lock) {
            pendingResolveQueue.addLast(serviceInfo to onResolved)
            if (!isResolvingClassic) {
                drainClassicResolveQueueLocked(nsd)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun drainClassicResolveQueueLocked(nsd: NsdManager) {
        val next = pendingResolveQueue.removeFirstOrNull()
        if (next == null) {
            isResolvingClassic = false
            return
        }
        isResolvingClassic = true
        val (info, callback) = next
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "resolveService failed code=$errorCode for ${serviceInfo.serviceName}")
                    synchronized(lock) {
                        drainClassicResolveQueueLocked(nsd)
                    }
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val hostAddr = resolved.host
                    val best = if (hostAddr != null) pickBestAddress(listOf(hostAddr)) else null
                    val host = best?.hostAddress
                    val port = resolved.port
                    synchronized(lock) {
                        drainClassicResolveQueueLocked(nsd)
                    }
                    if (!host.isNullOrBlank() && port > 0) {
                        callback(
                            DiscoveredEndpoint(
                                serviceName = resolved.serviceName.orEmpty(),
                                serviceType = resolved.serviceType.orEmpty(),
                                host = host,
                                port = port
                            )
                        )
                    }
                }
            })
        }.onFailure {
            synchronized(lock) {
                drainClassicResolveQueueLocked(nsd)
            }
        }
    }
}
