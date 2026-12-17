package com.example

import com.example.adb.AdbClient
import com.example.adb.AdbKeyManager
import com.example.adb.AdbPairingProtocol
import com.example.model.NovaAdbPhase
import com.example.model.NovaAdbStatus
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.AEADBadTagException

class AdbPairingProtocolTest {

    @Test
    fun ed25519BlindingConstantsMAndN_belongToSubgroupOfOrderL() {
        val identityM = AdbPairingProtocol.POINT_M.multiply(AdbPairingProtocol.L)
        val identityN = AdbPairingProtocol.POINT_N.multiply(AdbPairingProtocol.L)
        assertArrayEquals(
            AdbPairingProtocol.EdPoint.IDENTITY.encode(),
            identityM.encode()
        )
        assertArrayEquals(
            AdbPairingProtocol.EdPoint.IDENTITY.encode(),
            identityN.encode()
        )
    }

    @Test
    fun pairingExchangeEndToEnd_matchingCodeSucceeds_andMismatchedCodeFails() {
        val ekm = ByteArray(AdbKeyManager.ADB_TLS_EXPORTER_LEN) { i -> ((i * 17 + 5) and 0xFF).toByte() }
        val clientIdentity = AdbKeyManager.generateFreshIdentity()

        val successResult = runSimulatedExchange(
            clientPin = "482913",
            serverPin = "482913",
            ekm = ekm,
            clientPubPayload = clientIdentity.adbPublicKeyPayload
        )
        assertTrue(
            "Expected Success, got $successResult",
            successResult is AdbPairingProtocol.PairingResult.Success
        )

        val wrongPinResult = runSimulatedExchange(
            clientPin = "482913",
            serverPin = "999999",
            ekm = ekm,
            clientPubPayload = clientIdentity.adbPublicKeyPayload
        )
        assertTrue(
            "Wrong PIN must yield InvalidCode, got $wrongPinResult",
            wrongPinResult is AdbPairingProtocol.PairingResult.InvalidCode
        )
    }

    @Test
    fun adbKeyManager_generatesValidX509CertificateAnd524ByteAospPubKey() {
        val identity = AdbKeyManager.generateFreshIdentity()
        identity.certificate.verify(identity.keyPair.public)
        val pubText = String(identity.adbPublicKeyPayload, Charsets.US_ASCII)
        assertTrue(pubText.endsWith(" novatouch@android\u0000"))

        val b64Part = pubText.substringBefore(" novatouch@android")
        val rawStruct = Base64.getDecoder().decode(b64Part)
        assertEquals(4 + 4 + 256 + 256 + 4, rawStruct.size)

        val bb = ByteBuffer.wrap(rawStruct).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, bb.int) // 256 bytes / 4 = 64 words

        val rsaPub = identity.keyPair.public as RSAPublicKey
        assertEquals(2048, rsaPub.modulus.bitLength())
    }

    @Test
    fun adbClientPacketRoundTrip_preservesCommandPayloadAndChecksum() {
        val payload = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.US_ASCII)
        val raw = AdbClient.buildPacketBytes(
            command = 0x4E584E43,
            arg0 = 0x01000001,
            arg1 = 1024 * 1024,
            payload = payload
        )
        val pkt = AdbClient.readPacket(raw.inputStream())
        assertEquals(0x4E584E43, pkt.command)
        assertEquals(0x01000001, pkt.arg0)
        assertEquals(1024 * 1024, pkt.arg1)
        assertEquals(AdbClient.computeChecksum(payload), pkt.checksum)
        assertArrayEquals(payload, pkt.data)
    }

    @Test
    fun novaAdbStatus_isReadyNeverTrueFromPairingAlone() {
        val pairedOnly = NovaAdbStatus(
            isWirelessDebuggingEnabled = true,
            isPairingSucceeded = true,
            isAdbConnected = false,
            isServiceActive = false,
            phase = NovaAdbPhase.PAIRING_SUCCEEDED_CONNECTING
        )
        assertFalse(pairedOnly.isReady)

        val connectedWithoutService = pairedOnly.copy(
            isAdbConnected = true,
            isServiceActive = false
        )
        assertFalse(connectedWithoutService.isReady)

        val fullyActive = connectedWithoutService.copy(
            isServiceActive = true,
            phase = NovaAdbPhase.ACTIVE
        )
        assertTrue(fullyActive.isReady)
    }

    private fun runSimulatedExchange(
        clientPin: String,
        serverPin: String,
        ekm: ByteArray,
        clientPubPayload: ByteArray
    ): AdbPairingProtocol.PairingResult {
        val c2sIn = PipedInputStream(16384)
        val c2sOut = PipedOutputStream(c2sIn)
        val s2cIn = PipedInputStream(16384)
        val s2cOut = PipedOutputStream(s2cIn)

        val serverDone = CountDownLatch(1)
        val serverErr = AtomicReference<Throwable?>(null)

        val serverThread = Thread {
            try {
                val clientPkt = AdbPairingProtocol.readPacket(c2sIn)
                val serverSpake = AdbPairingProtocol.Spake2Context(AdbPairingProtocol.Role.BOB)
                val serverPassword = serverPin.toByteArray(Charsets.UTF_8) + ekm
                val serverMsg = serverSpake.generateMessage(serverPassword)
                AdbPairingProtocol.writePacket(s2cOut, AdbPairingProtocol.PACKET_TYPE_SPAKE2_MSG, serverMsg)

                val serverShared = serverSpake.processMessage(clientPkt.payload)
                val serverCipher = AdbPairingProtocol.AdbPairingCipher(serverShared)

                val peerPkt = AdbPairingProtocol.readPacket(c2sIn)
                serverCipher.decrypt(peerPkt.payload)

                val serverPeerInfo = AdbPairingProtocol.buildPeerInfo("server-cert".toByteArray())
                val serverEncPeer = serverCipher.encrypt(serverPeerInfo)
                AdbPairingProtocol.writePacket(s2cOut, AdbPairingProtocol.PACKET_TYPE_PEER_INFO, serverEncPeer)
            } catch (t: AEADBadTagException) {
                runCatching { s2cOut.close() }
                serverErr.set(t)
            } catch (t: Throwable) {
                runCatching { s2cOut.close() }
                serverErr.set(t)
            } finally {
                serverDone.countDown()
            }
        }.apply { start() }

        val result = AdbPairingProtocol.performPairingExchange(
            input = s2cIn,
            output = c2sOut,
            pairingCode = clientPin,
            keyingMaterial = ekm,
            adbPublicKeyPayload = clientPubPayload
        )
        assertTrue(serverDone.await(5, TimeUnit.SECONDS))
        serverThread.join(1000)
        runCatching { c2sIn.close() }
        runCatching { c2sOut.close() }
        runCatching { s2cIn.close() }
        runCatching { s2cOut.close() }
        return result
    }
}
