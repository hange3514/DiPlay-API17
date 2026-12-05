package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import local.headunit.diplay.WirelessPhoneReconnect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairVerifyControllerProofTest {
    private val accessory = AirPlayCrypto.ed25519Generate()
    private val identity = AirPlayIdentity(accessory.privateKey, accessory.publicKey, "test-accessory")
    private val phone = AirPlayCrypto.ed25519Generate()
    private val pairings = PairingStore()
    private val responder = PairVerify(identity, pairings)

    @Test
    fun verifiedPhonePublishesItsProvenKeyAndIdentity() {
        pairings.save(PHONE_ID, phone.publicKey)
        val exchange = begin()
        val result = Tlv8Codec.decode(responder.handle(proof(exchange, phone.privateKey)))

        assertArrayEquals(byteArrayOf(4), result[STATE])
        assertNull(result[ERROR])
        assertTrue(responder.isVerified)
        assertEquals(PairVerify.Verification.VERIFIED, responder.verification)
        assertEquals(PHONE_ID, responder.verifiedControllerId)
        assertEquals(fingerprint(phone.publicKey), responder.verifiedControllerKeyFingerprint)
        assertNotNull(responder.controlKeys)

        // The returned fingerprint identifies the key used for this proof, not a later store entry.
        pairings.save(PHONE_ID, AirPlayCrypto.ed25519Generate().publicKey)
        assertEquals(fingerprint(phone.publicKey), responder.verifiedControllerKeyFingerprint)
    }

    @Test
    fun preferredPhoneStillVerifiesAfterGlobalEntryIsReplaced() {
        val savedKey = phone.publicKey.copyOf()
        responder.preferControllerKey(PHONE_ID, savedKey)
        pairings.save(PHONE_ID, AirPlayCrypto.ed25519Generate().publicKey)
        savedKey.fill(0)
        assertUnverified()

        val result = Tlv8Codec.decode(responder.handle(proof(begin(), phone.privateKey)))

        assertArrayEquals(byteArrayOf(4), result[STATE])
        assertNull(result[ERROR])
        assertEquals(PHONE_ID, responder.verifiedControllerId)
        assertEquals(fingerprint(phone.publicKey), responder.verifiedControllerKeyFingerprint)
        val publicKey = requireNotNull(responder.verifiedControllerPublicKey)
        assertArrayEquals(phone.publicKey, publicKey)
        publicKey.fill(0)
        assertArrayEquals(phone.publicKey, responder.verifiedControllerPublicKey)
    }

    @Test
    fun aDifferentControllerStillVerifiesWithItsOwnStoredKey() {
        val other = AirPlayCrypto.ed25519Generate()
        val otherId = "other-phone"
        pairings.save(otherId, other.publicKey)
        responder.preferControllerKey(PHONE_ID, phone.publicKey)

        val result = Tlv8Codec.decode(responder.handle(proof(begin(), other.privateKey, otherId)))

        assertNull(result[ERROR])
        assertEquals(otherId, responder.verifiedControllerId)
        assertArrayEquals(other.publicKey, responder.verifiedControllerPublicKey)
    }

    @Test
    fun preferredPhoneKeyDoesNotAuthenticateADifferentControllerId() {
        val other = AirPlayCrypto.ed25519Generate()
        val otherId = "other-phone"
        pairings.save(otherId, other.publicKey)
        responder.preferControllerKey(PHONE_ID, phone.publicKey)

        assertRejected(proof(begin(), phone.privateKey, otherId))
    }

    @Test
    fun aFreshlyPairedKeyStillVerifiesWhenTheOldPreferredKeyDoesNot() {
        val newPhoneKey = AirPlayCrypto.ed25519Generate()
        responder.preferControllerKey(PHONE_ID, phone.publicKey)
        pairings.save(PHONE_ID, newPhoneKey.publicKey)

        val result = Tlv8Codec.decode(responder.handle(proof(begin(), newPhoneKey.privateKey)))

        assertNull(result[ERROR])
        assertEquals(PHONE_ID, responder.verifiedControllerId)
        assertEquals(fingerprint(newPhoneKey.publicKey), responder.verifiedControllerKeyFingerprint)
        assertArrayEquals(newPhoneKey.publicKey, responder.verifiedControllerPublicKey)
    }

    @Test
    fun nonCanonicalGlobalKeysCannotVerifyOrBecomeTheSelectedSnapshot() {
        pairings.save(PHONE_ID, phone.publicKey.copyOf(phone.publicKey.size + 1))

        assertRejected(proof(begin(), phone.privateKey))
        assertNull(responder.verifiedControllerPublicKey)
    }

    @Test
    fun malformedPreferredKeysAreRejectedBeforeTheExchange() {
        for (invalidSize in listOf(phone.publicKey.size - 1, phone.publicKey.size + 1)) {
            val failure = runCatching {
                responder.preferControllerKey(PHONE_ID, phone.publicKey.copyOf(invalidSize))
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        }

        pairings.save(PHONE_ID, phone.publicKey)
        val result = Tlv8Codec.decode(responder.handle(proof(begin(), phone.privateKey)))
        assertNull(result[ERROR])
        assertArrayEquals(phone.publicKey, responder.verifiedControllerPublicKey)
    }

    @Test
    fun newPairVerifyCannotChangeAnEstablishedSocketsIdentityOrSharedKey() {
        pairings.save(PHONE_ID, phone.publicKey)
        val exchange = begin()
        assertNull(Tlv8Codec.decode(responder.handle(proof(exchange, phone.privateKey)))[ERROR])
        val shared = requireNotNull(responder.shared).copyOf()
        val keys = responder.controlKeys
        val response = Tlv8Codec.decode(responder.handle(Tlv8Codec.encode(listOf(
            Tlv8Item(STATE, byteArrayOf(1)),
            Tlv8Item(PUBLIC_KEY, AirPlayCrypto.x25519Generate().publicKey),
        ))))
        assertNotNull(response[ERROR])
        assertEquals(PHONE_ID, responder.verifiedControllerId)
        assertEquals(fingerprint(phone.publicKey), responder.verifiedControllerKeyFingerprint)
        assertArrayEquals(shared, responder.shared)
        assertTrue(keys === responder.controlKeys)
    }

    @Test
    fun correctSignatureWithoutStoredKeyCannotAuthenticate() {
        val exchange = begin()
        assertRejected(proof(exchange, phone.privateKey))
    }

    @Test
    fun storedIdentifierSignedWithAnotherKeyCannotAuthenticate() {
        pairings.save(PHONE_ID, phone.publicKey)
        val exchange = begin()
        assertRejected(proof(exchange, AirPlayCrypto.ed25519Generate().privateKey))
    }

    @Test
    fun firstRoundAloneDoesNotPublishProofOrControlKeys() {
        pairings.save(PHONE_ID, phone.publicKey)
        assertEquals(PairVerify.Verification.NOT_STARTED, responder.verification)
        assertUnverified()

        begin()

        assertNotNull(responder.shared)
        assertEquals(PairVerify.Verification.STARTED, responder.verification)
        assertUnverified()
    }

    @Test
    fun missingControllerSignatureCannotAuthenticate() {
        pairings.save(PHONE_ID, phone.publicKey)
        val exchange = begin()
        val incomplete = Tlv8Codec.encode(listOf(Tlv8Item(IDENTIFIER, PHONE_ID.asciiBytes())))
        assertRejected(sealProof(exchange, incomplete))
    }

    @Test
    fun pairVerifiedSharedKeyRequiresEncryptedMatchingSetupForANewBindingAndPreservesRecovery() {
        val foreignId = "other-phone"
        val address = "22:34:56:78:90:AB"
        val shared = fingerprint(phone.publicKey)
        val foreign = setOf(foreignId)
        val keys = setOf(shared)
        pairings.save(PHONE_ID, phone.publicKey)
        pairings.save(foreignId, phone.publicKey)
        fun setup(peerId: String, encrypted: Boolean, recovered: Boolean, setupAddress: String): Int =
            endpointSetupStatus(peerId, encrypted, setupAddress, recoveryController = PHONE_ID.takeIf { recovered }) {
                    session, request ->
                WirelessPhoneReconnect.controllerDecision(
                    session.controllerId, session.controllerKeyId, PHONE_ID.takeIf { recovered },
                    shared.takeIf { recovered }, foreign, keys,
                    WirelessPhoneReconnect.transportIdentity(address, session.verifiedSetupDeviceId),
                    !recovered && request == ProjectionRequest.ENDPOINT_SETUP,
                    keys, foreign, shared.takeIf { recovered },
                ).authorized
            }

        assertEquals(503, setup(PHONE_ID, encrypted = false, recovered = false, setupAddress = address))
        assertEquals(503, setup(foreignId, encrypted = true, recovered = false, setupAddress = address))
        assertEquals(200, setup(PHONE_ID, encrypted = true, recovered = false, setupAddress = address))
        assertEquals(403, setup(foreignId, encrypted = true, recovered = true, setupAddress = address))
        assertEquals(200, setup(PHONE_ID, encrypted = true, recovered = true, setupAddress = ""))
    }

    @Test
    fun signedOverlappingControllerNeedsBothCurrentTransportProofs() {
        val adapter = "01:23:45:67:89:AB"
        val selectedAddress = "22:34:56:78:90:AB"
        val foreignAddress = "33:45:67:89:AB:CD"
        val shared = fingerprint(phone.publicKey)
        val oldPin = fingerprint(AirPlayCrypto.ed25519Generate().publicKey)
        val prefix = "usb_bt_remembered_peer"
        val selected = "$prefix.$adapter.verified.peer.$selectedAddress.controller"
        val foreign = "$prefix.$adapter.verified.peer.$foreignAddress.controller"
        val bindings = WirelessPhoneReconnect.otherBindings(
            mapOf(
                selected to PHONE_ID, "$selected.key_sha256" to shared, "$selected.transport_verified" to true,
                foreign to PHONE_ID, "$foreign.key_sha256" to shared, "$foreign.transport_verified" to true,
            ),
            prefix, selectedAddress,
        )
        val match = WirelessPhoneReconnect.TransportIdentity.MATCH
        pairings.save(PHONE_ID, phone.publicKey)

        fun setup(
            iap2Proof: WirelessPhoneReconnect.TransportIdentity = match,
            setupAddress: String = selectedAddress,
            encrypted: Boolean = true,
            verifyPair: Boolean = true,
            recover: Boolean = false,
            savedPin: String = shared,
        ): Int = endpointSetupStatus(
            PHONE_ID, encrypted, setupAddress, verifyPair, recoveryController = PHONE_ID.takeIf { recover },
        ) { session, request ->
            WirelessPhoneReconnect.controllerDecision(
                session.controllerId, session.controllerKeyId, PHONE_ID, savedPin,
                bindings.controllers, bindings.pinnedKeys,
                WirelessPhoneReconnect.transportIdentity(selectedAddress, session.verifiedSetupDeviceId),
                !recover && request == ProjectionRequest.ENDPOINT_SETUP,
                bindings.transportVerifiedKeys, bindings.transportVerifiedControllers, savedPin,
                iap2Proof, bindings.selectedControllerAliases, bindings.transportVerifiedControllerPins,
            ).authorized
        }

        assertEquals(200, setup())
        assertEquals(200, setup(savedPin = oldPin))
        assertEquals(200, setup(recover = true))
        assertEquals(503, setup(recover = true, savedPin = oldPin))
        assertEquals(503, setup(verifyPair = false))
        assertEquals(503, setup(encrypted = false))
        assertEquals(503, setup(setupAddress = foreignAddress))
        assertEquals(503, setup(iap2Proof = WirelessPhoneReconnect.TransportIdentity.UNAVAILABLE))
        assertEquals(503, setup(iap2Proof = WirelessPhoneReconnect.TransportIdentity.MISMATCH))
    }

    @Test
    fun firstProjectionCanEnrollAnUnboundBondedPhoneWithTheSameSignedTuple() {
        val selectedAddress = "22:34:56:78:90:AB"
        val foreignAddress = "33:45:67:89:AB:CD"
        val shared = fingerprint(phone.publicKey)
        pairings.save(PHONE_ID, phone.publicKey)

        fun setup(
            encrypted: Boolean = true,
            setupAddress: String = selectedAddress,
            verifyPair: Boolean = true,
            reportedIap2Address: String? = selectedAddress,
            firstBondEnrollment: Boolean = true,
        ): Int = endpointSetupStatus(PHONE_ID, encrypted, setupAddress, verifyPair) { session, request ->
            WirelessPhoneReconnect.controllerDecision(
                session.controllerId, session.controllerKeyId, null, null,
                otherControllers = setOf(PHONE_ID), otherKeys = setOf(shared),
                transportIdentity = WirelessPhoneReconnect.transportIdentity(selectedAddress, session.verifiedSetupDeviceId),
                allowBindingRepair = request == ProjectionRequest.ENDPOINT_SETUP,
                otherTransportVerifiedKeys = setOf(shared), otherTransportVerifiedControllers = setOf(PHONE_ID),
                iap2TransportIdentity = WirelessPhoneReconnect.transportIdentity(selectedAddress, reportedIap2Address),
                otherTransportVerifiedControllerPins = mapOf(PHONE_ID to setOf(shared)),
                allowFirstBinding = firstBondEnrollment,
            ).authorized
        }
        assertEquals(200, setup())
        assertEquals(503, setup(verifyPair = false))
        assertEquals(503, setup(encrypted = false))
        assertEquals(503, setup(setupAddress = foreignAddress))
        assertEquals(503, setup(reportedIap2Address = null))
        assertEquals(503, setup(reportedIap2Address = foreignAddress))
        assertEquals(503, setup(firstBondEnrollment = false))
    }

    private fun endpointSetupStatus(
        peerId: String,
        encrypted: Boolean,
        setupAddress: String,
        verifyPair: Boolean = true,
        recoveryController: String? = null,
        claim: (AirPlaySession, ProjectionRequest) -> Boolean,
    ): Int {
        val handle = AirPlaySession::class.java
            .getDeclaredMethod("handle", RtspMessage.Request::class.java, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { server ->
            Socket(loopback, server.localPort).use {
                AirPlaySession(
                    server.accept(),
                    AirPlayConfig("test", "00:11:22:33:44:55", "00:11:22:33:44:55", "1",
                        AirPlayDisplayConfig(800, 480)),
                    identity,
                    pairings,
                    null,
                    object : AirPlaySessionListener {
                        override fun claimProjection(session: AirPlaySession, request: ProjectionRequest): Boolean =
                            claim(session, request)
                    },
                    object : AirPlayMediaHandler {},
                    recoveryControllerId = recoveryController,
                ).use { session ->
                    if (verifyPair) {
                        val result = session.pairVerify.handle(proof(begin(session.pairVerify), phone.privateKey, peerId))
                        assertNull(Tlv8Codec.decode(result)[ERROR])
                        assertEquals(fingerprint(phone.publicKey), session.controllerKeyId)
                    }
                    val request = RtspMessage.Request(
                        "SETUP", "/", "RTSP/1.0", emptyMap(),
                        BplistCodec.encode(mapOf("deviceID" to setupAddress)),
                    )
                    return (handle.invoke(session, request, encrypted) as RtspMessage.Response).status ?: 200
                }
            }
        }
    }

    private data class Exchange(
        val clientPublicKey: ByteArray,
        val receiverPublicKey: ByteArray,
        val encryptionKey: ByteArray,
    )

    private fun begin(responder: PairVerify = this.responder): Exchange {
        val client = AirPlayCrypto.x25519Generate()
        val request = Tlv8Codec.encode(listOf(
            Tlv8Item(STATE, byteArrayOf(1)),
            Tlv8Item(PUBLIC_KEY, client.publicKey),
        ))
        val response = Tlv8Codec.decode(responder.handle(request))
        assertArrayEquals(byteArrayOf(2), response[STATE])
        assertNull(response[ERROR])
        val receiverPublicKey = requireNotNull(response[PUBLIC_KEY])
        val shared = AirPlayCrypto.x25519Shared(client.privateKey, receiverPublicKey)
        val encryptionKey = AirPlayCrypto.hkdfSha512(
            shared, "Pair-Verify-Encrypt-Salt".asciiBytes(), "Pair-Verify-Encrypt-Info".asciiBytes(),
        )
        val authenticatedReceiver = Tlv8Codec.decode(AirPlayCrypto.chachaOpen(
            encryptionKey, AirPlayCrypto.nonceLabel("PV-Msg02"), requireNotNull(response[ENCRYPTED_DATA]),
        ))
        val accessoryId = identity.pairingId.asciiBytes()
        assertArrayEquals(accessoryId, authenticatedReceiver[IDENTIFIER])
        assertTrue(AirPlayCrypto.ed25519Verify(
            accessory.publicKey,
            concatBytes(receiverPublicKey, accessoryId, client.publicKey),
            requireNotNull(authenticatedReceiver[SIGNATURE]),
        ))
        return Exchange(client.publicKey, receiverPublicKey, encryptionKey)
    }

    private fun proof(exchange: Exchange, signingKey: ByteArray, phoneId: String = PHONE_ID): ByteArray {
        val id = phoneId.asciiBytes()
        val signed = AirPlayCrypto.ed25519Sign(signingKey, concatBytes(
            exchange.clientPublicKey, id, exchange.receiverPublicKey,
        ))
        return sealProof(exchange, Tlv8Codec.encode(listOf(
            Tlv8Item(IDENTIFIER, id),
            Tlv8Item(SIGNATURE, signed),
        )))
    }

    private fun sealProof(exchange: Exchange, plaintext: ByteArray): ByteArray {
        val encrypted = AirPlayCrypto.chachaSeal(
            exchange.encryptionKey, AirPlayCrypto.nonceLabel("PV-Msg03"), plaintext,
        )
        return Tlv8Codec.encode(listOf(
            Tlv8Item(STATE, byteArrayOf(3)),
            Tlv8Item(ENCRYPTED_DATA, encrypted),
        ))
    }

    private fun assertRejected(request: ByteArray) {
        val response = Tlv8Codec.decode(responder.handle(request))
        assertArrayEquals(byteArrayOf(4), response[STATE])
        assertArrayEquals(byteArrayOf(2), response[ERROR])
        assertEquals(PairVerify.Verification.FAILED, responder.verification)
        assertUnverified()
    }

    private fun assertUnverified() {
        assertFalse(responder.isVerified)
        assertNull(responder.verifiedControllerId)
        assertNull(responder.verifiedControllerKeyFingerprint)
        assertNull(responder.verifiedControllerPublicKey)
        assertNull(responder.controlKeys)
    }

    private fun fingerprint(key: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it.toInt() and 255) }

    private companion object {
        const val PHONE_ID = "test-phone"
        const val IDENTIFIER = 0x01
        const val PUBLIC_KEY = 0x03
        const val ENCRYPTED_DATA = 0x05
        const val STATE = 0x06
        const val ERROR = 0x07
        const val SIGNATURE = 0x0a
    }
}
