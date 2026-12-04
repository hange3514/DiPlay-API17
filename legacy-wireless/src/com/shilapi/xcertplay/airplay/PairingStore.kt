package com.shilapi.xcertplay.airplay

import java.security.MessageDigest

/** Store of paired controllers keyed by their long-term Ed25519 public key. */
class PairingStore(private val onSave: ((String, ByteArray) -> Unit)? = null) {
    private val entries = HashMap<String, ByteArray>()

    @Synchronized fun save(identifier: String, longTermPublicKey: ByteArray) {
        val copy = longTermPublicKey.copyOf()
        entries[identifier] = copy
        onSave?.invoke(identifier, copy)
    }

    @Synchronized fun get(identifier: String): ByteArray? = entries[identifier]?.copyOf()

    @Synchronized fun clear() = entries.clear()
}

/** A local-only digest of the actual long-term public key that was used to verify M4. */
internal fun controllerKeyFingerprint(key: ByteArray): String {
    val hex = "0123456789abcdef"
    val digest = MessageDigest.getInstance("SHA-256").digest(key)
    return buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 255
            append(hex[value ushr 4])
            append(hex[value and 15])
        }
    }
}
