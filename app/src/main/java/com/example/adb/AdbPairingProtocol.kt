package com.example.adb

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin implementation of the AOSP Wireless Debugging pairing cryptography & wire protocol:
 * - Ed25519 twisted Edwards group operations
 * - BoringSSL-compatible SPAKE2 (`spake25519`) over Ed25519
 * - HKDF-SHA256 key derivation (`"adb pairing_auth aes-128-gcm key"`)
 * - AES-128-GCM with 12-byte LE sequence nonce (8-byte seq + 4 zero bytes)
 * - PairingPacket v1 (`SPAKE2_MSG` + 8192-byte `PeerInfo`)
 */
object AdbPairingProtocol {

    const val PAIRING_PACKET_VERSION: Byte = 1
    const val PACKET_TYPE_SPAKE2_MSG: Byte = 0
    const val PACKET_TYPE_PEER_INFO: Byte = 1

    const val PEER_INFO_TYPE_ADB_RSA_PUB_KEY: Byte = 0
    const val MAX_PEER_INFO_SIZE = 8192
    private const val MAX_SPAKE2_MSG_SIZE = 1024

    val CLIENT_NAME = "adb pair client".toByteArray(Charsets.US_ASCII)
    val SERVER_NAME = "adb pair server".toByteArray(Charsets.US_ASCII)
    val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)

    enum class Role {
        ALICE,
        BOB
    }

    sealed interface PairingResult {
        data object Success : PairingResult
        data class InvalidCode(val detail: String) : PairingResult
        data class ProtocolError(val detail: String) : PairingResult
    }

    data class PairingPacket(
        val version: Byte,
        val type: Byte,
        val payload: ByteArray
    )

    // Ed25519 field prime p = 2^255 - 19 and subgroup prime order L
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2).modPow(
        P.subtract(BigInteger.ONE).shiftRight(2),
        P
    )
    private val P_MINUS_5_OVER_8: BigInteger = P.subtract(BigInteger.valueOf(5)).shiftRight(3)

    // Base point B (x > 0, y = 4/5 mod p)
    private val BASE_POINT: EdPoint by lazy {
        val by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
        val u = by.multiply(by).subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(by).multiply(by).add(BigInteger.ONE).mod(P)
        var bx = sqrtRatio(u, v)
        if (bx.testBit(0)) bx = P.subtract(bx)
        EdPoint.fromAffine(bx, by)
    }

    // BoringSSL SPAKE2 Ed25519 blinding constants kM and kN
    private const val KM_HEX = "d048032c6ea0b6d697ddc2e86bda85a33adac920f1bf18e1b0c6d166a5cecdaf"
    private const val KN_HEX = "d3bfb518f44f3430f29d0c92af503865a1ed3281dc69b35dd868ba85f886c4ab"

    val POINT_M: EdPoint by lazy { decodePoint(hexToBytes(KM_HEX)) }
    val POINT_N: EdPoint by lazy { decodePoint(hexToBytes(KN_HEX)) }

    data class EdPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger
    ) {
        fun add(other: EdPoint): EdPoint {
            val a = y.subtract(x).multiply(other.y.subtract(other.x)).mod(P)
            val b = y.add(x).multiply(other.y.add(other.x)).mod(P)
            val c = TWO_D.multiply(t).multiply(other.t).mod(P)
            val d = z.multiply(other.z).shiftLeft(1).mod(P)
            val e = b.subtract(a).mod(P)
            val f = d.subtract(c).mod(P)
            val g = d.add(c).mod(P)
            val h = b.add(a).mod(P)
            return EdPoint(
                x = e.multiply(f).mod(P),
                y = g.multiply(h).mod(P),
                z = f.multiply(g).mod(P),
                t = e.multiply(h).mod(P)
            )
        }

        fun doublePoint(): EdPoint {
            val a = x.multiply(x).mod(P)
            val b = y.multiply(y).mod(P)
            val c = z.multiply(z).shiftLeft(1).mod(P)
            val d = P.subtract(a).mod(P)
            val xy = x.add(y)
            val e = xy.multiply(xy).subtract(a).subtract(b).mod(P)
            val g = d.add(b).mod(P)
            val f = g.subtract(c).mod(P)
            val h = d.subtract(b).mod(P)
            return EdPoint(
                x = e.multiply(f).mod(P),
                y = g.multiply(h).mod(P),
                z = f.multiply(g).mod(P),
                t = e.multiply(h).mod(P)
            )
        }

        fun negate(): EdPoint = EdPoint(
            x = if (x.signum() == 0) BigInteger.ZERO else P.subtract(x),
            y = y,
            z = z,
            t = if (t.signum() == 0) BigInteger.ZERO else P.subtract(t)
        )

        fun multiply(scalar: BigInteger): EdPoint {
            val s = scalar.mod(L)
            var result = IDENTITY
            var cur = this
            val bitLen = s.bitLength()
            for (bit in 0 until bitLen) {
                if (s.testBit(bit)) {
                    result = result.add(cur)
                }
                cur = cur.doublePoint()
            }
            return result
        }

        fun encode(): ByteArray {
            val zInv = z.modInverse(P)
            val ax = x.multiply(zInv).mod(P)
            val ay = y.multiply(zInv).mod(P)
            val out = toLittleEndian(ay, 32)
            if (ax.testBit(0)) {
                out[31] = (out[31].toInt() or 0x80).toByte()
            }
            return out
        }

        companion object {
            val IDENTITY = EdPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

            fun fromAffine(x: BigInteger, y: BigInteger): EdPoint {
                val nx = x.mod(P)
                val ny = y.mod(P)
                return EdPoint(nx, ny, BigInteger.ONE, nx.multiply(ny).mod(P))
            }
        }
    }

    fun decodePoint(bytes: ByteArray): EdPoint {
        require(bytes.size == 32) { "Panjang titik Ed25519 harus 32 byte" }
        val sign = (bytes[31].toInt() ushr 7) and 1
        val yBytes = bytes.copyOf()
        yBytes[31] = (yBytes[31].toInt() and 0x7F).toByte()
        val y = fromLittleEndianUnsigned(yBytes)
        require(y < P) { "Koordinat Y Ed25519 tidak valid (>= p)" }

        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        require(v.signum() != 0) { "Penyebut Ed25519 nol" }

        var x = sqrtRatio(u, v)
        require(!(x.signum() == 0 && sign == 1)) { "Titik Ed25519 encoding sign tidak valid" }
        if (x.testBit(0) != (sign == 1)) {
            x = P.subtract(x)
        }
        // Verify curve equation: -x^2 + y^2 == 1 + d*x^2*y^2 (mod p)
        val x2 = x.multiply(x).mod(P)
        val lhs = y2.subtract(x2).mod(P)
        val rhs = BigInteger.ONE.add(D.multiply(x2).multiply(y2)).mod(P)
        require(lhs == rhs) { "Titik tidak berada di kurva Ed25519" }
        return EdPoint.fromAffine(x, y)
    }

    private fun sqrtRatio(u: BigInteger, v: BigInteger): BigInteger {
        val v3 = v.multiply(v).mod(P).multiply(v).mod(P)
        val v7 = v3.multiply(v3).mod(P).multiply(v).mod(P)
        val uv7 = u.multiply(v7).mod(P)
        var x = u.multiply(v3).mod(P).multiply(uv7.modPow(P_MINUS_5_OVER_8, P)).mod(P)
        val check = v.multiply(x).mod(P).multiply(x).mod(P)
        val uMod = u.mod(P)
        if (check == uMod) return x
        if (check == P.subtract(uMod).mod(P)) {
            x = x.multiply(SQRT_M1).mod(P)
            return x
        }
        throw IllegalArgumentException("Tidak ada akar kuadrat pada titik Ed25519")
    }

    class Spake2Context(
        private val role: Role,
        private val myName: ByteArray = if (role == Role.ALICE) CLIENT_NAME else SERVER_NAME,
        private val theirName: ByteArray = if (role == Role.ALICE) SERVER_NAME else CLIENT_NAME,
        private val random: SecureRandom = SecureRandom()
    ) {
        private var state = State.INIT
        private lateinit var privateScalar: BigInteger
        private lateinit var passwordHash: ByteArray
        private lateinit var passwordScalar: BigInteger
        private lateinit var myMsg: ByteArray

        private enum class State {
            INIT,
            MSG_GENERATED,
            DONE
        }

        fun generateMessage(passwordBytes: ByteArray): ByteArray {
            check(state == State.INIT) { "SPAKE2 message sudah dibuat" }

            passwordHash = MessageDigest.getInstance("SHA-512").digest(passwordBytes)
            passwordScalar = fromLittleEndianUnsigned(passwordHash).mod(L)

            val privBytes = ByteArray(32)
            random.nextBytes(privBytes)
            // Clear cofactor bits so DH multiplication with peer share kills small-subgroup torsion
            privBytes[0] = (privBytes[0].toInt() and 248).toByte()
            privBytes[31] = (privBytes[31].toInt() and 63).toByte()
            privBytes[31] = (privBytes[31].toInt() or 64).toByte()
            privateScalar = fromLittleEndianUnsigned(privBytes)

            val blindingBase = if (role == Role.ALICE) POINT_M else POINT_N
            val mask = blindingBase.multiply(passwordScalar)
            val pubShare = BASE_POINT.multiply(privateScalar)
            myMsg = pubShare.add(mask).encode()
            state = State.MSG_GENERATED
            return myMsg.copyOf()
        }

        fun processMessage(theirMsg: ByteArray): ByteArray {
            check(state == State.MSG_GENERATED) { "generateMessage harus dipanggil sebelum processMessage" }
            require(theirMsg.size == 32) { "Panjang pesan SPAKE2 harus 32 byte" }

            val theirPoint = decodePoint(theirMsg)
            val unblindingBase = if (role == Role.ALICE) POINT_N else POINT_M
            val unblind = unblindingBase.multiply(passwordScalar).negate()
            val cleanPeerPoint = theirPoint.add(unblind)
            val sharedPointBytes = cleanPeerPoint.multiply(privateScalar).encode()

            val (aliceName, bobName, aliceMsg, bobMsg) = if (role == Role.ALICE) {
                Quad(myName, theirName, myMsg, theirMsg)
            } else {
                Quad(theirName, myName, theirMsg, myMsg)
            }

            val sha = MessageDigest.getInstance("SHA-512")
            updateWithLengthPrefix(sha, aliceName)
            updateWithLengthPrefix(sha, bobName)
            updateWithLengthPrefix(sha, aliceMsg)
            updateWithLengthPrefix(sha, bobMsg)
            updateWithLengthPrefix(sha, sharedPointBytes)
            updateWithLengthPrefix(sha, passwordHash)
            state = State.DONE
            return sha.digest()
        }

        private data class Quad(
            val aliceName: ByteArray,
            val bobName: ByteArray,
            val aliceMsg: ByteArray,
            val bobMsg: ByteArray
        )

        private fun updateWithLengthPrefix(md: MessageDigest, data: ByteArray) {
            val lenLe = ByteArray(8)
            var v = data.size.toLong()
            for (i in 0 until 8) {
                lenLe[i] = (v and 0xFF).toByte()
                v = v ushr 8
            }
            md.update(lenLe)
            md.update(data)
        }
    }

    /**
     * AES-128-GCM cipher derived via HKDF-SHA256 from SPAKE2 64-byte output,
     * using 12-byte little-endian sequence nonces (8-byte counter + 4 zero bytes).
     */
    class AdbPairingCipher(spake2KeyMaterial: ByteArray) {
        private val aesKeySpec: SecretKeySpec
        private var encSeq: Long = 0L
        private var decSeq: Long = 0L

        init {
            val keyBytes = hkdfSha256(ikm = spake2KeyMaterial, salt = ByteArray(0), info = HKDF_INFO, outLen = 16)
            aesKeySpec = SecretKeySpec(keyBytes, "AES")
        }

        fun encrypt(plaintext: ByteArray): ByteArray {
            val iv = buildNonce(encSeq++)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, aesKeySpec, GCMParameterSpec(128, iv))
            return cipher.doFinal(plaintext)
        }

        fun decrypt(ciphertext: ByteArray): ByteArray {
            val iv = buildNonce(decSeq++)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, aesKeySpec, GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertext)
        }

        private fun buildNonce(seq: Long): ByteArray {
            val iv = ByteArray(12)
            var v = seq
            for (i in 0 until 8) {
                iv[i] = (v and 0xFF).toByte()
                v = v ushr 8
            }
            return iv
        }
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, outLen: Int): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)

        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val result = ByteArray(outLen)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < outLen) {
            mac.reset()
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val copy = minOf(t.size, outLen - offset)
            System.arraycopy(t, 0, result, offset, copy)
            offset += copy
            counter++
        }
        return result
    }

    fun buildPeerInfo(adbPublicKeyPayload: ByteArray): ByteArray {
        val buf = ByteArray(MAX_PEER_INFO_SIZE)
        buf[0] = PEER_INFO_TYPE_ADB_RSA_PUB_KEY
        val maxData = MAX_PEER_INFO_SIZE - 1
        val copyLen = minOf(adbPublicKeyPayload.size, maxData)
        System.arraycopy(adbPublicKeyPayload, 0, buf, 1, copyLen)
        return buf
    }

    fun writePacket(out: OutputStream, type: Byte, payload: ByteArray) {
        val dos = DataOutputStream(out)
        dos.writeByte(PAIRING_PACKET_VERSION.toInt())
        dos.writeByte(type.toInt())
        dos.writeInt(payload.size)
        dos.write(payload)
        dos.flush()
    }

    fun readPacket(input: InputStream): PairingPacket {
        val dis = DataInputStream(input)
        val version = dis.readByte()
        if (version != PAIRING_PACKET_VERSION) {
            throw IllegalArgumentException("Versi paket pairing tidak didukung: $version")
        }
        val type = dis.readByte()
        val size = dis.readInt()
        val maxAllowed = if (type == PACKET_TYPE_SPAKE2_MSG) MAX_SPAKE2_MSG_SIZE else (MAX_PEER_INFO_SIZE + 256)
        if (size <= 0 || size > maxAllowed) {
            throw IllegalArgumentException("Ukuran payload pairing tidak valid: $size")
        }
        val payload = ByteArray(size)
        dis.readFully(payload)
        return PairingPacket(version, type, payload)
    }

    /**
     * Executes the complete Wireless Debugging pairing exchange over an established TLS 1.3 socket
     * using [pairingCode] (6 digits), TLS-exported [keyingMaterial], and [adbPublicKeyPayload].
     */
    fun performPairingExchange(
        input: InputStream,
        output: OutputStream,
        pairingCode: String,
        keyingMaterial: ByteArray,
        adbPublicKeyPayload: ByteArray
    ): PairingResult {
        val cleanCode = pairingCode.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            return PairingResult.InvalidCode("Kode pairing harus 6 digit angka")
        }
        if (keyingMaterial.size != AdbKeyManager.ADB_TLS_EXPORTER_LEN) {
            return PairingResult.ProtocolError("TLS keying material tidak valid")
        }

        return try {
            val passwordBytes = cleanCode.toByteArray(Charsets.UTF_8) + keyingMaterial
            val spake = Spake2Context(Role.ALICE)
            val mySpakeMsg = spake.generateMessage(passwordBytes)

            writePacket(output, PACKET_TYPE_SPAKE2_MSG, mySpakeMsg)

            val serverSpakePkt = readPacket(input)
            if (serverSpakePkt.type != PACKET_TYPE_SPAKE2_MSG) {
                return PairingResult.ProtocolError("Respon awal server bukan SPAKE2_MSG")
            }

            val sharedKey = spake.processMessage(serverSpakePkt.payload)
            val cipher = AdbPairingCipher(sharedKey)

            val myPeerInfo = buildPeerInfo(adbPublicKeyPayload)
            val encryptedPeerInfo = cipher.encrypt(myPeerInfo)
            writePacket(output, PACKET_TYPE_PEER_INFO, encryptedPeerInfo)

            val serverPeerPkt = readPacket(input)
            if (serverPeerPkt.type != PACKET_TYPE_PEER_INFO) {
                return PairingResult.ProtocolError("Respon kedua server bukan PEER_INFO")
            }

            try {
                val decrypted = cipher.decrypt(serverPeerPkt.payload)
                if (decrypted.isEmpty()) {
                    return PairingResult.ProtocolError("PeerInfo server kosong")
                }
                PairingResult.Success
            } catch (_: AEADBadTagException) {
                PairingResult.InvalidCode("Kode pairing salah atau ditolak oleh perangkat")
            }
        } catch (_: EOFException) {
            PairingResult.InvalidCode("Koneksi pairing ditutup — periksa kembali kode 6 digit")
        } catch (t: Throwable) {
            PairingResult.ProtocolError("Gagal handshake pairing: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun fromLittleEndianUnsigned(bytes: ByteArray): BigInteger {
        val be = ByteArray(bytes.size + 1)
        for (i in bytes.indices) {
            be[bytes.size - i] = bytes[i]
        }
        return BigInteger(1, be)
    }

    private fun toLittleEndian(value: BigInteger, size: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(size)
        val beLen = minOf(raw.size, size)
        for (i in 0 until beLen) {
            out[i] = raw[raw.size - 1 - i]
        }
        return out
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
