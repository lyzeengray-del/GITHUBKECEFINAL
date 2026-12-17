package com.example.adb

import android.content.Context
import android.os.Build
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Date
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Manages the persistent RSA-2048 identity keypair, pure-DER self-signed X.509v3 certificate,
 * AOSP RSAPublicKey wire struct, and TLS 1.3 Conscrypt exportKeyingMaterial("adb-label").
 */
class AdbKeyManager(private val storageDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "nova_adb_keys"))

    private val privateKeyFile = File(storageDir, "adbkey.pk8")
    private val publicKeyFile = File(storageDir, "adbkey.pub.der")
    private val certFile = File(storageDir, "adbkey.cert.der")

    @Volatile
    private var cachedIdentity: AdbIdentity? = null

    data class AdbIdentity(
        val keyPair: KeyPair,
        val certificate: X509Certificate,
        val adbPublicKeyPayload: ByteArray
    )

    @Synchronized
    fun getOrCreateIdentity(): AdbIdentity {
        cachedIdentity?.let { return it }
        storageDir.mkdirs()

        val loaded = runCatching {
            if (privateKeyFile.exists() && publicKeyFile.exists() && certFile.exists()) {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privateKeyFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(publicKeyFile.readBytes())) as RSAPublicKey
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                AdbIdentity(
                    keyPair = KeyPair(pub, priv),
                    certificate = cert,
                    adbPublicKeyPayload = encodeAdbPublicKey(pub)
                )
            } else {
                null
            }
        }.getOrNull()

        if (loaded != null) {
            cachedIdentity = loaded
            return loaded
        }

        val generated = generateFreshIdentity()
        runCatching {
            privateKeyFile.writeBytes(generated.keyPair.private.encoded)
            publicKeyFile.writeBytes(generated.keyPair.public.encoded)
            certFile.writeBytes(generated.certificate.encoded)
        }
        cachedIdentity = generated
        return generated
    }

    fun createTlsSslContext(): SSLContext {
        val id = getOrCreateIdentity()
        val keyManager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String> =
                arrayOf(KEY_ALIAS)

            override fun chooseClientAlias(
                keyTypes: Array<out String>?,
                issuers: Array<out java.security.Principal>?,
                socket: Socket?
            ): String = KEY_ALIAS

            override fun chooseEngineClientAlias(
                keyTypes: Array<out String>?,
                issuers: Array<out java.security.Principal>?,
                engine: javax.net.ssl.SSLEngine?
            ): String = KEY_ALIAS

            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null

            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out java.security.Principal>?,
                socket: Socket?
            ): String? = null

            override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
                if (alias == KEY_ALIAS) arrayOf(id.certificate) else null

            override fun getPrivateKey(alias: String?): PrivateKey? =
                if (alias == KEY_ALIAS) id.keyPair.private else null
        }

        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = runCatching { SSLContext.getInstance("TLSv1.3") }
            .getOrElse { SSLContext.getInstance("TLS") }
        sslContext.init(arrayOf<KeyManager>(keyManager), arrayOf<TrustManager>(trustAll), SecureRandom())
        return sslContext
    }

    fun openTlsConnection(host: String, port: Int, connectTimeoutMs: Int = 8_000, soTimeoutMs: Int = 15_000): SSLSocket {
        val rawSocket = Socket()
        rawSocket.tcpNoDelay = true
        rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        rawSocket.soTimeout = soTimeoutMs

        val sslSocket = createTlsSslContext().socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket
        val supported = sslSocket.supportedProtocols.toSet()
        val preferred = listOf("TLSv1.3", "TLSv1.2").filter { it in supported }
        if (preferred.isNotEmpty()) {
            sslSocket.enabledProtocols = preferred.toTypedArray()
        }
        sslSocket.useClientMode = true
        sslSocket.startHandshake()
        return sslSocket
    }

    companion object {
        private const val KEY_ALIAS = "nova_touch_adb"
        private const val ANDROID_PUBKEY_MODULUS_SIZE_BYTES = 256
        private const val ANDROID_PUBKEY_MODULUS_SIZE_WORDS = ANDROID_PUBKEY_MODULUS_SIZE_BYTES / 4
        const val ADB_TLS_EXPORTER_LABEL = "adb-label"
        const val ADB_TLS_EXPORTER_LEN = 64

        fun generateFreshIdentity(): AdbIdentity {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val keyPair = kpg.generateKeyPair()
            val rsaPub = keyPair.public as RSAPublicKey
            val cert = generateSelfSignedX509Certificate(keyPair)
            val adbPub = encodeAdbPublicKeyBase64Compat(rsaPub)
            return AdbIdentity(keyPair, cert, adbPub)
        }

        /**
         * Encodes an RSA-2048 public key into AOSP's `android_pubkey` base64 line:
         * `struct RSAPublicKey { uint32 len_words; uint32 n0inv; uint8 n[256]; uint8 rr[256]; uint32 exponent; }`
         * followed by `" novatouch@android\u0000"`.
         */
        fun encodeAdbPublicKey(pubKey: RSAPublicKey): ByteArray {
            val modulus = pubKey.modulus
            val exponent = pubKey.publicExponent
            val r32 = BigInteger.ONE.shiftLeft(32)
            val r4096 = BigInteger.ONE.shiftLeft(4096)

            val n0Inv = r32.subtract(modulus.modInverse(r32)).toLong() and 0xFFFF_FFFFL
            val rr = r4096.mod(modulus)

            val out = ByteArray(4 + 4 + 256 + 256 + 4)
            writeLeInt(out, 0, ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
            writeLeInt(out, 4, n0Inv.toInt())
            writeBigIntLeWords(modulus, out, 8, ANDROID_PUBKEY_MODULUS_SIZE_BYTES)
            writeBigIntLeWords(rr, out, 8 + 256, ANDROID_PUBKEY_MODULUS_SIZE_BYTES)
            writeLeInt(out, 8 + 512, exponent.toInt())

            val b64 = Base64.encode(out, Base64.NO_WRAP)
            val suffix = " novatouch@android\u0000".toByteArray(Charsets.US_ASCII)
            return b64 + suffix
        }

        /**
         * Pure-JVM variant of [encodeAdbPublicKey] using `java.util.Base64` when running unit tests
         * without Android framework Base64 stubs.
         */
        fun encodeAdbPublicKeyBase64Compat(pubKey: RSAPublicKey): ByteArray {
            return runCatching {
                encodeAdbPublicKey(pubKey)
            }.getOrElse {
                val modulus = pubKey.modulus
                val exponent = pubKey.publicExponent
                val r32 = BigInteger.ONE.shiftLeft(32)
                val r4096 = BigInteger.ONE.shiftLeft(4096)
                val n0Inv = r32.subtract(modulus.modInverse(r32)).toLong() and 0xFFFF_FFFFL
                val rr = r4096.mod(modulus)
                val out = ByteArray(4 + 4 + 256 + 256 + 4)
                writeLeInt(out, 0, ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
                writeLeInt(out, 4, n0Inv.toInt())
                writeBigIntLeWords(modulus, out, 8, ANDROID_PUBKEY_MODULUS_SIZE_BYTES)
                writeBigIntLeWords(rr, out, 8 + 256, ANDROID_PUBKEY_MODULUS_SIZE_BYTES)
                writeLeInt(out, 8 + 512, exponent.toInt())
                val b64 = java.util.Base64.getEncoder().encode(out)
                val suffix = " novatouch@android\u0000".toByteArray(Charsets.US_ASCII)
                b64 + suffix
            }
        }

        fun exportPairingKeyingMaterial(sslSocket: SSLSocket): ByteArray {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val exported = runCatching {
                    android.net.ssl.SSLSockets.exportKeyingMaterial(
                        sslSocket,
                        ADB_TLS_EXPORTER_LABEL,
                        null,
                        ADB_TLS_EXPORTER_LEN
                    )
                }.getOrNull()
                if (exported != null && exported.size == ADB_TLS_EXPORTER_LEN) {
                    return exported
                }
            }
            val conscryptClasses = listOf(
                "com.android.org.conscrypt.Conscrypt",
                "org.conscrypt.Conscrypt"
            )
            for (clsName in conscryptClasses) {
                val res = runCatching {
                    val cls = Class.forName(clsName)
                    val method = cls.getMethod(
                        "exportKeyingMaterial",
                        SSLSocket::class.java,
                        String::class.java,
                        ByteArray::class.java,
                        Int::class.javaPrimitiveType
                    )
                    method.invoke(null, sslSocket, ADB_TLS_EXPORTER_LABEL, null, ADB_TLS_EXPORTER_LEN) as? ByteArray
                }.getOrNull()
                if (res != null && res.size == ADB_TLS_EXPORTER_LEN) {
                    return res
                }
            }
            val directRes = runCatching {
                val m = sslSocket.javaClass.getMethod(
                    "exportKeyingMaterial",
                    String::class.java,
                    ByteArray::class.java,
                    Int::class.javaPrimitiveType
                )
                m.invoke(sslSocket, ADB_TLS_EXPORTER_LABEL, null, ADB_TLS_EXPORTER_LEN) as? ByteArray
            }.getOrNull()
            if (directRes != null && directRes.size == ADB_TLS_EXPORTER_LEN) {
                return directRes
            }
            throw IllegalStateException("Conscrypt exportKeyingMaterial tidak tersedia pada perangkat ini")
        }

        private fun writeLeInt(dst: ByteArray, offset: Int, value: Int) {
            dst[offset] = (value and 0xFF).toByte()
            dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }

        private fun writeBigIntLeWords(value: BigInteger, dst: ByteArray, offset: Int, byteLen: Int) {
            val raw = value.toByteArray()
            val be = ByteArray(byteLen)
            val srcStart = (raw.size - byteLen).coerceAtLeast(0)
            val copyLen = (raw.size - srcStart).coerceAtMost(byteLen)
            System.arraycopy(raw, srcStart, be, byteLen - copyLen, copyLen)
            // Reversing 256 big-endian bytes produces 64 little-endian 32-bit words in ascending order.
            for (i in 0 until byteLen) {
                dst[offset + i] = be[byteLen - 1 - i]
            }
        }

        /**
         * Builds a standards-compliant ASN.1 DER self-signed X.509 v3 certificate for [keyPair].
         */
        fun generateSelfSignedX509Certificate(keyPair: KeyPair): X509Certificate {
            val serialBytes = ByteArray(16)
            SecureRandom().nextBytes(serialBytes)
            serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte()
            if (serialBytes[0].toInt() == 0) serialBytes[0] = 0x01

            // sha256WithRSAEncryption: 1.2.840.113549.1.1.11 + NULL
            val sigAlgId = derSeq(
                derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)),
                byteArrayOf(0x05, 0x00)
            )
            // CN=NovaTouch (OID 2.5.4.3)
            val cnName = derSeq(
                derSet(
                    derSeq(
                        derOid(byteArrayOf(0x55, 0x04, 0x03)),
                        derUtf8String("NovaTouch")
                    )
                )
            )
            val nowMs = System.currentTimeMillis() - 86_400_000L
            val expiryMs = nowMs + (20L * 365L * 86_400_000L)
            val validity = derSeq(
                derGeneralizedTime(Date(nowMs)),
                derGeneralizedTime(Date(expiryMs))
            )

            val version = derExplicitTag(0, derInteger(byteArrayOf(0x02))) // v3 = 2
            val serial = derInteger(serialBytes)
            val spki = keyPair.public.encoded

            val tbsCertificate = derSeq(
                version,
                serial,
                sigAlgId,
                cnName,
                validity,
                cnName,
                spki
            )

            val sig = Signature.getInstance("SHA256withRSA")
            sig.initSign(keyPair.private)
            sig.update(tbsCertificate)
            val signatureBytes = sig.sign()

            val fullCertDer = derSeq(
                tbsCertificate,
                sigAlgId,
                derBitString(signatureBytes)
            )

            val factory = CertificateFactory.getInstance("X.509")
            return factory.generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
        }

        private fun derTlv(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(content.size + 6)
            out.write(tag)
            val len = content.size
            when {
                len < 128 -> out.write(len)
                len <= 0xFF -> {
                    out.write(0x81)
                    out.write(len)
                }
                len <= 0xFFFF -> {
                    out.write(0x82)
                    out.write((len ushr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
                else -> {
                    out.write(0x83)
                    out.write((len ushr 16) and 0xFF)
                    out.write((len ushr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
            }
            out.write(content)
            return out.toByteArray()
        }

        private fun derSeq(vararg items: ByteArray): ByteArray {
            val body = ByteArrayOutputStream()
            items.forEach { body.write(it) }
            return derTlv(0x30, body.toByteArray())
        }

        private fun derSet(vararg items: ByteArray): ByteArray {
            val body = ByteArrayOutputStream()
            items.forEach { body.write(it) }
            return derTlv(0x31, body.toByteArray())
        }

        private fun derExplicitTag(tagNumber: Int, inner: ByteArray): ByteArray =
            derTlv(0xA0 or (tagNumber and 0x1F), inner)

        private fun derInteger(unsignedPositive: ByteArray): ByteArray {
            val normalized = if ((unsignedPositive[0].toInt() and 0x80) != 0) {
                byteArrayOf(0x00) + unsignedPositive
            } else {
                unsignedPositive
            }
            return derTlv(0x02, normalized)
        }

        private fun derBitString(bytes: ByteArray): ByteArray {
            val body = ByteArray(bytes.size + 1)
            body[0] = 0x00
            System.arraycopy(bytes, 0, body, 1, bytes.size)
            return derTlv(0x03, body)
        }

        private fun derOid(encodedBody: ByteArray): ByteArray = derTlv(0x06, encodedBody)

        private fun derUtf8String(text: String): ByteArray =
            derTlv(0x0C, text.toByteArray(Charsets.UTF_8))

        private fun derGeneralizedTime(date: Date): ByteArray {
            val fmt = java.text.SimpleDateFormat("yyyyMMddHHmmss'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            return derTlv(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
        }
    }
}
