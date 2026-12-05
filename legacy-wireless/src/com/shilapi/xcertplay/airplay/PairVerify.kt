package com.shilapi.xcertplay.airplay

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters

/**
 * CarPlay pair-verify responder (accessory/server side).
 *
 * Uses ephemeral X25519 plus Ed25519 signatures against the controller's stored long-term key,
 * then derives the ChaCha20-Poly1305 control-channel keys.
 */
class PairVerify(
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
) {
    data class ControlKeys(val readKey: ByteArray, val writeKey: ByteArray)

    private var ephemeralPublicKey: ByteArray? = null
    private var clientEphemeralPublicKey: ByteArray? = null
    private var sharedSecret: ByteArray? = null
    private var encryptionKey: ByteArray? = null
    private var keys: ControlKeys? = null
    internal enum class Verification { NOT_STARTED, STARTED, FAILED, VERIFIED }
    private data class ControllerKey(val identifier: String, val publicKey: ByteArray) {
        val fingerprint = controllerKeyFingerprint(publicKey)
    }
    private var preferredController: ControllerKey? = null
    @Volatile private var controller: ControllerKey? = null
    @Volatile internal var verification = Verification.NOT_STARTED
        private set

    val isVerified: Boolean get() = controller != null
    val verifiedControllerId: String? get() = controller?.identifier
    internal val verifiedControllerKeyFingerprint: String? get() = controller?.fingerprint
    internal val verifiedControllerPublicKey: ByteArray? get() = controller?.publicKey?.copyOf()

    /** Set before the control reader starts, using the already selected Bluetooth phone's record. */
    internal fun preferControllerKey(identifier: String, publicKey: ByteArray) {
        require(publicKey.size == Ed25519PublicKeyParameters.KEY_SIZE)
        check(verification == Verification.NOT_STARTED)
        preferredController = ControllerKey(identifier, publicKey.copyOf())
    }
    val controlKeys: ControlKeys? get() = keys
    val shared: ByteArray? get() = sharedSecret

    fun handle(body: ByteArray): ByteArray {
        val tlv = Tlv8Codec.decode(body)
        val state = tlv[TYPE_STATE]?.firstOrNull()?.toInt()?.and(0xff)
        // A verified control connection keeps the keys and peer that authenticated it.
        // Starting another exchange would replace the event secret under the original cipher.
        if (isVerified) return err(state ?: 0)
        return try {
            when (state) {
                1 -> m2(tlv)
                3 -> m4(tlv)
                else -> err(state ?: 0)
            }
        } catch (_: Exception) {
            err(state ?: 0)
        }
    }

    private fun m2(tlv: Map<Int, ByteArray>): ByteArray {
        val clientEphemeralPublicKey = tlv[TYPE_PUBLIC_KEY] ?: return err(2)
        if (!isVerified) verification = Verification.STARTED
        val pair = AirPlayCrypto.x25519Generate()
        ephemeralPublicKey = pair.publicKey
        this.clientEphemeralPublicKey = clientEphemeralPublicKey

        val shared = AirPlayCrypto.x25519Shared(pair.privateKey, clientEphemeralPublicKey)
        sharedSecret = shared
        val encryptionKey = AirPlayCrypto.hkdfSha512(shared, VERIFY_ENCRYPT_SALT.asciiBytes(), VERIFY_ENCRYPT_INFO.asciiBytes())
        this.encryptionKey = encryptionKey

        val accessoryId = identity.pairingId.toByteArray(Charsets.UTF_8)
        val signature = AirPlayCrypto.ed25519Sign(
            identity.privateKey,
            concatBytes(pair.publicKey, accessoryId, clientEphemeralPublicKey),
        )
        val sub = Tlv8Codec.encode(
            listOf(
                Tlv8Item(TYPE_IDENTIFIER, accessoryId),
                Tlv8Item(TYPE_SIGNATURE, signature),
            ),
        )
        val sealed = AirPlayCrypto.chachaSeal(encryptionKey, AirPlayCrypto.nonceLabel(MSG02), sub)
        return Tlv8Codec.encode(
            listOf(
                Tlv8Item(TYPE_STATE, byteArrayOf(2)),
                Tlv8Item(TYPE_PUBLIC_KEY, pair.publicKey),
                Tlv8Item(TYPE_ENCRYPTED_DATA, sealed),
            ),
        )
    }

    private fun m4(tlv: Map<Int, ByteArray>): ByteArray {
        val encrypted = tlv[TYPE_ENCRYPTED_DATA]
        val encryptionKey = this.encryptionKey
        val shared = sharedSecret
        val ownEphemeralPublicKey = ephemeralPublicKey
        val clientEphemeralPublicKey = this.clientEphemeralPublicKey
        if (
            encryptionKey == null || shared == null || ownEphemeralPublicKey == null ||
            clientEphemeralPublicKey == null || encrypted == null
        ) {
            return err(4)
        }

        val sub = Tlv8Codec.decode(AirPlayCrypto.chachaOpen(encryptionKey, AirPlayCrypto.nonceLabel(MSG03), encrypted))
        val controllerId = sub[TYPE_IDENTIFIER]
        val controllerSignature = sub[TYPE_SIGNATURE]
        if (controllerId == null || controllerSignature == null) return err(4)

        val identifier = controllerId.toString(Charsets.UTF_8)
        val signatureData = concatBytes(clientEphemeralPublicKey, controllerId, ownEphemeralPublicKey)
        fun verifies(key: ByteArray): Boolean =
            key.size == Ed25519PublicKeyParameters.KEY_SIZE &&
                AirPlayCrypto.ed25519Verify(key, signatureData, controllerSignature)
        val preferred = preferredController?.takeIf { it.identifier == identifier }
        val verified = preferred?.takeIf { verifies(it.publicKey) }
            ?: pairings.get(identifier)
                ?.takeUnless { preferred?.publicKey?.contentEquals(it) == true }
                ?.takeIf(::verifies)
                ?.let { ControllerKey(identifier, it) }
            ?: return err(4)

        val readKey = AirPlayCrypto.hkdfSha512(shared, CONTROL_SALT.asciiBytes(), CONTROL_WRITE_KEY_INFO.asciiBytes())
        val writeKey = AirPlayCrypto.hkdfSha512(shared, CONTROL_SALT.asciiBytes(), CONTROL_READ_KEY_INFO.asciiBytes())
        keys = ControlKeys(readKey, writeKey)
        controller = verified
        verification = Verification.VERIFIED
        return Tlv8Codec.encode(listOf(Tlv8Item(TYPE_STATE, byteArrayOf(4))))
    }

    private fun err(state: Int): ByteArray {
        if (!isVerified) verification = Verification.FAILED
        return Tlv8Codec.encode(listOf(
            Tlv8Item(TYPE_STATE, byteArrayOf(state.toByte())),
            Tlv8Item(TYPE_ERROR, byteArrayOf(ERROR_AUTHENTICATION.toByte())),
        ))
    }

    private companion object {
        const val TYPE_IDENTIFIER = 0x01
        const val TYPE_PUBLIC_KEY = 0x03
        const val TYPE_ENCRYPTED_DATA = 0x05
        const val TYPE_STATE = 0x06
        const val TYPE_ERROR = 0x07
        const val TYPE_SIGNATURE = 0x0a
        const val ERROR_AUTHENTICATION = 2
        const val VERIFY_ENCRYPT_SALT = "Pair-Verify-Encrypt-Salt"
        const val VERIFY_ENCRYPT_INFO = "Pair-Verify-Encrypt-Info"
        const val CONTROL_SALT = "Control-Salt"
        const val CONTROL_READ_KEY_INFO = "Control-Read-Encryption-Key"
        const val CONTROL_WRITE_KEY_INFO = "Control-Write-Encryption-Key"
        const val MSG02 = "PV-Msg02"
        const val MSG03 = "PV-Msg03"
    }
}
