package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.catalog.Iap2Endpoints
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.Iap2MfiPeerFailure
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import java.io.IOException
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2MfiPeerFailureTest {
    @Test
    fun remoteAuthenticationFailureCanAdvanceBluetoothSelection() {
        val failureFrame = Iap2Messages.build(Iap2Endpoints.AUTHENTICATION_FAILED) { }
        val phone = ScriptedPhone(failureFrame, includeMfiSuccess = false)
        val failure = assertThrows(Iap2WirelessBootstrapPeerFailure::class.java) {
            bootstrap(phone)
        }
        assertTrue(failure.cause is Iap2MfiPeerFailure)
    }

    @Test
    fun unansweredAuthenticationCanAdvanceWhileBluetoothIsStillOpen() {
        val phone = ScriptedPhone(includeMfiSuccess = false)
        Iap2Session.openTunnel(phone).use { session ->
            val failure = assertThrows(Iap2WirelessBootstrapPeerFailure::class.java) {
                bootstrapSession(session, timeoutMs = 1_000L)
            }
            assertTrue(failure.cause is Iap2MfiPeerFailure)
            assertTrue(!session.isClosed)
        }
    }

    @Test
    fun localSigningFailureIsNotBlamedOnTheBluetoothPeer() {
        val challengeFrame = Iap2Messages.build(Iap2Endpoints.REQUEST_AUTHENTICATION_CHALLENGE_RESPONSE) {
            bytes(0, byteArrayOf(37))
        }
        val phone = ScriptedPhone(challengeFrame, includeMfiSuccess = false)
        val signingFailure = IOException("fixture signer unavailable")
        val failure = assertThrows(IOException::class.java) {
            bootstrap(phone, signChallenge = { throw signingFailure })
        }
        assertSame(signingFailure, failure)
    }

    private fun bootstrap(
        phone: ScriptedPhone,
        signChallenge: (ByteArray) -> ByteArray = { error("Unexpected fixture challenge") },
    ) {
        Iap2Session.openTunnel(phone).use { session ->
            bootstrapSession(session, signChallenge = signChallenge)
        }
    }

    private fun bootstrapSession(
        session: Iap2Session,
        timeoutMs: Long = 3_000L,
        signChallenge: (ByteArray) -> ByteArray = { error("Unexpected fixture challenge") },
    ) {
        val authenticator = object : MfiAuthenticator {
            override fun protocolMajor(): Int = 3
            override fun readCertificate(maximumOutputLength: Int): ByteArray = byteArrayOf(1)
            override fun signChallenge(challenge: ByteArray): ByteArray = signChallenge.invoke(challenge)
        }
        Iap2WirelessControlClient(session, Iap2MfiAuthenticationClient(authenticator)).run(
            identification = Iap2IdentificationConfig(
                "Fixture", "Fixture", "Test", "123", "1", "1", carPlayUsbInterfaceNumber = 0,
            ),
            endpoint = Iap2WirelessCarPlayEndpoint(
                "Fixture", null, 0, Iap2WirelessSecurity.NONE, listOf("192.0.2.1"),
                7000, "test-id", "fixture-key", "1.0",
            ),
            timeoutMillis = timeoutMs,
        )
    }
}
