package com.shilapi.xcertplay.airplay

import java.security.MessageDigest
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

    private data class Exchange(
        val clientPublicKey: ByteArray,
        val receiverPublicKey: ByteArray,
        val encryptionKey: ByteArray,
    )

    private fun begin(): Exchange {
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

    private fun proof(exchange: Exchange, signingKey: ByteArray): ByteArray {
        val id = PHONE_ID.asciiBytes()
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
