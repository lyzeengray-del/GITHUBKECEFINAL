package com.example.adb

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.net.ssl.SSLSocket

/**
 * Real ADB-over-TLS wire protocol client (`CNXN`, `AUTH`, `OPEN`, `OKAY`, `WRTE`, `CLSE`).
 * Connects strictly to `_adb-tls-connect._tcp.` using the paired RSA certificate in [AdbKeyManager].
 */
class AdbClient(
    private val keyManager: AdbKeyManager
) : Closeable {

    companion object {
        private const val A_SYNC = 0x434E5953
        private const val A_CNXN = 0x4E584E43
        private const val A_AUTH = 0x48545541
        private const val A_OPEN = 0x4E45504F
        private const val A_OKAY = 0x59414B4F
        private const val A_CLSE = 0x45534C43
        private const val A_WRTE = 0x45545257

        private const val ADB_VERSION = 0x01000001
        private const val MAX_PAYLOAD = 1024 * 1024

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_RSAPUBLICKEY = 3

        private val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )

        fun buildPacketBytes(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)): ByteArray {
            val buf = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(command)
            buf.putInt(arg0)
            buf.putInt(arg1)
            buf.putInt(payload.size)
            buf.putInt(computeChecksum(payload))
            buf.putInt(command xor -1)
            if (payload.isNotEmpty()) {
                buf.put(payload)
            }
            return buf.array()
        }

        fun readPacket(input: InputStream): AdbPacket {
            val dis = DataInputStream(input)
            val header = ByteArray(24)
            dis.readFully(header)
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = bb.int
            val arg0 = bb.int
            val arg1 = bb.int
            val len = bb.int
            val checksum = bb.int
            val magic = bb.int
            if (magic != (command xor -1)) {
                throw IllegalStateException("Magic ADB packet tidak valid: 0x${magic.toString(16)}")
            }
            if (len < 0 || len > MAX_PAYLOAD * 2) {
                throw IllegalStateException("Panjang payload ADB tidak valid: $len")
            }
            val data = if (len > 0) {
                ByteArray(len).also { dis.readFully(it) }
            } else {
                ByteArray(0)
            }
            return AdbPacket(command, arg0, arg1, checksum, data)
        }

        fun signAdbToken(privateKey: PrivateKey, token: ByteArray): ByteArray {
            val digestInfo = SHA1_DIGEST_INFO_PREFIX + token
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, privateKey)
            return cipher.doFinal(digestInfo)
        }

        fun computeChecksum(payload: ByteArray): Int {
            var sum = 0
            for (b in payload) {
                sum += (b.toInt() and 0xFF)
            }
            return sum
        }
    }

    data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val checksum: Int,
        val data: ByteArray
    )

    private val streamIdCounter = AtomicInteger(1)
    private val writeLock = Any()

    @Volatile
    private var sslSocket: SSLSocket? = null
    @Volatile
    private var input: BufferedInputStream? = null
    @Volatile
    private var output: BufferedOutputStream? = null

    @Volatile
    var deviceBanner: String = ""
        private set

    fun isConnected(): Boolean {
        val sock = sslSocket ?: return false
        return !sock.isClosed && sock.isConnected
    }

    fun connect(host: String, port: Int, connectTimeoutMs: Int = 8_000): String {
        close()
        val sock = keyManager.openTlsConnection(host, port, connectTimeoutMs, soTimeoutMs = 15_000)
        val inStream = BufferedInputStream(sock.inputStream, 16_384)
        val outStream = BufferedOutputStream(sock.outputStream, 16_384)
        sslSocket = sock
        input = inStream
        output = outStream

        val identity = keyManager.getOrCreateIdentity()
        val connectBanner = "host::features=shell_v2,cmd,stat_v2\u0000".toByteArray(Charsets.US_ASCII)
        writePacket(A_CNXN, ADB_VERSION, MAX_PAYLOAD, connectBanner)

        var sentSignature = false
        var sentPubKey = false
        while (true) {
            val pkt = readPacket(inStream)
            when (pkt.command) {
                A_CNXN -> {
                    deviceBanner = String(pkt.data, Charsets.UTF_8).trimEnd('\u0000')
                    // Increase socket read timeout after CNXN for persistent background streams
                    runCatching { sock.soTimeout = 0 }
                    return deviceBanner
                }
                A_AUTH -> {
                    if (pkt.arg0 == AUTH_TOKEN) {
                        if (!sentSignature) {
                            sentSignature = true
                            val sig = signAdbToken(identity.keyPair.private, pkt.data)
                            writePacket(A_AUTH, AUTH_SIGNATURE, 0, sig)
                        } else if (!sentPubKey) {
                            sentPubKey = true
                            writePacket(A_AUTH, AUTH_RSAPUBLICKEY, 0, identity.adbPublicKeyPayload)
                        } else {
                            throw SecurityException("Perangkat menolak otentikasi RSA ADB — silakan pairing ulang")
                        }
                    } else {
                        throw SecurityException("Tipe AUTH ADB tidak dikenal: ${pkt.arg0}")
                    }
                }
                else -> {
                    // Ignore unexpected pre-CNXN sync frames if any
                    if (pkt.command != A_SYNC) {
                        throw IllegalStateException("Paket tak terduga saat CNXN ADB: 0x${pkt.command.toString(16)}")
                    }
                }
            }
        }
    }

    /**
     * Runs a one-shot `shell:<command>` over the connected TLS ADB session and returns stdout.
     */
    fun runShellCommand(command: String, readTimeoutMs: Int = 12_000): String {
        val sock = sslSocket ?: throw IllegalStateException("ADB belum terhubung")
        val inStream = input ?: throw IllegalStateException("ADB input tidak siap")
        sock.soTimeout = readTimeoutMs

        val localId = streamIdCounter.getAndIncrement()
        val dest = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
        writePacket(A_OPEN, localId, 0, dest)

        var remoteId = 0
        val outBuf = StringBuilder()
        while (true) {
            val pkt = readPacket(inStream)
            when (pkt.command) {
                A_OKAY -> {
                    if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                    }
                }
                A_WRTE -> {
                    if (pkt.arg1 == localId) {
                        if (pkt.data.isNotEmpty()) {
                            outBuf.append(String(pkt.data, Charsets.UTF_8))
                        }
                        if (remoteId != 0) {
                            writePacket(A_OKAY, localId, remoteId)
                        }
                    }
                }
                A_CLSE -> {
                    if (pkt.arg1 == localId) {
                        if (remoteId != 0) {
                            runCatching { writePacket(A_CLSE, localId, remoteId) }
                        }
                        break
                    }
                }
            }
        }
        return outBuf.toString().trim()
    }

    /**
     * Opens a persistent `shell:<command>` stream, notifies [onOutputLine] for every stdout line,
     * and blocks until the shell stream closes or the ADB TLS connection drops.
     */
    fun openPersistentShell(
        command: String,
        onOutputLine: (String) -> Unit
    ) {
        val sock = sslSocket ?: throw IllegalStateException("ADB belum terhubung")
        val inStream = input ?: throw IllegalStateException("ADB input tidak siap")
        sock.soTimeout = 0

        val localId = streamIdCounter.getAndIncrement()
        val dest = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
        writePacket(A_OPEN, localId, 0, dest)

        var remoteId = 0
        val lineBuffer = StringBuilder()
        while (isConnected()) {
            val pkt = readPacket(inStream)
            when (pkt.command) {
                A_OKAY -> {
                    if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                    }
                }
                A_WRTE -> {
                    if (pkt.arg1 == localId) {
                        if (pkt.data.isNotEmpty()) {
                            val chunk = String(pkt.data, Charsets.UTF_8)
                            lineBuffer.append(chunk)
                            while (true) {
                                val nl = lineBuffer.indexOf('\n')
                                if (nl < 0) break
                                val line = lineBuffer.substring(0, nl).trim()
                                lineBuffer.delete(0, nl + 1)
                                if (line.isNotEmpty()) {
                                    onOutputLine(line)
                                }
                            }
                        }
                        if (remoteId != 0) {
                            writePacket(A_OKAY, localId, remoteId)
                        }
                    }
                }
                A_CLSE -> {
                    if (pkt.arg1 == localId) {
                        val rem = lineBuffer.toString().trim()
                        if (rem.isNotEmpty()) onOutputLine(rem)
                        if (remoteId != 0) {
                            runCatching { writePacket(A_CLSE, localId, remoteId) }
                        }
                        throw EOFException("Stream shell ADB ditutup ($command)")
                    }
                }
            }
        }
    }

    private fun writePacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
        val bytes = buildPacketBytes(command, arg0, arg1, payload)
        synchronized(writeLock) {
            val out = output ?: throw IllegalStateException("ADB output tertutup")
            out.write(bytes)
            out.flush()
        }
    }

    override fun close() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { sslSocket?.close() }
        input = null
        output = null
        sslSocket = null
    }
}
